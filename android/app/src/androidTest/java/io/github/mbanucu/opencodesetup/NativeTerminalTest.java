package io.github.mbanucu.opencodesetup;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.content.Intent;
import android.util.Base64;
import android.widget.Button;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.uiautomator.By;
import androidx.test.uiautomator.StaleObjectException;
import androidx.test.uiautomator.UiDevice;
import androidx.test.uiautomator.UiObject2;
import androidx.test.uiautomator.UiScrollable;
import androidx.test.uiautomator.UiSelector;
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
 * The native pages: the default for both read-only and interactive launches.
 *
 * <p>The native {@code TerminalView} has to interpret the PTY's bytes, publish
 * what it shows to {@code live-output.txt}, keep scrollback, follow the window
 * with a resize of the real PTY, copy everything, and on an interactive page
 * carry typed lines and full-screen keys back to the PTY. Each case here
 * launches the real page.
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

    /*
     * These probes use only single quotes and escape the shell's dollar once.
     * They are wrapped by TermuxCommands.wrap, which puts the command inside
     * script's double-quoted -c argument: an unescaped double quote or $ there
     * is consumed by the wrapper, turning "\r\n" into "rn" and $line into an
     * empty expansion before the inner bash ever sees the command.
     */

    /**
     * A command that reads one submitted line and then keeps printing the size
     * of its own terminal. Echo is off, so {@code GOT:} can only be the line
     * the view sent over the PTY.
     */
    private static final String LINE_COMMAND = "stty -echo; printf 'READY\\r\\n'; "
            + "read line; printf 'GOT:%s\\r\\n' \\$line; "
            + "for i in 1 2 3 4 5 6 7 8 9 10 11 12 13 14 15 16 17 18 19 20 21 22 23"
            + " 24 25; do stty size; sleep 1; done";

    /**
     * A command that owns the alternate screen and reads three raw keys. The
     * fourth key only closes it, so the test can read the codes the program
     * saw before the view returns to the primary screen.
     */
    private static final String RAW_COMMAND = "stty raw -echo; "
            + "printf '\\033[?1049h'; printf 'RAW\\r\\n'; "
            + "dd bs=1 count=3 2>/dev/null | od -An -tu1; printf 'CODES\\r\\n'; "
            + "dd bs=1 count=1 2>/dev/null >/dev/null; "
            + "printf '\\033[?1049l'; stty sane; printf 'DONE\\r\\n'";

    /** The three decimal codes {@code od} prints after the keys a, b and c. */
    private static final Pattern RAW_CODES = Pattern.compile("(?m)^\\s*97\\s+98\\s+99\\s*$");

    /**
     * A command that owns the alternate screen and prints the decimal code of
     * the one raw key it reads, so a footer modifier can be checked on the byte
     * the program actually got. A second key closes it, so the test can read
     * the code the program saw before the view returns to the primary screen.
     */
    private static final String CONTROL_COMMAND = "stty raw -echo; "
            + "printf '\\033[?1049h'; printf 'CTRL\\r\\n'; "
            + "dd bs=1 count=1 2>/dev/null | od -An -tu1; printf 'CODE\\r\\n'; "
            + "dd bs=1 count=1 2>/dev/null >/dev/null; "
            + "printf '\\033[?1049l'; stty sane; printf 'DONE\\r\\n'";

    /** The decimal code {@code od} prints for ETX, which is Ctrl+C. */
    private static final Pattern CONTROL_CODE = Pattern.compile("(?m)^\\s*3\\s*$");

    /** The native view's accessibility class name, as AAT publishes it. */
    private static final String NATIVE_VIEW = "io.github.mbanucu.terminal.TerminalView";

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
    public void theOverviewHostActionLaunchesTheNativeTerminalPage() throws Exception {
        long mark = events.length();
        TestMilestones.mark("native-parent");
        context.startActivity(new Intent(context, MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK));

        assertTrue("Overview starts",
                device.wait(Until.hasObject(By.text(SetupFlowTestBase.OVERVIEW)), AWAIT));
        revealHostAction(SetupFlowTestBase.OPEN_OPENCODE_DESCRIPTION);
        UiObject2 open = device.wait(Until.findObject(
                By.desc(SetupFlowTestBase.OPEN_OPENCODE_DESCRIPTION)), AWAIT);
        assertNotNull("Overview offers the app's opencode shortcut", open);
        open.click();

        boolean nativePage = FileWatcher.await(events,
                () -> readFromQuietly(mark).contains("terminal:native"), AWAIT);
        assertTrue("the Overview host action launched its terminal on the native surface",
                nativePage);
    }

    @Test
    public void theInteractivePageUsesTheNativeSurface() throws Exception {
        long mark = events.length();
        screen.delete();
        TestMilestones.mark("native-default");
        // A fresh task: the page builds its terminal from the intent, so an
        // earlier case must not lend it one.
        context.startActivity(TerminalPage.opening(context, screen.getName())
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK)
                .putExtra("terminal_input", true)
                .putExtra(EXTRA_PROBE, Base64.encodeToString("native stays\n".getBytes(
                        StandardCharsets.UTF_8), Base64.NO_WRAP))
                .putExtra("terminal_title", "Interactive default"));

        boolean nativePage = FileWatcher.await(events,
                () -> readFromQuietly(mark).contains("terminal:native"), AWAIT);
        assertTrue("the interactive page uses the native surface", nativePage);
        awaitScreen(text -> text.contains("native stays"));
    }

    @Test
    public void theInteractiveNativePageSubmitsATypedLineAndResizes() throws Exception {
        long mark = events.length();
        screen.delete();
        TestMilestones.mark("native-interactive-line");
        context.startActivity(TerminalPage.freshOpening(context, screen.getName())
                .putExtra("terminal_input", true)
                .putExtra("terminal_command", LINE_COMMAND)
                .putExtra("terminal_label", "Native input")
                .putExtra("terminal_description", "reads one submitted line")
                .putExtra("terminal_title", "Native input probe"));

        awaitScreen(text -> text.contains("READY"));
        assertTrue("the input page selected the native surface",
                readFromQuietly(mark).contains("terminal:native"));
        assertTrue("the native grid reported itself", readFromQuietly(mark).contains("resize:"));

        focusNativeView();
        device.executeShellCommand("input text hello");
        device.executeShellCommand("input keyevent " + android.view.KeyEvent.KEYCODE_ENTER);

        String shown = awaitScreen(text -> text.contains("GOT:hello"));
        assertTrue("the line reached the PTY and its answer came back: "
                        + shown.replace("\n", " | "),
                shown.contains("GOT:hello"));
        assertTrue("the page wrote down that native input reached the PTY",
                readFromQuietly(mark).contains("input:"));

        // Whatever the keyboard did to the grid, the program has printed that
        // size; the broadcast below is the only change after this point.
        int[] before = awaitSize(-1);
        assertNotNull("the command prints its terminal size", before);

        long resizeMark = events.length();
        context.sendBroadcast(new Intent(TerminalActivity.ACTION_RESIZE)
                .setPackage(context.getPackageName())
                .putExtra("resize_fraction", 0.3f));
        int[] expected = awaitResize(resizeMark);
        int[] after = awaitSize(expected[1]);

        assertTrue("the interactive native grid was 80 columns or wider", expected[0] >= 80);
        assertTrue("the PTY shrank under the interactive page: " + expected[1]
                        + " rows, then " + before[0], expected[1] < before[0]);
        assertNotNull("the program prints the new size: expected rows " + expected[1], after);
        assertEquals("the program sees the columns the native grid set",
                expected[0], after[1]);
    }

    @Test
    public void theInteractiveNativePageSendsAlternateScreenKeys() throws Exception {
        long mark = events.length();
        screen.delete();
        TestMilestones.mark("native-interactive-raw");
        context.startActivity(TerminalPage.freshOpening(context, screen.getName())
                .putExtra("terminal_input", true)
                .putExtra("terminal_command", RAW_COMMAND)
                .putExtra("terminal_label", "Native raw")
                .putExtra("terminal_description", "reads three raw keys")
                .putExtra("terminal_title", "Native raw probe"));

        awaitScreen(text -> text.contains("RAW"));
        focusNativeView();

        device.executeShellCommand("input text abc");
        String raw = awaitScreen(text -> RAW_CODES.matcher(text).find());
        assertTrue("a full-screen program received the keys as raw input: "
                        + raw.replace("\n", " | "),
                RAW_CODES.matcher(raw).find());
        assertTrue("the page wrote down that raw input reached the PTY",
                readFromQuietly(mark).contains("input:"));

        // Let the program leave the alternate screen, then prove the view came
        // back to the primary screen instead of staying on the program's grid.
        device.executeShellCommand("input text d");
        awaitScreen(text -> text.contains("DONE"));
    }

    @Test
    public void theFooterCtrlReachesTheNativePty() throws Exception {
        long mark = events.length();
        screen.delete();
        TestMilestones.mark("native-footer-ctrl");
        context.startActivity(TerminalPage.freshOpening(context, screen.getName())
                .putExtra("terminal_input", true)
                .putExtra("terminal_command", CONTROL_COMMAND)
                .putExtra("terminal_label", "Native ctrl")
                .putExtra("terminal_description", "reads one raw key")
                .putExtra("terminal_title", "Native ctrl probe"));

        awaitScreen(text -> text.contains("CTRL"));
        focusNativeView();

        clickFooterKey("CTRL", "the interactive page offers its Ctrl key");
        device.executeShellCommand("input text c");

        String shown = awaitScreen(text -> text.contains("CODE"));
        assertTrue("the footer Ctrl turned c into ETX on the PTY: "
                        + shown.replace("\n", " | "),
                CONTROL_CODE.matcher(shown).find());
        assertTrue("the page wrote down the key it sent",
                readFromQuietly(mark).contains("input:"));

        // Let the program leave the alternate screen, then prove the view came
        // back to the primary screen instead of staying on the program's grid.
        device.executeShellCommand("input text d");
        awaitScreen(text -> text.contains("DONE"));
    }

    @Test
    public void theNativeGridResizesTheRunningPty() throws Exception {
        long mark = events.length();
        screen.delete();
        TestMilestones.mark("native-pty-resize");

        int[] before;
        try (TestMilestones.Step ignored = TestMilestones.step("native command prints its size")) {
            context.startActivity(TerminalPage.freshOpening(context, screen.getName())
                    .putExtra("terminal_command", SIZES)
                    .putExtra("terminal_label", "Native resize")
                    .putExtra("terminal_description", "")
                    .putExtra("terminal_title", "Native resize probe"));
            before = awaitSteadySize();
        }
        assertNotNull("the command reports the size of its own terminal", before);

        int[] expected;
        try (TestMilestones.Step ignored = TestMilestones.step("window shortened under the command")) {
            // Only the broadcast's own event counts: the page may have re-fit
            // once after its first layout, and that older event is not the
            // resize this step asked for.
            long resizeMark = events.length();
            context.sendBroadcast(new Intent(TerminalActivity.ACTION_RESIZE)
                    .setPackage(context.getPackageName())
                    .putExtra("resize_fraction", 0.3f));
            expected = awaitResize(resizeMark);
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
        context.startActivity(TerminalPage.freshOpening(context, screen.getName())
                .putExtra(EXTRA_PROBE,
                        Base64.encodeToString(ptyBytes.getBytes(StandardCharsets.UTF_8),
                                Base64.NO_WRAP))
                .putExtra("terminal_title", title));
    }

    /** Scrolls Overview until a host action's content description is in view. */
    private void revealHostAction(String description) throws Exception {
        // A short Overview fits without scrolling and has no scrollable node.
        if (device.findObject(By.desc(description)) != null) {
            return;
        }
        UiScrollable scroll = new UiScrollable(new UiSelector().scrollable(true)
                .instance(0));
        scroll.setMaxSearchSwipes(10);
        if (!scroll.scrollIntoView(new UiSelector().description(description))) {
            throw new AssertionError("Overview never scrolled to the host action \""
                    + description + "\"");
        }
    }

    /**
     * Puts the cursor in the native view, which is what asks its IME up.
     *
     * <p>The view focuses itself on a tap, the way the module's sample app
     * does; the page must not need a cast to its concrete class for that.
     */
    private void focusNativeView() throws Exception {
        UiObject2 terminal = device.wait(Until.findObject(By.clazz(NATIVE_VIEW)), AWAIT);
        assertNotNull("the native terminal is on screen", terminal);
        terminal.click();
        device.waitForIdle(1_000);
    }

    /**
     * Taps one of the footer's keys once the page has settled.
     *
     * <p>The terminal republishes its screen and re-fits the grid while the
     * keyboard opens, so a {@link UiObject2} found before that settles can name
     * an accessibility node the tree has already replaced. The key is also a
     * real button while the terminal is a set of text rows, and a row can carry
     * the same label: the class keeps this off the row. Every attempt asks the
     * tree again; a stale object is never clicked a second time.
     */
    private void clickFooterKey(String label, String missing) throws Exception {
        long deadline = System.currentTimeMillis() + AWAIT;
        StaleObjectException replaced = null;
        while (System.currentTimeMillis() < deadline) {
            device.waitForIdle(1_000);
            UiObject2 key = device.findObject(By.text(label).clazz(Button.class));
            if (key == null) {
                Thread.sleep(100);
                continue;
            }
            try {
                key.click();
                return;
            } catch (StaleObjectException stale) {
                // The tree changed between the lookup and the tap. This object
                // names the dead node, so the next pass re-queries instead.
                replaced = stale;
            }
        }
        AssertionError failed = new AssertionError(missing);
        if (replaced != null) {
            failed.initCause(replaced);
        }
        throw failed;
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
        int[] resize = awaitResizeWithin(mark, AWAIT);
        if (resize == null) {
            throw new AssertionError("the app never changed the PTY size: no pty-resize line");
        }
        return resize;
    }

    /**
     * The last PTY size the app asked for after {@code mark}, or null when the
     * grid did not change within {@code budget}.
     */
    private int[] awaitResizeWithin(long mark, long budget) throws Exception {
        boolean found = FileWatcher.await(events,
                () -> readFromQuietly(mark).contains("pty-resize:"), budget);
        if (!found) {
            return null;
        }
        Matcher resized = PTY_RESIZE.matcher(readFrom(mark));
        int[] last = null;
        while (resized.find()) {
            last = new int[] {Integer.parseInt(resized.group(1)),
                    Integer.parseInt(resized.group(2))};
        }
        return last;
    }

    /**
     * The size the command settled on: the newest of two lines in a row that
     * agree. The page sends the command as soon as the native view reports a
     * grid, then re-fits that grid once layout finishes, so the first line can
     * name a size the window no longer has.
     */
    private int[] awaitSteadySize() throws Exception {
        FileWatcher.await(screen, () -> sameSize(lastTwoSizes()), AWAIT);
        int[][] sizes = lastTwoSizes();
        return sameSize(sizes) ? sizes[1] : null;
    }

    /** Whether the two newest size lines agree. */
    private static boolean sameSize(int[][] sizes) {
        return sizes != null && sizes[0][0] == sizes[1][0] && sizes[0][1] == sizes[1][1];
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

    /** The newest two {@code rows cols} lines, oldest first, or null. */
    private int[][] lastTwoSizes() {
        String text;
        try {
            text = readAll(screen);
        } catch (IOException unreadable) {
            return null;
        }
        Matcher size = SIZE.matcher(text);
        int[] previous = null;
        int[] last = null;
        while (size.find()) {
            previous = last;
            last = new int[] {Integer.parseInt(size.group(1)),
                    Integer.parseInt(size.group(2))};
        }
        return previous == null || last == null ? null : new int[][] {previous, last};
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
