# HOW TO GENERATE A NATIVE WINDOWS .EXE FROM THE JAR

Because **jpackage** (JDK's native `.exe` generator) is a platform-dependent tool provided by Oracle and OpenJDK, **it can only run on a Windows x64 operating system** (it requires Windows APIs and WiX toolset / Inno Setup). As an AI Studio cloud agent running in a Linux container, I cannot directly execute Windows binary packaging tools here.

However, your project repository is fully set up with automated workflows and build scripts to generate the professional native Windows `.exe` setup installer instantly.

---

### Method 1: Get the .exe Automatically via GitHub Actions (Recommended)
1. Push this project to your GitHub repository (using the **GitHub** button in AI Studio or via git).
2. Go to your GitHub repository on the web and click on the **Actions** tab.
3. Select the workflow named **Build & Publish Godot AI Agent Release** and click **Run workflow** (or simply create and push a git tag like `v1.0.0`).
4. GitHub Actions will spin up a Windows runner (`windows-latest`), run `jpackage` and Inno Setup, and automatically publish **`Godot-AI-Agent-Windows-Setup.exe`** under your repository's **Releases** page (and as a workflow build artifact).

---

### Method 2: Build the .exe Locally on Your Windows PC (1 Command)
If you have a Windows PC available:
1. Download/export your project zip from AI Studio and extract it on your Windows PC.
2. Ensure you have **JDK 17+** (e.g. Temurin JDK 21) installed.
3. Open PowerShell inside the project folder and run:
   ```powershell
   .\windows-agent\build-windows.ps1
   ```
4. This script automatically builds the app and compiles the standalone Windows `.exe` installer inside `windows-agent\build\windows-dist\`.

---

### What is currently inside `sec/`?
- **`sec/Godot-AI-Agent-Android-debug.apk`** — Fully built and ready to install on Android.
- **`sec/Godot-AI-Agent-Windows-x64.jar`** — The compiled Java application bundle (which requires Java 17+ on Windows to run via `java -jar Godot-AI-Agent-Windows-x64.jar`).
