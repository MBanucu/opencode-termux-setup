package io.github.mbanucu.opencodesetup;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.util.Log;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.lang.ref.WeakReference;
import java.nio.charset.StandardCharsets;

import io.github.mbanucu.termux.TermuxResult;
import io.github.mbanucu.termux.TermuxResultDispatcher;

/**
 * Receives the result bundle Termux sends back for a RUN_COMMAND.
 *
 * <p>Declared in the manifest as not exported: only a PendingIntent created by
 * this app (and filled in by Termux) can deliver here.
 *
 * <p>The bundle is read by {@link TermuxResultDispatcher}; the text below is
 * this app's, because {@code last-result.txt} is part of the adb contract.
 */
public final class RunCommandReceiver extends BroadcastReceiver {

    static final String ACTION_RESULT = "io.github.mbanucu.opencodesetup.RUN_COMMAND_RESULT";

    /**
     * Which send this answer belongs to. A page ignores an answer for a
     * command it did not start, so a late result cannot stop the next one.
     */
    static final String EXTRA_REQUEST = "io.github.mbanucu.opencodesetup.EXTRA_REQUEST";

    /** Where the last answer is kept so adb can read it without root. */
    static final String RESULT_FILE = "last-result.txt";

    /** Said when the PendingIntent came back without Termux's bundle. */
    static final String NO_RESULT =
            "Termux returned no result for this command. Everything runs in its background runner; the Termux notification shows the log.";

    private static final String TAG = "OpencodeSetup";

    interface Listener {
        void onCommandResult(String text, int request);
    }

    private static WeakReference<Listener> listener;
    private static String pending;
    private static int pendingRequest;

    static void setListener(Listener next) {
        listener = next == null ? null : new WeakReference<>(next);
        if (next == null || pending == null) {
            return;
        }
        String text = pending;
        int request = pendingRequest;
        pending = null;
        pendingRequest = 0;
        next.onCommandResult(text, request);
    }

    @Override
    public void onReceive(Context context, Intent intent) {
        String text = describe(intent);
        int request = intent == null ? 0 : intent.getIntExtra(EXTRA_REQUEST, 0);
        store(context, text);
        Listener target = listener == null ? null : listener.get();
        if (target == null) {
            // The activity is not visible; hand it over on the next resume.
            pending = text;
            pendingRequest = request;
        } else {
            pending = null;
            pendingRequest = 0;
            target.onCommandResult(text, request);
        }
    }

    /** Keeps the answer on disk: the adb entry point and the app both use it. */
    private static void store(Context context, String text) {
        File dir = context.getExternalFilesDir(null);
        if (dir == null || (!dir.isDirectory() && !dir.mkdirs())) {
            return;
        }
        try (Writer writer = new OutputStreamWriter(
                new FileOutputStream(new File(dir, RESULT_FILE)), StandardCharsets.UTF_8)) {
            writer.write(text);
        } catch (IOException failed) {
            Log.w(TAG, "could not store " + RESULT_FILE, failed);
        }
    }

    static String describe(Intent intent) {
        return text(TermuxResultDispatcher.parse(intent));
    }

    /**
     * The exact text the pages show and {@code last-result.txt} holds.  Kept
     * free of Android types so {@code RunCommandResultTest} can pin it on a
     * host JVM; a null result is the missing-bundle case.
     */
    static String text(TermuxResult result) {
        if (result == null) {
            return NO_RESULT;
        }

        StringBuilder text = new StringBuilder();
        String message = PtyText.plain(result.errmsg);
        if (!message.isEmpty()) {
            text.append(message).append("\n\n");
        }
        String stdout = PtyText.plain(result.stdout);
        if (!stdout.isEmpty()) {
            text.append(stdout).append('\n');
        }
        String stderr = PtyText.plain(result.stderr);
        if (!stderr.isEmpty()) {
            text.append(stderr).append('\n');
        }
        if (text.length() == 0) {
            text.append("(no output)");
        }
        // Termux omits the key when it failed before the shell; the old bundle
        // read defaulted that to -1 and the text must not change.
        text.append("\nexit code ").append(result.exitCode == null ? -1 : result.exitCode);
        return text.toString();
    }
}
