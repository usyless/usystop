package uk.usyless.usystop.service

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Minimal Accessibility Service running in `android:process=":service"`.
 *
 * Design principles:
 * - Subscribed to ZERO accessibility event types (`accessibilityEventTypes` omitted in XML) so
 *   idle CPU is literally `0.0%` and `onAccessibilityEvent` is never invoked while idle.
 * - Defensive `if (step == Step.IDLE) return` guard inside [onAccessibilityEvent].
 * - Active O(1) view-ID polling runs ONLY during a user-triggered force-stop batch and exits
 *   completely the moment the batch finishes.
 * - Uses [Intent.FLAG_ACTIVITY_NO_ANIMATION] + [Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS] +
 *   [Intent.FLAG_ACTIVITY_NO_HISTORY] for instant, animation-free hopping across App Info screens.
 */
class ForceStopAccessibilityService : AccessibilityService() {

    enum class Step {
        IDLE,
        WAITING_APP_INFO,
        WAITING_CONFIRM_DIALOG,
        WAITING_STOP_APPLIED,
    }

    private data class ForceStopButtonMatch(
        val clickTarget: AccessibilityNodeInfo,
        val isEnabled: Boolean,
    )

    private data class SingleAppOutcome(
        val result: SingleResult,
        val displayedAppName: String?,
    )

    private enum class SingleResult {
        STOPPED,
        ALREADY_STOPPED,
        TIMED_OUT,
    }

    private var serviceScope: CoroutineScope? = null
    private var activeJob: Job? = null

