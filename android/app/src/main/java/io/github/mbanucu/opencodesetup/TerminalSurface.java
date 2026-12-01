package io.github.mbanucu.opencodesetup;

import android.view.View;

/**
 * The terminal half of a page, behind one interface.
 *
 * <p>{@link PageActivity} keeps the page furniture, the progress strip, the
 * footer keys and the {@code LiveStream}/control-port transport. A surface owns
 * only the renderer: the xterm WebView or the native {@code TerminalView}. The
 * seam exists so the native view can be selected per launch without forking the
 * activity or giving the native path a second copy of the run and resize
 * machinery.
 *
 * <p>The default is the xterm surface. A page opts into the native surface with
 * the {@code terminal_native} intent extra. Read-only pages use it as a log
 * pane; the interactive opencode page gets the same view with its prompt and
 * keys enabled, still behind the flag.
 */
interface TerminalSurface {

    /** What a typed key, or a submitted line, is handed to: the PTY. */
    interface Input {
        /** A line submitted from the view's own prompt, without its line ending. */
        void line(String line);

        /** Text a full-screen program typed for itself, already key-encoded. */
        void raw(String text);
    }

    /** The view the page adds to its FrameLayout. */
    View view();

    /** Appends one chunk of PTY output, unchanged. */
    void write(String chunk);

    /** Empties the terminal. */
    void reset();

    /** Shows the placeholder between pressing a button and the first output. */
    void waiting(String text);

    /** Re-measures the grid, then reports it through the page's resize path. */
    void fitNow();

    /** Stops re-fitting: the running command owns the grid until it exits. */
    void lockFit();

    /** Lets a reused page measure itself again for its new intent. */
    void thawFit();

    /** Wires the renderer's own typing to the PTY. xterm uses its JS bridge. */
    default void setInput(Input input) {
    }

    /**
     * Pastes through the renderer's own paste path, so bracketed paste and the
     * alternate screen behave the way the renderer implements them. Returns
     * false when the surface does not own paste and the page should send the
     * bytes itself.
     */
    default boolean paste(String text) {
        return false;
    }

    /** All the text this renderer can copy, in reading order. */
    String screenText();

    /** Publishes the finished screen to a renderer that needs one opaque node. */
    void setAccessibilityText(CharSequence text);

    /** Focuses the terminal and asks for the keyboard. */
    default void focusKeyboard() {
    }

    /** Blurs the terminal and hides the keyboard. */
    default void blurKeyboard() {
    }

    /** Whether the soft keyboard is covering the terminal right now. */
    default boolean keyboardOpen() {
        return false;
    }

    /** Releases the renderer when the page is destroyed. */
    void close();
}
