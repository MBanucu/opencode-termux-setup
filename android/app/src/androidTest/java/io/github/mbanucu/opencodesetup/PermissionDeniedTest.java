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
 * now: Overview marks the state, and the Setup page disables its command
 * actions and offers the grant action. This test asks for the permission,
 * declines the system dialog, and then checks that the app stays on the Setup
 * page that explains the state instead of failing silently.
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
        assertTrue("the app starts on Overview",
                device.wait(Until.hasObject(By.text(SetupFlowTestBase.OVERVIEW)), 20_000));
    }

    @Test
    public void thePreflightExplainsADeniedPermission() throws Exception {
        // Overview summarises readiness; the individual checks and the grant
        // control are on Setup.
        assertTrue("Overview says Termux needs attention",
                device.wait(Until.hasObject(By.text("Termux needs attention")), SHORT));
        assertTrue("Overview points at Setup for the details",
                device.hasObject(By.textContains("Open Setup for details")));

        openSetup();
        revealDescContains("RUN_COMMAND permission");
        assertTrue("the preflight marks the permission as missing",
                device.hasObject(By.descContains("RUN_COMMAND permission: Missing")));
        assertTrue("the explanation names the permission",
                device.hasObject(By.descContains("RUN_COMMAND permission")));
        revealContains("Android Settings");
        assertTrue("the explanation points at the app settings",
                device.hasObject(By.textContains("Android Settings")));

        reveal("Check setup");
        UiObject2 check = device.wait(Until.findObject(By.text("Check setup")), SHORT);
        assertNotNull("the Setup page offers its check action", check);
        assertFalse("a check is withheld while Termux commands cannot run",
                check.isEnabled());

        reveal("Grant Termux permission");
        UiObject2 grant = device.wait(
                Until.findObject(By.text("Grant Termux permission")), SHORT);
        assertNotNull("the Setup page offers to request the permission", grant);
        grant.click();
        UiObject2 allow = device.wait(
                Until.findObject(By.text(Pattern.compile("(?i)allow"))), 15_000);
        assertNotNull("Android asks for Termux's permission before anything is sent", allow);

        device.pressBack();
        // The denial is explained on Setup, not in a dialog. The page is rebuilt
        // when the request returns, so let that settle before reading it
        // top-down again.
        device.waitForIdle(1_000);
        assertTrue("the app stays on the Setup page",
                device.wait(Until.hasObject(By.text(SetupFlowTestBase.SETUP)), SHORT));
        revealDescContains("RUN_COMMAND permission");
        assertTrue("the permission is still reported as missing",
                device.wait(Until.hasObject(
                        By.descContains("RUN_COMMAND permission: Missing")), SHORT));
        assertTrue("the explanation still names the permission",
                device.hasObject(By.descContains("RUN_COMMAND permission")));
        revealContains("Android Settings");
        assertTrue("the explanation still points at the app settings",
                device.hasObject(By.textContains("Android Settings")));
        reveal("Check setup");
        UiObject2 stillDisabled = device.wait(
                Until.findObject(By.text("Check setup")), SHORT);
        assertNotNull("the Setup page still shows its check action", stillDisabled);
        assertFalse("the check stays withheld after the denial", stillDisabled.isEnabled());
        reveal("Grant Termux permission");
        assertTrue("the Setup page still offers to request the permission",
                device.hasObject(By.text("Grant Termux permission")));
        assertTrue("denying the permission did not open Termux",
                !device.hasObject(By.pkg(TERMUX)));
    }

    /** Opens Setup from the hamburger menu, which works without the permission. */
    private void openSetup() throws Exception {
        UiObject2 menu = device.wait(
                Until.findObject(By.desc(SetupFlowTestBase.MENU)), SHORT);
        assertNotNull("the top bar offers the menu", menu);
        menu.click();
        UiObject2 row = device.wait(
                Until.findObject(By.text(SetupFlowTestBase.SETUP)), SHORT);
        assertNotNull("the menu offers Setup", row);
        row.click();
        assertTrue("the menu closes",
                device.wait(Until.gone(By.text("Go to")), SHORT));
        assertTrue("the Setup page opens",
                device.wait(Until.hasObject(By.text(SetupFlowTestBase.SETUP)), SHORT));
        device.waitForIdle(300);
    }

    /** Scrolls the current page until {@code label} is in view. */
    private void reveal(String label) throws Exception {
        revealSelector(new UiSelector().text(label), label);
    }

    /** The same, for text that is part of a longer node. */
    private void revealContains(String text) throws Exception {
        revealSelector(new UiSelector().textContains(text), text);
    }

    /** The same, for a readiness row's accessibility description. */
    private void revealDescContains(String text) throws Exception {
        revealSelector(new UiSelector().descriptionContains(text), text);
    }

    private void revealSelector(UiSelector target, String description) throws Exception {
        UiScrollable scroll = new UiScrollable(new UiSelector().scrollable(true)
                .instance(0));
        scroll.setMaxSearchSwipes(10);
        if (scroll.scrollIntoView(target)) {
            return;
        }
        // scrollIntoView only searches forward; a target above the current
        // position is found by returning to the top and searching down.
        scroll.scrollToBeginning(10);
        if (!scroll.scrollIntoView(target)) {
            throw new AssertionError("the page never scrolled to \""
                    + description + "\"");
        }
    }
}
