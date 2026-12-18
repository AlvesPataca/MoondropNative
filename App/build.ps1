$ErrorActionPreference='Stop'
if([string]::IsNullOrWhiteSpace($env:ANDROID_HOME)){throw 'Set ANDROID_HOME to the local Android SDK directory.'}
if([string]::IsNullOrWhiteSpace($env:JAVA_HOME)){throw 'Set JAVA_HOME to a local Java 21 installation.'}
$sdk=$env:ANDROID_HOME
$bt="$sdk\build-tools\36.0.0"
$j=Join-Path $env:JAVA_HOME 'bin'
$env:PATH="$env:JAVA_HOME\bin;$env:PATH"
Set-Location $PSScriptRoot
New-Item build\classes -ItemType Directory -Force | Out-Null
New-Item build\aidl -ItemType Directory -Force | Out-Null
function Check {if($LASTEXITCODE -ne 0){throw "Build failed: $LASTEXITCODE"}}
$aidlSources=Get-ChildItem aidl -Recurse -Filter *.aidl
foreach($source in $aidlSources){& "$bt\aidl.exe" --lang=java -I (Join-Path $PSScriptRoot 'aidl') -o (Join-Path $PSScriptRoot 'build\aidl') $source.FullName;Check}
$javaSources=@((Get-ChildItem src -Recurse -Filter *.java).FullName)+@((Get-ChildItem build\aidl -Recurse -Filter *.java).FullName)
& "$j\javac.exe" -encoding UTF-8 -source 17 -target 17 -classpath "$sdk\platforms\android-37.0\android.jar;lib\api-unpacked\classes.jar;lib\provider-unpacked\classes.jar;lib\aidl-unpacked\classes.jar" -d build\classes $javaSources
Check
$shizukuClasspath="lib\api-unpacked\classes.jar;lib\aidl-unpacked\classes.jar;lib\provider-unpacked\classes.jar"
& "$bt\d8.bat" --lib "$sdk\platforms\android-37.0\android.jar" --output build (Get-ChildItem build\classes -Recurse -Filter *.class).FullName lib\api-unpacked\classes.jar lib\aidl-unpacked\classes.jar lib\provider-unpacked\classes.jar
Check
& "$bt\aapt.exe" package -f -M AndroidManifest.xml -I "$sdk\platforms\android-37.0\android.jar" -F build\unsigned.apk
Check
Push-Location build
& "$bt\aapt.exe" add unsigned.apk classes.dex
Check
Pop-Location
$storePassword=$env:MOONDROP_KEYSTORE_PASSWORD
$keyPassword=$env:MOONDROP_KEY_PASSWORD
if([string]::IsNullOrWhiteSpace($storePassword) -or [string]::IsNullOrWhiteSpace($keyPassword)){throw 'Set MOONDROP_KEYSTORE_PASSWORD and MOONDROP_KEY_PASSWORD in this local session.'}
if(!(Test-Path build\debug.jks)){throw 'Original signing keystore missing at App/build/debug.jks; restore the backed-up release key before signing.'}
& "$bt\zipalign.exe" -f 4 build\unsigned.apk build\aligned.apk
Check
& "$bt\apksigner.bat" sign --ks build\debug.jks --ks-pass env:MOONDROP_KEYSTORE_PASSWORD --key-pass env:MOONDROP_KEY_PASSWORD --out build\MoondropNative.apk build\aligned.apk
Check
