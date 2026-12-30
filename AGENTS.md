# AGENTS.md — UsyStop

## Project Goal & Core Principles

**UsyStop** (`uk.usyless.usystop`) is a dedicated, ultra-efficient Android 17 utility built for the **OPPO Find X9 Pro** (ColorOS 17) that lets you maintain a list of apps inside its single-screen Material 3 Expressive UI and force-stop them on demand via a single long-press launcher shortcut — with **zero Android permissions**, **zero background execution**, and **zero subscribed accessibility events**.

When modifying or extending this codebase, strictly follow these principles:

1. **Android 17–Only & Modern Stack — Zero Legacy / Deprecated Code**
   - `minSdk = 37`, `targetSdk = 37`, `compileSdk = 37.2`, `buildToolsVersion = "37.0.0"`.
   - Use **Kotlin** with **AGP 9 built-in Kotlin** (do **not** apply `org.jetbrains.kotlin.android`; only apply `com.android.application` and `org.jetbrains.kotlin.plugin.compose`).
   - Always use the **latest stable official Jetpack / AndroidX / Compose BOM / Material 3 Expressive** libraries (`MaterialExpressiveTheme`, `MotionScheme.expressive()`, dynamic wallpaper colors).
   - Keep builds at **zero compiler warnings and zero deprecation warnings** (note Kotlin 2.5's stricter return-value checks).
   - Avoid bloated dependencies (no `material-icons-extended`, no DataStore/Room/DI frameworks; use lean vector XML drawables in `res/drawable/` and atomic plain-text file storage in `SelectedAppsStore.kt`).

2. **Zero Background Execution & Process Isolation**
   - Hold **no wake locks**, register **no BroadcastReceivers** (no `BOOT_COMPLETED`), start **no foreground services**, schedule **no WorkManager/AlarmManager jobs**, and keep idle CPU at **`0.0%`**.
   - **Process isolation (`android:process=":service"`)**:
     - `ForceStopAccessibilityService` and `ForceStopShortcutActivity` run inside `android:process=":service"`, completely isolated from the Compose UI (`MainActivity`).
     - Triggering the long-press launcher shortcut (`res/xml/shortcuts.xml`) launches `ForceStopShortcutActivity` (`Theme.UsyStop.NoDisplay`, `excludeFromRecents="true"`, `noHistory="true"`, `exported="false"`), starts the batch inside `:service`, and immediately calls `finishAndRemoveTask()` — the main Compose UI process is never even spawned.
     - `SelectedAppsStore` persists the selected package list atomically to `files/selected_packages.txt` (temp file + `renameTo`), making cross-process reads/writes instant (`< 0.2 ms`) and safe with zero extra dependencies.

3. **Zero Unnecessary Permissions & Minimal Accessibility Footprint**
   - **Zero `<uses-permission>` declarations** in `AndroidManifest.xml`.
   - Never add `INTERNET`, `QUERY_ALL_PACKAGES`, `SYSTEM_ALERT_WINDOW`, `FOREGROUND_SERVICE`, or `POST_NOTIFICATIONS`.
   - Package discovery uses a narrow `<queries>` block (`ACTION_MAIN` + `CATEGORY_LAUNCHER`) so `PackageManager.queryIntentActivities()` lists all launchable apps without `QUERY_ALL_PACKAGES`.
   - `ForceStopAccessibilityService` (`res/xml/accessibility_service_config.xml`) must keep:
     - `android:accessibilityEventTypes` **unset** (`eventTypes=` in `dumpsys accessibility` → zero events delivered when idle).
     - `android:canPerformGestures="false"` and `android:canTakeScreenshot="false"`.
     - Only `android:canRetrieveWindowContent="true"` + `flagRetrieveInteractiveWindows`.
     - Defensive `if (step == Step.IDLE) return` guard inside `onAccessibilityEvent`.
   - Never read or commit `local.properties`, `release.keystore`, `*.jks`, or `AGENTS.local.md`.
   - Verify permissions with `aapt2 dump permissions` after manifest or dependency changes (only AndroidX's auto-merged `DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION` may appear).

---

## Verified OPPO Find X9 Pro (ColorOS 17 / Android 17) Architecture Notes

Empirically verified via live ADB UI dumps and end-to-end tests on `CPH2791` (ColorOS 17.0.1 / Android 17):

- **App Info Activity**: `Settings.ACTION_APPLICATION_DETAILS_SETTINGS` resolves to `com.android.settings/.applications.InstalledAppDetails` (`targetActivity=InstalledAppDetailsTop`).
- **Animation-Free Hopping**: Launching `ACTION_APPLICATION_DETAILS_SETTINGS` with `FLAG_ACTIVITY_NEW_TASK | FLAG_ACTIVITY_CLEAR_TASK | FLAG_ACTIVITY_NO_HISTORY | FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS | FLAG_ACTIVITY_NO_ANIMATION` removes transition animations between apps and avoids leaving Settings in Recent Apps.
- **Exact O(1) View IDs on ColorOS 17**:
  - Displayed app header: `com.android.settings:id/app_name` (`TextView`).
  - Control row (`com.android.settings:id/control_buttons_panel`):
    - System apps (2 buttons): `middle_button` (`"Force stop"`), `right_button` (`"Disable"`).
    - User-installed apps (3 buttons): `recover_button` (`"Archive"`), `middle_button` (`"Force stop"`), `right_button` (`"Uninstall"`).
    - Force Stop is consistently `com.android.settings:id/middle_button`, always verified against `ForceStopNodeMatcher.isForceStopLabel(...)` so Archive/Uninstall can never be clicked.
  - Confirmation popup (`com.android.settings:id/parentPanel`):
    - Title: `com.android.settings:id/alertTitle` (`"If you force stop an app, it may misbehave."`).
    - Cancel: `android:id/button2` (`"Cancel"`).
    - Confirm: `android:id/button1` (`"Force stop"`).
- **Verified Zero-Event Accessibility Cache & Async Enable Quirks**:
  - **Stale `AccessibilityCache` with `eventTypes=0`**: Because `accessibilityEventTypes` is unset, `AccessibilityInteractionClient` does not receive content-change events to invalidate its local node cache. Active polling loops in `ForceStopAccessibilityService` **must** call `clearCache()` and `node.refresh()` to observe live `View.isEnabled()` transitions.
  - **Async `ACTION_QUERY_PACKAGE_RESTART` enable delay**: `InstalledAppDetails` initially renders `middle_button` with `enabled=false` and flips it to `enabled=true` asynchronously once `ACTION_QUERY_PACKAGE_RESTART` finishes (especially during rapid back-to-back force stops). Wait `DISABLED_CONFIRM_WINDOW_MS` (`450 ms`) before declaring a package already stopped; when `isEnabled` is `true`, click immediately (`0 ms` extra delay).
  - **Verified performance**: 4 running apps (2 system + 2 user apps with Archive) force-stopped back-to-back in **~1.0 s total** (`~230–280 ms` per app).

---

## Build, Test & Verification Commands

*(Check `AGENTS.local.md` if present for machine-specific SDK/ADB paths.)*

### Toolchain Requirements
- **JDK 25** (compiles with Java 21 source/target compatibility)
- **Android SDK**: `platform-tools`, `build-tools;37.0.0`, `platforms;android-37.2`
- **Gradle 9.9.4** (included via `./gradlew`)

### Gradle Tasks
```bash
# Run unit tests (AGP 9 uses testDebugUnitTest)
./gradlew testDebugUnitTest

# Build minified release APK -> release/UsyStop-v<version>-<code>-release.apk
./gradlew collectReleaseArtifacts

# Full clean verification
./gradlew clean testDebugUnitTest collectReleaseArtifacts

# Verify APK declares zero Android system permissions
"$ANDROID_HOME/build-tools/37.0.0/aapt2" dump permissions release/UsyStop-*-release.apk

# Stop Gradle daemons when finished
./gradlew --stop
```

### ADB Device Commands
```bash
# Install release APK preserving data
adb install -r release/UsyStop-v1.0.0-1-release.apk

# Launch UI
adb shell am start -n uk.usyless.usystop/.ui.MainActivity

# Verify AccessibilityService has zero subscribed events (eventTypes= empty)
adb shell dumpsys accessibility | grep -A 3 "UsyStop Force Stop"

# Verify static shortcut registration
adb shell dumpsys shortcut | grep -A 15 "uk.usyless.usystop"

# Inspect live force-stop timings
adb logcat -d -v time -s UsyStopService

# Inspect processes (only :service is bound when UI is closed)
adb shell ps -A | grep usystop

# Inspect wake locks (should hold zero active wake locks)
adb shell dumpsys power | grep -i usystop
```

### GitHub Actions CI
- Workflow: `.github/workflows/ci-android.yml`
- Manually triggered (`workflow_dispatch`), intentionally **no Gradle caching**, Zulu JDK 25, installs `platform-tools`, `build-tools;37.0.0`, and `platforms;android-37.2`, runs `./gradlew testDebugUnitTest` and `./gradlew collectReleaseArtifacts`, verifies signing via `apksigner` (never falling back to debug signing), and uploads `apk-release` (when `RELEASE_*` secrets are configured) or `apk-release-unsigned` (`*-release-unsigned.apk`).
