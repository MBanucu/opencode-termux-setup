package io.github.mbanucu.opencodesetup;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.content.Intent;
import android.util.Base64;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.uiautomator.By;
import androidx.test.uiautomator.UiDevice;
import androidx.test.uiautomator.UiObject2;
import androidx.test.uiautomator.Until;

import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TestName;
import org.junit.runner.RunWith;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The read-only pages behind {@code terminal_native=true}.
 *
 * <p>The native {@code TerminalView} has to do the same job as the xterm page on
 * the commands that are only read: interpret the PTY's bytes, publish what it
 * shows to {@code live-output.txt}, keep scrollback, follow the window with a
 * resize of the real PTY, and copy everything. Each case here launches the real
 * read-only page with the flag on; the xterm cases stay in
 * {@link PtyRenderingTest} and {@link PtyResizeTest} and prove the default did
 * not move.
 */
@RunWith(AndroidJUnit4.class)
public final class NativeTerminalTest {

    private static final String EXTRA_PROBE = "pty_probe_b64";
    private static final long AWAIT = 20_000;

    /** What the app told Termux to set on the PTY. */
    private static final Pattern PTY_RESIZE = Pattern.compile("pty-resize:(\\d+)x(\\d+)");

    /** A line the command printed: {@code rows cols}, as {@code stty size} writes it. */
    private static final Pattern SIZE =
            Pattern.compile("^\\s*(\\d+) (\\d+)\\s*$", Pattern.MULTILINE);

    /**
     * The size the kernel gives the command, once a second, long enough to
     * cover the page opening and one resize.
     */
    private static final String SIZES = "for i in 1 2 3 4 5 6 7 8 9 10 11 12 13 14 15 16 17 18"
            + " 19 20 21 22 23 24 25; do stty size; sleep 1; done";

    @Rule
    public final TestTimings timings = new TestTimings();

    /** Names the milestone after the case that drew the screen. */
    @Rule
    public final TestName testName = new TestName();

    private Context context;
    private UiDevice device;
    private File events;
    private File screen;

