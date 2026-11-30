package io.github.mbanucu.opencodesetup;

import android.app.UiAutomation;
import android.os.Bundle;

import androidx.test.runner.AndroidJUnitRunner;
import androidx.test.uiautomator.Configurator;

/**
 * An {@link AndroidJUnitRunner} that keeps screenstream's recorder alive.
 *
 * <p>From API 24, {@link UiAutomation} suppresses every other accessibility
 * service unless it is connected with
 * {@link UiAutomation#FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES}. UI Automator
 * reads that choice from {@link Configurator} the first time it creates its
 * {@code UiAutomation}, which happens in the first test that touches
 * {@code UiDevice}. screenstream's {@code UiService} is an ordinary
 * accessibility service, so without the flag it is destroyed as soon as the
 * suite starts and no {@code ui_marker} or UI snapshot can be written.
 *
 * <p>The flag is set here, before the runner loads any test class, so every
 * test that uses {@code UiDevice} connects to the same non-suppressing
 * instance. The instrumentation's own {@code getUiAutomation()} default would
 * reconnect with flags zero, so the tests reuse UI Automator's instance.
 */
public final class RecordingTestRunner extends AndroidJUnitRunner {

    @Override
    public void onCreate(Bundle arguments) {
        Configurator.getInstance().setUiAutomationFlags(
                UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES);
        super.onCreate(arguments);
    }
}
