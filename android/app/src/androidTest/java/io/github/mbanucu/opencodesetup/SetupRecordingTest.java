package io.github.mbanucu.opencodesetup;

import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import android.os.SystemClock;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.uiautomator.By;
import androidx.test.uiautomator.BySelector;
import androidx.test.uiautomator.UiObject2;
import androidx.test.uiautomator.Until;

import org.junit.Test;
import org.junit.runner.RunWith;

/**
 * The setup flow as one continuous take, for the {@code setup-recording} MP4.
 *
 * <p>The suite's install methods are built for coverage: each one starts from
 * its own state, and the recording of a full run interleaves pages, restarts
 * and the harness's own gestures. This class records only what a new user does
 * - Overview, Setup, the consent, the real install and the verified result -
 * with each step held long enough to read.
 *
 * <p>The job that runs it removes opencode first and the test asserts the
 * Overview reports it missing, so the video cannot silently be a reinstall. The
 * install itself is the app's own path: Termux runs the recipe's command, its
 * output streams into the run page and the result is the parsed status.
 */
@RunWith(AndroidJUnit4.class)
public final class SetupRecordingTest extends SetupFlowTestBase {

    private static final String FRAMEWORK = PACKAGE + ":id/";
    private static final long HOLD = 4_000;

    @Test
    public void setupFromOverviewToVerified() throws Exception {
        // The app runs the recipe's check when it opens. The recording starts
        // from that answer, so a job that did not remove opencode fails here.
        awaitAgentState();
        if (device.hasObject(tileState("setup_status", "Installed"))) {
            fail("opencode is already installed; the recording job must start "
                    + "from a clean state (see .github/workflows/setup-recording.yml)");
        }
        assertTrue("the recording starts from not installed",
                device.hasObject(tileState("setup_status", "Not installed")));
        milestone("overview-not-installed");
        hold(HOLD);

        // The readiness page: Termux, the permission and allow-external-apps.
        openPage(SETUP);
        revealMatches(READINESS_MARKER.pattern());
        assertNotNull("the full readiness card",
                device.findObject(By.text(READINESS_MARKER)));
        milestone("setup-readiness");
        hold(HOLD);

        // Install: the download, its sources and the exact command.
        revealMatches(INSTALL_ACTION.pattern());
        UiObject2 install = device.wait(Until.findObject(By.text(INSTALL_ACTION)), SHORT);
        assertNotNull("the Setup page offers the install action", install);
        install.click();
        assertTrue("the consent page opens",
                device.wait(Until.hasObject(
                        By.textContains("Download: about 70 MB")), SHORT));
        milestone("consent");
        hold(8_000);

        // Start: the app stays in front and streams Termux's output.
        reveal("Start setup");
        UiObject2 start = device.wait(
                Until.findObject(By.text("Start setup")), SHORT);
        assertNotNull("the consent offers the start action", start);
        start.click();
        // The terminal is a custom view with virtual accessibility children, so
        // its own id is not a node UI Automator can find; the run page's
        // subtitle is. The output itself is what the recording shows.
        assertTrue("the run page streams the command",
                device.wait(Until.hasObject(
                        By.textContains("Running in Termux")), SHORT));
        milestone("install-started");
        hold(3_000);

        waitForResult("install", INSTALL_TIMEOUT);
        milestone("installed");
        hold(5_000);

        // Verify: a fresh check reports the version Termux answered with.
        reveal("Check status");
        UiObject2 check = device.wait(Until.findObject(By.text("Check status")), SHORT);
        assertNotNull("the install result offers the status check", check);
        check.click();
        assertTrue("the check reports the installed agent",
                device.wait(Until.hasObject(By.text("Installed")), LONG));
        assertTrue("the result carries the version",
                device.wait(Until.hasObject(By.textStartsWith("Version:")), SHORT));
        milestone("verified");
        hold(6_000);

        // Back to where a user would start: the Overview now says installed.
        device.pressBack();
        assertTrue("Back returns to the Setup page",
                device.wait(Until.hasObject(By.res(FRAMEWORK + "setup_page_title")
                        .text(SETUP)), SHORT));
        openPage(OVERVIEW);
        assertTrue("the Overview reports the installed agent",
                device.wait(Until.hasObject(tileState("setup_status", "Installed")),
                        LONG));
        milestone("overview-installed");
        hold(HOLD);
    }

    /**
     * Waits for the background check to settle on a state.
     *
     * <p>The check starts with the app, so the status card exists before its
     * mark has a state. Reading the card the moment it appears would see
     * neither answer.
     */
    private void awaitAgentState() {
        long deadline = SystemClock.uptimeMillis() + LONG;
        while (SystemClock.uptimeMillis() < deadline) {
            if (device.hasObject(tileState("setup_status", "Installed"))
                    || device.hasObject(tileState("setup_status", "Not installed"))) {
                return;
            }
            SystemClock.sleep(200);
        }
        fail("the app never reported opencode's state");
    }

    /** Keeps a state on screen long enough for the MP4. */
    private void hold(long millis) throws Exception {
        SystemClock.sleep(millis);
        device.waitForIdle(1_000);
    }

    /** A card whose tile mark reports the state as its content description. */
    private static BySelector tileState(String id, String state) {
        return By.res(FRAMEWORK + id).hasDescendant(By.desc(state));
    }
}
