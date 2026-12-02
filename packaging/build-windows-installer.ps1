<#
.SYNOPSIS
    Packages the Createmon Adventures Launcher for Windows x64 using Amper executable-jar + JDK jpackage.
.DESCRIPTION
    Builds a per-user Windows installer (.msi or app-image fallback if WiX Toolset is not installed)
    requiring zero administrator privileges, bundles required GPL-3.0-or-later and third-party
    notices, generates a Corresponding Source archive, and writes SHA-256 checksums.
    NOTE: Production public distribution requires Authenticode code signing (signtool.exe with a
    provisioned EV/OV certificate). This script does NOT fabricate or fake code signing.
#>
param(
    [ValidatePattern('^\d+\.\d+\.\d+$')]
    [string]$Version = "0.1.0",
    [ValidateSet("msi", "exe", "app-image")]
    [string]$PackageType = "app-image"
)

$ErrorActionPreference = "Stop"
$RepoRoot   = (Resolve-Path (Join-Path $PSScriptRoot "..")).Path
$StageDir   = Join-Path $RepoRoot "build\packaging\windows-input"
$LegalDir   = Join-Path $RepoRoot "build\packaging\windows-legal"
$OutDir     = Join-Path $RepoRoot "build\dist\windows"

Write-Host "==> Packaging Createmon Adventures Launcher v$Version for Windows x64 ($PackageType)..."

Push-Location $RepoRoot
try {
    & .\kotlin.bat package -m desktopApp -f executable-jar
    if ($LASTEXITCODE -ne 0) {
        throw "Amper executable-jar packaging failed with exit code $LASTEXITCODE"
    }

    $jar = Get-ChildItem -Path (Join-Path $RepoRoot "build\tasks\_desktopApp_executableJarJvm") -Filter "*.jar" -ErrorAction SilentlyContinue | Select-Object -First 1
    if (-not $jar) {
        $jar = Get-ChildItem -Path (Join-Path $RepoRoot "build") -Recurse -Filter "*desktopApp*executable*.jar" -ErrorAction SilentlyContinue | Sort-Object LastWriteTime -Descending | Select-Object -First 1
    }
    if (-not $jar) {
        throw "Could not locate built desktopApp executable JAR under build/."
    }

    foreach ($dir in @($StageDir, $LegalDir, $OutDir)) {
        if (Test-Path $dir) {
            Remove-Item -Path $dir -Recurse -Force
        }
        New-Item -ItemType Directory -Force -Path $dir | Out-Null
    }

    Copy-Item -Path $jar.FullName -Destination (Join-Path $StageDir "createmon-launcher.jar") -Force

    foreach ($doc in @("LICENSE", "THIRD_PARTY_NOTICES.md", "TRADEMARKS.md")) {
        $docPath = Join-Path $RepoRoot $doc
        if (-not (Test-Path $docPath)) {
            throw "Required legal/notice file missing: $docPath"
        }
        Copy-Item -Path $docPath -Destination (Join-Path $LegalDir $doc) -Force
    }

    $jpackage = Get-Command jpackage -ErrorAction SilentlyContinue
    if (-not $jpackage) {
        throw "jpackage not found on PATH. Ensure JDK 21+ bin directory is on PATH."
    }

    $jpArgs = @(
        "--type", $PackageType,
        "--name", "Createmon Adventures Launcher",
        "--app-version", $Version,
        "--vendor", "Createmon Adventures",
        "--copyright", "Createmon Adventures Contributors (GPL-3.0-or-later)",
        "--description", "Community desktop launcher for Createmon Adventures (Minecraft 1.21.1 + NeoForge). NOT AN OFFICIAL MINECRAFT PRODUCT.",
        "--input", $StageDir,
        "--app-content", $LegalDir,
        "--main-jar", "createmon-launcher.jar",
        "--main-class", "au.galaxynexus.createmon.MainKt",
        "--dest", $OutDir,
        "--java-options", "-XX:+UseG1GC",
        "--java-options", "-Xms128m",
        "--java-options", "-Xmx512m"
    )

    if ($PackageType -eq "msi" -or $PackageType -eq "exe") {
        $jpArgs += @(
            "--license-file", (Join-Path $RepoRoot "LICENSE"),
            "--win-per-user-install",
            "--win-dir-chooser",
            "--win-menu",
            "--win-shortcut"
        )
    }

    Write-Host "==> Running jpackage..."
    & $jpackage.Source @jpArgs
    if ($LASTEXITCODE -ne 0) {
        throw "jpackage failed with exit code $LASTEXITCODE"
    }

    if ($PackageType -eq "app-image") {
        $zipPath = Join-Path $OutDir "createmon-launcher-$Version-windows-x64.zip"
        Compress-Archive -Path (Join-Path $OutDir "Createmon Adventures Launcher") -DestinationPath $zipPath -Force
    }

    $git = Get-Command git -ErrorAction SilentlyContinue
    if ($git -and (Test-Path (Join-Path $RepoRoot ".git"))) {
        $srcArchive = Join-Path $OutDir "createmon-launcher-$Version-src.tar.gz"
        Write-Host "==> Exporting GPL-3.0-or-later Corresponding Source archive..."
        & $git.Source archive --format=tar.gz --prefix="createmon-launcher-$Version/" -o $srcArchive HEAD
        if ($LASTEXITCODE -ne 0) {
            throw "git archive failed with exit code $LASTEXITCODE"
        }
    }

    Write-Host "==> Writing SHA-256 checksums..."
    Get-ChildItem -Path $OutDir -File | Where-Object { $_.Extension -ne ".sha256" } | ForEach-Object {
        $hash = (Get-FileHash -Path $_.FullName -Algorithm SHA256).Hash.ToLowerInvariant()
        "$hash  $($_.Name)" | Out-File -FilePath "$($_.FullName).sha256" -Encoding ascii
    }

    Write-Host "==> Done. Artifacts located in: $OutDir"
    Write-Host "    REMINDER: Sign the installer with Authenticode before publishing externally."
} finally {
    Pop-Location
}
