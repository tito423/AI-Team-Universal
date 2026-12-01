param([string]$OutputPath, [string]$SigningDirectory, [string]$UnsignedOutputPath)

$ErrorActionPreference = 'Stop'
$sdk = $env:ANDROID_SDK_ROOT
if (-not $sdk) { $sdk = $env:ANDROID_HOME }
$jdk = $env:JAVA_HOME
$tools = Join-Path $sdk 'build-tools\36.1.0'
$android = Join-Path $sdk 'platforms\android-35\android.jar'
$work = Join-Path $PSScriptRoot ('build\' + [Guid]::NewGuid().ToString('N'))
$dist = Join-Path $PSScriptRoot 'dist'
$destination = if ($OutputPath) { $OutputPath } else { Join-Path $dist 'Ai-team.apk' }
$keys = if ($SigningDirectory) { (Resolve-Path -LiteralPath $SigningDirectory).Path } else { Join-Path $PSScriptRoot '.signing' }
New-Item -ItemType Directory -Path $work,$dist -Force | Out-Null
if ($UnsignedOutputPath -and [IO.Path]::GetFullPath($UnsignedOutputPath) -eq [IO.Path]::GetFullPath($destination)) {
    throw 'Use a separate path for the unsigned APK.'
}
if (-not $UnsignedOutputPath -and -not $SigningDirectory) { New-Item -ItemType Directory -Path $keys -Force | Out-Null }
if (-not $UnsignedOutputPath -and ($SigningDirectory -or (Test-Path -LiteralPath (Join-Path $dist 'Ai-team.apk')) -or
    (Test-Path -LiteralPath $destination)) -and (-not (Test-Path -LiteralPath (Join-Path $keys 'release.p12') -PathType Leaf) -or
    -not (Test-Path -LiteralPath (Join-Path $keys 'release-password.dpapi') -PathType Leaf))) {
    throw 'The existing signing identity is required to install this build as an update.'
}
$classes = Join-Path $work 'classes'
$generated = Join-Path $work 'generated'
New-Item -ItemType Directory -Path $classes,$generated | Out-Null
function Invoke-AndroidTool($file, [string[]]$arguments) {
    & $file @arguments
    if ($LASTEXITCODE -ne 0) { throw "$(Split-Path $file -Leaf) failed with exit code $LASTEXITCODE" }
}

$resources = Join-Path $work 'resources.zip'
$unsigned = Join-Path $work 'unsigned.apk'
$aligned = Join-Path $work 'aligned.apk'
$jar = Join-Path $work 'classes.jar'
$manifest = Join-Path $PSScriptRoot 'AndroidManifest.xml'
Invoke-AndroidTool (Join-Path $tools 'aapt2.exe') @('compile','--dir',(Join-Path $PSScriptRoot 'res'),'-o',$resources)
Invoke-AndroidTool (Join-Path $tools 'aapt2.exe') @('link','-I',$android,'--manifest',$manifest,'--java',$generated,'-o',$unsigned,$resources)

$sources = @(Get-ChildItem -LiteralPath (Join-Path $PSScriptRoot 'src'),$generated -Filter '*.java' -File -Recurse | Select-Object -ExpandProperty FullName)
Invoke-AndroidTool (Join-Path $jdk 'bin\javac.exe') (@('--release','11','-encoding','UTF-8','-classpath',$android,'-d',$classes) + $sources)
Invoke-AndroidTool (Join-Path $jdk 'bin\jar.exe') @('cf',$jar,'-C',$classes,'.')
Invoke-AndroidTool (Join-Path $tools 'd8.bat') @('--release','--min-api','28','--lib',$android,'--output',$work,$jar)
Invoke-AndroidTool (Join-Path $jdk 'bin\jar.exe') @('uf',$unsigned,'-C',$work,'classes.dex')
Invoke-AndroidTool (Join-Path $tools 'zipalign.exe') @('-P','16','4',$unsigned,$aligned)

if ($UnsignedOutputPath) {
    Copy-Item -LiteralPath $aligned -Destination $UnsignedOutputPath
    Get-Item -LiteralPath $UnsignedOutputPath | Select-Object FullName,Length
    return
}

$store = Join-Path $keys 'release.p12'
$passwordFile = Join-Path $keys 'release-password.dpapi'
if ((Test-Path -LiteralPath $store) -and -not (Test-Path -LiteralPath $passwordFile)) {
    throw 'The existing APK signing key needs its original password file.'
}
if (-not (Test-Path -LiteralPath $passwordFile)) {
    $generated = [Convert]::ToBase64String([Security.Cryptography.RandomNumberGenerator]::GetBytes(32))
    ConvertTo-SecureString $generated -AsPlainText -Force | ConvertFrom-SecureString |
        Set-Content -LiteralPath $passwordFile -NoNewline
    $generated = $null
}
$credential = [pscredential]::new('private-hub', (Get-Content -LiteralPath $passwordFile -Raw | ConvertTo-SecureString))
$env:PRIVATE_HUB_SIGNING_PASSWORD = $credential.GetNetworkCredential().Password
try {
    if (-not (Test-Path -LiteralPath $store)) {
        Invoke-AndroidTool (Join-Path $jdk 'bin\keytool.exe') @('-genkeypair','-alias','private-hub',
            '-keystore',$store,'-storetype','PKCS12','-storepass:env','PRIVATE_HUB_SIGNING_PASSWORD',
            '-keypass:env','PRIVATE_HUB_SIGNING_PASSWORD','-keyalg','RSA','-keysize','3072',
            '-validity','10000','-dname','CN=Ai team','-noprompt')
    }
    $signed = Join-Path $work 'signed.apk'
    Invoke-AndroidTool (Join-Path $tools 'apksigner.bat') @('sign','--ks',$store,'--ks-key-alias','private-hub',
        '--ks-pass','env:PRIVATE_HUB_SIGNING_PASSWORD','--key-pass','env:PRIVATE_HUB_SIGNING_PASSWORD','--out',$signed,$aligned)
    Invoke-AndroidTool (Join-Path $tools 'apksigner.bat') @('verify','--verbose',$signed)
    Invoke-AndroidTool (Join-Path $tools 'zipalign.exe') @('-c','-P','16','4',$signed)
    if ([IO.File]::Exists($destination)) {
        [IO.File]::Replace($signed, $destination, (Join-Path $work 'previous.apk'))
    } else {
        [IO.File]::Move($signed, $destination)
    }
} finally {
    $env:PRIVATE_HUB_SIGNING_PASSWORD = $null
}
Get-Item -LiteralPath $destination | Select-Object FullName,Length
Get-FileHash -LiteralPath $destination -Algorithm SHA256 | Select-Object Hash
