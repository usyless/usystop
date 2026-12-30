package uk.usyless.usystop.system

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import uk.usyless.usystop.service.ForceStopNodeMatcher

data class LaunchableApp(
    val packageName: String,
    val label: String,
    val isSystemApp: Boolean,
)

object InstalledAppsRepository {

    suspend fun loadLaunchableApps(context: Context): List<LaunchableApp> =
        withContext(Dispatchers.IO) {
            val pm = context.packageManager
            val selfPackage = context.packageName
            val launcherIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            val resolveInfos = pm.queryIntentActivities(
                launcherIntent,
                PackageManager.ResolveInfoFlags.of(0L),
            )

            val byPackage = LinkedHashMap<String, LaunchableApp>(resolveInfos.size)
            for (info in resolveInfos) {
                val appInfo = info.activityInfo?.applicationInfo ?: continue
                val pkg = appInfo.packageName ?: continue
                if (pkg == selfPackage ||
                    pkg == ForceStopNodeMatcher.SETTINGS_PACKAGE ||
                    byPackage.containsKey(pkg)
                ) {
                    continue
                }

                val label = info.loadLabel(pm).toString().trim()
                    .ifEmpty { appInfo.loadLabel(pm).toString().trim() }
                    .ifEmpty { pkg }
                val isSystem = (appInfo.flags and ApplicationInfo.FLAG_SYSTEM) != 0 &&
                    (appInfo.flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) == 0

                byPackage[pkg] = LaunchableApp(
                    packageName = pkg,
                    label = label,
                    isSystemApp = isSystem,
                )
            }

            byPackage.values.sortedWith(
                compareBy<LaunchableApp> { it.label.lowercase() }
                    .thenBy { it.packageName },
            )
        }

    /**
     * Checks whether [packageName] is still installed (including disabled or archived apps)
     * so temporarily disabled/frozen apps aren't silently pruned from the saved selection.
     */
    fun isPackageInstalled(context: Context, packageName: String): Boolean = runCatching {
        context.packageManager.getApplicationInfo(
            packageName,
            PackageManager.ApplicationInfoFlags.of(PackageManager.MATCH_ARCHIVED_PACKAGES),
        )
        true
    }.getOrDefault(false)
}
