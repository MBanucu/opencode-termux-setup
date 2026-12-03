package io.github.mbanucu.opencodesetup;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import android.content.Intent;

import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.uiautomator.By;
import androidx.test.uiautomator.BySelector;
import androidx.test.uiautomator.UiDevice;
import androidx.test.uiautomator.UiObject2;
import androidx.test.uiautomator.UiScrollable;
import androidx.test.uiautomator.UiSelector;
import androidx.test.uiautomator.Until;

import org.junit.Before;
import org.junit.BeforeClass;
import org.junit.Rule;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Shared machinery for the setup-flow tests, split by dependency.
 *
 * <p>{@link SetupFlowUiTest} covers Overview, the menu, the setup, consent and
 * uninstall screens and needs neither opencode nor the installer, so it runs on
 * a hosted x86_64 emulator. {@link SetupFlowInstallTest} removes and reinstalls
 * the real aarch64 package and therefore runs only on a real arm64 device.
 * Keeping the helpers here means both groups drive the app exactly the same
 * way; the split is about what the device must have, not about how the test
 * works.
 *
 * <p>UI Automator subscribes to the accessibility event stream, so every wait
 * here resolves the moment the UI changes: {@code Until.hasObject} and
 * {@code Until.findObject} return as soon as a matching node is published, and
 * {@code Until.gone} fires when it is removed.
 *
 * <p>The setup screens are the framework's: Overview runs the preflight and
 * offers the primary action plus this app's host shortcuts, Setup holds the
 * maintenance actions, the consent shows the exact install command, the result
 * page carries the captured output and the parsed status, and the uninstall
 * page offers the two removal choices. The hamburger menu reaches every page
 * and repeats the host shortcuts under "App actions". The Termux side is real
 * and is not simulated. "Check setup" sends the recipe's read-only status
 * command; its result page is the authority on whether the package is
 * installed.
 *
 * <p>Prerequisites on the device: Termux installed, {@code allow-external-apps=true}
 * in {@code ~/.termux/termux.properties}, and this package installed. The
 * install group also needs network access and an aarch64 Termux.
 */
public abstract class SetupFlowTestBase {

    static final String PACKAGE = "io.github.mbanucu.opencodesetup";
    static final String TERMUX = "com.termux";
    static final String PERMISSION = "com.termux.permission.RUN_COMMAND";
    /** A screen change: a page opens, a button appears. */
    static final long SHORT = 5_000;
    static final long LONG = 120_000;
    /** One Termux round trip; a check answers in about a second. */
    static final long POLL = 12_000;
    /** Between two checks while waiting for a long command to finish. */
    static final long RETRY = 1_000;
    /**
     * How long the real install may take. The e2e script also bounds the whole
     * instrumentation call; this value only makes the test itself fail first.
     */
    static final long INSTALL_TIMEOUT = 480_000;
    /** A removal is an apt transaction, not a download. */
    static final long REMOVE_TIMEOUT = 300_000;

    /** Overview's install action; after a check it says "Reinstall". */
    static final Pattern INSTALL_ACTION =
            Pattern.compile("^(Install|Reinstall) opencode$");

    /**
     * The readiness card marker. The framework renders section titles with
     * {@code setAllCaps(true)}, so the accessibility node says "TERMUX
     * READINESS"; match it without depending on that presentation detail. The
     * same card appears on Setup, so the page title is the page marker.
     */
    static final Pattern READINESS_MARKER = Pattern.compile("(?i)^termux readiness$");

    /** The page title the framework renders for each destination. */
    static final String OVERVIEW = "Overview";
    static final String SETUP = "Setup";
    static final String HELP = "Help";
    static final String ABOUT = "About";
    static final String TOOLS = "Tools";

    /** The two host actions this app supplies, by their visible labels. */
    static final String OPEN_OPENCODE = "Open opencode";
    static final String OPEN_TERMUX = "Open Termux";

    /**
     * The content descriptions from {@code SetupHostAction}. They are stable
     * accessibility text, so a test can tell the host shortcut from the
     * framework's primary action and from the same label in the menu.
     */
    static final String OPEN_OPENCODE_DESCRIPTION = "Start the opencode coding agent";
    static final String OPEN_TERMUX_DESCRIPTION = "Bring the Termux terminal app to the front";

    /** The top bar's hamburger button, from the framework's string. */
    static final String MENU = "Open menu";
    /** The menu heading above the host actions. */
    static final String APP_ACTIONS = "App actions";

