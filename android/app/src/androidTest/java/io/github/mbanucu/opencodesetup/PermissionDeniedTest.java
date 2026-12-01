package io.github.mbanucu.opencodesetup;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.content.Intent;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.uiautomator.By;
import androidx.test.uiautomator.UiDevice;
import androidx.test.uiautomator.UiObject2;
import androidx.test.uiautomator.UiScrollable;
import androidx.test.uiautomator.UiSelector;
import androidx.test.uiautomator.Until;

import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.util.regex.Pattern;

/**
 * The denial path, in a run of its own.
 *
 * <p>Revoking a dangerous permission kills the app process, and the test runner
 * lives inside that process, so this class cannot share a run with the others.
 * The runner script revokes the permission before starting it and grants it
 * again afterwards.
 *
 * <p>The shared framework's preflight is what reports the missing permission
 * now: the home page marks {@code RUN_COMMAND permission} as missing, disables
 * the command actions, and offers its grant action. This test asks for the
 * permission, declines the system dialog, and then checks that the app stays on
 * a home page that explains the state instead of failing silently.
 */
@RunWith(AndroidJUnit4.class)
public final class PermissionDeniedTest {

    private static final String PACKAGE = "io.github.mbanucu.opencodesetup";
    private static final String TERMUX = "com.termux";
    private static final long SHORT = 5_000;

    @Rule
    public final TestTimings timings = new TestTimings();

    private UiDevice device;

    @Before
    public void openApp() throws Exception {
        device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation());
        // No grant on purpose: this run tests what happens without it.
        InstrumentationRegistry.getInstrumentation().getTargetContext().startActivity(
                new Intent(Intent.ACTION_MAIN)
                        .setClassName(PACKAGE, PACKAGE + ".MainActivity")
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                                | Intent.FLAG_ACTIVITY_CLEAR_TASK));
        assertTrue("the app starts on the shared home",
                device.wait(Until.hasObject(By.text(SetupFlowTestBase.HOME_MARKER)), 20_000));
    }

    @Test
    public void thePreflightExplainsADeniedPermission() throws Exception {
        // The preflight card is at the top of the home page. Read it top-down,
        // then scroll on to the actions, which are below it.
        reveal("RUN_COMMAND permission");
        assertTrue("the preflight marks the permission as missing",
                device.hasObject(By.text("Missing")));
        assertTrue("the explanation names the permission",
                device.hasObject(By.textContains("RUN_COMMAND")));
        revealContains("Android Settings");
        assertTrue("the explanation points at the app settings",
                device.hasObject(By.textContains("Android Settings")));

        reveal("Check setup");
        UiObject2 check = device.wait(Until.findObject(By.text("Check setup")), SHORT);
        assertNotNull("the shared home offers its check action", check);
        assertFalse("a check is withheld while Termux commands cannot run",
                check.isEnabled());

        reveal("Grant Termux permission");
        UiObject2 grant = device.wait(
                Until.findObject(By.text("Grant Termux permission")), SHORT);
        assertNotNull("the home page offers to request the permission", grant);
        grant.click();
        UiObject2 allow = device.wait(
                Until.findObject(By.text(Pattern.compile("(?i)allow"))), 15_000);
        assertNotNull("Android asks for Termux's permission before anything is sent", allow);

        device.pressBack();
        // The denial is explained on the shared home, not in a dialog. The
        // page is rebuilt when the request returns, so let that settle before
        // reading it top-down again.
        device.waitForIdle(1_000);
        assertTrue("the app stays on the shared home",
                device.wait(Until.hasObject(By.text(SetupFlowTestBase.HOME_MARKER)), SHORT));
        assertTrue("the permission is still reported as missing",
                device.wait(Until.hasObject(By.text("Missing")), SHORT));
        reveal("RUN_COMMAND permission");
        assertTrue("the explanation still names the permission",
                device.hasObject(By.textContains("RUN_COMMAND")));
        revealContains("Android Settings");
        assertTrue("the explanation still points at the app settings",
                device.hasObject(By.textContains("Android Settings")));
        reveal("Grant Termux permission");
        assertTrue("the home page still offers to request the permission",
                device.hasObject(By.text("Grant Termux permission")));
        assertTrue("denying the permission did not open Termux",
                !device.hasObject(By.pkg(TERMUX)));
    }

    /** Scrolls the shared home until {@code label} is in view. */
    private void reveal(String label) throws Exception {
        revealSelector(new UiSelector().text(label), label);
    }

    /** The same, for text that is part of a longer node. */
    private void revealContains(String text) throws Exception {
        revealSelector(new UiSelector().textContains(text), text);
    }

    private void revealSelector(UiSelector target, String description) throws Exception {
        UiScrollable scroll = new UiScrollable(new UiSelector().scrollable(true)
                .instance(0));
        scroll.setMaxSearchSwipes(10);
        if (!scroll.scrollIntoView(target)) {
            throw new AssertionError("the home page never scrolled to \""
                    + description + "\"");
        }
    }
}
