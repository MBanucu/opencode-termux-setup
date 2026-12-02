package io.github.mbanucu.opencodesetup;

import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.widget.Toast;

import io.github.mbanucu.termux.setup.SetupActivity;
import io.github.mbanucu.termux.setup.SetupAgent;
import io.github.mbanucu.termux.setup.SetupHostAction;

import java.util.Arrays;
import java.util.List;

/**
 * The opencode setup screen: the shared framework screens plus the two
 * opencode-specific shortcuts.
 *
 * <p>The framework owns the preflight, consent, install, check, result,
 * uninstall and navigation screens. This subclass supplies the
 * {@link OpenCodeAgent} recipe and returns "Open opencode" and "Open Termux"
 * through {@link #hostActions()}, which the framework renders on Overview and
 * under "App actions" in the menu. The first keeps the native footer-key
 * terminal as the place the TUI runs; the second preserves the old shortcut
 * into Termux itself.
 */
public final class MainActivity extends SetupActivity {

    private static final String TERMUX_FDROID = "https://f-droid.org/packages/com.termux/";

    /** Stable ids for the two host actions; the framework compares them exactly. */
    private static final String HOST_ACTION_OPEN_OPENCODE = "open_opencode";
    private static final String HOST_ACTION_OPEN_TERMUX = "open_termux";

    @Override
    protected SetupAgent agent() {
        return new OpenCodeAgent();
    }

    @Override
    protected List<SetupHostAction> hostActions() {
        return Arrays.asList(
                SetupHostAction.of(HOST_ACTION_OPEN_OPENCODE,
                        getString(R.string.check_opencode_action),
                        getString(R.string.check_opencode_action_description),
                        this::openOpencode),
                SetupHostAction.of(HOST_ACTION_OPEN_TERMUX,
                        getString(R.string.action_open),
                        getString(R.string.action_open_description),
                        this::openTermux));
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Diagnostics.log(this, "page:MainActivity");
    }

    @Override
    protected void onResume() {
        super.onResume();
        Diagnostics.log(this, "page:MainActivity ready");
    }

    /**
     * The native terminal at the TUI font, with the keyboard wired to the PTY.
     */
    private void openOpencode() {
        TerminalActivity.start(this, Commands.OPENCODE, "opencode",
                getString(R.string.check_opencode_action_description),
                getString(R.string.check_opencode_title), 8, true);
    }

    /**
     * The old main-screen action: bring Termux itself to the front, or explain
     * where to get it when it is missing.
     */
    private void openTermux() {
        Intent launch =
                getPackageManager().getLaunchIntentForPackage(TermuxCommands.TERMUX_PACKAGE);
        if (launch != null) {
            startActivity(launch);
            return;
        }
        new AlertDialog.Builder(this)
                .setTitle(R.string.missing_title)
                .setMessage(R.string.missing_message)
                .setPositiveButton(R.string.missing_positive,
                        (dialog, which) -> openFdroid())
                .show();
    }

    private void openFdroid() {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(TERMUX_FDROID)));
        } catch (ActivityNotFoundException noBrowser) {
            Toast.makeText(this, TERMUX_FDROID, Toast.LENGTH_LONG).show();
        }
    }
}
