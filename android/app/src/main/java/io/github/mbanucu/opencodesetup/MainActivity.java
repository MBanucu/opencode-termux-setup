package io.github.mbanucu.opencodesetup;

import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.Toast;

import io.github.mbanucu.termux.setup.SetupActivity;
import io.github.mbanucu.termux.setup.SetupAgent;
import io.github.mbanucu.termux.setup.SetupTheme;

/**
 * The opencode setup screen: the shared framework screens plus the two
 * opencode-specific ways out of the home page.
 *
 * <p>The framework owns the preflight, consent, install, check, result and
 * uninstall screens. This subclass only supplies the {@link OpenCodeAgent}
 * recipe and adds "Open opencode" and "Open Termux" to the shared home. The
 * first keeps the native footer-key terminal as the place the TUI runs; the
 * second preserves the old shortcut into Termux itself.
 */
public final class MainActivity extends SetupActivity {

    private static final String TERMUX_FDROID = "https://f-droid.org/packages/com.termux/";

    @Override
    protected SetupAgent agent() {
        return new OpenCodeAgent();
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
     * Adds the app's own home actions after the shared "Check setup" button.
     *
     * <p>Framework 0.2.0 has no host-action hook and no app-specific button
     * slot, so the only supported place to add them is the rendered view. The
     * override runs for every shared screen; the install and check buttons
     * together identify home, and the id guards a repeat render from adding the
     * pair twice. A future framework version with a host-action API can delete
     * this override.
     */
    @Override
    public void setContentView(View view) {
        super.setContentView(view);
        addHomeActions(view);
    }

    private void addHomeActions(View view) {
        if (view == null
                || view.findViewById(R.id.home_open_opencode) != null
                || view.findViewById(io.github.mbanucu.R.id.setup_install) == null
                || view.findViewById(io.github.mbanucu.R.id.setup_check) == null) {
            return;
        }
        View check = view.findViewById(io.github.mbanucu.R.id.setup_check);
        ViewGroup parent = check.getParent() instanceof LinearLayout
                ? (LinearLayout) check.getParent() : null;
        if (parent == null) {
            return;
        }
        int index = parent.indexOfChild(check);
        if (index < 0) {
            return;
        }
        parent.addView(homeAction(R.id.home_open_opencode,
                        getString(R.string.check_opencode_action), v -> openOpencode()),
                index + 1, homeActionParams());
        parent.addView(homeAction(R.id.home_open_termux,
                        getString(R.string.action_open), v -> openTermux()),
                index + 2, homeActionParams());
    }

    private Button homeAction(int id, String label, View.OnClickListener action) {
        SetupTheme theme = SetupTheme.from(this);
        Button button = new Button(this);
        button.setId(id);
        button.setText(label);
        button.setAllCaps(false);
        button.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        button.setTextColor(theme.text());
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(theme.surface());
        shape.setCornerRadius(dp(12));
        shape.setStroke(Math.max(1, dp(1)), theme.border());
        button.setBackground(shape);
        button.setGravity(Gravity.CENTER);
        button.setMinHeight(dp(48));
        button.setMinimumHeight(dp(48));
        button.setPadding(dp(16), dp(10), dp(16), dp(10));
        button.setOnClickListener(action);
        return button;
    }

    private LinearLayout.LayoutParams homeActionParams() {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        params.bottomMargin = dp(8);
        return params;
    }

    /**
     * The same path the check page removed by this migration used: the native
     * terminal at the TUI font, with the keyboard wired to the PTY.
     */
    private void openOpencode() {
        TerminalActivity.start(this, Commands.OPENCODE, "opencode",
                "Start the opencode coding agent",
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

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
