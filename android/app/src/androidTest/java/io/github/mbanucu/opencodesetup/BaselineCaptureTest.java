package io.github.mbanucu.opencodesetup;

import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import android.util.Log;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.uiautomator.UiDevice;

import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Captures one xterm or native terminal baseline, driven from the host.
 *
 * <p>The terminal page is not exported. On Android 15 {@code run-as am start}
 * is refused by {@code ActivityTaskManagerService.assertPackageMatchesCallingUid}
 * because the activity would be started as the shell UID, not as the app. An
 * instrumentation test already runs in the app's UID, so it can start the page
 * directly. The host script wraps this class, passes the combination in
 * instrumentation arguments, and pulls the files back:
 *
 * <pre>
 * adb shell am instrument -w \
 *   -e class io.github.mbanucu.opencodesetup.BaselineCaptureTest \
 *   -e fraction 0.36 -e native false -e label xterm-80x29 \
 *   -e command 'seq 1 200' -e settle 800 \
 *   io.github.mbanucu.opencodesetup.test/.RecordingTestRunner
 * </pre>
 *
 * <p>This is a capture, not a timing assertion. It fails when the page never
 * draws, or when any of the four files is missing or empty, so a host script
 * cannot mistake a failed launch for a recorded baseline. The grid it actually
 * got is in {@code baseline-<label>.summary}, next to the last {@code resize:}
 * line, the screen length, the screenshot length and the app version.
 */
@RunWith(AndroidJUnit4.class)
public final class BaselineCaptureTest {

    /** How long the page has to report a grid and draw something. */
    private static final long AWAIT = 20_000;

    /** The pause before the screenshot when the caller names none. */
    private static final long DEFAULT_SETTLE = 800;

    /** The longest pause a caller may ask for without delaying the harness. */
    private static final long MAX_SETTLE = 60_000;

    /** The app's own grid report, with the JSON object that follows it. */
    private static final Pattern RESIZE = Pattern.compile("resize:(\\{[^}\\r\\n]*\\})");

