# SD.Next RunPod Android App (`android-app/`)

Browser-independent native Android APK (Kotlin + Jetpack Compose) that manages RunPod GPU pods, boots [deploy-sdnext.sh](../deploy-sdnext.sh) automatically, embeds the SD.Next WebUI directly inside the app, and syncs outputs via WebDAV — with zero terminal commands required on your phone.

## Features

- **Encrypted Vault (`VaultStore`)**: Stores `RUNPOD_API_KEY`, `HF_TOKEN`, `CIVITAI_TOKEN`, `GRADIO_AUTH`, `RCLONE_CONFIG_B64`, and WebDAV credentials using Android Keystore AES-256 (`EncryptedSharedPreferences`).
- **One-Tap RunPod Provisioner (`PodsScreen`)**: Browse live GPUs or auto-select the best GPU for your tier (`16gb`/`24gb`/`48gb`/`80gb`) and model profile (`minimal`/`core`/`flux`/`video`/`full`), then launch, resume, stop, or terminate pods.
- **Embedded SD.Next WebUI (`WebUiScreen`)**:
  - Dedicated Chromium `WebView` independent of external browsers, preserved across tab switches and **Portrait ↔ Landscape** rotations (`configChanges`, no page reload).
  - **Landscape Fullscreen & Desktop View**: Auto-hides nav/system bars in landscape for maximum canvas height, plus a Desktop Chromium User-Agent & viewport scaling toggle for SD.Next's multi-column UI.
  - **Boot Overlay**: Intercepts RunPod `502`/`503` proxy responses during pod startup and polls readiness automatically every 5s.
  - **File Uploads & `blob:`/`data:` Image Saves**: Native file picker for img2img/ControlNet/inpaint + JS bridge saving generated images directly to Android `Pictures/SDNext`.
  - **Auto-Auth & Keep Screen On**: Supplies `GRADIO_AUTH` automatically and prevents screen sleep while generating.
- **WebDAV Output Gallery (`GalleryScreen`)**: Connects to port `7861` (`POD_WEBDAV_ENABLED=1`) to browse pod `outputs/`, batch-sync images to `Pictures/SDNext`, and upload init-images/LoRAs/checkpoints from your phone without Termux.
- **Foreground Session Notification (`PodMonitorService`)**: Keeps active pod tracking alive with a one-tap **Stop Pod** button right in the notification shade.

## Versioning & Building Locally

Before every build/release, increment `versionCode` and `versionName` in `app/build.gradle.kts` (`archivesName` automatically appends `-v<versionName>` to the APK filename).

```bash
cd android-app
./gradlew testDebugUnitTest assembleDebug
```

Output APK: `android-app/app/build/outputs/apk/debug/SDNextRunPod-v<versionName>-debug.apk` (currently `SDNextRunPod-v1.0.5-debug.apk`).