    /**
     * What the adb check still writes to {@code last-result.txt}. The visible
     * check uses the framework's status parser, but {@code AdbCommandActivity}
     * keeps the old human-readable contract.
     */
    static final Pattern ADB_CHECK_INSTALLED =
            Pattern.compile("(?s)^opencode v\\S+\\n+\\nexit code 0$");

    UiDevice device;

    /** Logs this test's duration; the harness keeps those in its database. */
    @Rule
    public final TestTimings timings = new TestTimings();

    /**
     * Once for the class, not once per test: a shell round trip per method was
     * several seconds over the run, and the grant does not change in between.
     */
    @BeforeClass
    public static void grantThePermission() throws Exception {
        UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
                .executeShellCommand("pm grant " + PACKAGE + " " + PERMISSION);
    }

    @Before
    public void openApp() throws Exception {
        device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation());
        try (TestMilestones.Step ignored = TestMilestones.step("open the app")) {
            bringToFront();
        }
    }

    /**
     * Installs from Overview through the consent page and checks that the
     * version comes back from Termux afterwards. Used by the install test and
     * by the uninstall test when it has to restore the state it removes.
     */
    void installThroughThePage() throws Exception {
        bringToFront();
        revealMatches(INSTALL_ACTION.pattern());
        UiObject2 install = device.wait(Until.findObject(By.text(INSTALL_ACTION)), SHORT);
        if (install == null) {
            fail("the install action is not on screen: " + diagnosis());
        }
        try (TestMilestones.Step ignored = TestMilestones.step("open the consent page")) {
            install.click();
            assertTrue("the consent page opens",
                    device.wait(Until.hasObject(By.textContains("Download: about 70 MB")),
                            SHORT));
        }

        reveal("Start setup");
        UiObject2 accept = device.wait(
                Until.findObject(By.text(Pattern.compile("(?i)^start setup$"))), SHORT);
        assertNotNull("the consent page offers to start the setup", accept);
        accept.click();

        assertTrue("the app stays in front",
                device.wait(Until.hasObject(By.pkg(PACKAGE)), SHORT));
        assertFalse("the Termux window was not brought forward",
                device.hasObject(By.pkg(TERMUX)));
        milestone("install-started");
        try (TestMilestones.Busy busy = TestMilestones.busy("install");
             TestMilestones.Step ignored = TestMilestones.step("install command")) {
            waitForResult("install", INSTALL_TIMEOUT);
        }

        try (TestMilestones.Step ignored = TestMilestones.step("check that it is installed")) {
            assertTrue("the check that reported the version ran in the app: " + diagnosis(),
                    checkUntil(true, 60_000));
        }
        assertTrue("the check that reported the version ran in the app: " + diagnosis(),
                device.hasObject(By.pkg(PACKAGE)));
        milestone("installed");
    }

    // --- helpers -------------------------------------------------------------

    /**
     * Gets back to Overview.
     *
     * <p>The setup screens share one activity, so {@code CLEAR_TOP} no longer
     * leaves them: it would deliver a new intent to the same instance and keep
     * the current destination or flow page. Clearing the task starts a fresh
     * flow at Overview, which is the state the next action needs. An app
     * already on Overview is left alone, and an open menu is closed first so
     * its own "Overview" row cannot be mistaken for the page.
     */
    void bringToFront() throws Exception {
        dismissMenuIfOpen();
        if (!onPage(OVERVIEW)) {
            long mark = eventsMark();
            InstrumentationRegistry.getInstrumentation().getTargetContext().startActivity(
                    new Intent(Intent.ACTION_MAIN)
                            .setClassName(PACKAGE, PACKAGE + ".MainActivity")
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                                    | Intent.FLAG_ACTIVITY_CLEAR_TASK));
            awaitPage(mark, "MainActivity", SHORT);
        }
        assertTrue("the app is in the foreground, on Overview: " + diagnosis(),
                device.wait(Until.hasObject(By.text(OVERVIEW)), SHORT));
        assertTrue("Overview shows the readiness summary: " + diagnosis(),
                device.hasObject(By.text(READINESS_MARKER)));
    }

    /** True when a destination's page title is on screen. */
    private boolean onPage(String page) {
        return device.hasObject(By.text(page));
    }

    /** Closes the hamburger dialog without leaving the current page. */
    private void dismissMenuIfOpen() throws Exception {
        if (device.hasObject(By.text("Go to"))) {
            device.pressBack();
            device.waitForIdle(500);
        }
    }

    /** Opens the hamburger menu from the current page. */
    void openMenu() throws Exception {
        dismissMenuIfOpen();
        UiObject2 menu = device.wait(Until.findObject(By.desc(MENU)), SHORT);
        assertNotNull("the top bar offers the menu: " + diagnosis(), menu);
        menu.click();
        assertTrue("the hamburger menu opens: " + diagnosis(),
                device.wait(Until.hasObject(By.text("Go to")), SHORT));
    }

    /** Selects a destination from the hamburger menu. */
    void openPage(String page) throws Exception {
        if (onPage(page)) {
            return;
        }
        openMenu();
        UiObject2 row = device.wait(Until.findObject(By.text(page)), SHORT);
        assertNotNull("the menu offers " + page + ": " + diagnosis(), row);
        row.click();
        assertTrue("the menu closes: " + diagnosis(),
                device.wait(Until.gone(By.text("Go to")), SHORT));
        assertTrue(page + " opens: " + diagnosis(),
                device.wait(Until.hasObject(By.text(page)), SHORT));
        device.waitForIdle(300);
    }

    /** Scrolls the current shared screen until {@code label} is in view.
     *
     * <p>The framework's screens are a {@code ScrollView}; UI Automator finds a
     * node that is below the fold but does not scroll to it before a click.
     * The consent and uninstall actions are at the bottom of their pages, so
     * the tests reveal them first. A page that is rebuilt (the uninstall
     * choice, for one) starts at the top again; revealing a node above the
     * current position works too.
     */
    void reveal(String label) throws Exception {
        revealSelector(By.text(label), new UiSelector().text(label), label);
    }

    /** The same, for text that is part of a longer node. */
    void revealContains(String text) throws Exception {
        revealSelector(By.textContains(text), new UiSelector().textContains(text), text);
    }

    /** The same, for a host action's content description. */
    void revealDesc(String description) throws Exception {
        revealSelector(By.desc(description), new UiSelector().description(description),
                description);
    }

    /** The same, for an action whose label changes with the parsed status. */
    void revealMatches(String regex) throws Exception {
        revealSelector(By.text(Pattern.compile(regex)), new UiSelector().textMatches(regex),
                regex);
    }

    /**
     * The same, for a control identified by widget class as well as label.
     *
     * <p>The uninstall page gives the destructive option and the primary
     * action the same label once that option is selected; matching the class
     * keeps the radio row and the button distinct.
     */
    void revealControl(String className, String label) throws Exception {
        revealSelector(By.clazz(className).text(label),
                new UiSelector().className(className).text(label), label);
    }

    /**
     * Scrolls the current shared screen all the way to its end.
     *
     * <p>{@code scrollIntoView} searches forward only until it considers the
     * target visible. A control whose top is just below the fold - the
     * uninstall page's Cancel on a tall phone, for one - can be treated as
     * already reachable and the page never moves. Scrolling to the end
     * explicitly puts the last row on screen, which is where those actions
     * live.
     */
    void revealAtEnd(String label) throws Exception {
        // The visible probe uses By/UiObject2, the same API as the wait below:
        // the legacy UiObject lookup also matches clipped ScrollView children,
        // which are below the fold and invisible to the waiter.
        if (device.findObject(By.text(label)) != null) {
            return;
        }
        UiScrollable scroll = new UiScrollable(new UiSelector().scrollable(true)
                .instance(0));
        scroll.setMaxSearchSwipes(10);
        scroll.scrollToEnd(10);
        if (device.wait(Until.findObject(By.text(label)), SHORT) == null) {
            fail("the shared screen never scrolled to the end for \"" + label + "\": "
                    + diagnosis());
        }
    }

    private void revealSelector(BySelector probe, UiSelector target, String description)
            throws Exception {
        // A short shared screen fits without scrolling and exposes no
        // scrollable node at all; its target is already on screen. The probe
        // uses By/UiObject2 like the callers' waits: the legacy UiObject lookup
        // also matches clipped ScrollView children that the waits cannot see.
        if (device.findObject(probe) != null) {
            return;
        }
        UiScrollable scroll = new UiScrollable(new UiSelector().scrollable(true)
                .instance(0));
        scroll.setMaxSearchSwipes(10);
        if (scroll.scrollIntoView(target)) {
            return;
        }
        // scrollIntoView only searches forward. A target above the current
        // position - a choice revisited after reading the action below it - is
        // found by returning to the top and searching down from there.
        scroll.scrollToBeginning(10);
        if (!scroll.scrollIntoView(target)) {
            fail("the shared screen never scrolled to \"" + description + "\": "
                    + diagnosis());
        }
    }

    /** Waits for the app to say a page has been laid out, read from its own log. */
    private void awaitPage(long mark, String name, long budget) throws Exception {
        String wanted = "page:" + name + " ready";
        if (!FileWatcher.await(eventsFile(), () -> eventsSince(mark).contains(wanted), budget)) {
            fail("the " + name + " page never said it was laid out: " + diagnosis());
        }
    }

    /**
     * Runs "Check setup" once and returns whether the parsed status says the
     * package is installed.
     *
     * <p>Each call starts from a fresh Overview, opens Setup and runs the check
     * there. That is deliberate: check is a maintenance action, and the check
     * must have started after the install or removal finished, not while it was
     * still running, so a restarted flow cannot show an older status card.
     */
    boolean checkOnce() throws Exception {
        bringToFront();
        openPage(SETUP);
        reveal("Check setup");
        UiObject2 check = device.wait(Until.findObject(By.text("Check setup")), SHORT);
        if (check == null) {
            fail("the check button is not on screen: " + diagnosis());
        }
        check.click();
        waitForResult("check", POLL);

        UiObject2 state = device.wait(
                Until.findObject(By.text(Pattern.compile("^(Installed|Not installed)$"))),
                SHORT);
        if (state == null) {
            fail("the check result carries no parsed status: " + diagnosis());
        }
        boolean isInstalled = "Installed".equals(state.getText());
        if (isInstalled) {
            UiObject2 version = device.findObject(By.textStartsWith("Version: "));
            assertNotNull("an installed check reports a version: " + diagnosis(), version);
        }
        bringToFront();
        return isInstalled;
    }

    /**
     * Asks Termux repeatedly until the status matches. The asking is needed
     * rather than one long wait because a check answers immediately - with the
     * old state while a removal is still transitioning - so the only honest
     * signal is a check that has already started after the work finished.
     */
    boolean checkUntil(boolean wanted, long budget) throws Exception {
        long deadline = System.currentTimeMillis() + budget;
        boolean last = !wanted;
        while (System.currentTimeMillis() < deadline) {
            last = checkOnce();
            if (last == wanted) {
                return true;
            }
            Thread.sleep(RETRY);
        }
        fail("the check never reported " + (wanted ? "installed" : "not installed")
                + " within " + (budget / 1000) + "s; the last answer said "
                + (last ? "installed" : "not installed") + ". " + diagnosis());
        return false;
    }

    /**
     * Follows a running command until the shared result screen renders.
     *
     * <p>The framework streams the command's output into its own terminal; the
     * result screen's verdict is the stable, accessibility-visible end marker.
     * A check's merged Result card never prints "Finished successfully.", so its
     * "Check again" action is the end marker instead. The failure verdict stays
     * ahead of it, and install and uninstall keep their own verdict text.
     */
    void waitForResult(String what, long budget) throws Exception {
        long deadline = System.currentTimeMillis() + budget;
        while (System.currentTimeMillis() < deadline) {
            if (device.hasObject(By.text("Finished successfully."))) {
                return;
            }
            if (device.hasObject(By.text("The command did not finish successfully."))) {
                fail("the " + what + " command failed: " + diagnosis());
            }
            if ("check".equals(what) && device.hasObject(By.text("Check again"))) {
                return;
            }
            Thread.sleep(250);
        }
        fail("the " + what + " command did not finish within " + (budget / 1000)
                + "s. " + diagnosis());
    }

    /**
     * What the screen and the app's own event log say right now. A failure
     * should not need a re-run to be understood.
     *
     * <p>The hierarchy is the one UI Automator itself sees, dumped in-process.
     * The shell's {@code uiautomator dump} cannot be used here: the
     * instrumentation already owns the one UiAutomation, so a second one fails
     * to register and the file comes back empty. That empty dump used to be
     * quoted as "the app has no nodes" even when the app was drawing normally
     * and a system dialog owned the focus; the window and resumed-activity
     * lines are what tell those two apart.
     */
    String diagnosis() throws Exception {
        File hierarchy = new File(InstrumentationRegistry.getInstrumentation()
                .getTargetContext().getExternalFilesDir(null), "diag-hierarchy.xml");
        StringBuilder visible = new StringBuilder();
        try {
            device.dumpWindowHierarchy(hierarchy);
            String xml = read(hierarchy);
            Matcher text = Pattern.compile("text=\"([^\"]+)\"").matcher(xml == null ? "" : xml);
            while (text.find() && visible.length() < 300) {
                visible.append(visible.length() == 0 ? "" : " | ").append(text.group(1));
            }
        } catch (IOException unavailable) {
            visible.append("hierarchy unavailable: ").append(unavailable);
        }
        return "screen [" + visible + "] answer [" + read(resultFile())
                + "] shown [" + read(liveOutputFile()) + "] events [" + logTail() + "]"
                + " window [" + firstLine("dumpsys window", "mCurrentFocus=") + "]"
                + " resumed [" + firstLine("dumpsys activity activities",
                        "topResumedActivity=") + "]";
    }

    /**
     * The first line of a shell dump that contains {@code needle}.
     *
     * <p>No pipe: {@code executeShellCommand} starts the string as a process
     * rather than through a shell, so a {@code | grep} would be handed to
     * {@code dumpsys} as arguments and match nothing.
     */
    private String firstLine(String command, String needle) throws IOException {
        for (String line : device.executeShellCommand(command).split("\n")) {
            if (line.contains(needle)) {
                return line.trim();
            }
        }
        return "none";
    }

    /** The last events the app recorded, on one line whose wording is greppable. */
    private String logTail() {
        String[] lines = eventsSince(0).split("\n");
        StringBuilder tail = new StringBuilder();
        for (int i = Math.max(0, lines.length - 12); i < lines.length; i++) {
            if (!lines[i].trim().isEmpty()) {
                tail.append(tail.length() == 0 ? "" : " ; ").append(lines[i].trim());
            }
        }
        return tail.toString();
    }

    /** The app's own event log: the same lines logcat has, without a shell call. */
    private File eventsFile() {
        return new File(InstrumentationRegistry.getInstrumentation()
                .getTargetContext().getExternalFilesDir(null), "events.log");
    }

    /** The log's length now: everything after it belongs to what happens next. */
    long eventsMark() {
        return eventsFile().length();
    }

    /**
     * What the app logged after {@code mark}.
     *
     * <p>Read straight from the file the app writes: one {@code logcat -d} per
     * poll was a shell process per 250 ms, and the same lines were already here.
     */
    private String eventsSince(long mark) {
        File file = eventsFile();
        if (!file.isFile()) {
            return "";
        }
        try (RandomAccessFile in = new RandomAccessFile(file, "r")) {
            // Diagnostics drops the log at its size limit. A mark from before
            // that rotation is past the end of the new file; reading from there
            // would hide the very events the caller is waiting for.
            long start = in.length() < mark ? 0 : mark;
            in.seek(start);
            byte[] buffer = new byte[(int) (in.length() - start)];
            in.readFully(buffer);
            return new String(buffer, StandardCharsets.UTF_8);
        } catch (IOException unreadable) {
            return "";
        }
    }

    /** Where the result bundle of the last adb command is stored. */
    File resultFile() {
        return new File(InstrumentationRegistry.getInstrumentation()
                .getTargetContext().getExternalFilesDir(null), "last-result.txt");
    }

    /** What the native terminal page is showing; kept for failure dumps. */
    private File liveOutputFile() {
        return new File(InstrumentationRegistry.getInstrumentation()
                .getTargetContext().getExternalFilesDir(null), "live-output.txt");
    }

    /**
     * Waits for a file to say something acceptable. This is the one place the
     * suite polls, because the answer is a file rather than a UI node: the adb
     * path has no accessibility tree to subscribe to.
     */
    String awaitFile(File file, Predicate<String> acceptable, long budget)
            throws Exception {
        boolean found = FileWatcher.await(file, () -> {
            String text = read(file);
            return text != null && acceptable.test(text);
        }, budget);
        return found ? read(file) : null;
    }

    private String read(File file) {
        if (!file.isFile()) {
            return null;
        }
        try (InputStream in = new FileInputStream(file)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[4096];
            int count;
            while ((count = in.read(buffer)) > 0) {
                out.write(buffer, 0, count);
            }
            return out.toString("UTF-8");
        } catch (IOException unreadable) {
            return null;
        }
    }

    /**
     * A moment worth finding later. It used to take a PNG; the suite records the
     * screen now, and this only names the second to look at in that recording.
     */
    void milestone(String name) {
        TestMilestones.mark(name);
    }
}
