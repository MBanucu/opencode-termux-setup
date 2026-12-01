package io.github.mbanucu.opencodesetup;

import android.content.Context;
import android.content.Intent;

/**
 * How a test opens the terminal page: directly, in-process, in a fresh task.
 *
 * <p>The height, rendering and PTY-size tests measure the terminal itself - its
 * last line at a pinned height, the screen it draws from raw bytes, the grid it
 * hands the PTY - so they start the page that owns it instead of tapping
 * through the shared setup home first. Those taps cost seconds and prove
 * nothing these tests assert; navigation and the commands the setup screens
 * send are what {@link SetupFlowUiTest} and {@link SetupFlowInstallTest} drive
 * through the user interface.
 *
 * <p>Every page publishes its screen to {@code live-output.txt} unless told
 * otherwise, so the caller names its own file: two pages that overlapped would
 * otherwise be read as one.
 *
 * <p>The page is reused when it is already on top. A case hands the next probe
 * or height to the page that is already there, so the task is never torn down -
 * which is what used to flash the home screen or Termux between cases. A case
 * that needs a newly built page asks for {@link #freshOpening}.
 */
final class TerminalPage {

    private TerminalPage() {
    }

    /**
     * An intent to open the terminal page on its default surface, publishing
     * to {@code screenFile}.
     */
    static Intent opening(Context context, String screenFile) {
        return new Intent(context, TerminalActivity.class)
                .putExtra("screen_file", screenFile)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
    }

    /**
     * The same page in a fresh task, so the terminal is built again.
     *
     * <p>A page already on top keeps its terminal; a case that pins another
     * height or reads a screen from a newly opened page asks for this.
     */
    static Intent freshOpening(Context context, String screenFile) {
        return opening(context, screenFile)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK);
    }
}
