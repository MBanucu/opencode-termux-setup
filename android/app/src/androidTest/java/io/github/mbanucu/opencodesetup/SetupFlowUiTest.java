package io.github.mbanucu.opencodesetup;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.widget.TextView;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.uiautomator.By;
import androidx.test.uiautomator.UiObject2;
import androidx.test.uiautomator.UiScrollable;
import androidx.test.uiautomator.UiSelector;
import androidx.test.uiautomator.Until;

import org.junit.FixMethodOrder;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.junit.runners.MethodSorters;

import java.util.regex.Pattern;

/**
 * The UI group of the setup flow: the shared screens that need neither opencode
 * nor the installer.
 *
 * <p>These cases read Overview and the shared pages, open the install consent
 * and cancel it, read the uninstall choices and dismiss their confirmation
 * without running anything, and use the hamburger menu and the app's host
 * shortcuts. They need Termux installed
 * (the preflight's package-visibility query and the "no Termux window was
 * opened" assertions) but never download or run opencode, so a hosted API 35
 * x86_64 emulator can run them. That is the subset
 * {@code .github/workflows/emulator-ui.yml} runs as the {@code ui-only} check.
 *
 * <p>The pages belong to {@code termux-setup-framework}; this app supplies the
 * opencode recipe and the two host actions. The assertions therefore use the
 * framework's text and ids where the wording is shared, and the app's own
 * labels and content descriptions for its actions.
 *
 * <p>{@code test/android-e2e.sh --ui-only} runs this class, the pty group and
 * {@link PermissionDeniedTest}; the real install group is
 * {@link SetupFlowInstallTest} and is refused in that mode.
 */
@RunWith(AndroidJUnit4.class)
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
public final class SetupFlowUiTest extends SetupFlowTestBase {

    @Test
    public void aOverviewOffersTheFrameworkAndHostActions() throws Exception {
        // Overview opens at the top, with the readiness summary first.
        assertTrue("Overview shows the readiness summary",
                device.hasObject(By.text(READINESS_MARKER)));

        // The page has one framework primary action. A fresh flow has no status
        // yet, so it is Install; after a check on an installed device it can be
        // Check. Both are the framework's, and Setup (below) is where the
        // maintenance actions always live.
        revealMatches("^(Install|Reinstall) opencode$|^Check setup$");
        assertNotNull("the framework primary action",
                device.wait(Until.findObject(By.text(Pattern.compile(
                        "^(Install|Reinstall) opencode$|^Check setup$"))), SHORT));

        // The app's host shortcuts follow the primary action. Match them by
        // their content descriptions so the framework's own labels cannot be
        // confused with them, and require the visible label as well.
        revealDesc(OPEN_OPENCODE_DESCRIPTION);
        UiObject2 openOpencode = device.wait(Until.findObject(
                By.text(OPEN_OPENCODE).desc(OPEN_OPENCODE_DESCRIPTION)), SHORT);
        assertNotNull("Overview offers the app's opencode shortcut", openOpencode);

        revealDesc(OPEN_TERMUX_DESCRIPTION);
        UiObject2 openTermux = device.wait(Until.findObject(
                By.text(OPEN_TERMUX).desc(OPEN_TERMUX_DESCRIPTION)), SHORT);
        assertNotNull("Overview offers the app's Termux shortcut", openTermux);

        milestone("overview-host-actions");
    }

    @Test
    public void bInstallConsentStatesTheDownloadAndTheSources() throws Exception {
        // Install/reinstall is a maintenance action: it is always on Setup,
        // whether or not opencode is currently present.
        openPage(SETUP);
        revealMatches(INSTALL_ACTION.pattern());
        UiObject2 install = device.wait(Until.findObject(By.text(INSTALL_ACTION)), SHORT);
        assertNotNull("the Setup page offers the install action", install);
        install.click();

        assertTrue("the consent page opens",
                device.wait(Until.hasObject(By.textContains("Download: about 70 MB")), SHORT));

        UiObject2 size = device.findObject(By.textContains("210 MB installed"));
        assertNotNull("the consent states the installed size as well as the download", size);
        String sizeText = size.getText();
        assertTrue("the download is stated", sizeText.contains("70 MB"));
        assertTrue("the installed size is stated", sizeText.contains("210 MB"));

        revealContains("bd-loser/opencode-bionic");
        UiObject2 source = device.wait(Until.findObject(
                By.descContains("third-party aarch64 build")), SHORT);
        assertNotNull("the consent names the repository it will add", source);
        String sourceText = source.getContentDescription();
        assertNotNull("the source row explains the link it opens", sourceText);
        assertTrue("the source names the repository",
                sourceText.contains("bd-loser/opencode-bionic"));
        assertTrue("the source is named as third-party", sourceText.contains("third-party"));
        assertTrue("the glibc-only upstream is explained",
                sourceText.contains("glibc-only"));

        // The framework renders this section title in all caps.
        revealMatches("(?i)^termux will run exactly:$");
        UiObject2 command = device.findObject(By.textContains("install.sh"));
        assertNotNull("the exact command is shown", command);
        assertTrue("the preview is the installer command",
                command.getText().contains(Commands.INSTALL));
        milestone("consent");

        reveal("Cancel");
        UiObject2 cancel = device.wait(
                Until.findObject(By.text(Pattern.compile("(?i)^cancel$"))), SHORT);
        assertNotNull("the consent offers a cancel action", cancel);
        cancel.click();
        assertTrue("cancel returns to the page the consent was opened from",
                device.wait(Until.hasObject(By.text(SETUP)), SHORT));
        assertTrue("no Termux window was opened by cancelling",
                !device.hasObject(By.pkg(TERMUX)));
    }

