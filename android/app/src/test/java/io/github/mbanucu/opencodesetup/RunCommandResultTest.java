package io.github.mbanucu.opencodesetup;

import static org.junit.Assert.assertEquals;

import io.github.mbanucu.termux.TermuxContract;
import io.github.mbanucu.termux.TermuxResult;
import org.junit.Test;

/**
 * Pins the exact text {@link RunCommandReceiver} shows and writes to
 * {@code last-result.txt}, without a device.
 *
 * <p>{@link RunCommandReceiver#text} is the formatting seam; the bundle is read
 * by {@code TermuxResultDispatcher}, so a missing bundle arrives here as null
 * and an empty bundle as a result with empty streams and no exit code.
 */
public final class RunCommandResultTest {

    @Test
    public void noResultBundleKeepsTheFallback() {
        assertEquals(
                "Termux returned no result for this command. Everything runs in its background runner; the Termux notification shows the log.",
                RunCommandReceiver.describe(null));
    }

    @Test
    public void emptyBundleIsNoOutputAndExitMinusOne() {
        TermuxResult empty = TermuxResult.parse(
                "", "", "", null, TermuxContract.ERR_OK, "", 0);
        assertEquals("(no output)\nexit code -1", RunCommandReceiver.text(empty));
    }

    @Test
    public void mixedStreamsKeepTheExactText() {
        TermuxResult mixed = TermuxResult.parse(
                TermuxContract.DEFAULT_BASH,
                "\u001b[32mopencode 2.3.2\u001b[0m\n",
                "warning: one\n",
                0,
                TermuxContract.ERR_OK,
                "Termux could not start bash",
                0);
        assertEquals(
                "Termux could not start bash\n\nopencode 2.3.2\nwarning: one\n\nexit code 0",
                RunCommandReceiver.text(mixed));
    }
}