    @Before
    public void setUp() {
        context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation());
        events = new File(context.getExternalFilesDir(null), "events.log");
        screen = new File(context.getExternalFilesDir(null),
                "native-" + testName.getMethodName() + ".txt");
    }

    @Test
    public void aReadOnlyPageRendersThePtyAndKeepsItsScrollback() throws Exception {
        long mark = events.length();
        screen.delete();
        TestMilestones.mark("native-render");
        StringBuilder pty = new StringBuilder();
        pty.append("\u001b[31mred\u001b[0m and plain\r\n");
        pty.append("download 0%\rdownload 100%\n");
        for (int row = 1; row <= 150; row++) {
            pty.append("row ").append(row).append(" of 150\n");
        }
        open(pty.toString(), "Native render");

        String shown = awaitScreen(text -> text.contains("row 150 of 150"));
        assertTrue("the native surface drew the PTY's text", shown.contains("red and plain"));
        assertFalse("no escape sequence reached the screen text", shown.contains("\u001b["));
        assertFalse("the carriage return replaced the first progress line",
                shown.contains("download 0%"));
        assertTrue("the part that scrolled off the top is still in history",
                shown.contains("row 1 of 150"));

        String log = readFrom(mark);
        assertTrue("the page reports that it built the native surface",
                log.contains("terminal:native"));
        assertTrue("the native grid was measured and reported", log.contains("resize:"));
    }

    @Test
    public void copyAllTakesWhatTheNativeSurfaceHolds() throws Exception {
        long mark = events.length();
        screen.delete();
        TestMilestones.mark("native-copy");
        open("copy me\n", "Native copy");
        awaitScreen(text -> text.contains("copy me"));

        UiObject2 copy = device.wait(Until.findObject(By.desc("Copy")), 10_000);
        assertNotNull("the read-only native page offers copy-all", copy);
        copy.click();

        boolean logged = FileWatcher.await(events,
                () -> readFromQuietly(mark).contains("copy:"), AWAIT);
        assertTrue("copy-all read the native surface", logged);
    }

    @Test
    public void aReadOnlyParentForwardsTheFlagToItsTerminalPage() throws Exception {
        long mark = events.length();
        TestMilestones.mark("native-parent");
        context.startActivity(new Intent(context, CheckActivity.class)
                .putExtra(PageActivity.EXTRA_NATIVE, true)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK));

        UiObject2 run = device.wait(Until.findObject(By.text("Run check")), 20_000);
        assertNotNull("the check page offers to run the check", run);
        run.click();

        boolean nativePage = FileWatcher.await(events,
                () -> readFromQuietly(mark).contains("terminal:native"), AWAIT);
        assertTrue("the check page launched its terminal on the native surface", nativePage);
        assertFalse("a read-only page is not deferred to xterm",
                readFromQuietly(mark).contains("native deferred for the input page"));
    }

    @Test
    public void theInteractivePageStaysOnXtermEvenWhenTheFlagIsSet() throws Exception {
        long mark = events.length();
        screen.delete();
        TestMilestones.mark("native-deferred");
        context.startActivity(TerminalPage.nativeOpening(context, screen.getName())
                .putExtra("terminal_input", true)
                .putExtra(EXTRA_PROBE, Base64.encodeToString("xterm stays\n".getBytes(
                        StandardCharsets.UTF_8), Base64.NO_WRAP))
                .putExtra("terminal_title", "Interactive stays xterm"));

        boolean xterm = FileWatcher.await(events,
                () -> readFromQuietly(mark).contains("terminal:xterm"), AWAIT);
        assertTrue("the input page ignored terminal_native and kept xterm", xterm);
        assertTrue("the deferral was written down",
                readFromQuietly(mark).contains("native deferred for the input page"));
        awaitScreen(text -> text.contains("xterm stays"));
    }

    @Test
    public void theNativeGridResizesTheRunningPty() throws Exception {
        long mark = events.length();
        screen.delete();
        TestMilestones.mark("native-pty-resize");

        int[] before;
        try (TestMilestones.Step ignored = TestMilestones.step("native command prints its size")) {
            context.startActivity(TerminalPage.nativeOpening(context, screen.getName())
                    .putExtra("terminal_command", SIZES)
                    .putExtra("terminal_label", "Native resize")
                    .putExtra("terminal_description", "")
                    .putExtra("terminal_title", "Native resize probe"));
            before = awaitSize(-1);
        }
        assertNotNull("the command reports the size of its own terminal", before);

        int[] expected;
        try (TestMilestones.Step ignored = TestMilestones.step("window shortened under the command")) {
            context.sendBroadcast(new Intent(TerminalActivity.ACTION_RESIZE)
                    .setPackage(context.getPackageName())
                    .putExtra("resize_fraction", 0.3f));
            expected = awaitResize(mark);
        }

        int[] after;
        try (TestMilestones.Step ignored = TestMilestones.step("program sees the new size")) {
            after = awaitSize(expected[1]);
        }

        assertTrue("the native grid was 80 columns or wider", expected[0] >= 80);
        assertTrue("the terminal was told a shorter PTY: " + expected[1] + " rows, then "
                + before[0], expected[1] < before[0]);
        assertNotNull("the program prints the new size: expected rows " + expected[1], after);
        assertEquals("the program sees the columns the native grid set",
                expected[0], after[1]);
    }

    /** Starts the read-only terminal page with the native surface and these bytes. */
    private void open(String ptyBytes, String title) {
        context.startActivity(TerminalPage.nativeOpening(context, screen.getName())
                .putExtra(EXTRA_PROBE,
                        Base64.encodeToString(ptyBytes.getBytes(StandardCharsets.UTF_8),
                                Base64.NO_WRAP))
                .putExtra("terminal_title", title));
    }

    /** Waits for the published screen to satisfy {@code wanted}. */
    private String awaitScreen(Predicate<String> wanted) throws Exception {
        boolean found = FileWatcher.await(screen, () -> {
            try {
                return wanted.test(readAll(screen));
            } catch (IOException unreadable) {
                return false;
            }
        }, AWAIT);
        if (!found) {
            throw new AssertionError("the native screen never showed what was expected; last: "
                    + readAll(screen).replace("\n", " | "));
        }
        return readAll(screen);
    }

    /** The size the app asked Termux to set, as {@code {cols, rows}}. */
    private int[] awaitResize(long mark) throws Exception {
        boolean found = FileWatcher.await(events, () -> {
            try {
                return PTY_RESIZE.matcher(readFrom(mark)).find();
            } catch (IOException unreadable) {
                return false;
            }
        }, AWAIT);
        if (!found) {
            throw new AssertionError("the app never changed the PTY size: no pty-resize line");
        }
        Matcher resized = PTY_RESIZE.matcher(readFrom(mark));
        int[] last = null;
        while (resized.find()) {
            last = new int[] {Integer.parseInt(resized.group(1)),
                    Integer.parseInt(resized.group(2))};
        }
        assertNotNull("a PTY resize was written down", last);
        return last;
    }

    /**
     * The last size line the command printed, waiting for the one with
     * {@code rows} rows - or for any line when {@code rows} is negative.
     */
    private int[] awaitSize(int rows) throws Exception {
        FileWatcher.await(screen, () -> {
            int[] size = lastSize();
            return size != null && (rows < 0 || size[0] == rows);
        }, AWAIT);
        int[] size = lastSize();
        if (rows < 0 || (size != null && size[0] == rows)) {
            return size;
        }
        return null;
    }

    /** The newest {@code rows cols} the command printed, as {@code {rows, cols}}. */
    private int[] lastSize() {
        String text;
        try {
            text = readAll(screen);
        } catch (IOException unreadable) {
            return null;
        }
        Matcher size = SIZE.matcher(text);
        int[] last = null;
        while (size.find()) {
            last = new int[] {Integer.parseInt(size.group(1)),
                    Integer.parseInt(size.group(2))};
        }
        return last;
    }

    private String readAll(File file) throws IOException {
        if (!file.isFile()) {
            return "";
        }
        try (RandomAccessFile in = new RandomAccessFile(file, "r")) {
            byte[] buffer = new byte[(int) in.length()];
            in.readFully(buffer);
            return new String(buffer, StandardCharsets.UTF_8);
        }
    }

    /** The part of the log written after this test started. */
    private String readFrom(long mark) throws IOException {
        if (!events.isFile()) {
            return "";
        }
        try (RandomAccessFile file = new RandomAccessFile(events, "r")) {
            // Diagnostics rotates the log at its size limit; a mark from the
            // old file is past the end of the new one, not a valid offset.
            long start = file.length() < mark ? 0 : mark;
            byte[] buffer = new byte[(int) (file.length() - start)];
            file.seek(start);
            file.readFully(buffer);
            return new String(buffer, StandardCharsets.UTF_8);
        }
    }

    private String readFromQuietly(long mark) {
        try {
            return readFrom(mark);
        } catch (IOException unreadable) {
            return "";
        }
    }
}
