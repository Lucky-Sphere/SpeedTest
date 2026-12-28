param(
    [string]$Sdk = 'C:\Android\sdk',
    [string]$OutName = 'LYL-SpeedTest.apk',
    [string]$StorePass = 'h400speed'
)
$ErrorActionPreference = 'Stop'
$proj  = Split-Path -Parent $MyInvocation.MyCommand.Path
$bt    = Join-Path $Sdk 'build-tools\36.0.0'
$jar   = Join-Path $Sdk 'platforms\android-36\android.jar'
$build = Join-Path $proj 'build'

if (Test-Path $build) { Remove-Item $build -Recurse -Force }
New-Item -ItemType Directory -Force -Path $build, "$build\gen", "$build\classes", "$build\dex" | Out-Null

Write-Host '[1/7] aapt2 compile resources'
& "$bt\aapt2.exe" compile --dir "$proj\res" -o "$build\res.zip"
if ($LASTEXITCODE -ne 0) { throw 'aapt2 compile failed' }

Write-Host '[2/7] aapt2 link'
& "$bt\aapt2.exe" link -o "$build\app-unsigned.apk" -I $jar --manifest "$proj\AndroidManifest.xml" `
    -R "$build\res.zip" --java "$build\gen" --auto-add-overlay `
    --min-sdk-version 30 --target-sdk-version 36 --version-code 3 --version-name 1.2
if ($LASTEXITCODE -ne 0) { throw 'aapt2 link failed' }

Write-Host '[3/7] javac'
$srcs = @("$build\gen\com\luckysphere\speedtest\R.java", "$proj\java\com\luckysphere\speedtest\MainActivity.java", "$proj\java\com\luckysphere\speedtest\GaugeView.java")
& javac -source 8 -target 8 -Xlint:-options -bootclasspath $jar -encoding UTF-8 -d "$build\classes" @srcs
if ($LASTEXITCODE -ne 0) { throw 'javac failed' }

Write-Host '[4/7] d8 -> classes.dex'
$classes = Get-ChildItem "$build\classes" -Recurse -Filter *.class | ForEach-Object { $_.FullName }
& "$bt\d8.bat" --lib $jar --min-api 30 --output "$build\dex" @classes
if ($LASTEXITCODE -ne 0) { throw 'd8 failed' }

Write-Host '[5/7] package + zipalign'
Copy-Item "$build\app-unsigned.apk" "$build\app-withdex.apk" -Force
& jar uf "$build\app-withdex.apk" -C "$build\dex" classes.dex
if ($LASTEXITCODE -ne 0) { throw 'jar update failed' }
& "$bt\zipalign.exe" -p -f 4 "$build\app-withdex.apk" "$build\app-aligned.apk"
if ($LASTEXITCODE -ne 0) { throw 'zipalign failed' }

Write-Host '[6/7] keystore + apksigner'
$ks = Join-Path $proj 'lyl-speedtest.jks'
if (-not (Test-Path $ks)) {
    & keytool -genkeypair -keystore $ks -storetype PKCS12 -alias h400 -keyalg RSA -keysize 2048 -validity 10000 `
        -storepass $StorePass -keypass $StorePass -dname 'CN=LYL SpeedTest, O=Local, C=MY' 2>&1 | Out-Host
    if ($LASTEXITCODE -ne 0) { throw 'keytool failed' }
}
& "$bt\apksigner.bat" sign --ks $ks --ks-key-alias h400 --ks-pass "pass:$StorePass" --key-pass "pass:$StorePass" `
    --out (Join-Path $proj $OutName) "$build\app-aligned.apk"
if ($LASTEXITCODE -ne 0) { throw 'apksigner sign failed' }

Write-Host '[7/7] verify'
& "$bt\apksigner.bat" verify --verbose --print-certs (Join-Path $proj $OutName) | Select-Object -First 8
& "$bt\aapt2.exe" dump badging (Join-Path $proj $OutName) | Select-String -Pattern "^package:|^application-label:|^sdkVersion|^targetSdkVersion|uses-permission" | ForEach-Object { $_.Line }
Get-Item (Join-Path $proj $OutName) | Select-Object FullName, Length, LastWriteTime
