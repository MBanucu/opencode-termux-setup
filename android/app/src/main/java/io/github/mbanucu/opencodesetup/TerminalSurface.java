package io.github.mbanucu.opencodesetup;

import android.view.View;

/**
 * The terminal half of a page, behind one interface.
 *
 * <p>{@link PageActivity} keeps the page furniture, the progress strip, the
 * footer keys and the {@code LiveStream}/control-port transport. A surface owns
 * only the renderer: the xterm WebView or the native {@code TerminalView}. The
 * seam exists so the native view can be selected per launch without forking the
 * 1,405-line activity or giving the native path a second copy of the run and
 * resize machinery.
 *
 * <p>The default is the xterm surface. A page opts into the native surface with
 * the {@code terminal_native} intent extra; read-only pages only, because the
 * interactive opencode page stays on xterm until Phase 3.
 */
interface TerminalSurface {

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
