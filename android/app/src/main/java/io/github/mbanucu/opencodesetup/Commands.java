package io.github.mbanucu.opencodesetup;

/**
 * The commands this app can hand to Termux. Defined once, used by the UI and by adb.
 *
 * <p>The installer is pinned to the release tag whose scripts this APK was
 * tested with, and its SHA-256 is checked before execution. A merge to
 * {@code main} therefore cannot change what an installed app runs; releasing
 * a new installer means bumping the tag, both hashes and the app version in
 * the same PR.
 */
final class Commands {

    /** The release tag whose install.sh and uninstall.sh this APK runs. */
    static final String INSTALLER_TAG = "android-v0.5.0";

    /** SHA-256 of install.sh at {@link #INSTALLER_TAG}. */
    static final String INSTALL_SHA256 =
            "5b82474496c82274dead2f53ef093a819bafd389f71ceac6e384d239fadc7886";

    /** SHA-256 of uninstall.sh at {@link #INSTALLER_TAG}. */
    static final String UNINSTALL_SHA256 =
            "6f1d410b1477c94db76dc745e27df60754d6b5db772efe637287467a8a7aa906";

    private static final String PINNED_BASE =
            "https://raw.githubusercontent.com/MBanucu/opencode-termux-setup/"
                    + INSTALLER_TAG;

    /*
     * No $ and no double quotes: TermuxCommands embeds the command in a
     * double-quoted `script -c` argument, where the wrapping shell would
     * expand them. Single quotes are escaped by the wrapper but avoided too.
     */
    static final String INSTALL =
            "curl -fsSL " + PINNED_BASE + "/install.sh -o ~/opencode-install.sh"
                    + " && { echo " + INSTALL_SHA256 + " ~/opencode-install.sh"
                    + " | sha256sum -c -"
                    + " || { echo Installer checksum mismatch - refusing to run it.; exit 1; }; }"
                    + " && bash ~/opencode-install.sh";

    /** Remove the package and the apt repository, keep credentials and sessions. */
    static final String UNINSTALL =
            "curl -fsSL " + PINNED_BASE + "/uninstall.sh -o ~/opencode-uninstall.sh"
                    + " && { echo " + UNINSTALL_SHA256 + " ~/opencode-uninstall.sh"
                    + " | sha256sum -c -"
                    + " || { echo Uninstaller checksum mismatch - refusing to run it.; exit 1; }; }"
                    + " && bash ~/opencode-uninstall.sh";

    /** The same, and delete ~/.config/opencode and ~/.local/share/opencode too. */
    static final String UNINSTALL_PURGE = UNINSTALL + " --purge";

    static final String CHECK =
            "opencode --version 2>/dev/null || echo 'opencode is not installed'";

    /** The agent itself, started in this app's own terminal. */
    static final String OPENCODE = "opencode";

    private Commands() {
    }
}
