param(
    [switch]$TestBuild,
    [string]$LiteAssets,
    [string]$CompatibilityAssets,
    [string]$Sdk = $env:ANDROID_HOME,
    [string]$Jdk = $env:JAVA_HOME
)

# Offline build. Requires Android SDK 37.0, Build Tools 36.0.0 and JDK 21+.
$ErrorActionPreference = 'Stop'
Set-StrictMode -Version Latest

function Invoke-BuildTool([string]$Path) {
    & $Path @args
    if ($LASTEXITCODE -ne 0) {
        throw "Build tool failed ($LASTEXITCODE): $Path"
    }
}

if (-not $Sdk) { $Sdk = Join-Path $env:LOCALAPPDATA 'Android\Sdk' }
if (-not $Jdk) { $Jdk = Join-Path $env:ProgramFiles 'Android\Android Studio\jbr' }
$tools = Join-Path $Sdk 'build-tools\36.0.0'
$android = Join-Path $Sdk 'platforms\android-37.0\android.jar'
$java = Join-Path $Jdk 'bin\java.exe'
$manifest = Join-Path $PSScriptRoot 'AndroidManifest.xml'
$name = 'Ласковый дождь 2027.apk'
$outFolder = if ($TestBuild) { 'test' } else { 'release' }
$assets = "$PSScriptRoot\assets"
if ($LiteAssets) {
    if ($CompatibilityAssets) { throw 'Choose only one asset folder.' }
    if (-not $TestBuild) { $outFolder = 'lite' }
    $assets = (Resolve-Path -LiteralPath $LiteAssets).ProviderPath
}
if ($CompatibilityAssets) {
    if ($TestBuild) { throw 'Choose only one build type.' }
    $outFolder = 'H264'
    $assets = (Resolve-Path -LiteralPath $CompatibilityAssets).ProviderPath
}
$dir = Join-Path "$PSScriptRoot\build" $outFolder
$null = New-Item -ItemType Directory -Force -Path $dir
$output = Join-Path $dir $name
$keys = Join-Path $PSScriptRoot '.signing'
$store = Join-Path $keys 'rainclock.p12'
$password = Join-Path $keys 'password.txt'

