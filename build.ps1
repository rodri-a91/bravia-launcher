# Compila el Launcher Bravia sin Gradle: aapt2 (recursos) -> javac -> d8 (DEX) -> zipalign -> apksigner.
# Uso:  powershell -ExecutionPolicy Bypass -File build.ps1
# Resultado: build\launcher-bravia.apk
$ErrorActionPreference = 'Stop'

$Root    = $PSScriptRoot
$App     = Join-Path $Root 'app'
$Out     = Join-Path $Root 'build'
$Sdk     = 'C:\Users\Rodrigo\Claude\Android'
$Tools   = Join-Path $Sdk 'build-tools\37.0.0'
$Jar     = Join-Path $Sdk 'platforms\android-31\android.jar'
$Lambdas = Join-Path $Tools 'core-lambda-stubs.jar'   # clases que javac necesita para las lambdas y que android.jar no trae
$Jdk     = 'C:\Program Files\Java\jdk-25'
$Firma   = Join-Path $Root 'firma'
$Ks      = Join-Path $Firma 'launcher.jks'
$KsPass  = Join-Path $Firma 'clave.txt'

$env:JAVA_HOME = $Jdk
$env:Path = "$Jdk\bin;$env:Path"

function Paso($texto) { Write-Host "== $texto" -ForegroundColor Cyan }
function Ok($what) { if ($LASTEXITCODE -ne 0) { throw "Falló: $what (código $LASTEXITCODE)" } }

# Firma: se crea una sola vez. GUARDA la carpeta firma\: sin ella no se puede actualizar la app instalada.
if (-not (Test-Path $Ks)) {
    Paso 'Creando la clave de firma (solo la primera vez)'
    New-Item -ItemType Directory -Force $Firma | Out-Null
    $bytes = New-Object byte[] 24
    [System.Security.Cryptography.RandomNumberGenerator]::Create().GetBytes($bytes)
    $pass = [Convert]::ToBase64String($bytes) -replace '[^A-Za-z0-9]', ''
    [IO.File]::WriteAllText($KsPass, $pass)
    & keytool -genkeypair -keystore $Ks -storetype PKCS12 -alias launcher -keyalg RSA -keysize 3072 -validity 36500 `
        -dname 'CN=Launcher Bravia, O=Uso personal' -storepass:file $KsPass -keypass:file $KsPass
    Ok 'keytool'
}

Paso 'Limpiando build\'
if (Test-Path $Out) { Remove-Item -Recurse -Force $Out }
New-Item -ItemType Directory -Force "$Out\gen", "$Out\classes", "$Out\dex" | Out-Null

Paso 'aapt2 compile (recursos)'
& "$Tools\aapt2.exe" compile --dir "$App\res" -o "$Out\res.zip"
Ok 'aapt2 compile'

Paso 'aapt2 link (manifiesto + recursos)'
# Sin -A: en Windows aapt2 guarda las rutas de assets con barra invertida (assets/fondos\x.webp) y Android no las encuentra.
# Las fotos y las fuentes se añaden más abajo con jar.
& "$Tools\aapt2.exe" link -I $Jar --manifest "$App\AndroidManifest.xml" `
    --java "$Out\gen" -o "$Out\base.apk" "$Out\res.zip"
Ok 'aapt2 link'

Paso 'javac'
$fuentes = @(Get-ChildItem -Recurse -Filter *.java "$App\src", "$Out\gen" | ForEach-Object { '"' + ($_.FullName -replace '\\', '/') + '"' })
[IO.File]::WriteAllLines("$Out\fuentes.txt", $fuentes)
# Java 8 como nivel de lenguaje: es lo que permite compilar contra android.jar con -bootclasspath (d8 traduce las lambdas)
& javac -encoding UTF-8 -source 8 -target 8 -bootclasspath "$Jar;$Lambdas" -Xlint:-options -d "$Out\classes" "@$Out\fuentes.txt"
Ok 'javac'

Paso 'd8 (bytecode de Android)'
& jar cf "$Out\classes.jar" -C "$Out\classes" .
Ok 'jar'
& "$Tools\d8.bat" --release --min-api 31 --lib $Jar --output "$Out\dex" "$Out\classes.jar"
Ok 'd8'

Paso 'Metiendo classes.dex, fotos y fuentes en el APK (jar, sin comprimir)'
# Sin comprimir: las fotos ya lo están y así Android las lee directamente del APK. jar conserva las entradas que ya había.
Copy-Item "$Out\base.apk" "$Out\sin-firmar.apk"
& jar --update --file "$Out\sin-firmar.apk" --no-manifest --no-compress -C $App assets -C "$Out\dex" classes.dex
Ok 'jar update'
Add-Type -AssemblyName System.IO.Compression.FileSystem
$zip = [System.IO.Compression.ZipFile]::OpenRead("$Out\sin-firmar.apk")
try {
    $names = @($zip.Entries | ForEach-Object { $_.FullName })
} finally { $zip.Dispose() }
if ($names | Where-Object { $_ -like '*\*' }) { throw 'El APK tiene rutas con barra invertida' }
if ($names -notcontains 'assets/fondos/fondos.json' -or $names -notcontains 'classes.dex') { throw 'Faltan fondos.json o classes.dex en el APK' }

Paso 'zipalign'
& "$Tools\zipalign.exe" -f -p 4 "$Out\sin-firmar.apk" "$Out\alineado.apk"
Ok 'zipalign'

Paso 'apksigner'
# (los avisos "WARNING: A restricted method..." son de Java 25 con apksigner; no afectan a la firma)
& "$Tools\apksigner.bat" sign --ks $Ks --ks-key-alias launcher --ks-pass "file:$KsPass" `
    --out "$Out\launcher-bravia.apk" "$Out\alineado.apk"
Ok 'apksigner sign'
& "$Tools\apksigner.bat" verify "$Out\launcher-bravia.apk"
Ok 'apksigner verify'

$mb = [math]::Round((Get-Item "$Out\launcher-bravia.apk").Length / 1MB, 1)
Write-Host "Listo: $Out\launcher-bravia.apk ($mb MB)" -ForegroundColor Green
