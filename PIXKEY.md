# PixKey 0.4.2

Independent AGPL-3.0 project, modified 2026-12-20. Original copyright notices and license terms are retained in README.md and LICENSE. Firebase analytics and crash reporting are removed. No model comparison feature exists.

PixKey includes: unified Dashboard / Vault / Playground / Settings shell, budgets, model catalog, routing, exports, encrypted backups, app lock, reminders, native chat, and web access with PixKey branding.

Build on Windows with JDK 17, Android SDK 37.2, build tools 36/37, CMake 3.22.1, NDK 28.2.13676358, Node and pnpm 10. Run `pnpm install --frozen-lockfile` in `web-ui`, then `gradlew.bat :app:assembleGithubDebug --max-workers=1 --no-configuration-cache --console=plain` from the root. Build keys are local to each developer. Point `ANDROID_HOME`, `GRADLE_USER_HOME` and `ANDROID_USER_HOME` to a local SDK installation.

## Data and security

- The vault is a Room database with SQLCipher (schema v3). The passphrase is wrapped by non-exportable Android Keystore AES keys. A pre-upgrade snapshot is taken before migration and restored on failure. The 0.3.1 `wrapped` key slot is supported.
- Credentials have one stable ID shared by chat, dashboard, discovery, rotation and exports. Native chat providers are linked on first unlock with deterministic IDs and idempotent import.
- App lock uses strong biometric / device credential or a custom PBKDF2 PIN. Disabling lock authenticates first, then rewraps the Keystore slots.
- Scheduled backups skip while app lock is enabled, so unattended work never weakens vault protection. Manual backups use a strong password (PBKDF2-HMAC-SHA256, 600,000 iterations, AES-256-GCM). Legacy v1 backups import after password entry.
- Health checks use free read-only endpoints only. Redirects are blocked and secrets are redacted from errors and notifications. Public model listings cannot prove credential validity.
- Local backups use the Android folder picker (SAF), which covers local folders and installed document providers (Google Drive, OneDrive, Dropbox, Nextcloud) when those apps are installed. WebDAV is supported directly. OAuth setup for each provider is required in that provider's app; PixKey does not embed OAuth client secrets.
- Use disposable test credentials. Provider requests may incur charges. Plaintext exports and clipboard copies can expose secrets.

## 0.4.2 changes

- Fixed the app staying on the logo after installing 0.4.1. Settings saved by 0.4.0 contain old fully qualified class names for sealed classes such as `Assistant.avatar`; decoding them failed after the package rename and stopped the process at startup. DataStore migration V6 rewrites the old package prefix to `com.pixelgig.pixkey.` in stored JSON values. Backup and pending-restore JSON use the same rewrite.
- Old SharedPreferences UI values and old Keystore-encrypted workspace secrets are migrated on first use.

## 0.4.1 changes

- All app source, resources, assets, web build output and class names use the `com.pixelgig.pixkey` / `PixKey` identity. There is no `rikkahub` package or resource name in the APK.
- One PixKey theme drives both the Dashboard shell and native chat screens: color mode, AMOLED, accent, Material You, font scale, density, corner rounding and system bars. Changes apply immediately.
- The old update checker, update card, sponsor popup and community links were removed. The chat theme controls edit the same preferences as PixKey Settings.
- The native chat database file is renamed from `rikka_hub` to `pixkey_hub` on first launch, with a migration that keeps existing chats. New backups use the new name; old backup archives still import.

## Tests and limits

JVM unit tests cover budget math, shared pools, routing, exports, backup crypto, legacy import, migration verification and duplicate detection. Device smoke tests need an Android 11+ device or emulator with an Android SDK platform-tools `adb`; see TEST-REPORT-0.4.2.md.
