package io.github.mbanucu.opencodesetup;

import android.app.UiAutomation;
import android.os.Build;
import android.os.ParcelFileDescriptor;
import android.os.SystemClock;
import android.util.Log;

import androidx.test.platform.app.InstrumentationRegistry;

import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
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
 * the line falls back to this process's {@link SystemClock#elapsedRealtimeNanos()},
 * which is the same device clock the frame sidecar uses; {@code via:} names the
 * source, so the merge never silently mixes a host time. Recording is evidence,
 * not a reason to fail a test.
 *
 * <p>The shell command is read with both its output and its error stream: a
 * failing {@code content} call writes {@code SecurityException} and the like to
 * stderr, and a stdout-only read would turn that into an empty reply with no
 * diagnosis. The raw reply is logged whenever it carries no {@code device_ns}.
 */
public final class TestMilestones {

    private static final String TAG = "OpencodeSetup";
    private static final String AUTHORITY =
            "content://io.github.mbanucu.screenstream.control";
    /**
     * UI Automator suppresses every other accessibility service by default.
     * screenstream's recorder is one of those services, so the suite must
     * connect with this flag or its UI run dies the moment the first test
     * touches {@code UiDevice}. The runner sets the same flag before any test
     * code runs; this is the value used for the shell read too.
     */
    private static final int UI_AUTOMATION_FLAGS =
            UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES;
    private static final int REPLY_LIMIT = 400;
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
     * directly, so the command runs through the same shell identity adb would
     * use. When the reply has no clock - because no run is open, because the
     * provider refused, or because the command failed - the line falls back to
     * the test process's {@link SystemClock#elapsedRealtimeNanos()}, recorded
     * before the round trip, and says so with {@code via:test-process}. The
     * number is still on the device's elapsed-realtime clock; no host time is
     * ever substituted.
     */
    private static void log(String kind, String name) {
        StringBuilder line = new StringBuilder(kind).append(':').append(name);
        long started = SystemClock.elapsedRealtimeNanos();
        try {
            String reply = shell("content call --uri " + AUTHORITY
                    + " --method ui_marker");
            Matcher ns = DEVICE_NS.matcher(reply);
            if (ns.find()) {
                line.append(" device_ns:").append(ns.group(1));
                line.append(" clock:elapsedRealtimeNanos via:ui_marker");
                Matcher revision = REVISION.matcher(reply);
                if (revision.find()) {
                    line.append(" revision:").append(revision.group(1));
                }
                Matcher snapshot = SNAPSHOT.matcher(reply);
                if (snapshot.find()) {
                    line.append(" n:").append(snapshot.group(1));
                }
            } else {
                fallback(line, started);
                Log.w(TAG, "ui_marker reply for " + kind + ":" + name
                        + " has no device_ns: " + oneLine(reply));
            }
        } catch (Throwable unavailable) {
            fallback(line, started);
            Log.w(TAG, "ui_marker call for " + kind + ":" + name + " failed: "
                    + unavailable.getClass().getName() + ": "
                    + oneLine(String.valueOf(unavailable.getMessage())));
        }
        Log.i(TAG, line.toString());
    }

    /** A device-clock mark from this process, clearly named as the fallback. */
    private static void fallback(StringBuilder line, long deviceNs) {
        line.append(" device_ns:").append(deviceNs);
        line.append(" clock:elapsedRealtimeNanos via:test-process");
    }

    /**
     * Runs one shell command and returns both streams.
     *
     * <p>{@code content} writes real failures to stderr, and
     * {@code UiDevice.executeShellCommand} reads only stdout. API 34 added
     * {@link UiAutomation#executeShellCommandRwe(String)}, which gives the
     * error stream as a third descriptor; the older one-descriptor form is
     * kept for a device that predates it.
     */
    private static String shell(String command) throws IOException {
        UiAutomation automation = InstrumentationRegistry.getInstrumentation()
                .getUiAutomation(UI_AUTOMATION_FLAGS);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            ParcelFileDescriptor[] pipes = automation.executeShellCommandRwe(command);
            closeQuietly(pipes[1]);
            String stdout = read(pipes[0]);
            String stderr = read(pipes[2]);
            if (stderr.isEmpty()) {
                return stdout;
            }
            return stdout + "\n[stderr] " + stderr;
        }
        try (ParcelFileDescriptor pipe = automation.executeShellCommand(command)) {
            return read(pipe);
        }
    }

    private static String read(ParcelFileDescriptor descriptor) throws IOException {
        try (InputStream stream =
                     new ParcelFileDescriptor.AutoCloseInputStream(descriptor)) {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            byte[] buffer = new byte[1024];
            int count;
            while ((count = stream.read(buffer)) != -1) {
                bytes.write(buffer, 0, count);
            }
            return new String(bytes.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    private static void closeQuietly(ParcelFileDescriptor descriptor) {
        if (descriptor == null) {
            return;
        }
        try {
            descriptor.close();
        } catch (IOException ignored) {
            // The process is gone either way; nothing useful to report.
        }
    }

    private static String oneLine(String text) {
        String flat = text.replace('\n', ' ').replace('\r', ' ').trim();
        return flat.length() <= REPLY_LIMIT
                ? flat
                : flat.substring(0, REPLY_LIMIT) + "...";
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
