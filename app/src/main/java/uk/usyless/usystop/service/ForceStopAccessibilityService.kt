package uk.usyless.usystop.service

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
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
 * - Active O(1) view-ID polling runs ONLY during a user-triggered force-stop batch on a worker
 *   dispatcher (keeping `:service`'s main thread free) and exits completely the moment the batch
 *   finishes.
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
        val node: AccessibilityNodeInfo,
        val clickTarget: AccessibilityNodeInfo,
    ) {
        fun refreshAndCheckEnabled(): Boolean {
            clickTarget.refresh()
            if (node !== clickTarget) {
                node.refresh()
                return node.isEnabled && clickTarget.isEnabled
            }
            return clickTarget.isEnabled
        }
    }

    private data class SingleAppOutcome(
        val result: SingleResult,
        val displayedAppName: String?,
        val launchedSettings: Boolean,
    )

    private enum class SingleResult {
        STOPPED,
        ALREADY_STOPPED,
        TIMED_OUT,
    }

    private val batchLock = Any()
    private var serviceScope: CoroutineScope? = null
    private var activeJob: Job? = null

    @Volatile
    private var step: Step = Step.IDLE

    override fun onServiceConnected() {
        super.onServiceConnected()
        synchronized(batchLock) {
            activeJob?.cancel()
            activeJob = null
            step = Step.IDLE
            serviceScope?.cancel()
            serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            instance = this
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (step == Step.IDLE) return
        // accessibilityEventTypes is unset in XML; active batches inspect windows directly.
    }

    override fun onInterrupt() {
        cancelActiveRun()
    }

    override fun onUnbind(intent: Intent?): Boolean {
        teardownService()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        teardownService()
        super.onDestroy()
    }

    private fun teardownService() {
        synchronized(batchLock) {
            activeJob?.cancel()
            activeJob = null
            step = Step.IDLE
            serviceScope?.cancel()
            serviceScope = null
            if (instance === this) {
                instance = null
            }
        }
    }

    private fun cancelActiveRun() {
        synchronized(batchLock) {
            activeJob?.cancel()
            activeJob = null
            step = Step.IDLE
        }
    }

    private fun startBatchInternal(
        packages: List<String>,
        returnHomeWhenDone: Boolean,
    ): Boolean {
        val sanitized = packages.filter {
            it.isNotBlank() && it != packageName && it != ForceStopNodeMatcher.SETTINGS_PACKAGE
        }
        if (sanitized.isEmpty()) return false

        val jobToStart: Job
        synchronized(batchLock) {
            if (activeJob?.isActive == true) {
                Log.d(TAG, "Force-stop batch already in progress; ignoring duplicate trigger")
                return false
            }
            val scope = serviceScope ?: return false
            step = Step.WAITING_APP_INFO

            lateinit var launchedJob: Job
            launchedJob = scope.launch(start = CoroutineStart.LAZY) {
                try {
                    executeBatch(sanitized, returnHomeWhenDone)
                } finally {
                    synchronized(batchLock) {
                        if (activeJob === launchedJob) {
                            step = Step.IDLE
                            activeJob = null
                        }
                    }
                }
            }
            activeJob = launchedJob
            jobToStart = launchedJob
        }
        jobToStart.start()
        return true
    }

    private suspend fun executeBatch(
        packages: List<String>,
        returnHomeWhenDone: Boolean,
    ) {
        val totalStart = SystemClock.elapsedRealtime()
        var stoppedCount = 0
        var alreadyStoppedCount = 0
        var timedOutCount = 0
        var openedSettingsCount = 0

        // Capture any App Info page already open in Settings before we launch app #1 so the
        // first-app label fallback can never accidentally force-stop an unrelated app.
        clearCache()
        val initialDisplayedName = currentSettingsAppInfoRoot()?.let(::readDisplayedAppName)
        var previousDisplayedName: String? = null
        val staleTimedOutNames = HashSet<String>()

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
                initialDisplayedName = if (index == 0) initialDisplayedName else null,
                excludedNames = staleTimedOutNames,
                isFirstApp = index == 0,
            )
            if (outcome.launchedSettings) {
                openedSettingsCount++
            }
            if (!outcome.displayedAppName.isNullOrBlank()) {
                previousDisplayedName = outcome.displayedAppName
            }
            when (outcome.result) {
                SingleResult.STOPPED -> {
                    stoppedCount++
                    staleTimedOutNames.remove(expectedLabel)
                }
                SingleResult.ALREADY_STOPPED -> {
                    alreadyStoppedCount++
                    staleTimedOutNames.remove(expectedLabel)
                }
                SingleResult.TIMED_OUT -> {
                    timedOutCount++
                    staleTimedOutNames.add(expectedLabel)
                }
            }
        }

        if (returnHomeWhenDone) {
            performGlobalAction(GLOBAL_ACTION_HOME)
        } else if (openedSettingsCount > 0) {
            exitSettingsToCaller()
        }

        val elapsed = SystemClock.elapsedRealtime() - totalStart
        Log.i(
            TAG,
            "Batch finished in ${elapsed}ms (stopped=$stoppedCount, alreadyStopped=$alreadyStoppedCount, timedOut=$timedOutCount, total=${packages.size})",
        )
    }

    private suspend fun exitSettingsToCaller() {
        clearCache()
        val active = rootInActiveWindow
        if (active?.packageName?.toString() != ForceStopNodeMatcher.SETTINGS_PACKAGE) {
            return
        }
        val wasDialog = isConfirmationDialogRoot(active)
        performGlobalAction(GLOBAL_ACTION_BACK)
        if (!wasDialog) return

        // If a confirmation dialog was still open on timeout, one BACK only dismissed the dialog.
        delay(DIALOG_DISMISS_BACK_DELAY_MS)
        clearCache()
        if (rootInActiveWindow?.packageName?.toString() == ForceStopNodeMatcher.SETTINGS_PACKAGE) {
            performGlobalAction(GLOBAL_ACTION_BACK)
        }
    }

    private suspend fun forceStopSingleApp(
        packageName: String,
        expectedLabel: String,
        previousDisplayedName: String?,
        initialDisplayedName: String?,
        excludedNames: Set<String>,
        isFirstApp: Boolean,
    ): SingleAppOutcome {
        val appStart = SystemClock.elapsedRealtime()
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
            return SingleAppOutcome(SingleResult.TIMED_OUT, null, launchedSettings = false)
        }

        // If two consecutive queued apps share the exact same display label (e.g., cloned apps),
        // wait briefly after startActivity so we don't inspect the previous app's stale screen.
        val sameLabelAsPrevious = !isFirstApp &&
            !previousDisplayedName.isNullOrBlank() &&
            expectedLabel.equals(previousDisplayedName.trim(), ignoreCase = true)
        if (sameLabelAsPrevious) {
            delay(SAME_LABEL_TRANSITION_DELAY_MS)
        }

        // Phase 1: Wait for target App Info (`app_name`) and Force Stop (`middle_button`).
        // ColorOS/AOSP Settings initially renders `middle_button` disabled and enables it
        // asynchronously after `ACTION_QUERY_PACKAGE_RESTART` (~30-120ms), so wait a short
        // confirmation window before concluding an app is already stopped.
        val appInfoDeadline = appStart + APP_INFO_TIMEOUT_MS
        val maxDisabledExtendDeadline = appInfoDeadline + DISABLED_CONFIRM_WINDOW_MS
        val firstAppLabelFallbackAt = appStart + FIRST_APP_LABEL_FALLBACK_MS
        var clickedForceStop = false
        var matchedDisplayedName: String? = null
        var firstDisabledSeenAt = 0L
        var lastDisabledDisplayedName: String? = null

        while (true) {
            val now = SystemClock.elapsedRealtime()
            val withinBaseDeadline = now < appInfoDeadline
            val confirmingDisabled = firstDisabledSeenAt != 0L &&
                now < maxDisabledExtendDeadline &&
                now - firstDisabledSeenAt < DISABLED_CONFIRM_WINDOW_MS
            if (!withinBaseDeadline && !confirmingDisabled) {
                break
            }

            clearCache()
            val root = currentSettingsAppInfoRoot()
            if (root != null) {
                val displayedName = readDisplayedAppName(root)
                val targetReady = ForceStopNodeMatcher.isTargetAppDisplayed(
                    displayedAppName = displayedName,
                    expectedLabel = expectedLabel,
                    previousDisplayedName = previousDisplayedName,
                    isFirstApp = isFirstApp,
                    excludedNames = excludedNames,
                ) || (
                    isFirstApp &&
                        now >= firstAppLabelFallbackAt &&
                        ForceStopNodeMatcher.isFirstAppFallbackAcceptable(
                            displayedAppName = displayedName,
                            initialDisplayedName = initialDisplayedName,
                        )
                    )

                if (targetReady) {
                    val match = findForceStopButton(root)
                    if (match != null) {
                        val isEnabledNow = match.refreshAndCheckEnabled()
                        matchedDisplayedName = displayedName
                        if (!isEnabledNow) {
                            if (firstDisabledSeenAt == 0L || displayedName != lastDisabledDisplayedName) {
                                firstDisabledSeenAt = now
                                lastDisabledDisplayedName = displayedName
                            } else if (now - firstDisabledSeenAt >= DISABLED_CONFIRM_WINDOW_MS) {
                                Log.d(
                                    TAG,
                                    "$packageName already stopped in ${now - appStart}ms (displayed=$displayedName)",
                                )
                                return SingleAppOutcome(
                                    result = SingleResult.ALREADY_STOPPED,
                                    displayedAppName = displayedName,
                                    launchedSettings = true,
                                )
                            }
                        } else {
                            firstDisabledSeenAt = 0L
                            lastDisabledDisplayedName = null
                            if (match.clickTarget.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                                clickedForceStop = true
                                break
                            }
                        }
                    } else {
                        firstDisabledSeenAt = 0L
                        lastDisabledDisplayedName = null
                    }
                } else {
                    firstDisabledSeenAt = 0L
                    lastDisabledDisplayedName = null
                }
            } else {
                firstDisabledSeenAt = 0L
                lastDisabledDisplayedName = null
            }
            delay(POLL_INTERVAL_MS)
        }

        if (!clickedForceStop) {
            if (firstDisabledSeenAt != 0L &&
                SystemClock.elapsedRealtime() - firstDisabledSeenAt >= DISABLED_CONFIRM_WINDOW_MS
            ) {
                Log.d(
                    TAG,
                    "$packageName already stopped in ${SystemClock.elapsedRealtime() - appStart}ms (displayed=$matchedDisplayedName)",
                )
                return SingleAppOutcome(
                    result = SingleResult.ALREADY_STOPPED,
                    displayedAppName = matchedDisplayedName,
                    launchedSettings = true,
                )
            }
            Log.w(TAG, "Timed out waiting for Force Stop button on $packageName")
            return SingleAppOutcome(
                result = SingleResult.TIMED_OUT,
                displayedAppName = matchedDisplayedName,
                launchedSettings = true,
            )
        }

        // Phase 2: Wait for confirmation popup (`android:id/button1` = "Force stop") and click it.
        step = Step.WAITING_CONFIRM_DIALOG
        val dialogDeadline = SystemClock.elapsedRealtime() + CONFIRM_DIALOG_TIMEOUT_MS
        var clickedConfirm = false
        while (SystemClock.elapsedRealtime() < dialogDeadline) {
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
            return SingleAppOutcome(
                result = SingleResult.TIMED_OUT,
                displayedAppName = matchedDisplayedName,
                launchedSettings = true,
            )
        }

        // Phase 3: Wait until the dialog dismisses and the Force Stop button disables.
        step = Step.WAITING_STOP_APPLIED
        val settleDeadline = SystemClock.elapsedRealtime() + POST_CONFIRM_SETTLE_MAX_MS
        while (SystemClock.elapsedRealtime() < settleDeadline) {
            clearCache()
            val appInfoRoot = currentSettingsAppInfoRoot()
            if (appInfoRoot != null) {
                val match = findForceStopButton(appInfoRoot)
                if (match != null && !match.refreshAndCheckEnabled()) {
                    Log.d(
                        TAG,
                        "Force stopped $packageName in ${SystemClock.elapsedRealtime() - appStart}ms",
                    )
                    return SingleAppOutcome(
                        result = SingleResult.STOPPED,
                        displayedAppName = matchedDisplayedName,
                        launchedSettings = true,
                    )
                }
            }
            delay(POLL_INTERVAL_MS)
        }

        Log.d(
            TAG,
            "Force stop confirmed for $packageName in ${SystemClock.elapsedRealtime() - appStart}ms (settle cap)",
        )
        return SingleAppOutcome(
            result = SingleResult.STOPPED,
            displayedAppName = matchedDisplayedName,
            launchedSettings = true,
        )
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
                    node = node,
                    clickTarget = clickable,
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
                node = node,
                clickTarget = clickable,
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
                val labelMatches = ForceStopNodeMatcher.isConfirmLabel(node.text) ||
                    ForceStopNodeMatcher.isConfirmLabel(node.contentDescription)
                if (node.isEnabled && clickable.isEnabled && labelMatches) {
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
                if (node.isEnabled && clickable.isEnabled) return clickable
            }
        }
        return null
    }

    private fun isConfirmationDialogRoot(root: AccessibilityNodeInfo): Boolean {
        for (viewId in ForceStopNodeMatcher.CANCEL_DIALOG_VIEW_IDS) {
            val nodes = root.findAccessibilityNodeInfosByViewId(viewId)
            if (nodes.any {
                    it.text.isNullOrBlank() ||
                        ForceStopNodeMatcher.isCancelLabel(it.text) ||
                        ForceStopNodeMatcher.isCancelLabel(it.contentDescription)
                }
            ) {
                return true
            }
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
        private const val FIRST_APP_LABEL_FALLBACK_MS = 450L
        private const val SAME_LABEL_TRANSITION_DELAY_MS = 150L
        private const val DISABLED_CONFIRM_WINDOW_MS = 450L
        private const val CONFIRM_DIALOG_TIMEOUT_MS = 1200L
        private const val POST_CONFIRM_SETTLE_MAX_MS = 350L
        private const val DIALOG_DISMISS_BACK_DELAY_MS = 120L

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