    @Volatile
    private var step: Step = Step.IDLE

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (step == Step.IDLE) return
        // accessibilityEventTypes is unset in XML; active batches inspect windows directly.
    }

    override fun onInterrupt() {
        cancelActiveRun()
    }

    override fun onDestroy() {
        cancelActiveRun()
        serviceScope?.cancel()
        serviceScope = null
        if (instance === this) {
            instance = null
        }
        super.onDestroy()
    }

    private fun cancelActiveRun() {
        activeJob?.cancel()
        activeJob = null
        step = Step.IDLE
    }

    private fun startBatchInternal(
        packages: List<String>,
        returnHomeWhenDone: Boolean,
    ): Boolean {
        if (packages.isEmpty()) return false
        if (step != Step.IDLE && activeJob?.isActive == true) {
            Log.d(TAG, "Force-stop batch already in progress; ignoring duplicate trigger")
            return false
        }
        val scope = serviceScope ?: return false

        activeJob = scope.launch {
            try {
                executeBatch(packages, returnHomeWhenDone)
            } finally {
                step = Step.IDLE
                activeJob = null
            }
        }
        return true
    }

    private suspend fun executeBatch(
        packages: List<String>,
        returnHomeWhenDone: Boolean,
    ) {
        val totalStart = System.currentTimeMillis()
        var stoppedCount = 0
        var alreadyStoppedCount = 0
        var timedOutCount = 0
        var previousDisplayedName: String? = null

        for ((index, pkg) in packages.withIndex()) {
            val expectedLabel = resolveAppLabel(pkg)
            if (expectedLabel == null) {
                Log.w(TAG, "Skipping uninstalled or unresolvable package: $pkg")
                alreadyStoppedCount++
                continue
            }

            val outcome = forceStopSingleApp(
                packageName = pkg,
                expectedLabel = expectedLabel,
                previousDisplayedName = previousDisplayedName,
                isFirstApp = index == 0,
            )
            if (!outcome.displayedAppName.isNullOrBlank()) {
                previousDisplayedName = outcome.displayedAppName
            }
            when (outcome.result) {
                SingleResult.STOPPED -> stoppedCount++
                SingleResult.ALREADY_STOPPED -> alreadyStoppedCount++
                SingleResult.TIMED_OUT -> timedOutCount++
            }
        }

        if (returnHomeWhenDone) {
            performGlobalAction(GLOBAL_ACTION_HOME)
        } else {
            performGlobalAction(GLOBAL_ACTION_BACK)
        }

        val elapsed = System.currentTimeMillis() - totalStart
        Log.i(
            TAG,
            "Batch finished in ${elapsed}ms (stopped=$stoppedCount, alreadyStopped=$alreadyStoppedCount, timedOut=$timedOutCount, total=${packages.size})",
        )
    }

    private suspend fun forceStopSingleApp(
        packageName: String,
        expectedLabel: String,
        previousDisplayedName: String?,
        isFirstApp: Boolean,
    ): SingleAppOutcome {
        val appStart = System.currentTimeMillis()
        step = Step.WAITING_APP_INFO

        val intent = Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.fromParts("package", packageName, null),
        ).apply {
            addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_CLEAR_TASK or
                    Intent.FLAG_ACTIVITY_NO_HISTORY or
                    Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS or
                    Intent.FLAG_ACTIVITY_NO_ANIMATION,
            )
        }

        try {
            startActivity(intent)
        } catch (e: Exception) {
            Log.w(TAG, "Failed to open App Info for $packageName", e)
            return SingleAppOutcome(SingleResult.TIMED_OUT, null)
        }

        // Phase 1: Wait for target App Info (`app_name`) and Force Stop (`middle_button`).
        // ColorOS/AOSP Settings initially renders `middle_button` disabled and enables it
        // asynchronously after `ACTION_QUERY_PACKAGE_RESTART` (~30-120ms), so wait a short
        // confirmation window before concluding an app is already stopped.
        val appInfoDeadline = appStart + APP_INFO_TIMEOUT_MS
        val firstAppLabelFallbackAt = appStart + FIRST_APP_LABEL_FALLBACK_MS
        var clickedForceStop = false
        var matchedDisplayedName: String? = null
        var firstDisabledSeenAt = 0L

        while (System.currentTimeMillis() < appInfoDeadline) {
            clearCache()
            val root = currentSettingsAppInfoRoot()
            if (root != null) {
                val displayedName = readDisplayedAppName(root)
                val now = System.currentTimeMillis()
                val targetReady = ForceStopNodeMatcher.isTargetAppDisplayed(
                    displayedAppName = displayedName,
                    expectedLabel = expectedLabel,
                    previousDisplayedName = previousDisplayedName,
                    isFirstApp = isFirstApp,
                ) || (isFirstApp && !displayedName.isNullOrBlank() && now >= firstAppLabelFallbackAt)

                if (targetReady) {
                    val match = findForceStopButton(root)
                    if (match != null) {
                        match.clickTarget.refresh()
                        val isEnabledNow = match.clickTarget.isEnabled
                        matchedDisplayedName = displayedName
                        if (!isEnabledNow) {
                            if (firstDisabledSeenAt == 0L) {
                                firstDisabledSeenAt = now
                            } else if (now - firstDisabledSeenAt >= DISABLED_CONFIRM_WINDOW_MS) {
                                Log.d(
                                    TAG,
                                    "$packageName already stopped in ${now - appStart}ms (displayed=$displayedName)",
                                )
                                return SingleAppOutcome(SingleResult.ALREADY_STOPPED, displayedName)
                            }
                        } else {
                            firstDisabledSeenAt = 0L
                            if (match.clickTarget.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                                clickedForceStop = true
                                break
                            }
                        }
                    }
                }
            }
            delay(POLL_INTERVAL_MS)
        }

        if (!clickedForceStop) {
            Log.w(TAG, "Timed out waiting for Force Stop button on $packageName")
            return SingleAppOutcome(SingleResult.TIMED_OUT, matchedDisplayedName)
        }

        // Phase 2: Wait for confirmation popup (`android:id/button1` = "Force stop") and click it.
        step = Step.WAITING_CONFIRM_DIALOG
        val dialogDeadline = System.currentTimeMillis() + CONFIRM_DIALOG_TIMEOUT_MS
        var clickedConfirm = false
        while (System.currentTimeMillis() < dialogDeadline) {
            clearCache()
            val confirmButton = findConfirmationButton()
            if (confirmButton != null && confirmButton.isEnabled) {
                if (confirmButton.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                    clickedConfirm = true
                    break
                }
            }
            delay(POLL_INTERVAL_MS)
        }

        if (!clickedConfirm) {
            Log.w(TAG, "Timed out waiting for confirmation dialog on $packageName")
            return SingleAppOutcome(SingleResult.TIMED_OUT, matchedDisplayedName)
        }

        // Phase 3: Wait until the dialog dismisses and the Force Stop button disables.
        step = Step.WAITING_STOP_APPLIED
        val settleDeadline = System.currentTimeMillis() + POST_CONFIRM_SETTLE_MAX_MS
        while (System.currentTimeMillis() < settleDeadline) {
            clearCache()
            val active = rootInActiveWindow
            if (active != null &&
                active.packageName?.toString() == ForceStopNodeMatcher.SETTINGS_PACKAGE &&
                !isConfirmationDialogRoot(active)
            ) {
                val match = findForceStopButton(active)
                if (match != null) {
                    match.clickTarget.refresh()
                    if (!match.clickTarget.isEnabled) {
                        Log.d(
                            TAG,
                            "Force stopped $packageName in ${System.currentTimeMillis() - appStart}ms",
                        )
                        return SingleAppOutcome(SingleResult.STOPPED, matchedDisplayedName)
                    }
                }
            }
            delay(POLL_INTERVAL_MS)
        }

        Log.d(
            TAG,
            "Force stop confirmed for $packageName in ${System.currentTimeMillis() - appStart}ms (settle cap)",
        )
        return SingleAppOutcome(SingleResult.STOPPED, matchedDisplayedName)
    }

    private fun resolveAppLabel(packageName: String): String? = runCatching {
        val appInfo = packageManager.getApplicationInfo(
            packageName,
            PackageManager.ApplicationInfoFlags.of(0L),
        )
        packageManager.getApplicationLabel(appInfo).toString().trim().ifEmpty { packageName }
    }.getOrNull()

    private fun currentSettingsAppInfoRoot(): AccessibilityNodeInfo? {
        val active = rootInActiveWindow
        if (active != null &&
            active.packageName?.toString() == ForceStopNodeMatcher.SETTINGS_PACKAGE &&
            !isConfirmationDialogRoot(active)
        ) {
            return active
        }
        val allWindows = windows ?: return null
        for (window in allWindows) {
            val root = window.root ?: continue
            if (root.packageName?.toString() == ForceStopNodeMatcher.SETTINGS_PACKAGE &&
                !isConfirmationDialogRoot(root)
            ) {
                return root
            }
        }
        return null
    }

    private fun readDisplayedAppName(root: AccessibilityNodeInfo): String? {
        val nodes = root.findAccessibilityNodeInfosByViewId(ForceStopNodeMatcher.APP_NAME_VIEW_ID)
        return nodes.firstOrNull()?.text?.toString()?.trim()?.takeIf { it.isNotEmpty() }
    }

    private fun findForceStopButton(root: AccessibilityNodeInfo): ForceStopButtonMatch? {
        // O(1) view-ID lookup (on ColorOS 17, Force Stop is always `middle_button`).
        for (viewId in ForceStopNodeMatcher.FORCE_STOP_VIEW_IDS) {
            val nodes = root.findAccessibilityNodeInfosByViewId(viewId)
            for (node in nodes) {
                val labelMatches = ForceStopNodeMatcher.isExplicitForceStopId(viewId) ||
                    ForceStopNodeMatcher.isForceStopLabel(node.text) ||
                    ForceStopNodeMatcher.isForceStopLabel(node.contentDescription)
                if (!labelMatches) continue

                val clickable = findClickableSelfOrAncestor(node) ?: continue
                return ForceStopButtonMatch(
                    clickTarget = clickable,
                    isEnabled = node.isEnabled && clickable.isEnabled,
                )
            }
        }

        // Fallback text search.
        val textMatches = root.findAccessibilityNodeInfosByText("Force stop")
        for (node in textMatches) {
            if (!ForceStopNodeMatcher.isForceStopLabel(node.text) &&
                !ForceStopNodeMatcher.isForceStopLabel(node.contentDescription)
            ) {
                continue
            }
            val clickable = findClickableSelfOrAncestor(node) ?: continue
            return ForceStopButtonMatch(
                clickTarget = clickable,
                isEnabled = node.isEnabled && clickable.isEnabled,
            )
        }
        return null
    }

    private fun findConfirmationButton(): AccessibilityNodeInfo? {
        val active = rootInActiveWindow
        if (active != null &&
            active.packageName?.toString() == ForceStopNodeMatcher.SETTINGS_PACKAGE &&
            isConfirmationDialogRoot(active)
        ) {
            extractConfirmButton(active)?.let { return it }
        }

        val allWindows = windows ?: return null
        for (window in allWindows) {
            val root = window.root ?: continue
            if (root.packageName?.toString() != ForceStopNodeMatcher.SETTINGS_PACKAGE) continue
            if (!isConfirmationDialogRoot(root)) continue
            extractConfirmButton(root)?.let { return it }
        }
        return null
    }

    private fun extractConfirmButton(dialogRoot: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        for (viewId in ForceStopNodeMatcher.CONFIRM_DIALOG_VIEW_IDS) {
            val nodes = dialogRoot.findAccessibilityNodeInfosByViewId(viewId)
            for (node in nodes) {
                val clickable = findClickableSelfOrAncestor(node) ?: continue
                if (clickable.isEnabled && ForceStopNodeMatcher.isConfirmLabel(node.text)) {
                    return clickable
                }
            }
        }

        for (query in listOf("Force stop", "OK")) {
            val nodes = dialogRoot.findAccessibilityNodeInfosByText(query)
            for (node in nodes) {
                if (!ForceStopNodeMatcher.isConfirmLabel(node.text) &&
                    !ForceStopNodeMatcher.isConfirmLabel(node.contentDescription)
                ) {
                    continue
                }
                val clickable = findClickableSelfOrAncestor(node) ?: continue
                if (clickable.isEnabled) return clickable
            }
        }
        return null
    }

    private fun isConfirmationDialogRoot(root: AccessibilityNodeInfo): Boolean {
        for (viewId in ForceStopNodeMatcher.CANCEL_DIALOG_VIEW_IDS) {
            if (root.findAccessibilityNodeInfosByViewId(viewId).isNotEmpty()) return true
        }
        if (root.findAccessibilityNodeInfosByViewId(ForceStopNodeMatcher.ALERT_TITLE_VIEW_ID).isNotEmpty()) {
            return true
        }
        return false
    }

    private fun findClickableSelfOrAncestor(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        var current: AccessibilityNodeInfo? = node
        repeat(4) {
            val candidate = current ?: return null
            if (candidate.isClickable) return candidate
            current = candidate.parent
        }
        return null
    }

    companion object {
        private const val TAG = "UsyStopService"
        private const val POLL_INTERVAL_MS = 12L
        private const val APP_INFO_TIMEOUT_MS = 1500L
        private const val FIRST_APP_LABEL_FALLBACK_MS = 200L
        private const val DISABLED_CONFIRM_WINDOW_MS = 450L
        private const val CONFIRM_DIALOG_TIMEOUT_MS = 1200L
        private const val POST_CONFIRM_SETTLE_MAX_MS = 350L

        @Volatile
        private var instance: ForceStopAccessibilityService? = null

        val isConnected: Boolean
            get() = instance != null

        fun startForceStopBatch(
            packages: List<String>,
            returnHomeWhenDone: Boolean,
        ): Boolean {
            val service = instance ?: return false
            return service.startBatchInternal(packages, returnHomeWhenDone)
        }
    }
}
