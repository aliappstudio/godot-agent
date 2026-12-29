# Testing Report — Godot AI Agent (Shared Core + Android + Windows)

## Verification Environment
- **Host OS:** Linux x64 container (`OpenJDK 21.0.13.1`, Android SDK API 37, Robolectric 4.16.1)
- **Verified Gradle Command:**
  `./gradlew :shared-core:test :windows-agent:test :windows-agent:fatJar :windows-agent:generateWindowsIco :app:testDebugUnitTest :app:assembleDebug` -> **BUILD SUCCESSFUL**
- **Verified Applet Compilation:** `compile_applet`
- **Honest Scope Boundary:**
  - Android APK (`assembleDebug`), `:shared-core` tests, `:windows-agent` tests, `:windows-agent:fatJar`, and `:windows-agent:generateWindowsIco` (`23835`-byte multi-res `.ico`) were executed and verified in this Linux environment.
  - Native Windows `jpackage` (`packageWindowsAppImage` / `packageWindowsExeInstaller`) and Inno Setup (`GodotAIAgentSetup.iss`) enforce a Windows host check and were **not** executed on Windows in this Linux container; run `windows-agent\build-windows.ps1` on Windows x64 or trigger `.github/workflows/build-windows.yml` to produce and test the `.exe` installer binary.

## Verified Automated Checks
1. **Shared Core (`SharedCoreTests`):**
   - `TscnEngine`: Validated `CharacterBody2D` + `CollisionShape2D` insertion, `RectangleShape2D` SubResource creation, and `load_steps` updates.
   - `GodotSharedPlanner`: Verified complete multi-component 2D platformer plan (player, enemy, coins, HUD, pause menu, mobile controls, bridge plugin).
   - `GodotProjectValidator`: Verified zero errors on clean Godot 4.3 templates and error detection for Godot 3 APIs (`KinematicBody2D`, `export var`, `move_and_slide(arg)`).
   - `GodotLiveBridgeServer`: Verified HTTP loopback `GET /poll` command delivery and `POST /scene_state` updates.
2. **Windows Desktop Agent (`WindowsAgentTests`):**
   - `WindowsSettingsStore`: Verified encrypted key persistence (no plaintext key written to `settings.json`, round-trip decryption verified).
   - `WindowsTheme.writeWindowsIco`: Verified valid multi-size `.ico` binary header (`16, 32, 48, 256` px).
   - `WindowsAgentEngine`: Verified explicit screen-consent blocking (`FAILED` when consent disabled), complete multi-component platformer generation + `STATIC_PASSED` validation, and full `FileBackupManager` undo restore.
3. **Android App (`GodotAiAgentTests` & `ExampleUnitTest`):**
   - Verified `app_name` resource integrity, Robolectric `GodotAiAgentApp` container wiring, parser, validator, backup restore, GGUF header parser, Keystore redaction, loopback `GodotLiveBridgeServer`, and complete multi-component `GodotAgentEngine` execution.
