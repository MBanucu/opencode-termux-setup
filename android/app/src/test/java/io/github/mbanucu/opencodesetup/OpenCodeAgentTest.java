package io.github.mbanucu.opencodesetup;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import io.github.mbanucu.termux.setup.Capability;
import io.github.mbanucu.termux.setup.SetupAgent;
import io.github.mbanucu.termux.setup.SetupAgentValidator;
import org.junit.Test;

/**
 * Pins the opencode recipe to the shared contract without a device.
 */
public final class OpenCodeAgentTest {

    @Test
    public void recipePassesTheFrameworkValidator() {
        SetupAgentValidator.validate(new OpenCodeAgent());
    }

    @Test
    public void checkCommandEmitsTheRequiredStatusKey() {
        assertTrue(new OpenCodeAgent().checkCommand().contains("SETUP_INSTALLED"));
    }

    @Test
    public void commandsAndChoicesUseTheExistingAppText() {
        SetupAgent agent = new OpenCodeAgent();
        assertEquals("opencode", agent.id());
        assertEquals("opencode", agent.displayName());
        assertEquals(Commands.INSTALL, agent.installCommand());
        assertEquals(Commands.INSTALL, agent.consent().commandPreview());
        assertEquals(Commands.OPENCODE, agent.openCommand());

        assertEquals(2, agent.uninstallOptions().size());
        assertEquals(Commands.UNINSTALL, agent.uninstallOptions().get(0).command());
        assertFalse(agent.uninstallOptions().get(0).destructive());
        assertEquals(Commands.UNINSTALL_PURGE, agent.uninstallOptions().get(1).command());
        assertTrue(agent.uninstallOptions().get(1).destructive());
    }

    @Test
    public void consentNamesTheThirdPartyBuildAndBothSizes() {
        SetupAgent agent = new OpenCodeAgent();
        String size = agent.consent().size();
        assertTrue(size.contains("70 MB"));
        assertTrue(size.contains("210 MB"));

        String sources = String.join("\n", agent.consent().sources());
        assertTrue(sources.contains("bd-loser/opencode-bionic"));
        assertTrue(sources.contains("third-party"));
        assertTrue(sources.contains("glibc-only"));
    }

    @Test
    public void openBelongsToTheNativeTerminalNotTheFramework() {
        SetupAgent agent = new OpenCodeAgent();
        assertFalse("the shared home must not grow a footer-less open action",
                agent.capabilities().contains(Capability.OPEN_AGENT));
        assertTrue(agent.capabilities().contains(Capability.PURGE));
        assertTrue(agent.capabilities().contains(Capability.DIAGNOSTICS));
        assertTrue(agent.capabilities().contains(Capability.ADB_COMMAND));
    }
}
