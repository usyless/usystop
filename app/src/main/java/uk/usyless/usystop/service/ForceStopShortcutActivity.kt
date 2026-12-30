package uk.usyless.usystop.service

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.util.Log
import android.widget.Toast
import uk.usyless.usystop.data.SelectedAppsStore
import uk.usyless.usystop.system.SetupChecker
import uk.usyless.usystop.ui.MainActivity

/**
 * Invisible, animation-free trampoline activity running inside `android:process=":service"`.
 *
 * Launched by the static app-icon long-press shortcut (`res/xml/shortcuts.xml`) or from
 * [MainActivity]'s "Force Stop Now" button. Triggers [ForceStopAccessibilityService] and
 * immediately calls [finishAndRemoveTask] so UsyStop never stays open or appears in Recents,
 * and never even starts the main Compose UI process when invoked from the launcher shortcut.
 */
class ForceStopShortcutActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val returnHome = intent?.getBooleanExtra(EXTRA_RETURN_HOME, true) ?: true
        val packages = SelectedAppsStore.load(this)
            .filter { it != packageName && it != ForceStopNodeMatcher.SETTINGS_PACKAGE }

        when {
            !ForceStopAccessibilityService.isConnected -> {
                val message = if (SetupChecker.isListedInSecureSettings(this)) {
                    "UsyStop accessibility service stopped — toggle it off and on in Settings"
                } else {
                    "Enable UsyStop in Accessibility settings first"
                }
                Toast.makeText(
                    applicationContext,
                    message,
                    Toast.LENGTH_SHORT,
                ).show()
                startActivity(
                    Intent(this, MainActivity::class.java).apply {
                        addFlags(
                            Intent.FLAG_ACTIVITY_NEW_TASK or
                                Intent.FLAG_ACTIVITY_CLEAR_TOP or
                                Intent.FLAG_ACTIVITY_NO_ANIMATION,
                        )
                    },
                )
            }

            packages.isEmpty() -> {
                Toast.makeText(
                    applicationContext,
                    "No apps selected in UsyStop",
                    Toast.LENGTH_SHORT,
                ).show()
            }

            else -> {
                val started = ForceStopAccessibilityService.startForceStopBatch(
                    packages = packages,
                    returnHomeWhenDone = returnHome,
                )
                if (!started) {
                    Log.d(TAG, "Skipped starting force-stop batch (already running or unavailable)")
                }
            }
        }

        finishAndRemoveTask()
    }

    companion object {
        private const val TAG = "UsyStopShortcut"
        const val ACTION_FORCE_STOP = "uk.usyless.usystop.action.FORCE_STOP"
        const val EXTRA_RETURN_HOME = "uk.usyless.usystop.extra.RETURN_HOME"
    }
}
