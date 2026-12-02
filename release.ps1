# Builds a signed Moodlink APK to send to phones by hand.
#   .\release.ps1            bumps the version, builds, and puts the APK in releases\
# Install it over the old app on each phone; it keeps the login. Needs android\signing\ (the release key).
$ErrorActionPreference = "Stop"
$root = $PSScriptRoot
$android = Join-Path $root "android"
if (-not (Test-Path (Join-Path $android "signing\keystore.properties"))) {
    throw "Missing android\signing\keystore.properties + moodlink-release.jks (the release key). Restore them from your backup."
}

# Bump versionCode (and the last part of versionName) so phones accept it as an update.
$vp = Join-Path $android "version.properties"
$text = Get-Content $vp -Raw
$original = $text
$code = [int]([regex]::Match($text, 'versionCode=(\d+)').Groups[1].Value) + 1
$name = [regex]::Match($text, 'versionName=([\d.]+)').Groups[1].Value
$parts = $name.Split('.'); $parts[-1] = [string]([int]$parts[-1] + 1); $name = $parts -join '.'
$text = $text -replace 'versionCode=\d+', "versionCode=$code" -replace 'versionName=[\d.]+', "versionName=$name"
[System.IO.File]::WriteAllText($vp, $text)
Write-Host "Building Moodlink $name (versionCode $code)..."

# Gradle needs JDK 17-21; use Android Studio's / the downloaded JBR if JAVA_HOME isn't set.
if (-not $env:JAVA_HOME) {
    $jbr = Get-ChildItem "$env:USERPROFILE\.jdks" -Directory -Filter "jbr-21*" -ErrorAction SilentlyContinue | Select-Object -First 1
    if ($jbr) { $env:JAVA_HOME = $jbr.FullName }
}
Push-Location $android
try { & .\gradlew.bat -q assembleRelease; if ($LASTEXITCODE -ne 0) { throw "Gradle build failed" } }
catch { [System.IO.File]::WriteAllText($vp, $original); Write-Host "Build failed; version left at its old value."; throw }
finally { Pop-Location }

$out = Join-Path $root "releases"
New-Item -ItemType Directory -Force $out | Out-Null
$apk = Join-Path $out "moodlink-$name.apk"
Copy-Item (Join-Path $android "app\build\outputs\apk\release\app-release.apk") $apk -Force
Write-Host "Done: $apk"
Write-Host "Send it to both phones and open it to install over the old version. Commit android\version.properties."
