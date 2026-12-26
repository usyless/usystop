package uk.usyless.usystop.system

import android.accessibilityservice.AccessibilityServiceInfo
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.view.accessibility.AccessibilityManager
import uk.usyless.usystop.service.ForceStopAccessibilityService
import java.io.BufferedReader
import java.io.InputStreamReader

data class SetupStatus(
    val hasAccessibility: Boolean,
    val deviceSummary: String,
)

object SetupChecker {

    fun check(context: Context): SetupStatus = SetupStatus(
        hasAccessibility = isAccessibilityServiceEnabled(context),
        deviceSummary = deviceSummary(),
    )

    fun isAccessibilityServiceEnabled(context: Context): Boolean {
        val am = context.getSystemService(AccessibilityManager::class.java) ?: return false
        val expected = ComponentName(context, ForceStopAccessibilityService::class.java)
        val enabledServices = am.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK)
        if (enabledServices.any {
                it.resolveInfo?.serviceInfo?.let { si ->
                    si.packageName == expected.packageName && si.name == expected.className
                } == true
            }
        ) {
            return true
        }
        val flat = Settings.Secure.getString(
            context.contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
        ) ?: return false
        return flat.split(':').any { ComponentName.unflattenFromString(it) == expected }
    }

    fun deviceSummary(): String {
        val market = getProp("ro.vendor.oplus.market.name")
            .ifEmpty { getProp("ro.product.marketname") }
            .ifEmpty { "${Build.MANUFACTURER} ${Build.MODEL}" }
        val colorOs = getProp("ro.build.version.oplusrom.display")
            .ifEmpty { getProp("ro.build.version.oplusrom") }
        val osSuffix = if (colorOs.isNotEmpty()) " · ColorOS $colorOs" else ""
        return "$market · Android ${Build.VERSION.RELEASE}$osSuffix"
    }

    private fun getProp(name: String): String = runCatching {
        val process = ProcessBuilder("getprop", name).start()
        BufferedReader(InputStreamReader(process.inputStream)).use { it.readLine()?.trim().orEmpty() }
    }.getOrDefault("")

    fun accessibilitySettingsIntent(): Intent =
        Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    fun appDetailsIntent(context: Context): Intent =
        Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.fromParts("package", context.packageName, null),
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
}
