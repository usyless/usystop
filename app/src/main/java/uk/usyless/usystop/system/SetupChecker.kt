package uk.usyless.usystop.system

import android.accessibilityservice.AccessibilityServiceInfo
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.view.accessibility.AccessibilityManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import uk.usyless.usystop.service.ForceStopAccessibilityService
import java.io.BufferedReader
import java.io.InputStreamReader

data class SetupStatus(
    val hasAccessibility: Boolean,
    val isAccessibilityStuck: Boolean = false,
    val deviceSummary: String,
)

object SetupChecker {

    @Volatile
    private var cachedDeviceSummary: String? = null

    fun quickDeviceSummary(): String =
        cachedDeviceSummary ?: "${Build.MANUFACTURER} ${Build.MODEL} · Android ${Build.VERSION.RELEASE}"

    fun checkFast(context: Context): SetupStatus {
        val bound = isAccessibilityServiceBound(context)
        val stuck = !bound && isListedInSecureSettings(context)
        return SetupStatus(
            hasAccessibility = bound,
            isAccessibilityStuck = stuck,
            deviceSummary = quickDeviceSummary(),
        )
    }

    suspend fun loadDeviceSummary(): String {
        cachedDeviceSummary?.let { return it }
        return withContext(Dispatchers.IO) {
            cachedDeviceSummary ?: computeDeviceSummary().also { cachedDeviceSummary = it }
        }
    }

    fun isAccessibilityServiceBound(context: Context): Boolean {
        val am = context.getSystemService(AccessibilityManager::class.java) ?: return false
        val expected = ComponentName(context, ForceStopAccessibilityService::class.java)
        val enabledServices = am.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK)
        return enabledServices.any {
            it.resolveInfo?.serviceInfo?.let { si ->
                si.packageName == expected.packageName && si.name == expected.className
            } == true
        }
    }

    fun isListedInSecureSettings(context: Context): Boolean {
        val expected = ComponentName(context, ForceStopAccessibilityService::class.java)
        val flat = Settings.Secure.getString(
            context.contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
        ) ?: return false
        return flat.split(':').any { ComponentName.unflattenFromString(it) == expected }
    }

    private fun computeDeviceSummary(): String {
        val market = getProp("ro.vendor.oplus.market.name")
            .ifEmpty { getProp("ro.product.marketname") }
            .ifEmpty { "${Build.MANUFACTURER} ${Build.MODEL}" }
        val colorOs = getProp("ro.build.version.oplusrom.display")
            .ifEmpty { getProp("ro.build.version.oplusrom") }
        val osSuffix = if (colorOs.isNotEmpty()) " · ColorOS $colorOs" else ""
        return "$market · Android ${Build.VERSION.RELEASE}$osSuffix"
    }

    private fun getProp(name: String): String = runCatching {
        val process = ProcessBuilder("getprop", name)
            .redirectErrorStream(true)
            .start()
        try {
            process.outputStream.close()
            BufferedReader(InputStreamReader(process.inputStream)).use {
                it.readLine()?.trim().orEmpty()
            }
        } finally {
            process.destroy()
        }
    }.getOrDefault("")

    fun accessibilitySettingsIntent(): Intent =
        Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    fun appDetailsIntent(context: Context): Intent =
        Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.fromParts("package", context.packageName, null),
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
}
