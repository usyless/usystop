package uk.usyless.usystop.service

/**
 * Pure Kotlin node-matching heuristics verified against OPPO Find X9 Pro (ColorOS 17 / Android 17).
 *
 * Verified live App Info hierarchy on ColorOS 17:
 * - Header app label: `com.android.settings:id/app_name`
 * - Control row (`com.android.settings:id/control_buttons_panel`):
 *   - System apps (2 buttons): `middle_button` ("Force stop"), `right_button` ("Disable")
 *   - User apps (3 buttons): `recover_button` ("Archive"), `middle_button` ("Force stop"), `right_button` ("Uninstall")
 * - Confirmation dialog (`com.android.settings:id/parentPanel`):
 *   - Cancel: `android:id/button2` ("Cancel")
 *   - Confirm: `android:id/button1` ("Force stop")
 */
object ForceStopNodeMatcher {

    const val SETTINGS_PACKAGE = "com.android.settings"
    const val APP_NAME_VIEW_ID = "com.android.settings:id/app_name"
    const val ALERT_TITLE_VIEW_ID = "com.android.settings:id/alertTitle"

    /**
     * Ordered view IDs for the Force Stop button. ColorOS 17 always places Force Stop on
     * `com.android.settings:id/middle_button` (even when "Archive" is shown on user apps).
     */
    val FORCE_STOP_VIEW_IDS: List<String> = listOf(
        "com.android.settings:id/middle_button",
        "com.android.settings:id/bt_force_stop",
        "com.android.settings:id/force_stop",
        "com.android.settings:id/right_button",
        "com.android.settings:id/left_button",
    )

    val CONFIRM_DIALOG_VIEW_IDS: List<String> = listOf(
        "android:id/button1",
        "com.android.settings:id/button1",
    )

    val CANCEL_DIALOG_VIEW_IDS: List<String> = listOf(
        "android:id/button2",
        "com.android.settings:id/button2",
    )

    private val FORCE_STOP_LABELS = setOf(
        "force stop",
        "stop",
    )

    private val CONFIRM_LABELS = setOf(
        "force stop",
        "ok",
    )

    private val CANCEL_LABELS = setOf(
        "cancel",
    )

    fun isForceStopLabel(text: CharSequence?): Boolean {
        val normalized = text?.toString()?.trim()?.lowercase() ?: return false
        return normalized in FORCE_STOP_LABELS
    }

    fun isConfirmLabel(text: CharSequence?): Boolean {
        val normalized = text?.toString()?.trim()?.lowercase() ?: return false
        return normalized in CONFIRM_LABELS
    }

    fun isCancelLabel(text: CharSequence?): Boolean {
        val normalized = text?.toString()?.trim()?.lowercase() ?: return false
        return normalized in CANCEL_LABELS
    }

    fun isExplicitForceStopId(viewId: String?): Boolean =
        viewId == "com.android.settings:id/bt_force_stop" ||
            viewId == "com.android.settings:id/force_stop"

    /**
     * Checks whether the currently displayed App Info `app_name` belongs to the target package
     * rather than a stale screen from the previous package (or a previously timed-out package)
     * in the batch.
     */
    fun isTargetAppDisplayed(
        displayedAppName: String?,
        expectedLabel: String,
        previousDisplayedName: String?,
        isFirstApp: Boolean,
        excludedNames: Set<String> = emptySet(),
    ): Boolean {
        val displayed = displayedAppName?.trim().orEmpty()
        if (displayed.isEmpty()) return false
        val expected = expectedLabel.trim()
        if (displayed.equals(expected, ignoreCase = true)) return true

        val isExcluded = excludedNames.any { displayed.equals(it.trim(), ignoreCase = true) }
        if (isExcluded) return false

        // If moving from app N to app N+1 and the header changed away from the previous app,
        // accept it even if Settings formatted the label slightly differently.
        if (!isFirstApp && !previousDisplayedName.isNullOrBlank()) {
            return !displayed.equals(previousDisplayedName.trim(), ignoreCase = true)
        }
        return false
    }

    /**
     * Fallback check for the very first app in a batch if Settings formats the label slightly
     * differently from PackageManager. Rejects any app that was already open before the batch
     * started.
     */
    fun isFirstAppFallbackAcceptable(
        displayedAppName: String?,
        initialDisplayedName: String?,
    ): Boolean {
        val displayed = displayedAppName?.trim().orEmpty()
        if (displayed.isEmpty()) return false
        val initial = initialDisplayedName?.trim().orEmpty()
        if (initial.isNotEmpty() && displayed.equals(initial, ignoreCase = true)) {
            return false
        }
        return true
    }
}
