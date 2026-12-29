# Known Limitations & Technical Transparency

1. **Windows Native `.exe` & Installer Packaging Host Requirement**
   - JDK `jpackage` (`--type app-image` / `--type exe` / `--type msi`) and Inno Setup 6 (`ISCC.exe`) cannot cross-compile Windows PE executables or Windows installers from a Linux container.
   - The `:windows-agent` module, `.ico` generator, fat JAR, unit tests, `jpackage` Gradle tasks, PowerShell build script (`windows-agent/build-windows.ps1`), Inno Setup script (`windows-agent/installer/GodotAIAgentSetup.iss`), and GitHub Actions `windows-latest` workflow (`.github/workflows/build-windows.yml`) are all included; producing the final `.exe` setup installer requires executing the Windows build step on Windows x64.

2. **Cross-App & Godot Editor Control (Android & Windows)**
   - **Android:** Cross-app observation/taps use explicit opt-in `AccessibilityService` (`GodotScreenAgentService`) + optional `MediaProjection`. Because Godot Android Editor renders inside a native Vulkan/GLES `SurfaceView`, enabling the companion **Godot AI Agent Bridge** (`127.0.0.1:17420`) plugin inside Godot provides direct `ADD_NODE`, `RESCAN_FS`, `SAVE_SCENE`, and `RUN_MAIN_SCENE` automation.
   - **Windows:** Desktop screenshots (`java.awt.Robot`), Windows UI Automation inspection, and mouse/keyboard injection are gated behind explicit `screenConsentGranted` opt-in in **Floating & Screen Eye**, and require an interactive desktop session (not headless). Live Godot Editor scene-tree sync uses the same `127.0.0.1:17420` EditorPlugin bridge.

3. **On-Device GGUF LLM Inference**
   - Google Play policy restricts downloading and dynamically executing native `.so` code at runtime, and this codebase does not bundle native `llama.cpp` JNI binaries.
   - Both Android and Windows parse `.gguf` binary headers (`GgufHeaderParser`), inspect architecture/tensor/quantization metadata, run the offline multi-component Deterministic Godot Builder (`GodotSharedPlanner`), and support local OpenAI-compatible servers (e.g., Ollama / llama.cpp server via Custom OpenAI-Compatible base URL).

4. **Windows Speech Recognition & Audio Capture**
   - Windows voice transcription uses `System.Speech.Recognition` (`powershell.exe`) and `javax.sound.sampled.TargetDataLine`, which require Windows audio input hardware and a Windows host OS.

5. **Runtime Game Execution & Physics Verification**
   - Static validation (`GodotProjectValidator`) checks scenes, `res://` resource paths, GDScript syntax, and Godot 3 vs 4 API rules. Live gameplay & physics verification runs inside the Godot Engine editor (`RUN_MAIN_SCENE` or launching Godot `.exe`).