    /**
     * The uninstall page offers both outcomes, shows the command for each, and
     * confirms the destructive one before sending it.
     *
     * <p>Nothing runs here: this is the page doing its job, including the fact
     * that the safe choice is the one already selected and that cancelling the
     * confirmation leaves the removal unsent. Uninstall is a maintenance
     * action, so it is reached from Setup.
     */
    @Test
    public void cUninstallChoosesBetweenKeepingAndDeleting() throws Exception {
        openPage(SETUP);
        reveal("Uninstall");
        UiObject2 uninstall = device.wait(Until.findObject(By.text("Uninstall")), SHORT);
        assertNotNull("the Setup page offers uninstall", uninstall);
        uninstall.click();
        assertTrue("the uninstall page opens",
                device.wait(Until.hasObject(By.text("Remove opencode")), SHORT));

        revealControl("android.widget.RadioButton", "Keep my settings");
        UiObject2 keep = device.wait(Until.findObject(
                By.clazz("android.widget.RadioButton").text("Keep my settings")), SHORT);
        assertNotNull("keeping settings is offered", keep);
        assertTrue("keeping settings is the default", keep.isChecked());
        revealContains("~/.config/opencode");
        UiObject2 keepDetail = device.findObject(By.textContains("~/.config/opencode"));
        assertNotNull("the page names the directories the default keeps", keepDetail);

        revealControl("android.widget.RadioButton", "Remove everything");
        UiObject2 purge = device.wait(Until.findObject(
                By.clazz("android.widget.RadioButton").text("Remove everything")), SHORT);
        assertNotNull("deleting everything is offered", purge);
        assertFalse("deleting everything is not the default", purge.isChecked());
        revealContains("They cannot be recovered.");
        UiObject2 purgeDetail = device.findObject(By.textContains("They cannot be recovered."));
        assertNotNull("the destructive choice says what it destroys", purgeDetail);

        reveal("Run removal");
        UiObject2 preview = device.wait(Until.findObject(By.textContains("uninstall.sh")), SHORT);
        assertNotNull("the page shows the command it would run", preview);
        assertFalse("the default command keeps the data",
                preview.getText().contains("--purge"));
        milestone("uninstall-page");

        purge.click();
        // The radio listener posts the choice to the flow, which rebuilds the
        // page and resets its scroll: wait for that before looking below.
        device.waitForIdle(1_000);

        // The rebuilt page shows the purge command and its warning, and the
        // primary action takes the option's own label instead of "Run
        // removal". That label is shared with the radio, so match the class.
        revealContains("This removes user data.");
        assertNotNull("the page warns that the destructive choice deletes data",
                device.wait(Until.findObject(By.text("This removes user data.")), SHORT));
        revealContains("--purge");
        assertTrue("deleting everything changes the command",
                device.wait(Until.hasObject(By.textContains("--purge")), SHORT));

        // Re-read the radios: the whole page is rebuilt when the choice
        // changes.
        revealControl("android.widget.RadioButton", "Remove everything");
        UiObject2 selected = device.wait(Until.findObject(
                By.clazz("android.widget.RadioButton").text("Remove everything")), SHORT);
        assertNotNull("the destructive choice is still on the page", selected);
        assertTrue("the destructive choice is selected", selected.isChecked());
        revealControl("android.widget.RadioButton", "Keep my settings");
        UiObject2 deselected = device.wait(Until.findObject(
                By.clazz("android.widget.RadioButton").text("Keep my settings")), SHORT);
        assertNotNull("the safe choice is still on the page", deselected);
        assertFalse("the safe choice is deselected, not left on as well",
                deselected.isChecked());
        milestone("purge-option");

        revealControl("android.widget.Button", "Remove everything");
        UiObject2 confirm = device.wait(Until.findObject(
                By.clazz("android.widget.Button").text("Remove everything")), SHORT);
        assertNotNull("the destructive choice becomes the primary action", confirm);
        confirm.click();

        assertTrue("the destructive action asks for confirmation",
                device.wait(Until.hasObject(By.text("Remove everything?")), SHORT));
        UiObject2 warning = device.wait(Until.findObject(By.textContains(
                "This permanently deletes user data. It cannot be recovered.")), SHORT);
        assertNotNull("the confirmation repeats the permanent deletion", warning);
        assertTrue("the confirmation ends with the permanent deletion",
                warning.getText().endsWith(
                        "This permanently deletes user data. It cannot be recovered."));

        UiObject2 dismiss = device.wait(Until.findObject(
                By.res("android", "button2")), SHORT);
        assertNotNull("the confirmation offers a negative action", dismiss);
        dismiss.click();
        assertTrue("the negative action closes the confirmation",
                device.wait(Until.gone(By.text("Remove everything?")), SHORT));
        reveal("Remove opencode");
        assertTrue("cancelling the confirmation stays on the uninstall page",
                device.hasObject(By.text("Remove opencode")));
        assertTrue("cancelling the confirmation sends nothing",
                !device.hasObject(By.pkg(TERMUX)));

        click("Keep my settings");
        // The radio listener posts the choice; wait for the rebuilt page
        // before reading the command it applies to.
        device.waitForIdle(1_000);
        reveal("Run removal");
        assertNotNull("the safe choice restores the shared removal action",
                device.wait(Until.findObject(
                        By.clazz("android.widget.Button").text("Run removal")), SHORT));
        assertTrue("going back to the safe choice removes --purge",
                device.wait(Until.gone(By.textContains("--purge")), SHORT));

        revealAtEnd("Cancel");
        click("Cancel");
        assertTrue("cancel returns to the Setup page",
                device.wait(Until.hasObject(By.text(SETUP)), SHORT));
        assertFalse("the uninstall page is gone",
                device.hasObject(By.text("Remove opencode")));
        assertTrue("reading the page sends nothing", !device.hasObject(By.pkg(TERMUX)));
    }

