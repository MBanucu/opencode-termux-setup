package io.github.mbanucu.opencodesetup;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.uiautomator.By;
import androidx.test.uiautomator.UiObject2;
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
 * <p>These three cases read the shared home, open the install consent and
 * cancel it, and read the uninstall choices without running anything. They need
 * Termux installed (the preflight's package-visibility query and the "no Termux
 * window was opened" assertions) but never download or run opencode, so a
 * hosted API 35 x86_64 emulator can run them. That is the subset
 * {@code .github/workflows/emulator-ui.yml} runs as the {@code ui-only} check.
 *
 * <p>The home, consent, result and uninstall screens belong to
 * {@code termux-setup-framework}; this app supplies the opencode recipe and the
 * two extra home actions. The assertions therefore use the framework's text and
 * ids where the wording is shared, and the app's own labels for its actions.
 *
 * <p>{@code test/android-e2e.sh --ui-only} runs this class, the pty group and
 * {@link PermissionDeniedTest}; the real install group is
 * {@link SetupFlowInstallTest} and is refused in that mode.
 */
@RunWith(AndroidJUnit4.class)
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
public final class SetupFlowUiTest extends SetupFlowTestBase {

    @Test
    public void aSharedHomeOffersTheFrameworkAndOpencodeActions() throws Exception {
        // The page is a ScrollView, and its actions are only published once
        // they are in view. Read them in page order so every reveal scrolls
        // forward: the app inserts its two buttons after "Check setup", before
        // the framework's "Uninstall".
        revealMatches(INSTALL_ACTION.pattern());
        assertNotNull("install",
                device.wait(Until.findObject(By.text(INSTALL_ACTION)), SHORT));
        reveal("Check setup");
        assertNotNull("check",
                device.wait(Until.findObject(By.text("Check setup")), SHORT));

        reveal("Open opencode");
        assertNotNull("open opencode",
                device.wait(Until.findObject(By.text("Open opencode")), SHORT));
        reveal("Open Termux");
        assertNotNull("open Termux",
                device.wait(Until.findObject(By.text("Open Termux")), SHORT));
        reveal("Uninstall");
        assertNotNull("uninstall",
                device.wait(Until.findObject(By.text("Uninstall")), SHORT));
        milestone("home");
    }

    @Test
    public void bInstallConsentStatesTheDownloadAndTheSources() throws Exception {
        revealMatches(INSTALL_ACTION.pattern());
        UiObject2 install = device.wait(Until.findObject(By.text(INSTALL_ACTION)), SHORT);
        assertNotNull("the home page offers the install action", install);
        install.click();

        assertTrue("the consent page opens",
                device.wait(Until.hasObject(By.textContains("Download: about 70 MB")), SHORT));

        UiObject2 size = device.findObject(By.textContains("210 MB installed"));
        assertNotNull("the consent states the installed size as well as the download", size);
        String sizeText = size.getText();
        assertTrue("the download is stated", sizeText.contains("70 MB"));
        assertTrue("the installed size is stated", sizeText.contains("210 MB"));

        revealContains("bd-loser/opencode-bionic");
        UiObject2 source = device.findObject(By.textContains("bd-loser/opencode-bionic"));
        assertNotNull("the consent names the repository it will add", source);
        String sourceText = source.getText();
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
        assertTrue("cancel returns to the shared home",
                device.wait(Until.hasObject(By.text(HOME_MARKER)), SHORT));
        assertTrue("no Termux window was opened by cancelling",
                !device.hasObject(By.pkg(TERMUX)));
    }

    /**
     * The uninstall page offers both outcomes and shows the command for each.
     *
     * <p>Nothing runs here: this is the page doing its job, including the fact
     * that the safe choice is the one already selected.
     */
    @Test
    public void cUninstallChoosesBetweenKeepingAndDeleting() throws Exception {
        reveal("Uninstall");
        UiObject2 uninstall = device.wait(Until.findObject(By.text("Uninstall")), SHORT);
        assertNotNull("the home page offers uninstall", uninstall);
        uninstall.click();
        assertTrue("the uninstall page opens",
                device.wait(Until.hasObject(By.text("Remove opencode")), SHORT));

        reveal("Keep my settings");
        UiObject2 keep = device.wait(Until.findObject(By.text("Keep my settings")), SHORT);
        assertNotNull("keeping settings is offered", keep);
        assertTrue("keeping settings is the default", keep.isChecked());
        revealContains("~/.config/opencode");
        UiObject2 keepDetail = device.findObject(By.textContains("~/.config/opencode"));
        assertNotNull("the page names the directories the default keeps", keepDetail);

        reveal("Remove everything");
        UiObject2 purge = device.wait(Until.findObject(By.text("Remove everything")), SHORT);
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

        reveal("Remove everything");
        purge = waitFor("deleting everything is offered", "Remove everything");
        purge.click();
        // The radio listener posts the choice to the flow, which rebuilds the
        // page and resets its scroll: wait for that before looking below.
        device.waitForIdle(1_000);
        reveal("Run removal");
        assertTrue("deleting everything changes the command",
                device.wait(Until.hasObject(By.textContains("--purge")), SHORT));
        // Re-read the nodes: the whole page is rebuilt when the choice changes.
        reveal("Remove everything");
        UiObject2 selected = waitFor("the destructive choice is shown",
                "Remove everything");
        assertTrue("the destructive choice is selected", selected.isChecked());
        reveal("Keep my settings");
        UiObject2 deselected = waitFor("the safe choice is still shown",
                "Keep my settings");
        assertFalse("the safe choice is deselected, not left on as well",
                deselected.isChecked());
        milestone("purge-option");

        UiObject2 keepAgain = waitFor("the safe choice is still shown",
                "Keep my settings");
        keepAgain.click();
        // The radio listener posts the choice; wait for the rebuilt page
        // before reading the command it applies to.
        device.waitForIdle(1_000);
        reveal("Run removal");
        assertTrue("going back to the safe choice removes --purge",
                device.wait(Until.gone(By.textContains("--purge")), SHORT));

        reveal("Cancel");
        UiObject2 cancel = waitFor("the uninstall page offers a cancel action", "Cancel");
        cancel.click();
        assertTrue("cancel returns to the shared home",
                device.wait(Until.hasObject(By.text(HOME_MARKER)), SHORT));
        assertTrue("reading the page sends nothing", !device.hasObject(By.pkg(TERMUX)));
    }

    /**
     * Waits for a node the rebuilt page may have moved, and asserts it was
     * found before the caller reads or clicks it.
     */
    private UiObject2 waitFor(String description, String text) {
        UiObject2 node = device.wait(Until.findObject(By.text(text)), SHORT);
        assertNotNull(description, node);
        return node;
    }
}
