package io.github.mbanucu.opencodesetup;

import io.github.mbanucu.termux.setup.Capability;
import io.github.mbanucu.termux.setup.Consent;
import io.github.mbanucu.termux.setup.SetupAgent;
import io.github.mbanucu.termux.setup.UninstallOption;

import java.util.Arrays;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

/**
 * The opencode recipe for the shared setup contract.
 *
 * <p>It carries only the agent-specific facts: the commands this app already
 * sends, the disclosure shown before the install and the two uninstall
 * outcomes. The framework owns the flow and the screens; this class is a value
 * and has no Android dependencies, so the JVM tests can validate it.
 */
public final class OpenCodeAgent implements SetupAgent {

    private static final String ID = "opencode";
    private static final String DISPLAY_NAME = "opencode";

    private static final List<String> SOURCES = Collections.unmodifiableList(Arrays.asList(
            "https://github.com/bd-loser/opencode-bionic — third-party aarch64 build; "
                    + "upstream ships glibc-only binaries, so Termux cannot run them",
            "https://github.com/MBanucu/opencode-termux-setup — installer, signed APT "
                    + "repository and this app; no proot, no glibc runtime, no npm"));

    /**
     * Read-only, and safe when the binary exists but cannot answer: it emits the
     * framework's line-oriented status either way and never prints anything the
     * agent did not write itself.
     *
     * <p>No {@code $} or double quotes: {@code TermuxCommands} embeds the
     * command in a double-quoted {@code script -c} argument, where both would be
     * interpreted by the wrapping shell before the command runs.
     */
    static final String CHECK =
            "if command -v opencode >/dev/null 2>&1; then "
                    + "if opencode --version >/dev/null 2>&1; then "
                    + "printf 'SETUP_INSTALLED=true\\nSETUP_PACKAGE=installed\\n'; "
                    + "opencode --version 2>/dev/null | head -n 1 "
                    + "| sed 's/^/SETUP_VERSION=/' || true; "
                    + "else "
                    + "printf 'SETUP_INSTALLED=false\\n"
                    + "SETUP_ERROR=opencode is installed but --version failed\\n'; "
                    + "fi; "
                    + "else "
                    + "printf 'SETUP_INSTALLED=false\\n"
                    + "SETUP_ERROR=opencode is not installed\\n'; "
                    + "fi";

    private static final List<UninstallOption> UNINSTALL_OPTIONS =
            Collections.unmodifiableList(Arrays.asList(
                    UninstallOption.of(
                            "uninstall",
                            "Keep my settings",
                            "Remove the opencode package and its APT repository. "
                                    + "Credentials, sessions and settings in "
                                    + "~/.config/opencode and ~/.local/share/opencode are kept.",
                            Commands.UNINSTALL),
                    UninstallOption.destructive(
                            "purge",
                            "Remove everything",
                            "Also delete those two directories: provider credentials, "
                                    + "sessions and settings. They cannot be recovered.",
                            Commands.UNINSTALL_PURGE)));

    /**
     * Open is not a framework capability here: it belongs to this app's native
     * footer-key terminal, which the "Open opencode" host action starts
     * directly. Declaring {@code OPEN_AGENT} would add a second, footer-less
     * open action. The ADB endpoint is kept, so its capability is declared.
     */
    private static final Set<Capability> CAPABILITIES = Collections.unmodifiableSet(
            EnumSet.of(Capability.PURGE, Capability.DIAGNOSTICS, Capability.ADB_COMMAND));

    @Override
    public String id() {
        return ID;
    }

    @Override
    public String displayName() {
        return DISPLAY_NAME;
    }

    @Override
    public Consent consent() {
        return Consent.of(
                "Install opencode",
                "about 70 MB (about 210 MB installed)",
                SOURCES,
                Commands.INSTALL);
    }

    @Override
    public String installCommand() {
        return Commands.INSTALL;
    }

    @Override
    public String checkCommand() {
        return CHECK;
    }

    /**
     * The command this app's own terminal runs. The capability is absent, so
     * the framework never offers a second open action; the value stays for the
     * native host action and for callers that inspect the recipe.
     */
    @Override
    public String openCommand() {
        return Commands.OPENCODE;
    }

    @Override
    public List<UninstallOption> uninstallOptions() {
        return UNINSTALL_OPTIONS;
    }

    @Override
    public Set<Capability> capabilities() {
        return CAPABILITIES;
    }
}
