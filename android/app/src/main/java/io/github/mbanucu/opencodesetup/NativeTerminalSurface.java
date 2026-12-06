package io.github.mbanucu.opencodesetup;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.view.inputmethod.InputMethodManager;

import io.github.mbanucu.terminal.TerminalView;

/**
 * The native surface: the terminal module's {@link TerminalView}.
 *
 * <p>A read-only page gets a log pane: no prompt node, no IME, keys and paste
 * ignored, while row nodes, touch scrolling, long-press selection and copy stay.
 * The interactive opencode page gets the same view with its prompt: typed text
 * is submitted through {@link TerminalView#setListener}, alternate-screen keys
 * go through {@link TerminalView#setRawInput}, and both are handed back to the
 * page's {@code LiveStream}. The terminal's own {@link TerminalView#paste}
 * keeps bracketed paste and the alternate screen working.
 *
 * <p>The screen is published on a quarter-second cadence and only when its text
 * changed, so {@code live-output.txt} and the tests that read it keep the same
 * shape without an event per PTY chunk. Accessibility
 * is the view's row and prompt nodes, not an opaque description; copy-all still
 * reads {@link #screenText()}.
 */
final class NativeTerminalSurface implements TerminalSurface {

    /** Enough rows that long installs keep their start. */
    static final int HISTORY_LIMIT = 5000;

    /** The page owns the file cadence; this is only how often it is asked. */
    private static final long PUBLISH_MS = 250;

    interface Host {
        /** The grid the view can show now, in cells. */
        void onGrid(int cols, int rows);

        /**
         * The whole screen/history, when it changed. Returns false when the
         * page could not take it yet (its window is not focused); the surface
         * keeps the screen dirty and offers it again on the next tick.
         */
        boolean onScreen(String text);

        /** An answer to a program's terminal query, on its way to the PTY. */
        void onReply(String bytes);

        /** Whether the soft keyboard is covering the page right now. */
        boolean keyboardOpen();
    }

    private final TerminalView view;
    private final Host host;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private String published = "";
    /** True when output arrived since the last snapshot; idle pages stay quiet. */
    private boolean dirty;
    /** A reset makes chunks still in flight belong to the previous command. */
    private volatile int generation;
    private boolean closed;

    private final Runnable publisher = new Runnable() {
        @Override
        public void run() {
            if (closed) {
                return;
            }
            publish();
            ui.postDelayed(this, PUBLISH_MS);
        }
    };

    NativeTerminalSurface(Context context, boolean interactive, Host host) {
        this(context, interactive, host, new TerminalView(context));
    }

    /**
     * The same, over a view the page already owns.
     *
     * <p>The interactive page gets its terminal from {@code TerminalWithExtraKeys},
     * so the pane and this surface share one view: the pane places it, the
     * surface feeds it, and the grid under it sends its keys.
     */
    NativeTerminalSurface(Context context, boolean interactive, Host host, TerminalView view) {
        this.host = host;
        this.view = view;
        view.setId(R.id.output);
        if (interactive) {
            // The grid is the page's typing line, so the view keeps no row
            // back for its own.
            view.setDirectInput(true);
        }
        // A log pane keeps row selection and scrolling but no prompt, IME or
        // keys. The interactive page keeps the prompt and both input paths.
        view.setReadOnly(!interactive);
        view.setHistoryLimit(HISTORY_LIMIT);
        view.setAnnounceOutput(true);
        view.setSizeListener((cols, rows) -> host.onGrid(cols, rows));
        // The view answers DA/DSR and colour queries from its own emulator;
        // this is the path back to the command.
        view.setReplySink(bytes -> this.host.onReply(bytes));
        ui.post(publisher);
    }

    @Override
    public TerminalView view() {
        return view;
    }

    @Override
    public void setInput(Input input) {
        // The view already encodes keys and knows whether the program owns the
        // alternate screen; the page only sends the bytes to the PTY.
        view.setListener(input::line);
        view.setRawInput(input::raw);
    }

    @Override
    public boolean paste(String text) {
        if (view.isReadOnly() || text == null || text.isEmpty()) {
            return false;
        }
        view.paste(text);
        return true;
    }

    @Override
    public void write(String chunk) {
        if (closed || chunk == null || chunk.isEmpty()) {
            return;
        }
        if (Looper.myLooper() == Looper.getMainLooper()) {
            dirty = true;
            view.feed(chunk);
            return;
        }
        // LiveStream's pump calls this from its own thread; the view belongs to
        // the UI thread. The generation is read here so a chunk that was in
        // flight when the page reset cannot repaint the previous command.
        int generation = this.generation;
        ui.post(() -> {
            if (closed || generation != this.generation) {
                return;
            }
            dirty = true;
            view.feed(chunk);
        });
    }

    @Override
    public void reset() {
        generation++;
        view.clear();
        published = "";
        dirty = true;
        publish();
    }

    @Override
    public void waiting(String text) {
        generation++;
        view.clear();
        view.append(text);
        published = "";
        dirty = true;
        publish();
    }

    @Override
    public void fitNow() {
        view.requestLayout();
        view.scrollToBottom();
        publish();
    }

    @Override
    public void lockFit() {
        // The grid follows the window and the view follows the bottom; there
        // is no frozen grid to trim.
        view.setFollowOutput(true);
        view.scrollToBottom();
    }

    @Override
    public void thawFit() {
        view.setFollowOutput(true);
        view.scrollToBottom();
        view.requestLayout();
        publish();
    }

    @Override
    public String screenText() {
        return view.screenText();
    }

    @Override
    public void setAccessibilityText(CharSequence text) {
        // The view publishes one node per row and an editable prompt. Replacing
        // that tree with one opaque content description would undo the
        // accessibility this surface exists for.
    }

    @Override
    public void focusKeyboard() {
        view.requestFocus();
        InputMethodManager ime =
                (InputMethodManager) view.getContext().getSystemService(
                        Context.INPUT_METHOD_SERVICE);
        if (ime != null) {
            ime.showSoftInput(view, InputMethodManager.SHOW_IMPLICIT);
        }
    }

    @Override
    public void blurKeyboard() {
        // The view is the editor, so dropping its focus and hiding the window
        // is enough.
        view.clearFocus();
        InputMethodManager ime =
                (InputMethodManager) view.getContext().getSystemService(
                        Context.INPUT_METHOD_SERVICE);
        if (ime != null) {
            ime.hideSoftInputFromWindow(view.getWindowToken(), 0);
        }
    }

    @Override
    public boolean keyboardOpen() {
        return host.keyboardOpen();
    }

    @Override
    public void close() {
        closed = true;
        ui.removeCallbacks(publisher);
    }

    /** Sends the screen only when output moved. */
    private void publish() {
        if (closed || !dirty) {
            return;
        }
        String text = view.screenText();
        if (text.equals(published)) {
            dirty = false;
            return;
        }
        // A page that is still animating in has output before it has window
        // focus, and the page drops a screen it cannot show yet. Leaving the
        // surface dirty is what makes the next tick publish the same text once
        // the focus arrives; clearing it here lost long probe output entirely.
        if (!host.onScreen(text)) {
            return;
        }
        published = text;
        dirty = false;
    }
}
