param(
    [string]$Sdk = $env:ANDROID_HOME,
    [string]$Output = (Join-Path $PSScriptRoot 'Bird.apk'),
    [string]$BuildDir = (Join-Path $PSScriptRoot 'build'),
    [string]$KeyStore = (Join-Path $PSScriptRoot 'bird-local.p12')
)
$ErrorActionPreference = 'Stop'
if (-not $Sdk) { throw 'Set ANDROID_HOME or pass -Sdk.' }
if (-not $env:BIRD_KEYSTORE_PASSWORD) { throw 'Set BIRD_KEYSTORE_PASSWORD for the specified signing key.' }
$Sdk = (Resolve-Path -LiteralPath $Sdk).Path
$tools = Join-Path $Sdk 'build-tools\35.0.0'
$jar = Join-Path $Sdk 'platforms\android-35\android.jar'
$src = Join-Path $PSScriptRoot 'src\main'
$BuildDir = (New-Item -ItemType Directory -Force -Path $BuildDir).FullName
$generated = (New-Item -ItemType Directory -Force -Path (Join-Path $BuildDir 'generated')).FullName
$compiled = (New-Item -ItemType Directory -Force -Path (Join-Path $BuildDir 'classes')).FullName
$dex = (New-Item -ItemType Directory -Force -Path (Join-Path $BuildDir 'dex')).FullName
$resources = Join-Path $BuildDir 'resources.zip'
$base = Join-Path $BuildDir 'base.apk'
$aligned = Join-Path $BuildDir 'aligned.apk'
$full = Join-Path $BuildDir 'unsigned.apk'

function Run([string]$Tool, [string[]]$Arguments) {
    & $Tool @Arguments
    if ($LASTEXITCODE -ne 0) { throw "$Tool returned $LASTEXITCODE" }
}

Run (Join-Path $tools 'aapt2.exe') @('compile','--dir',(Join-Path $src 'res'),'-o',$resources)
Run (Join-Path $tools 'aapt2.exe') @('link','-o',$base,'-I',$jar,'--manifest',(Join-Path $src 'AndroidManifest.xml'),'--java',$generated,$resources)
$javaFiles = @((Get-ChildItem -Path (Join-Path $src 'java'),$generated -Recurse -File -Filter '*.java').FullName)
$boot = (Join-Path $tools 'core-lambda-stubs.jar') + [IO.Path]::PathSeparator + $jar
Run 'javac.exe' (@('-encoding','UTF-8','-source','8','-target','8','-Xlint:-options','-bootclasspath',$boot,'-d',$compiled) + $javaFiles)
$classFiles = @((Get-ChildItem -LiteralPath $compiled -Recurse -File -Filter '*.class').FullName)
Run (Join-Path $tools 'd8.bat') (@('--release','--min-api','30','--lib',$jar,'--output',$dex) + $classFiles)
Copy-Item -LiteralPath $base -Destination $full -Force
Push-Location -LiteralPath $dex
try {
    Run (Join-Path $tools 'aapt.exe') @('add',$full,'classes.dex')
} finally { Pop-Location }
Run (Join-Path $tools 'zipalign.exe') @('-f','-p','4',$full,$aligned)
if (-not (Test-Path -LiteralPath $KeyStore)) {
    Run 'keytool.exe' @('-genkeypair','-storetype','PKCS12','-keystore',$KeyStore,'-storepass:env','BIRD_KEYSTORE_PASSWORD',
        '-alias','bird','-keyalg','RSA','-keysize','3072','-validity','10000','-dname','CN=Bird Local Build')
}
Run (Join-Path $tools 'apksigner.bat') @('sign','--ks',$KeyStore,'--ks-key-alias','bird','--ks-pass','env:BIRD_KEYSTORE_PASSWORD','--out',$Output,$aligned)
Run (Join-Path $tools 'apksigner.bat') @('verify','--verbose',$Output)
