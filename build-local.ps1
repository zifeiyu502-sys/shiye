param(
    [string]$Sdk = $env:ANDROID_HOME,
    [string]$JavaHome = $env:JAVA_HOME,
    [string]$BuildTools = '35.0.0'
)
$ErrorActionPreference = 'Stop'
if (!$Sdk) { $Sdk = $env:ANDROID_SDK_ROOT }
if (!$Sdk -or !$JavaHome) {throw 'Please set ANDROID_HOME and JAVA_HOME.'}
$jdk = Join-Path $JavaHome "bin"
$bt = Join-Path $Sdk "build-tools\$BuildTools"
$android = Join-Path $Sdk "platforms\android-35\android.jar"
$src = Join-Path $PSScriptRoot "app\src\main"
$out = Join-Path $PSScriptRoot "local-output"
$apk = Join-Path $out "Spark-local.apk"
function Assert-ToolSuccess { if ($LASTEXITCODE -ne 0) { throw "Build failed: $LASTEXITCODE" } }
New-Item -ItemType Directory -Force -Path $out, "$out\gen", "$out\classes" | Out-Null
$manifest = (Get-Content -Raw -Encoding UTF8 -LiteralPath "$src\AndroidManifest.xml").Replace("<manifest ", '<manifest package="cn.leafloop.spark" android:versionCode="200" android:versionName="2.0.0" ')
Set-Content -Path "$out\AndroidManifest.xml" -Value $manifest -Encoding utf8
& "$bt\aapt2.exe" compile --dir "$src\res" -o "$out\res.zip"
Assert-ToolSuccess
& "$bt\aapt2.exe" link -I $android --manifest "$out\AndroidManifest.xml" --min-sdk-version 26 --target-sdk-version 35 --custom-package cn.leafloop.app --java "$out\gen" -o "$out\resources.apk" "$out\res.zip"
Assert-ToolSuccess

$files = Get-ChildItem -Recurse -File -Path "$src\java","$out\gen" -Filter *.java
& "$jdk\javac.exe" -encoding UTF-8 -source 8 -target 8 -bootclasspath "$android;$bt\core-lambda-stubs.jar" -d "$out\classes" $files.FullName
Assert-ToolSuccess
& "$jdk\jar.exe" cf "$out\classes.jar" -C "$out\classes" .
Assert-ToolSuccess
& "$jdk\java.exe" -cp "$bt\lib\d8.jar" com.android.tools.r8.D8 --release --min-api 26 --lib $android --output "$out" "$out\classes.jar"
Assert-ToolSuccess
Copy-Item -Force -LiteralPath "$out\resources.apk" -Destination "$out\unpacked.apk"
& "$jdk\jar.exe" uf0 "$out\unpacked.apk" -C "$out" classes.dex
Assert-ToolSuccess
& "$bt\zipalign.exe" -f -v 4 "$out\unpacked.apk" "$out\aligned.apk" | Select-Object -Last 1
Assert-ToolSuccess
$keystore = Join-Path $out "sign.p12"
if (!(Test-Path -LiteralPath $keystore)) {
    $pwdText = [guid]::NewGuid().ToString("N")
    Set-Content -Encoding ascii -Path "$out\sign.pass" -Value $pwdText
    & "$jdk\keytool.exe" -genkeypair -alias shiye -keystore $keystore -storepass:file "$out\sign.pass" -storetype PKCS12 -keyalg RSA -keysize 3072 -validity 10000 -dname "CN=Spark Personal"
    Assert-ToolSuccess
}
& "$jdk\java.exe" -jar "$bt\lib\apksigner.jar" sign --ks $keystore --ks-pass "file:$out\sign.pass" --v4-signing-enabled false --out $apk "$out\aligned.apk"
Assert-ToolSuccess
& "$jdk\java.exe" -jar "$bt\lib\apksigner.jar" verify --verbose --print-certs $apk
Assert-ToolSuccess
& "$bt\zipalign.exe" -c -v 4 $apk | Select-Object -Last 1
Assert-ToolSuccess
& "$bt\aapt2.exe" dump badging $apk | Select-Object -First 12
Get-FileHash -LiteralPath $apk
