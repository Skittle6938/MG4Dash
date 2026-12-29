# Builds and signs the 4 lightweight radio bridge APKs embedded in app/src/car/assets/bridge/:
#  - mg4dash-radio-a9.apk        (com.saicmotor.radio, versionCode 2, sharedUserId android.uid.system)
#  - radiodash-bridge-swi68.apk  (com.saicmotor.service.radio, versionCode 1)
#  - radiodash-bridge-swi133.apk (com.saicmotor.service.radio, versionCode 1, sharedUserId android.uid.system)
#  - radiodash-shortcut.apk      (com.saicmotor.hmi.radio, versionCode 1)
param(
    [string]$Apktool = "D:\MG4\repos\tools\apktool.jar",
    [string]$KeyDir = ""
)
$ErrorActionPreference = "Stop"
$root = Split-Path $PSScriptRoot -Parent
if (-not $KeyDir) {
    $localKeys = Join-Path $root "keys"
    $KeyDir = if (Test-Path (Join-Path $localKeys "platform.pk8")) { $localKeys } else { "D:\MG4\repos\MG4Radio\keys" }
}
$jdk = if ($env:JAVA_HOME) { $env:JAVA_HOME } else { "C:\Program Files\Microsoft\jdk-17.0.20.101-hotspot" }
$java = "$jdk\bin\java.exe"
$sdk = if ($env:ANDROID_HOME) { $env:ANDROID_HOME } else { "$env:LOCALAPPDATA\Android\Sdk" }
$bt = Get-ChildItem "$sdk\build-tools" -Directory | Sort-Object Name -Descending | Select-Object -First 1
$androidJar = "$sdk\platforms\android-28\android.jar"
$shared = Join-Path $root "app\src\main\java\app\mg4dash\radio\bridge"
$work = Join-Path $root "build\bridges"
$out = Join-Path $root "app\src\car\assets\bridge"
$a9Ver = 4
$pVer = 4

if (Test-Path $work) { Remove-Item -Recurse -Force $work }
New-Item -ItemType Directory -Force $work, $out | Out-Null

function Compile-Part([string]$part, [bool]$includeTable) {
    $d = Join-Path $work $part
    New-Item -ItemType Directory -Force "$d\classes", "$d\dex" | Out-Null
    $src = @(Get-ChildItem "$root\bridges\$part\src" -Recurse -Filter *.java | ForEach-Object FullName)
    $src += "$shared\BridgeProtocol.java"
    if ($includeTable) { $src += "$shared\BridgeTable.java" }
    & "$jdk\bin\javac.exe" --release 8 -encoding UTF-8 -Xlint:all -Xlint:-options -cp $androidJar -d "$d\classes" $src
    if ($LASTEXITCODE -ne 0) { throw "javac failed ($part)" }
    & "$jdk\bin\jar.exe" cf "$d\classes.jar" -C "$d\classes" .
    if ($LASTEXITCODE -ne 0) { throw "jar failed ($part)" }
    & "$($bt.FullName)\d8.bat" --min-api 28 --lib $androidJar --output "$d\dex" "$d\classes.jar"
    if ($LASTEXITCODE -ne 0) { throw "d8 failed ($part)" }
}

function New-Project([string]$name, [string]$part, [int]$versionCode, [string]$versionName) {
    $p = Join-Path $work "$name\project"
    New-Item -ItemType Directory -Force $p | Out-Null
    Copy-Item "$root\bridges\$part\AndroidManifest.xml" "$p\AndroidManifest.xml"
    Copy-Item -Recurse "$root\bridges\$part\res" "$p\res"
    Copy-Item "$work\$part\dex\classes.dex" "$p\classes.dex"
    $yml = "version: 2.10.0`napkFileName: $name.apk`nisFrameworkApk: false`nusesFramework:`n  ids:`n  - 1`n  tag: null`n" +
        "sdkInfo:`n  minSdkVersion: 28`n  targetSdkVersion: 28`npackageInfo:`n  forcedPackageId: 127`n" +
        "  renameManifestPackage: null`nversionInfo:`n  versionCode: $versionCode`n  versionName: $versionName`n" +
        "resourcesAreCompressed: false`nsharedLibrary: false`nsparseResources: false`ndoNotCompress:`n- resources.arsc`n"
    [IO.File]::WriteAllText("$p\apktool.yml", $yml, (New-Object System.Text.UTF8Encoding($false)))
    return $p
}