    /**
     * The app's shortcuts are Overview content and menu rows, not controls on
     * the maintenance, help or about pages.
     */
    @Test
    public void dHostActionsStayOnOverviewAndInTheMenu() throws Exception {
        for (String page : new String[] {SETUP, TOOLS, HELP, ABOUT}) {
            openPage(page);
            assertNoHostActions(page);
            scrollToEnd();
            assertNoHostActions(page);
        }
        milestone("host-actions-scope");
    }

    /**
     * The menu groups the same two shortcuts under "App actions", and a row
     * runs the action the same way the Overview button does.
     */
    @Test
    public void eMenuListsTheAppActionsAndOpensTermux() throws Exception {
        openMenu();
        assertTrue("the menu groups the host shortcuts under App actions",
                device.wait(Until.hasObject(By.text(APP_ACTIONS)), SHORT));

        UiObject2 openOpencode = device.wait(Until.findObject(
                By.text(OPEN_OPENCODE).desc(OPEN_OPENCODE_DESCRIPTION)
                        .clazz(TextView.class)), SHORT);
        assertNotNull("the menu repeats Open opencode", openOpencode);

        UiObject2 openTermux = device.wait(Until.findObject(
                By.text(OPEN_TERMUX).desc(OPEN_TERMUX_DESCRIPTION)
                        .clazz(TextView.class)), SHORT);
        assertNotNull("the menu repeats Open Termux", openTermux);

        openTermux.click();
        assertTrue("the menu shortcut brings Termux forward",
                device.wait(Until.hasObject(By.pkg(TERMUX)), 15_000));
        milestone("menu-app-actions");
    }

    /** Fails if either host action is rendered on a page other than Overview. */
    private void assertNoHostActions(String page) {
        assertFalse("Open opencode is not on " + page,
                device.hasObject(By.desc(OPEN_OPENCODE_DESCRIPTION)));
        assertFalse("Open Termux is not on " + page,
                device.hasObject(By.desc(OPEN_TERMUX_DESCRIPTION)));
        assertFalse("the Open opencode label is not on " + page,
                device.hasObject(By.text(OPEN_OPENCODE)));
        assertFalse("the Open Termux label is not on " + page,
                device.hasObject(By.text(OPEN_TERMUX)));
    }

    /** Puts the bottom of the current page on screen before an absence check. */
    private void scrollToEnd() throws Exception {
        // A short page fits without scrolling and exposes no scrollable node;
        // its bottom is already on screen.
        if (!device.hasObject(By.scrollable(true))) {
            return;
        }
        UiScrollable scroll = new UiScrollable(new UiSelector().scrollable(true)
                .instance(0));
        scroll.setMaxSearchSwipes(10);
        scroll.scrollToEnd(10);
        device.waitForIdle(300);
    }

    /**
     * Reveals a node, waits for the page to publish it, and retries when a
     * rebuild lands between the reveal and the lookup and resets the scroll.
     * Fails with the label if three attempts do not find it.
     */
    private UiObject2 waitFor(String label) throws Exception {
        UiObject2 node = null;
        for (int attempt = 1; attempt <= 3 && node == null; attempt++) {
            reveal(label);
            node = device.wait(Until.findObject(By.text(label)), SHORT);
        }
        assertNotNull("the page never showed \"" + label + "\" after 3 reveals", node);
        return node;
    }

    /** Reveals, waits for and clicks a control a rebuild may have moved. */
    private void click(String label) throws Exception {
        waitFor(label).click();
    }
}
