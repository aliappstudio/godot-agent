$ErrorActionPreference = "Stop"
Write-Host "=== Building Godot AI Agent for Windows x64 ===" -ForegroundColor Cyan

Push-Location "$PSScriptRoot\.."
try {
    .\gradlew.bat :shared-core:test :windows-agent:test :windows-agent:fatJar :windows-agent:packageWindowsAppImage --no-configuration-cache
    if ($LASTEXITCODE -ne 0) { throw "Gradle build or jpackage app-image failed." }

    $iscc = Get-Command "ISCC.exe" -ErrorAction SilentlyContinue
    if (-not $iscc) {
        $defaultIscc = "${env:ProgramFiles(x86)}\Inno Setup 6\ISCC.exe"
        if (Test-Path $defaultIscc) { $iscc = $defaultIscc }
    }

    if ($iscc) {
        Write-Host "Building Inno Setup x64 Installer..." -ForegroundColor Green
        & $iscc "$PSScriptRoot\installer\GodotAIAgentSetup.iss"
    } else {
        Write-Host "Inno Setup not found; building jpackage EXE installer (requires WiX Toolset)..." -ForegroundColor Yellow
        .\gradlew.bat :windows-agent:packageWindowsExeInstaller --no-configuration-cache
    }
    Write-Host "Windows artifacts available in windows-agent\build\windows-dist\" -ForegroundColor Cyan
} finally {
    Pop-Location
}