function Build-Apk([string]$name) {
    $d = Join-Path $work $name
    & $java -jar $Apktool b -o "$d\built.apk" "$d\project" | Out-Null
    if ($LASTEXITCODE -ne 0) { throw "apktool b failed ($name)" }
    & "$($bt.FullName)\zipalign.exe" -f -p 4 "$d\built.apk" "$d\aligned.apk"
    if ($LASTEXITCODE -ne 0) { throw "zipalign failed ($name)" }
    & "$($bt.FullName)\apksigner.bat" sign --key "$KeyDir\platform.pk8" --cert "$KeyDir\platform.x509.pem" `
        --v1-signing-enabled true --v2-signing-enabled true --v3-signing-enabled false --v4-signing-enabled false --out "$out\$name.apk" "$d\aligned.apk"
    if ($LASTEXITCODE -ne 0) { throw "apksigner failed ($name)" }
    Write-Host "Built & signed: app\src\car\assets\bridge\$name.apk"
}

Compile-Part "a9" $false
Compile-Part "service" $true
Compile-Part "shortcut" $false

New-Project "mg4dash-radio-a9" "a9" 2 "mg4dash-radio-bridge-$a9Ver" | Out-Null
New-Project "radiodash-bridge-swi68" "service" 1 "radiodash-bridge-$pVer" | Out-Null
$swi133 = New-Project "radiodash-bridge-swi133" "service" 1 "radiodash-bridge-$pVer"
$mPath = "$swi133\AndroidManifest.xml"
$m = [IO.File]::ReadAllText($mPath)
$m2 = ([regex]'(<manifest\b[^>]*?)\s*>').Replace($m, '$1 android:sharedUserId="android.uid.system">', 1)
if ($m2 -eq $m) { throw "Failed to add sharedUserId to SWI133 bridge manifest" }
[IO.File]::WriteAllText($mPath, $m2, (New-Object System.Text.UTF8Encoding($false)))
New-Project "radiodash-shortcut" "shortcut" 1 "radiodash-shortcut-$pVer" | Out-Null

# Copy launcher icon from MG4Radio patched APK if present for shortcut and A9 bridge
$radioApk = "D:\MG4\repos\MG4Radio\apk\Radio_patched_signed.apk"
if (Test-Path $radioApk) {
    Add-Type -AssemblyName System.IO.Compression.FileSystem
    $zip = [IO.Compression.ZipFile]::OpenRead($radioApk)
    try {
        foreach ($e in $zip.Entries) {
            if ($e.FullName -match '^res/mipmap-[^/]+/ic_launcher\.png$') {
                foreach ($proj in "radiodash-shortcut", "mg4dash-radio-a9") {
                    $dest = Join-Path "$work\$proj\project" ($e.FullName -replace '/', '\')
                    New-Item -ItemType Directory -Force (Split-Path $dest -Parent) | Out-Null
                    [IO.Compression.ZipFileExtensions]::ExtractToFile($e, $dest, $true)
                }
            }
        }
    } finally { $zip.Dispose() }
}
Get-ChildItem "$out\*.idsig" -ErrorAction SilentlyContinue | Remove-Item -Force

foreach ($name in "mg4dash-radio-a9", "radiodash-bridge-swi68", "radiodash-bridge-swi133", "radiodash-shortcut") {
    Build-Apk $name
}
