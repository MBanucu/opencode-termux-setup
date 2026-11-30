package io.github.mbanucu.opencodesetup;

import android.os.SystemClock;
import android.util.Log;

import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.uiautomator.UiDevice;

import java.io.Closeable;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Marks a moment inside a test that the screen recording is meant to show.
 *
 * <p>The suite records through screenstream, and its clock is the device's
 * elapsed-realtime clock. A milestone is one {@code ui_marker} control call
 * made from this process through the shell identity UI Automator already uses;
 * the reply's {@code device_ns} is logged unchanged. The harness merges that
 * number into the run's {@code run.json}, so the picture is
 * {@code device_ns - recording_from_ns} and the frame sidecar names the exact
 * frame. No host time, no {@code /proc/uptime} and no clock fit are involved.
 *
 * <p>Written to logcat under the app's tag, which is also where the per-run
 * event log and the timing history read from. When no screenstream run is open
 * (the suite was started with {@code --no-record}) the control call fails and
 * the line is logged without a {@code device_ns}; recording is evidence, not a
 * reason to fail a test.
 */
public final class TestMilestones {

    private static final String TAG = "OpencodeSetup";
    private static final String AUTHORITY =
            "content://io.github.mbanucu.screenstream.control";
    private static final Pattern DEVICE_NS = Pattern.compile("\\bdevice_ns=(\\d+)");
    private static final Pattern REVISION = Pattern.compile("\\brevision=(\\d+)");
    private static final Pattern SNAPSHOT = Pattern.compile("\\bn=(\\d+)");

    private TestMilestones() {
    }

    /** Records {@code name} at the current moment on the recording's clock. */
    public static void mark(String name) {
        log("milestone", name);
    }

    /**
     * Declares a stretch in which the app is meant to show little because
     * something real is happening outside it - a download, a removal.
     *
     * <p>A still screen inside one of these is work, not a wait the app could
     * shorten, and {@code frames.py idle} reports the two apart. Closing the
     * handle marks the end, including when the test fails inside the block.
     */
    public static Busy busy(String name) {
        return new Busy(name);
    }

    /**
     * Times one part of a test and logs it as {@code step:<name> <ms>ms}.
     *
     * <p>The harness turns these lines into rows in {@code test/.timings.db}, so
     * a test that takes twelve seconds can be read as the sum of its parts
     * instead of one number that says nothing about where the time went.
     */
    public static Step step(String name) {
        return new Step(name);
    }

    /**
     * One {@code ui_marker} call, with the reply's clock fields appended.
     *
     * <p>The instrumentation is an ordinary app and cannot call the provider
     * directly, but UI Automator's {@code executeShellCommand} runs the same
     * command adb would, as shell. That is also how the tests already grant a
     * permission and start an activity.
     */
    private static void log(String kind, String name) {
        StringBuilder line = new StringBuilder(kind).append(':').append(name);
        try {
            String reply = UiDevice.getInstance(
                    InstrumentationRegistry.getInstrumentation())
                    .executeShellCommand("content call --uri " + AUTHORITY
                            + " --method ui_marker");
            Matcher ns = DEVICE_NS.matcher(reply);
            if (ns.find()) {
                line.append(" device_ns:").append(ns.group(1));
                Matcher revision = REVISION.matcher(reply);
                if (revision.find()) {
                    line.append(" revision:").append(revision.group(1));
                }
                Matcher snapshot = SNAPSHOT.matcher(reply);
                if (snapshot.find()) {
                    line.append(" n:").append(snapshot.group(1));
                }
            }
        } catch (Throwable unavailable) {
            // No recording, no accessibility service, or a device without UI
            // Automator: the milestone is still logged, just without a clock.
        }
        Log.i(TAG, line.toString());
    }

    /** The timed stretch, closed to log how long it took. */
    public static final class Step implements Closeable {

        private final String name;
        private final long started = SystemClock.elapsedRealtime();
        private boolean closed;

        private Step(String name) {
            this.name = name;
        }

        @Override
        public void close() {
            if (!closed) {
                closed = true;
                Log.i(TAG, "step:" + name + " "
                        + (SystemClock.elapsedRealtime() - started) + "ms");
            }
        }
    }

    /** The declared window, closed to mark its end. */
    public static final class Busy implements Closeable {

        private final String name;
        private boolean closed;

        private Busy(String name) {
            this.name = name;
            log("busy-start");
        }

        @Override
        public void close() {
            if (!closed) {
                closed = true;
                log("busy-end");
            }
        }

        private void log(String kind) {
            TestMilestones.log(kind, name);
        }
    }
}
