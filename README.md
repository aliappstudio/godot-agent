# Godot AI Agent (Android + Windows x64 Desktop)

**Godot AI Agent** is a dual-platform autonomous Godot 4 AI assistant built from a shared multi-module Kotlin architecture:

- **`:shared-core`** — Shared AI client (Gemini, OpenAI, Anthropic, OpenRouter, Custom OpenAI-compatible + multimodal vision), multi-component Godot task planner (`GodotSharedPlanner`), `.tscn` scene editor (`TscnEngine`), `project.godot` parser/validator, reversible file backup snapshots (`FileBackupManager`), GGUF header parser (`GgufHeaderParser`), and real-time Godot Editor HTTP bridge (`GodotLiveBridgeServer` on `127.0.0.1:17420`).
- **`:app` (Android APK)** — Native Kotlin + Jetpack Compose application targeting Android 10+ (API 29+) with `40dp` draggable overlay bubble, `AccessibilityService` + `MediaProjection` screen understanding, Android Keystore AES-256-GCM key storage, `SpeechRecognizer` / `TextToSpeech`, SAF + internal project workspace, and Room/DataStore persistence.
- **`:windows-agent` (Windows x64 Desktop EXE & Installer)** — Native JVM + FlatLaf dark desktop application with a transparent `44x44` always-on-top draggable floating AI badge & compact mini-window, Windows SAPI speech recognition & `TargetDataLine` mic waveform, Windows DPAPI (`ProtectedData`) API key encryption, Windows Godot `.exe` auto-detection & launcher, explicit-consent Desktop Screen Vision & UI Automation / `Robot` control, and Windows x64 packaging via JDK `jpackage` + Inno Setup 6 (`GodotAIAgentSetup.iss`) + GitHub Actions CI.

---

## Build Instructions — Android (APK)

1. Prerequisites: JDK 17+, Android SDK (compileSdk 37, minSdk 29 / Android 10+).
2. On a fresh clone (if `debug.keystore` is not present yet), decode the bundled `debug.keystore.base64` into `debug.keystore`:
   ```bash
   # Linux / macOS / Git Bash
   base64 -d debug.keystore.base64 > debug.keystore
   ```
   ```powershell
   # Windows PowerShell
   [IO.File]::WriteAllBytes("debug.keystore", [Convert]::FromBase64String((Get-Content debug.keystore.base64 -Raw).Trim()))
   ```
   *(GitHub Actions workflows `.github/workflows/build-windows.yml` and `.github/workflows/release.yml` perform this automatically.)*
3. Build Debug APK:
   ```bash
   ./gradlew :app:assembleDebug   # or .\gradlew.bat :app:assembleDebug on Windows
   ```
   Output: `app/build/outputs/apk/debug/app-debug.apk`
4. Run Android Unit & Robolectric Tests:
   ```bash
   ./gradlew :shared-core:test :app:testDebugUnitTest
   ```
5. GitHub Releases (`.github/workflows/release.yml`): Builds both `Godot-AI-Agent-Windows-Setup.exe` and the Android APK. If the 4 release signing secrets (`ANDROID_KEYSTORE_BASE64`, `ANDROID_KEYSTORE_PASSWORD`, `ANDROID_KEY_ALIAS`, `ANDROID_KEY_PASSWORD`) are set, it publishes a release-signed `Godot-AI-Agent-Android.apk`; otherwise it automatically falls back to a debug-signed `Godot-AI-Agent-Android-debug.apk`.
6. On Android: Grant optional Overlay, Accessibility, and Screen Capture consents inside **Floating & Screen Agent Settings**, and enable **Godot AI Agent Bridge** in Godot Android Editor (`Project -> Project Settings -> Plugins`).

---

## Build Instructions — Windows x64 (EXE + Setup Installer)

> **Important:** Native Windows `.exe` application images and `.exe`/`.msi` setup installers must be packaged on a **Windows x64** host (JDK 17+ with `jpackage`, plus Inno Setup 6 or WiX Toolset 3+), or via the included `.github/workflows/build-windows.yml` `windows-latest` job.

1. Verify tests, executable fat JAR, and Windows `.ico` on any host (Linux or Windows):
   ```bash
   ./gradlew :shared-core:test :windows-agent:test :windows-agent:fatJar :windows-agent:generateWindowsIco
   ```
   Outputs:
   - `windows-agent/build/libs/GodotAIAgent-x64-1.0-all.jar`
   - `windows-agent/build/windows-assets/godotaiagent.ico`
2. Build Native Windows x64 EXE & Installer on **Windows x64 PowerShell**:
   ```powershell
   .\windows-agent\build-windows.ps1
   ```
   Or invoke Gradle + Inno Setup directly:
   ```powershell
   .\gradlew.bat :windows-agent:packageWindowsAppImage
   # Produces windows-agent\build\windows-dist\Godot AI Agent\Godot AI Agent.exe
   & "${env:ProgramFiles(x86)}\Inno Setup 6\ISCC.exe" .\windows-agent\installer\GodotAIAgentSetup.iss
   # Produces windows-agent\build\windows-dist\GodotAIAgent-Setup-x64-1.0.0.exe
   ```
   Alternatively (using WiX Toolset 3+ via `jpackage`):
   ```powershell
   .\gradlew.bat :windows-agent:packageWindowsExeInstaller
   ```
3. On Windows: Launch `Godot AI Agent.exe`, pick or auto-detect your Godot 4 `.exe` in **Projects & Files**, optionally enable **Allow Desktop Screen Understanding** in **Floating & Screen Eye**, and enable **Godot AI Agent Bridge** inside your Godot project's Plugins settings for real-time node/scene sync.
