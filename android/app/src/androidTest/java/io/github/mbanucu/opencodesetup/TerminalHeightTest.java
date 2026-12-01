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
 * The last line of the terminal has to be readable at every height it can take.
 *
 * <p>A screenshot cannot answer that question: it shows one height, and the
 * clipping that matters happens at the bottom edge of the terminal's own area.
 * The page publishes its screen and its grid, and this test reads both at three
 * heights the page is asked to use through an intent extra: the newest filler
 * line has to be the last published line, and the grid has to change with the
 * pinned height.
 *
 * <p>The page is opened the same way the rendering cases open it, through
 * {@link TerminalPage}: these tests measure the terminal, and the taps through
 * the main and check pages cost seconds without adding evidence. The height and
 * a filler - so the buffer overflows - travel directly to the page that uses
 * them.
 */
@RunWith(AndroidJUnit4.class)
public final class TerminalHeightTest {

    /** Short, the default full-screen page, and a pinned tall one. */
    private static final float[] FRACTIONS = {0.2f, 0.45f, 0.62f};

    private static final long SHORT = 5_000;
    /** How long the log has to stay unchanged for the page to count as settled. */
    private static final long QUIET = 400;

    @Rule
    public final TestTimings timings = new TestTimings();

    private Context context;
    private File events;

    @Before
    public void setUp() {
        context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        events = new File(context.getExternalFilesDir(null), "events.log");
    }

    @Test
    public void lastLineFitsAtEveryHeight() throws Exception {
        int previousRows = -1;
        for (float fraction : FRACTIONS) {
            long mark = eventsMark();
            TestMilestones.mark("height-" + fraction);
            String name = "height-" + fraction + ".txt";
            File screen = new File(context.getExternalFilesDir(null), name);
            screen.delete();
            context.startActivity(TerminalPage.opening(context, name)
                    .putExtra("terminal_fraction", fraction)
                    .putExtra("filler_lines", 300)
                    .putExtra("terminal_title", "Height probe"));

            boolean drawn = FileWatcher.await(screen,
                    () -> readAll(screen).contains("line 300 of 300"), SHORT);
            assertTrue("the filled terminal published its last line at " + fraction, drawn);
            String last = lastNonEmptyLine(readAll(screen));
            assertTrue("the last line of a full terminal is readable at " + fraction
                            + ", got '" + last + "'",
                    last.equals("line 300 of 300"));

            FileWatcher.await(events,
                    () -> lastResizeRows(eventsSince(mark)) > 0, SHORT);
            int rows = lastResizeRows(eventsSince(mark));
            assertTrue("the terminal height was reported at " + fraction, rows > 0);
            assertTrue("a pinned height differs from the previous one at " + fraction
                            + " (" + previousRows + " then " + rows + ")",
                    previousRows < 0 || rows != previousRows);
            previousRows = rows;
        }
    }

    /** Everything in a file, or empty when it is not there yet. */
    private static String readAll(File file) {
        if (!file.isFile()) {
            return "";
        }
        try (RandomAccessFile in = new RandomAccessFile(file, "r")) {
            byte[] buffer = new byte[(int) in.length()];
            in.readFully(buffer);
            return new String(buffer, StandardCharsets.UTF_8);
        } catch (IOException unreadable) {
            return "";
        }
    }

    /** The last non-empty line, with trailing carriage returns removed. */
    private static String lastNonEmptyLine(String text) {
        String[] lines = text.split("\n");
        for (int i = lines.length - 1; i >= 0; i--) {
            String line = lines[i].replace("\r", "");
            if (!line.isEmpty()) {
                return line;
            }
        }
        return "";
    }

    /** The row count in the last {@code resize:} line, or -1. */
    private static int lastResizeRows(String log) {
        Matcher found = Pattern.compile("resize:\\{[^}]*\\}").matcher(log);
        int rows = -1;
        Pattern field = Pattern.compile("\"rows\":(\\d+)");
        while (found.find()) {
            Matcher value = field.matcher(found.group());
            if (value.find()) {
                rows = Integer.parseInt(value.group(1));
            }
        }
        return rows;
    }

    /**
     * What the app logged after {@code mark}, read from the file it writes.
     *
     * <p>The page republishes a line per change, so this is the same evidence
     * {@code logcat -d} gave, without a shell process on every 50 ms poll.
     */
    private String eventsSince(long mark) {
        if (!events.isFile()) {
            return "";
        }
        try (RandomAccessFile in = new RandomAccessFile(events, "r")) {
            long start = Math.min(mark, in.length());
            in.seek(start);
            byte[] buffer = new byte[(int) (in.length() - start)];
            in.readFully(buffer);
            return new String(buffer, StandardCharsets.UTF_8);
        } catch (IOException unreadable) {
            return "";
        }
    }

    /** The event log's length now, so the next reads only see what follows. */
    private long eventsMark() {
        return events.length();
    }
}
