package io.github.mbanucu.opencodesetup;

import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.util.Log;

import java.util.concurrent.atomic.AtomicInteger;

import io.github.mbanucu.termux.TermuxCommand;
import io.github.mbanucu.termux.TermuxContract;
import io.github.mbanucu.termux.TermuxIntentSpec;

/**
 * Sends Termux a RUN_COMMAND built by the published client.
 *
 * <p>Everything goes out on the background {@code app-shell} runner on purpose:
 * a {@code terminal-session} command raises the Termux window, which takes the
 * user out of this app mid-flow. Running in the background keeps this screen in
 * front, and the command's output comes back through {@link RunCommandReceiver}
 * to be printed on the page that sent it.
 *
 * <p>What the command runs is this app's: the {@code script}/{@code tee}
 * wrapper, the loopback ports, the resize watcher and the {@code -lc} text.
 * Only the intent shape (action, component, extras) comes from
 * {@link TermuxCommand}.
 */
final class TermuxCommands {

    static final String TERMUX_PACKAGE = TermuxContract.PACKAGE;
    static final String PERMISSION = TermuxContract.PERMISSION_RUN_COMMAND;

    static final String ALLOW_EXTERNAL_APPS = TermuxContract.ALLOW_EXTERNAL_APPS_COMMAND;

    private static final String HOME = TermuxContract.DEFAULT_HOME;
    /** Where the command writes the pseudo terminal it was given, for the watcher. */
    private static final String TTY_FILE = HOME + "/.opencode-setup/pty";
    private static final String TAG = "OpencodeSetup";
    /** The last request id given out. 0 is "no command". */
    private static final AtomicInteger REQUESTS = new AtomicInteger();

    private TermuxCommands() {
    }

    /**
     * Sends one command. The returned request id comes back with Termux's
     * answer, so a page can tell that answer from one for an earlier command
     * that arrived late.
     */
    static int send(Context context, String command, String label, String description) {
        return send(context, command, label, description, 0, 0, 0);
    }

    /**
     * Sends the command, telling Termux to copy its output to a loopback
     * {@code port} while it runs. {@code 0} means no live stream: only the
     * result bundle comes back.
     */
    static int send(Context context, String command, String label, String description,
            int port, int columns, int rows) {
        return send(context, command, label, description, port, columns, rows, false);
    }

    /**
     * The same, with the command's stdin on the app's loopback socket as well,
     * so a page with a keyboard can type into the PTY it is watching.
     */
    static int send(Context context, String command, String label, String description,
            int port, int columns, int rows, boolean input) {
        return send(context, command, label, description, port, columns, rows, input, 0);
    }

    /**
     * The same, with a second loopback port for resizing the pseudo terminal
     * while the command runs: the page moves, the size is written to that port,
     * and the program is interrupted with SIGWINCH the way a terminal window's
     * own resize would interrupt it.
     */
    static int send(Context context, String command, String label, String description,
            int port, int columns, int rows, boolean input, int controlPort) {
        // One PendingIntent per send: the request code makes it a different
        // pending intent, so a command that is still running keeps its own
        // answer after the next command has been sent. The id also travels in
        // the extras because the receiver cannot see the request code.
        int request = REQUESTS.incrementAndGet();
        Intent answer = new Intent(RunCommandReceiver.ACTION_RESULT)
                .setPackage(context.getPackageName())
                .putExtra(RunCommandReceiver.EXTRA_REQUEST, request);
        PendingIntent result = PendingIntent.getBroadcast(context, request, answer,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_MUTABLE);

        Intent intent = TermuxCommand.builder(context)
                .script(TermuxContract.DEFAULT_BASH)
                .args("-lc", wrap(command, port, columns, rows, input, controlPort))
                .workdir(HOME)
                .runner("app-shell")
                .background(true)
                .label(label)
                .description(description)
                .build()
                .build();

        // The library's TermuxResultReceiver calls back only for a parsed,
        // non-null bundle, so it cannot say "Termux returned no result".  Keep
        // this app's receiver and its per-send PendingIntent as the single
        // documented seam: attach it with the library's own extra key instead
        // of re-typing the key.
        intent.putExtra(TermuxIntentSpec.EXTRA_PENDING_INTENT, result);

        // RuntimeExceptions are surfaced to the caller, which explains the
        // allow-external-apps setting instead of failing silently.
        context.startService(intent);
        Log.i(TAG, "sent app-shell: " + label);
        return request;
    }