    /** A file stem, not a path: the name goes straight into {@code baseline-*}. */
    private static final Pattern SAFE_LABEL = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._-]*");

    @Rule
    public final TestTimings timings = new TestTimings();

    @Test
    public void capturesTheRequestedBaseline() throws Exception {
        Bundle arguments = InstrumentationRegistry.getArguments();
        float fraction = fractionArgument(arguments);
        boolean nativeSurface = nativeArgument(arguments);
        String label = labelArgument(arguments, nativeSurface);
        String command = commandArgument(arguments);
        long settle = settleArgument(arguments);

        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        UiDevice device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation());
        File dir = context.getExternalFilesDir(null);
        assertNotNull("the app has no external files directory", dir);

        File events = new File(dir, "events.log");
        File screen = new File(dir, "baseline-" + label + ".txt");
        File screenshot = new File(dir, "baseline-" + label + ".png");
        File hierarchy = new File(dir, "baseline-" + label + ".xml");
        File summary = new File(dir, "baseline-" + label + ".summary");
        for (File stale : new File[] {screen, screenshot, hierarchy, summary}) {
            if (stale.exists() && !stale.delete()) {
                throw new AssertionError("could not delete the previous " + stale);
            }
        }

        long mark = events.length();
        TestMilestones.mark("baseline-" + label);
        // CLEAR_TASK, not the page already on top: the renderer and the pinned
        // height are chosen while the page is built, so a reused page would
        // capture the previous combination.
        context.startActivity(new Intent(context, TerminalActivity.class)
                .putExtra("terminal_command", command)
                .putExtra("terminal_label", "baseline")
                .putExtra("terminal_description", "-")
                .putExtra("terminal_title", "baseline-" + label)
                .putExtra("terminal_font", 8)
                .putExtra("terminal_fraction", fraction)
                .putExtra(PageActivity.EXTRA_NATIVE, nativeSurface)
                .putExtra("screen_file", screen.getName())
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK));

        String waiting = context.getString(R.string.output_waiting);
        boolean drawn = FileWatcher.await(screen, () -> {
            try {
                String text = readAll(screen);
                return !text.isEmpty()
                        && !text.equals(waiting)
                        && lastResize(readFrom(events, mark)) != null;
            } catch (IOException unreadable) {
                return false;
            }
        }, AWAIT);
        if (!drawn) {
            throw new AssertionError("baseline '" + label + "' never appeared within "
                    + (AWAIT / 1000) + "s: " + diagnosis(events, screen, mark));
        }

        String log = readFrom(events, mark);
        String resize = lastResize(log);
        assertNotNull("the page never logged a resize: line", resize);

        // One quiet moment for the WebView's last paint and the native view's
        // accessibility rows, then the two capture formats the baseline uses.
        // A TUI can publish its first row seconds before its entry page is
        // drawn, so a caller that captures one asks for a longer settle.
        SystemClock.sleep(settle);
        device.waitForIdle(500);
        device.takeScreenshot(screenshot);
        assertTrue("the screenshot is empty: " + screenshot,
                screenshot.isFile() && screenshot.length() > 0);

        device.dumpWindowHierarchy(hierarchy);
        assertTrue("the accessibility dump is empty: " + hierarchy,
                hierarchy.isFile() && hierarchy.length() > 0);

        assertTrue("the published screen is empty: " + screen,
                screen.isFile() && screen.length() > 0);

        PackageInfo info = context.getPackageManager()
                .getPackageInfo(context.getPackageName(), 0);
        String version = info.versionName == null ? "unknown" : info.versionName;
        long versionCode = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P
                ? info.getLongVersionCode() : info.versionCode;
        String line = String.format(Locale.US,
                "label=%s surface=%s fraction=%s resize=%s screen_bytes=%d"
                        + " screenshot_bytes=%d a11y_bytes=%d package=%s version=%s (%d)",
                label, nativeSurface ? "native" : "xterm", fraction, resize,
                screen.length(), screenshot.length(), hierarchy.length(),
                context.getPackageName(), version, versionCode);
        try (FileOutputStream out = new FileOutputStream(summary)) {
            out.write(line.getBytes(StandardCharsets.UTF_8));
        }
        assertTrue("the summary is empty: " + summary,
                summary.isFile() && summary.length() > 0);
        Log.i(Diagnostics.TAG, "baseline:" + line);
    }

    /** The float the host asked for, or the documented default. */
    private static float fractionArgument(Bundle arguments) {
        String raw = trimmed(arguments, "fraction");
        if (raw == null) {
            return 0.55f;
        }
        float fraction;
        try {
            fraction = Float.parseFloat(raw);
        } catch (NumberFormatException invalid) {
            throw new AssertionError("fraction is not a float: '" + raw + "'");
        }
        if (!(fraction > 0f && fraction <= 1f)) {
            throw new AssertionError("fraction must be greater than 0 and at most 1: '"
                    + raw + "'");
        }
        return fraction;
    }

    /** True only for the two spellings a host script can pass on purpose. */
    private static boolean nativeArgument(Bundle arguments) {
        String raw = trimmed(arguments, "native");
        if (raw == null) {
            return false;
        }
        if ("true".equalsIgnoreCase(raw)) {
            return true;
        }
        if ("false".equalsIgnoreCase(raw)) {
            return false;
        }
        throw new AssertionError("native must be true or false: '" + raw + "'");
    }

    /** A safe file stem; a label has no default because it names the capture. */
    private static String labelArgument(Bundle arguments, boolean nativeSurface) {
        String raw = trimmed(arguments, "label");
        String label = raw == null || raw.isEmpty()
                ? (nativeSurface ? "native" : "xterm")
                : raw;
        if (!SAFE_LABEL.matcher(label).matches()) {
            throw new AssertionError("label is not a safe file stem: '" + label
                    + "' (allowed: letters, digits, dot, underscore, dash)");
        }
        return label;
    }

    /** The command to show, or the short sequence both baselines compare. */
    private static String commandArgument(Bundle arguments) {
        String raw = arguments.getString("command");
        if (raw == null || raw.trim().isEmpty()) {
            return "seq 1 200";
        }
        return raw;
    }

    /** How long to let the page draw before the screenshot; default 800 ms. */
    private static long settleArgument(Bundle arguments) {
        String raw = trimmed(arguments, "settle");
        if (raw == null) {
            return DEFAULT_SETTLE;
        }
        long settle;
        try {
            settle = Long.parseLong(raw);
        } catch (NumberFormatException invalid) {
            throw new AssertionError("settle is not a whole number of milliseconds: '"
                    + raw + "'");
        }
        if (settle < 0 || settle > MAX_SETTLE) {
            throw new AssertionError("settle must be between 0 and " + MAX_SETTLE
                    + " ms: '" + raw + "'");
        }
        return settle;
    }

    private static String trimmed(Bundle arguments, String key) {
        String value = arguments.getString(key);
        return value == null ? null : value.trim();
    }

    /** The last {@code resize:} JSON after {@code mark}, or null. */
    private static String lastResize(String log) {
        Matcher found = RESIZE.matcher(log);
        String last = null;
        while (found.find()) {
            last = found.group(1);
        }
        return last;
    }

    /** What a failed capture saw, so the next run needs no logcat archaeology. */
    private static String diagnosis(File events, File screen, long mark) {
        String log;
        try {
            log = readFrom(events, mark);
        } catch (IOException unreadable) {
            log = "";
        }
        String tail = log.length() <= 400 ? log : log.substring(log.length() - 400);
        String resize = lastResize(log);
        return "screen=" + screen.length() + " bytes, resize="
                + (resize == null ? "none" : resize)
                + ", events after mark=[" + tail.replace("\n", " | ").trim() + "]";
    }

    /** The whole file, or empty when it does not exist yet. */
    private static String readAll(File file) throws IOException {
        if (!file.isFile()) {
            return "";
        }
        try (RandomAccessFile input = new RandomAccessFile(file, "r")) {
            byte[] buffer = new byte[(int) input.length()];
            input.readFully(buffer);
            return new String(buffer, StandardCharsets.UTF_8);
        }
    }

    /**
     * The app's event log from {@code mark} on.
     *
     * <p>Diagnostics rotates the log at its size limit; a mark from the old file
     * is past the end of the new one, not a valid offset.
     */
    private static String readFrom(File file, long mark) throws IOException {
        if (!file.isFile()) {
            return "";
        }
        try (RandomAccessFile input = new RandomAccessFile(file, "r")) {
            long start = input.length() < mark ? 0 : mark;
            byte[] buffer = new byte[(int) (input.length() - start)];
            input.seek(start);
            input.readFully(buffer);
            return new String(buffer, StandardCharsets.UTF_8);
        }
    }
}
