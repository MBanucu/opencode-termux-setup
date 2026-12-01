package io.github.mbanucu.opencodesetup;

import static org.junit.Assert.assertTrue;

import android.content.Context;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The command must run under a PTY that is as wide as the terminal showing it.
 *
 * <p>Termux runs the command under a pseudo terminal, and a program that redraws
 * a progress line with a carriage return formats that line to the PTY's width.
 * {@code script} leaves the PTY at 80x24, while this terminal fits about 44
 * columns on a phone: the progress line then wraps, the carriage return goes to
 * the start of the wrapped row, and the fragment above it stays on screen. That
 * is what made an install look like a wall of "0%", "50%", "50%" lines.
 *
 * <p>The setup screens now belong to the shared framework, whose background
 * transport is not this app's PTY page. The app's own footer-key terminal is
 * still the opencode TUI page, so this test drives that page directly and reads
 * the two numbers it writes into its own event log: the grid it measured, and
 * the PTY size it sent with the command.
 */
@RunWith(AndroidJUnit4.class)
public final class PtySizeTest {

    private static final long AWAIT = 25_000;

    /** What the app asked Termux to run: the PTY size it set. */
    private static final Pattern SENT = Pattern.compile("sent Pty size .* pty=(\\d+)x(\\d+)");

    /** What the native terminal reports when it lays the grid out. */
    private static final Pattern REPORTED = Pattern.compile("\"cols\":(\\d+),\"rows\":(\\d+)");

    /** What the terminal announces when its own size changes. */
    private static final Pattern RESIZE =
            Pattern.compile("resize:\\{\"cols\":(\\d+),\"rows\":(\\d+),");

    @Rule
    public final TestTimings timings = new TestTimings();

    private Context context;
    private File events;

    @Before
    public void openApp() throws Exception {
        context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        events = new File(context.getExternalFilesDir(null), "events.log");
    }

    @Test
    public void theCommandRunsUnderAptyAsWideAsTheTerminal() throws Exception {
        long mark = events.length();

        context.startActivity(TerminalPage.freshOpening(context, "pty-size.txt")
                .putExtra("terminal_command", "stty size")
                .putExtra("terminal_label", "Pty size")
                .putExtra("terminal_description", "report the pseudo terminal's size")
                .putExtra("terminal_title", "PTY size"));

        String sentLog = await(mark, SENT);
        Matcher sent = SENT.matcher(sentLog);
        assertTrue("the app reports the PTY it asked Termux for", sent.find());
        int ptyCols = Integer.parseInt(sent.group(1));
        int ptyRows = Integer.parseInt(sent.group(2));

        assertTrue("a real width reached Termux, not the 80x24 default", ptyCols > 20);
        String gridLog = await(mark, REPORTED);
        Matcher reported = REPORTED.matcher(gridLog);
        boolean sameGrid = false;
        while (reported.find()) {
            if (Integer.parseInt(reported.group(1)) == ptyCols
                    && Integer.parseInt(reported.group(2)) == ptyRows) {
                sameGrid = true;
                break;
            }
        }
        assertTrue("the terminal reports the same grid it gave the PTY", sameGrid);

        // The terminal also announces the size on its own channel, as an event
        // rather than as part of the screen report: that is what a page has to
        // act on when the window moves, since a still screen publishes nothing.
        Matcher resize = RESIZE.matcher(gridLog);
        boolean announced = false;
        while (resize.find()) {
            if (Integer.parseInt(resize.group(1)) == ptyCols
                    && Integer.parseInt(resize.group(2)) == ptyRows) {
                announced = true;
                break;
            }
        }
        assertTrue("the terminal announces the grid the PTY was given", announced);
    }

    /** Waits for a line the app itself publishes, woken by the write itself. */
    private String await(long mark, Pattern pattern) throws IOException, InterruptedException {
        boolean found = FileWatcher.await(events, () -> {
            try {
                return pattern.matcher(readFrom(mark)).find();
            } catch (IOException unreadable) {
                return false;
            }
        }, AWAIT);
        if (!found) {
            throw new AssertionError("no line matching " + pattern + " appeared in events.log");
        }
        return readFrom(mark);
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
}
