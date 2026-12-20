<div align="center">

<img src="web-ui/public/pixkey.svg" width="104" height="104" alt="PixKey logo">

# PixKey

**Manage AI API keys, track provider quotas, and test models on Android.**  
Open source · Built by [PixelGig](https://pixkey.pixelgig.top)

[![Latest version](https://img.shields.io/github/v/release/pixelgig/PixKey?label=Latest&style=flat-square&labelColor=080B24&color=00F5C4)](https://github.com/pixelgig/PixKey/releases/latest)
[![Total release downloads](https://img.shields.io/github/downloads/pixelgig/PixKey/total?label=Downloads&style=flat-square&labelColor=080B24&color=83C5FF)](https://github.com/pixelgig/PixKey/releases)
[![License](https://img.shields.io/github/license/pixelgig/PixKey?label=License&style=flat-square&labelColor=080B24&color=B8A6FF)](LICENSE)

[![Download APK](https://img.shields.io/badge/Download_APK-00F5C4?style=for-the-badge&logo=android&logoColor=080B24)](https://github.com/pixelgig/PixKey/releases/latest)
[![Visit website](https://img.shields.io/badge/Visit_Website-080B24?style=for-the-badge&logo=googlechrome&logoColor=00F5C4)](https://pixkey.pixelgig.top)

[Features](#what-pixkey-can-do) · [Privacy](#privacy-and-recovery) · [Build from source](#build-from-source) · [Report an issue](https://github.com/pixelgig/PixKey/issues)

</div>

---

## Why we built PixKey

Some AI providers show a new API key only once. You might be ready to connect one coding agent today, then need the same key for another tool next week. By then, the provider may only show you the last four characters.

We ran into this while using several free AI providers. Saving keys in plain text felt risky. Regenerating a lost key meant figuring out which tools needed updating. Even with the right key in hand, we still had to open several dashboards to find out which models we could use and how much quota we had left.

We built PixKey so you can save a key when you first see it, remember where you use it, and get a reminder before it expires. **Our goal is to make switching providers and tools easier while keeping you in control of your credentials.**

## A first run with PixKey

1. **Save a key in Vault.** Choose a provider or enter a custom base URL. Give the key a recognizable label, record the tools that use it, and add an expiry date if it has one. Allow notifications for reminders.
2. **Check the Dashboard.** Refresh the model list, review provider health, and check available budgets and rate limits. Pin the models you use most.
3. **Try a model in Playground.** Send a prompt with your saved key. You can pick a model manually or let routing choose one based on your preferences.
4. **Connect a coding agent.** Preview a configuration with placeholders. If the destination needs the actual key, authenticate before exporting it.

| Dashboard | Vault | Playground | Settings |
|:---:|:---:|:---:|:---:|
| ![Token budget and providers](docs/screenshots/dashboard.jpg) | ![Saved API keys](docs/screenshots/vault.jpg) | ![Model chat](docs/screenshots/playground.jpg) | ![App preferences](docs/screenshots/settings.jpg) |

*These mockups illustrate the interface. The installed app may look different.*

## What PixKey can do

### Manage credentials and exports

Keep multiple accounts and keys organized with labels, tags, notes, and linked tools. Replace an expiring key while keeping its context. Android reminders omit provider names and secrets.

Export configurations as `.env`, JSON, YAML, Bash, or PowerShell. Client presets include OpenCode, Cline, Roo Code, Continue, and Aider. When you rotate a key, update each external tool that still uses the old value.

### Understand your usage

The Dashboard brings token budgets, provider health, and model information together. PixKey can read rate limits from supported response headers and display capabilities and pricing when providers publish them.

**What you can see depends on the provider.** A published daily limit tells you the size of your allowance. To know how much remains after you use the same key in another app, PixKey needs usage or balance data from the provider. Local measurements alone cannot account for that activity.

### Chat and route requests

Playground supports streaming replies, Markdown, code blocks, attachments, conversation folders, and favorites. Depending on your provider and setup, you can also use image generation, web search, MCP tools, and speech.

Choose Manual, Balanced, Smartest, Fastest, Most reliable, or Custom routing. Opt-in local metrics include time to first token, throughput, token use, and reliability.

### Make the app yours

Choose light, dark, AMOLED, system colors, or a custom accent. Adjust text size and layout density without restarting. For access from a computer, start the optional authenticated web server on your phone and stop it when you finish.

## Privacy and recovery

- **On your device.** PixKey encrypts the vault with SQLCipher. Android Keystore protects the key used to unlock that database. You can enable biometrics, device credentials, or an app PIN and choose when the app locks.
- **On screen and in the clipboard.** App lock enables screen capture protection by default. You can adjust it under **Settings → Privacy & lock**. PixKey marks copied secrets as sensitive and attempts to clear them after 30 seconds when Android permits.
- **When you connect.** PixKey requires no PixKey account and has analytics and crash reporting disabled. Your chosen providers receive requests and the credentials needed to process them. Their pricing and data policies apply.
- **Before changing phones or uninstalling.** Create a password-protected backup, include chats if you need them, and verify that you can restore it before removing the original installation. Keep your backup password separately. Configuration exports containing real keys are plaintext.

## Build from source

PixKey supports Android 11 and newer. Check the [release notes](https://github.com/pixelgig/PixKey/releases) for the architectures included in each published build.

You'll need JDK 17, the Android SDK with Build Tools, NDK and CMake, Node.js, and pnpm 10. Use the Gradle wrapper included in the repository.

From the repository root, install the web client dependencies.

```sh
pnpm --dir web-ui install --frozen-lockfile
```

Build the ARM64 debug APK on Windows with PowerShell.

```powershell
.\gradlew.bat :app:assembleGithubDebug -PonlyArm64=true --max-workers=1 --no-configuration-cache --console=plain
```

On Linux or macOS, use the Unix wrapper.

```sh
./gradlew :app:assembleGithubDebug -PonlyArm64=true --max-workers=1 --no-configuration-cache --console=plain
```

The ARM64 build writes to `app/build/outputs/apk/github/debug/app-github-debug.apk`. Omit `-PonlyArm64=true` to build the configured architecture variants and a universal APK.

## Codebase

PixKey uses Kotlin, Jetpack Compose, Material 3 Expressive, and Navigation 3. Room, SQLCipher, DataStore, Android Keystore, and BiometricPrompt handle storage and authentication. Other core libraries include OkHttp, kotlinx.serialization, Koin, and Coil 3.

| Directory | What you'll find |
|---|---|
| [app](app/src/main/java/com/pixelgig/pixkey/) | Dashboard, Vault, Playground, settings, routing, backups, and reminders |
| [ai](ai/) | Provider clients, including OpenAI-compatible APIs, Anthropic, and Google Gemini |
| [web-ui](web-ui/) and [web](web/) | React and TypeScript browser client and embedded web server |
| [search](search/), [speech](speech/), and [mediagen](mediagen/) | Search, voice, and media integrations |
| [workspace](workspace/) and [terminal](terminal/) | Workspace and terminal support |

## Contributing

When [reporting a bug](https://github.com/pixelgig/PixKey/issues), include your Android version, PixKey version, and steps to reproduce it. Use dummy credentials in examples and remove API keys, authorization headers, and private conversations from screenshots and logs.

## Credits and license

PixKey is an independent fork of [RikkaHub](https://github.com/rikkahub/rikkahub). We thank its contributors for the Android chat client and provider integrations that PixKey builds on.

PixKey is distributed under the **GNU Affero General Public License v3.0**. See [LICENSE](LICENSE) and [LICENSE-PixKey](LICENSE-PixKey) for license terms and notices.
