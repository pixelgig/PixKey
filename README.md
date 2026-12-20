# PixKey

**by PixelGig**

A private, native Android vault, usage dashboard, and AI chat Playground for your API keys.

PixKey keeps your API credentials encrypted on-device, tracks quotas and usage across providers, routes requests intelligently, and lets you chat directly with your stored keys inside a unified Material 3 interface — with zero analytics and no crash reporting.

---

## Screenshots

| Dashboard | Vault | Playground | Settings |
|:---:|:---:|:---:|:---:|
| ![PixKey Dashboard](docs/screenshots/dashboard.jpg) | ![PixKey Vault](docs/screenshots/vault.jpg) | ![PixKey Playground](docs/screenshots/playground.jpg) | ![PixKey Settings](docs/screenshots/settings.jpg) |

> *Preview mockups generated to illustrate the PixKey UI theme and layout.*

---

## Features

- **Encrypted API Vault** — Stores credentials in SQLCipher protected by an Android Keystore-wrapped random key. Supports biometric, device credential, or custom app PIN lock, auto-lock timing, and automatic screenshot/screen-recording blocking (`FLAG_SECURE`) synced with app lock (with a manual toggle in Settings).
- **Dashboard & Quotas** — Tracks token budgets, provider health checks, rate limits from live response headers, model capabilities/pricing (only when published by the provider), favorites, pinning, and custom ordering.
- **Playground (Built-in Chat)** — Full-featured chat interface styled to match PixKey's live theme (`#00F5C4` mint on `#080B24` midnight navy, plus light, dark, AMOLED, Material You, and custom accents). Supports streaming responses, markdown & code rendering, attachments, conversation history & folders, favorites, image generation, MCP tools, web search, and speech/TTS.
- **Smart Routing** — Manual, Balanced, Smartest, Fastest, Most reliable, and Custom weight routing modes using opt-in local metrics (first-token latency, throughput, tokens, reliability).
- **Backups & Exports** — Encrypted vault backups and secret-safe configuration exports (`.env`, JSON, YAML, Bash, PowerShell, OpenCode, Cline, Roo Code, Continue, Aider, generic) with placeholder previews and fresh authentication for plaintext secrets.
- **Categorized Settings** — Organized into **General**, **AI & Services**, **Privacy & Data**, and **About** (with Developer options). Appearance changes apply live without restarting.
- **Web Server** — Optional local web access with manual start/stop and authenticated access.
- **Privacy First** — Analytics and crash reporting are completely off. No account required. No side-by-side model comparison feature.

---

## Tech Stack

- **Language:** Kotlin (JDK 17)
- **UI:** Jetpack Compose, Material 3 Expressive, Navigation 3
- **State & Storage:** Room, SQLCipher, Android DataStore, Android Keystore, BiometricPrompt
- **Networking:** OkHttp, kotlinx.serialization
- **DI:** Koin
- **Media & Images:** Coil 3
- **Web UI:** React / TypeScript (pnpm 10)

---

## Build Instructions

### Prerequisites
- JDK 17
- Android SDK (build-tools, NDK, CMake)
- Node.js + `pnpm` 10

### Build

From the `PixKey/` directory:

1. Install web UI dependencies:
   ```bash
   cd web-ui && pnpm install --frozen-lockfile && cd ..
   ```
2. Build the `arm64-v8a` debug APK:
   ```powershell
   .\gradlew.bat :app:assembleGithubDebug -PonlyArm64=true --max-workers=1 --no-configuration-cache --console=plain
   ```
   Output:
   `app/build/outputs/apk/github/debug/app-github-debug.apk`

To build all ABIs and a universal APK, omit `-PonlyArm64=true`.

---

## Project Structure

- `app/src/main/java/com/pixelgig/pixkey/` — PixKey application, shell, Dashboard, Vault, Playground, Settings, Backup, Alerts, Providers, Routing, and embedded chat UI.
- `ai/` — Provider client implementations (OpenAI-compatible, Anthropic, Google Gemini, etc.).
- `web-ui/` & `web/` — Local authenticated web client.
- `search/`, `speech/`, `mediagen/`, `mcp` — Optional chat services and tool integrations.
- `workspace/`, `terminal/` — Local workspace and terminal modules.

---

## Security & Privacy

- API keys are encrypted at rest with SQLCipher and an Android Keystore-wrapped key.
- Copying keys or exporting plaintext requires fresh authentication.
- Clipboard entries containing secrets are marked sensitive and cleared after 30 seconds when Android allows.
- No telemetry, analytics, or crash-reporting SDKs are active.

---

## License

PixKey is licensed under the **GNU Affero General Public License v3.0 (AGPL-3.0)**. See [LICENSE](LICENSE) and [LICENSE-PixKey](LICENSE-PixKey) for full license terms and copyright notices.
