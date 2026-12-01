package io.github.mbanucu.opencodesetup;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import io.github.mbanucu.terminal.TerminalView;

/**
 * The native read-only surface: the terminal module's {@link TerminalView}.
 *
 * <p>It is deliberately only used for pages that do not take typing. The view's
 * read-only mode removes the prompt node and the IME, keeps the row nodes,
 * touch scrolling, long-press selection and copy, and turns bare line feeds into
 * the terminal's CR LF. The interactive opencode page keeps the xterm surface
 * until Phase 3.
 *
 * <p>The screen is published on the same quarter-second cadence as the WebView
 * page, and only when its text changed, so {@code live-output.txt} and the tests
 * that read it keep the same shape without an event per PTY chunk.
 */
final class NativeTerminalSurface implements TerminalSurface {

    /** More than the xterm page's 3000 rows, so long installs keep their start. */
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

    NativeTerminalSurface(Context context, Host host) {
        this.host = host;
        view = new TerminalView(context);
        view.setId(R.id.output);
        // Read-only first: no prompt node, no IME, no keys or paste. Selection
        // and touch scrolling keep working.
        view.setReadOnly(true);
        view.setHistoryLimit(HISTORY_LIMIT);
        view.setAnnounceOutput(true);
        view.setSizeListener((cols, rows) -> host.onGrid(cols, rows));
        // The xterm page answers DA/DSR and colour queries from its own
        // emulator; the native view needs the same path back to the command.
        view.setReplySink(bytes -> this.host.onReply(bytes));
        ui.post(publisher);
    }

    @Override
    public TerminalView view() {
        return view;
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
        // The native grid follows the window and the view follows the bottom;
        // unlike xterm there is no frozen grid to trim.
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
        // The view publishes one node per row. Replacing that tree with one
        // opaque content description would undo the accessibility this surface
        // exists for.
    }

    @Override
    public void close() {
        closed = true;
        ui.removeCallbacks(publisher);
    }

    /** Sends the screen only when output moved, as the xterm page does. */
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
