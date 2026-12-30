# UsyStop

> [!IMPORTANT]
> **Notice: This entire application, architecture, and codebase is 100% AI-generated.**

A minimal, Android 17–only, Material 3 Expressive utility for the **OPPO Find X9 Pro** (ColorOS 17) that force-stops a user-defined list of apps in ~250 ms per app using Android's Accessibility Service — with **zero Android permissions**, **zero background execution**, and **zero subscribed accessibility events**.

---

## How It Works

1. **Pick your apps once**: Open **UsyStop** to its single-screen Material 3 Expressive picker (dynamic wallpaper colors + expressive motion, matching [UsySnap](../usysnap)) and check the apps you want in your force-stop list. Selections save immediately.
2. **One-tap force stop via app shortcut**: Long-press the **UsyStop** launcher icon and tap **Force stop** (or drag the shortcut directly onto your home screen).
3. **Instant, animation-free batch stop**:
   - Launches an invisible trampoline activity (`ForceStopShortcutActivity`) inside the lightweight `:service` process and immediately removes itself from Recents (`finishAndRemoveTask()`), without even starting the main Compose UI process.
   - Cycles through each queued app's **App Info** page with `FLAG_ACTIVITY_NO_ANIMATION | FLAG_ACTIVITY_NO_HISTORY | FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS`.
   - Locates ColorOS 17's Force Stop button (`com.android.settings:id/middle_button`, working identically on both 2-button system apps and 3-button user apps alongside `Archive` and `Uninstall`) in O(1), confirms the popup (`android:id/button1`), skips apps that are already stopped, and returns straight to your Home screen when done.

---

## Screenshot

<p align="center">
  <img src="assets/usystop.jpg" alt="UsyStop screen" width="260" />
</p>

---

## Key Architecture & Efficiency Principles

- **Zero Android Permissions**: Declares **zero `<uses-permission>` entries** in `AndroidManifest.xml` — no `INTERNET`, no `QUERY_ALL_PACKAGES` (uses narrow `<queries>` for `ACTION_MAIN`/`CATEGORY_LAUNCHER` apps), no `SYSTEM_ALERT_WINDOW`, no `FOREGROUND_SERVICE`, no `POST_NOTIFICATIONS`.
- **Zero Background Activity & Zero Idle Events**:
  - `accessibilityEventTypes` is intentionally unset in `accessibility_service_config.xml` (`eventTypes=` in `dumpsys accessibility`) and `onAccessibilityEvent` is guarded with `if (step == Step.IDLE) return`, keeping idle CPU at **`0.0%`**.
  - No foreground services, no `BroadcastReceiver` (`BOOT_COMPLETED`), no `WorkManager`, no `AlarmManager`, and no wake locks.
  - During an active batch only, `ForceStopAccessibilityService` polls O(1) view IDs with `clearCache()` + `node.refresh()` (bypassing stale `AccessibilityCache` entries when subscribed to zero events) and stops completely the millisecond the batch finishes.
- **Process Isolation (`:service`)**: The Accessibility Service and launcher shortcut trampoline run in `android:process=":service"` (zero Jetpack Compose, zero app icons loaded), communicating with the UI via an atomic UTF-8 file (`files/selected_packages.txt`).

---

## First-Time Setup on OPPO Find X9 Pro (ColorOS 17 / Android 17)

1. **Install the APK** (from GitHub Actions artifact or local build).
2. **Allow restricted settings** (required for sideloaded APKs on Android 13+):
   - Open **UsyStop → App Info** (or *Settings → Apps → App management → UsyStop*) → tap **⋮** (top right) → **Allow restricted settings**.
3. **Enable the Accessibility Service**:
   - Open **Settings → Accessibility → Downloaded apps → UsyStop Force Stop** and turn it on.
4. **Pick your apps** in UsyStop, then **long-press the UsyStop icon → Force stop** whenever you want to stop them all.

---

## Building

### Requirements
- **JDK 25** (compiled for Java 21 bytecode)
- **Android SDK**: `platform-tools`, `build-tools;37.0.0`, `platforms;android-37.2`
- **Gradle 9.9.4** (included via `./gradlew`)

### Local Commands
```bash
# Run unit tests
./gradlew testDebugUnitTest

# Build minified release APK -> release/UsyStop-v1.0.0-1-release.apk
./gradlew collectReleaseArtifacts

# Verify APK permissions (zero Android system permissions)
"$ANDROID_HOME/build-tools/37.0.0/aapt2" dump permissions release/UsyStop-*-release.apk
```

---

## Generating Your Own Release Keystore

Instead of using a generic debug/test signing key, generate your own private PKCS12 keystore so every release APK is signed consistently with your own identity:

1. **Generate the keystore** (requires JDK `keytool`):
   ```bash
   keytool -genkeypair \
     -v \
     -storetype PKCS12 \
     -keystore release.keystore \
     -alias usystop \
     -keyalg RSA \
     -keysize 4096 \
     -validity 10000
   ```
   Choose strong passwords when prompted and back up `release.keystore` securely outside the repository (it is gitignored and must never be committed).

2. **Configure local signing** by creating a gitignored `local.properties` in the project root:
   ```properties
   RELEASE_STORE_FILE=release.keystore
   RELEASE_STORE_PASSWORD=<your-store-password>
   RELEASE_KEY_ALIAS=usystop
   RELEASE_KEY_PASSWORD=<your-key-password>
   ```

3. **Configure GitHub Actions signing** (base64-encode your keystore):
   ```bash
   base64 -w 0 release.keystore
   ```
   Add these four repository secrets under **Settings → Secrets and variables → Actions**:
   - `RELEASE_KEYSTORE_FILE` — the single-line base64 output from above
   - `RELEASE_STORE_PASSWORD` — your keystore password
   - `RELEASE_KEY_ALIAS` — your key alias (e.g. `usystop`)
   - `RELEASE_KEY_PASSWORD` — your key password

### GitHub Actions
Trigger **Actions → Android Release Build → Run workflow** manually to run unit tests and build the signed release APK artifact (`apk-release`). If the signing secrets are not configured, CI outputs an unsigned release APK (`apk-release-unsigned`, `*-release-unsigned.apk`) instead of a debug-signed APK.

---

## License

MIT — see [LICENSE](LICENSE).