# Isolate each compilation so a release can never inherit a probe class.
$scratch = Join-Path $PSScriptRoot ('build\' + [guid]::NewGuid().ToString('N'))
$null = New-Item -ItemType Directory -Path "$scratch\generated", "$scratch\classes", "$scratch\dex" -Force
try {
    $sources = @(Get-ChildItem -LiteralPath "$PSScriptRoot\src" -Recurse -Filter '*.java' -File | ForEach-Object FullName)
    if ($TestBuild) {
        $sources += (Get-Item -LiteralPath "$PSScriptRoot\test\ProbeActivity.java").FullName
        $xml = [xml]::new()
        $xml.Load($manifest)
        $activity = $xml.CreateElement('activity')
        $ns = 'http://schemas.android.com/apk/res/android'
        $null = $activity.SetAttribute('name', $ns, '.ProbeActivity')
        $null = $activity.SetAttribute('exported', $ns, 'true')
        $null = $xml.manifest.application.AppendChild($activity)
        $manifest = Join-Path $scratch 'AndroidManifest.xml'
        $xml.Save($manifest)
    }

    Invoke-BuildTool "$tools\aapt2.exe" compile --dir "$PSScriptRoot\res" -o "$scratch\res.zip"
    $null = New-Item -ItemType Directory -Path "$scratch\assets"
    if (Test-Path -LiteralPath "$assets\rain.mp4" -PathType Leaf) {
        Copy-Item -LiteralPath "$assets\rain.mp4" -Destination "$scratch\assets\rain.mp4"
    } elseif ($LiteAssets -or $CompatibilityAssets) {
        throw 'The specified asset folder must contain rain.mp4.'
    } else {
        # A fresh checkout contains the film in the APK at the repository root.
        # Read just that one media entry. All Java and resources build from source.
        $bundled = Join-Path (Split-Path -Parent $PSScriptRoot) $name
        if (-not (Test-Path -LiteralPath $bundled -PathType Leaf)) {
            throw 'Place rain.mp4 in android\assets or restore the APK at the repository root.'
        }
        $archive = [System.IO.Compression.ZipFile]::OpenRead($bundled)
        try {
            $movie = $archive.GetEntry('assets/rain.mp4')
            if (-not $movie) { throw 'The included APK has no assets/rain.mp4.' }
            [System.IO.Compression.ZipFileExtensions]::ExtractToFile($movie, "$scratch\assets\rain.mp4")
        } finally {
            $archive.Dispose()
        }
    }
    Invoke-BuildTool "$tools\aapt2.exe" link -I $android --manifest $manifest --java "$scratch\generated" -A "$scratch\assets" -0 mp4 -o "$scratch\package.apk" "$scratch\res.zip"
    $sources += @(Get-ChildItem -LiteralPath "$scratch\generated" -Recurse -Filter '*.java' -File | ForEach-Object FullName)
    Invoke-BuildTool "$Jdk\bin\javac.exe" -encoding UTF-8 -source 8 -target 8 '-Xlint:-options' -bootclasspath "$android;$tools\core-lambda-stubs.jar" -d "$scratch\classes" @sources
    Invoke-BuildTool "$Jdk\bin\jar.exe" cf "$scratch\classes.jar" -C "$scratch\classes" .
    Invoke-BuildTool $java -cp "$tools\lib\d8.jar" com.android.tools.r8.D8 --release --min-api 23 --lib $android --output "$scratch\dex" "$scratch\classes.jar"
    Invoke-BuildTool "$Jdk\bin\jar.exe" uf "$scratch\package.apk" -C "$scratch\dex" .
    Invoke-BuildTool "$tools\zipalign.exe" -f 4 "$scratch\package.apk" "$scratch\aligned.apk"

    # Keep both files private. A missing password must never replace a key.
    if (-not (Test-Path -LiteralPath $store)) {
        $null = New-Item -ItemType Directory -Path $keys -Force
        if (-not (Test-Path -LiteralPath $password)) {
            $bytes = [byte[]]::new(32)
            $rng = [Security.Cryptography.RandomNumberGenerator]::Create()
            try { $rng.GetBytes($bytes) } finally { $rng.Dispose() }
            [IO.File]::WriteAllText($password, [Convert]::ToBase64String($bytes), [Text.Encoding]::ASCII)
        }
        Invoke-BuildTool "$Jdk\bin\keytool.exe" -genkeypair -storetype PKCS12 -keystore $store '-storepass:file' $password -alias rainclock -keyalg RSA -keysize 3072 -validity 12000 -dname 'CN=RainClock' -noprompt
    }
    $signer = @('--enable-native-access=ALL-UNNAMED', '-jar', "$tools\lib\apksigner.jar")
    Invoke-BuildTool $java @signer sign --ks $store --ks-key-alias rainclock --ks-pass "file:$password" --v4-signing-enabled false --out "$scratch\signed.apk" "$scratch\aligned.apk"
    Invoke-BuildTool $java @signer verify --verbose "$scratch\signed.apk"
    Invoke-BuildTool "$tools\zipalign.exe" -c 4 "$scratch\signed.apk"
    Copy-Item -LiteralPath "$scratch\signed.apk" -Destination $output -Force
    Write-Output "APK: $output"
} finally {
    # Only remove the newly created per-run directory inside this project.
    $actual = (Resolve-Path -LiteralPath $scratch).ProviderPath
    if ($actual -eq $scratch -and (Split-Path -Parent $actual) -eq "$PSScriptRoot\build") {
        Remove-Item -LiteralPath $actual -Recurse -Force
    }
}
