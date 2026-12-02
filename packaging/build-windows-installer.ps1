<#
.SYNOPSIS
    Packages the Createmon Adventures Launcher for Windows x64 using Amper executable-jar + JDK jpackage.
.DESCRIPTION
    Builds a per-user Windows installer (.msi or app-image fallback if WiX Toolset is not installed)
    requiring zero administrator privileges.
    NOTE: Production public distribution requires Authenticode code signing (signtool.exe with a
    provisioned EV/OV certificate). This script does NOT fabricate or fake code signing.
#>
param(
    [string]$Version = "0.1.0",
    [ValidateSet("msi", "exe", "app-image")]
    [string]$PackageType = "app-image"
)

$ErrorActionPreference = "Stop"
$RepoRoot = Resolve-Path (Join-Path $PSScriptRoot "..")
$StageDir = Join-Path $RepoRoot "build\packaging\windows-input"
$OutDir   = Join-Path $RepoRoot "build\dist\windows"

Write-Host "==> Packaging Createmon Adventures Launcher v$Version for Windows x64 ($PackageType)..."

Push-Location $RepoRoot
try {
    & .\kotlin.bat package -m desktopApp -f executable-jar
    if ($LASTEXITCODE -ne 0) {
        throw "Amper executable-jar packaging failed with exit code $LASTEXITCODE"
    }

    $jar = Get-ChildItem -Path (Join-Path $RepoRoot "build\tasks\_desktopApp_executableJarJvm") -Filter "*.jar" -ErrorAction SilentlyContinue | Select-Object -First 1
    if (-not $jar) {
        $jar = Get-ChildItem -Path (Join-Path $RepoRoot "build") -Recurse -Filter "*desktopApp*.jar" | Sort-Object LastWriteTime -Descending | Select-Object -First 1
    }
    if (-not $jar) {
        throw "Could not locate built desktopApp executable JAR under build/."
    }

    New-Item -ItemType Directory -Force -Path $StageDir | Out-Null
    New-Item -ItemType Directory -Force -Path $OutDir | Out-Null
    Get-ChildItem -Path $StageDir | Remove-Item -Recurse -Force
    Copy-Item -Path $jar.FullName -Destination (Join-Path $StageDir "createmon-launcher.jar") -Force

    $jpackage = Get-Command jpackage -ErrorAction SilentlyContinue
    if (-not $jpackage) {
        throw "jpackage not found on PATH. Ensure JDK 21+ bin directory is on PATH."
    }

    $jpArgs = @(
        "--type", $PackageType,
        "--name", "Createmon Adventures Launcher",
        "--app-version", $Version,
        "--vendor", "Createmon Adventures",
        "--description", "Community desktop launcher for Createmon Adventures (for Minecraft 1.21.1 + NeoForge)",
        "--input", $StageDir,
        "--main-jar", "createmon-launcher.jar",
        "--main-class", "au.galaxynexus.createmon.MainKt",
        "--dest", $OutDir,
        "--java-options", "-XX:+UseG1GC",
        "--java-options", "-Xms128m",
        "--java-options", "-Xmx512m"
    )

    if ($PackageType -eq "msi" -or $PackageType -eq "exe") {
        $jpArgs += @("--win-per-user-install", "--win-dir-chooser", "--win-menu", "--win-shortcut")
    }

    Write-Host "==> Running jpackage..."
    & $jpackage.Source @jpArgs
    if ($LASTEXITCODE -ne 0) {
        throw "jpackage failed with exit code $LASTEXITCODE"
    }

    Write-Host "==> Writing SHA-256 checksums..."
    Get-ChildItem -Path $OutDir -File | ForEach-Object {
        $hash = (Get-FileHash -Path $_.FullName -Algorithm SHA256).Hash.ToLowerInvariant()
        "$hash  $($_.Name)" | Out-File -FilePath "$($_.FullName).sha256" -Encoding ascii
    }

    Write-Host "==> Done. Artifacts located in: $OutDir"
    Write-Host "    REMINDER: Sign the installer with Authenticode before publishing externally."
} finally {
    Pop-Location
}