    /**
     * Runs the command under a pseudo terminal, the way the Termux window does,
     * so progress bars and colours exist at all, and copies its output to the
     * caller's port as it is written.
     *
     * <p>{@code script} gives the command a PTY; {@code tee} sends the same bytes
     * to the app and to Termux, so the result bundle is unchanged. If Termux has
     * no {@code script}, the command still runs and streams, just without a PTY.
     *
     * <p>The PTY is resized to the app's terminal before the command starts. Left
     * at {@code script}'s 80x24 default, a progress line that redraws itself with
     * a carriage return wraps on a phone-width terminal, so each redraw lands on
     * a row of its own and the fragment above it is left behind.
     *
     * <p>It is resized again whenever the page moves, through the watcher
     * {@link #watch} starts: the PTY belongs to {@code script}, so nothing in
     * this app can reach it, but a process on Termux's side can.
     */
    private static String wrap(String command, int port, int columns, int rows,
            boolean input, int controlPort) {
        String quoted = "'" + command.replace("'", "'\\''") + "'";
        // The $ is escaped for the wrapping shell: this must reach the command
        // inside the pseudo terminal, where "$(tty)" finally names its device.
        String sized = "printf '%s' \\\"\\$(tty)\\\" > " + TTY_FILE + " 2>/dev/null; "
                + (columns > 0 && rows > 0
                        ? "stty cols " + columns + " rows " + rows + " 2>/dev/null; " : "");
        String run = "if command -v script >/dev/null 2>&1; then "
                + "TERM=xterm-256color script -q -f -e -c \"" + sized
                + "bash -lc " + quoted + "\" /dev/null; "
                + "else bash -lc " + quoted + "; fi";
        if (port <= 0) {
            return run;
        }
        // fd 3 is the app's listener; when that cannot be opened the command
        // still runs and Termux still gets the output. A page with a keyboard
        // reads its bytes back off the same socket, so the pseudo terminal's
        // stdin is fd 3 too: typing goes out on the connection the output came
        // in on, and the fallback is read-write so neither side errors.
        String open = input
                ? "exec 3<>/dev/tcp/127.0.0.1/" + port + " 2>/dev/null || exec 3<>/dev/null; "
                : "exec 3<>/dev/tcp/127.0.0.1/" + port + " 2>/dev/null || exec 3>/dev/null; ";
        String feed = input ? " <&3" : "";
        return open
                + watch(controlPort)
                + "{ " + run + " ; }" + feed + " 2>&1 | stdbuf -oL tee >(cat >&3); "
                + "exit ${PIPESTATUS[0]}";
    }

    /**
     * A background reader that resizes the pseudo terminal the command runs in.
     *
     * <p>{@code script} made the PTY, so its master descriptor is Termux's and
     * not this app's: the only way to change the size is from inside Termux.
     * This loop reads {@code cols rows} lines from a second loopback port and
     * sets them on the slave device, which is the same window-size change a
     * terminal does when the keyboard opens - the kernel then sends SIGWINCH to
     * the foreground program, and a full screen program redraws to fit.
     *
     * <p>The device name is written by the command itself, as soon as it has a
     * terminal: only the process inside the PTY can ask which {@code /dev/pts}
     * it got. The watcher is killed when the wrapper exits, so it cannot outlive
     * the command and hold the app's socket open.
     */
    private static String watch(int controlPort) {
        if (controlPort <= 0) {
            return "";
        }
        return "mkdir -p " + HOME + "/.opencode-setup 2>/dev/null; "
                + "exec 4<>/dev/tcp/127.0.0.1/" + controlPort + " 2>/dev/null; "
                + "( while IFS=' ' read -r wc wr <&4; do "
                + "p=$(cat " + TTY_FILE + " 2>/dev/null); "
                + "{ [ -n \"$p\" ] && [ -n \"$wr\" ]; } || continue; "
                // -F where stty has it, the device as stdin where it does not.
                + "stty -F \"$p\" cols \"$wc\" rows \"$wr\" 2>/dev/null "
                + "|| stty cols \"$wc\" rows \"$wr\" < \"$p\" 2>/dev/null; "
                + "done ) 2>/dev/null & "
                + "watch=$!; trap 'kill $watch 2>/dev/null' EXIT; ";
    }
}
