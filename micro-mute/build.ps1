# Compila "Micro = Mute" sin Gradle: aapt2 -> javac -> d8 -> zipalign -> apksigner.
# Uso:  powershell -ExecutionPolicy Bypass -File build.ps1
# Resultado: build\micro-mute.apk
# Firma con la MISMA clave que el launcher (..\firma\): una sola clave que guardar.
$ErrorActionPreference = 'Stop'

$Root    = $PSScriptRoot
$App     = Join-Path $Root 'app'
$Out     = Join-Path $Root 'build'
$Sdk     = 'C:\Users\Rodrigo\Claude\Android'
$Tools   = Join-Path $Sdk 'build-tools\37.0.0'
$Jar     = Join-Path $Sdk 'platforms\android-31\android.jar'
$Jdk     = 'C:\Program Files\Java\jdk-25'
$Firma   = Join-Path (Split-Path $Root) 'firma'
$Ks      = Join-Path $Firma 'launcher.jks'
$KsPass  = Join-Path $Firma 'clave.txt'

$env:JAVA_HOME = $Jdk
$env:Path = "$Jdk\bin;$env:Path"

function Paso($texto) { Write-Host "== $texto" -ForegroundColor Cyan }
function Ok($what) { if ($LASTEXITCODE -ne 0) { throw "Falló: $what (código $LASTEXITCODE)" } }

if (-not (Test-Path $Ks)) { throw "No encuentro la clave de firma en $Firma" }

Paso 'Limpiando build\'
if (Test-Path $Out) { Remove-Item -Recurse -Force $Out }
New-Item -ItemType Directory -Force "$Out\gen", "$Out\classes", "$Out\dex" | Out-Null

Paso 'aapt2 compile + link'
& "$Tools\aapt2.exe" compile --dir "$App\res" -o "$Out\res.zip"
Ok 'aapt2 compile'
& "$Tools\aapt2.exe" link -I $Jar --manifest "$App\AndroidManifest.xml" --java "$Out\gen" -o "$Out\base.apk" "$Out\res.zip"
Ok 'aapt2 link'

Paso 'javac'
$fuentes = @(Get-ChildItem -Recurse -Filter *.java "$App\src", "$Out\gen" | ForEach-Object { '"' + ($_.FullName -replace '\\', '/') + '"' })
[IO.File]::WriteAllLines("$Out\fuentes.txt", $fuentes)
& javac -encoding UTF-8 -source 8 -target 8 -bootclasspath $Jar -Xlint:-options -d "$Out\classes" "@$Out\fuentes.txt"
Ok 'javac'

Paso 'd8'
& jar cf "$Out\classes.jar" -C "$Out\classes" .
Ok 'jar'
& "$Tools\d8.bat" --release --min-api 31 --lib $Jar --output "$Out\dex" "$Out\classes.jar"
Ok 'd8'

Paso 'Metiendo classes.dex en el APK'
Copy-Item "$Out\base.apk" "$Out\sin-firmar.apk"
& jar --update --file "$Out\sin-firmar.apk" --no-manifest -C "$Out\dex" classes.dex
Ok 'jar update'

Paso 'zipalign + apksigner'
& "$Tools\zipalign.exe" -f -p 4 "$Out\sin-firmar.apk" "$Out\alineado.apk"
Ok 'zipalign'
& "$Tools\apksigner.bat" sign --ks $Ks --ks-key-alias launcher --ks-pass "file:$KsPass" --out "$Out\micro-mute.apk" "$Out\alineado.apk"
Ok 'apksigner sign'
& "$Tools\apksigner.bat" verify "$Out\micro-mute.apk"
Ok 'apksigner verify'

$kb = [math]::Round((Get-Item "$Out\micro-mute.apk").Length / 1KB, 1)
Write-Host "Listo: $Out\micro-mute.apk ($kb KB)" -ForegroundColor Green
