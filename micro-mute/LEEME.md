# Micro = Mute (Sony KD-85X85J)

Convierte el botón del micrófono del mando Bluetooth ("SONY TV VRC 001") en MUTE.

Cómo funciona: Android permite que una app aporte una "distribución de teclado" (overlay KCM) para un
dispositivo de entrada. `app/res/raw/micro_mute.kcm` dice: tecla Linux 217 / uso HID 0x000c0221
(KEY_SEARCH, lo que manda el micro) = VOLUME_MUTE. El cambio se hace al leer la tecla, antes de que
llegue a ninguna app: no hay servicio de accesibilidad ni nada ejecutándose (no afecta al volumen mantenido).

- Compilar: `powershell -ExecutionPolicy Bypass -File build.ps1` -> `build\micro-mute.apk`
  (firma con la clave del launcher, `..\firma\`).
- Instalar: `adb -s 192.168.18.11:5555 install -r build\micro-mute.apk`
- Activar / ver estado / quitar (pulsa antes cualquier botón del mando para que esté conectado):
  `adb -s 192.168.18.11:5555 shell "CLASSPATH=$(pm path es.rodri.micromute | cut -d: -f2) app_process / es.rodri.micromute.Activar activar"`
  (cambia `activar` por `estado` o `quitar`).
- Deshacer del todo: `quitar` y después `adb uninstall es.rodri.micromute`.

La selección se guarda por mando (descriptor del dispositivo). Si se cambia o se vuelve a emparejar
el mando, hay que repetir `activar`.
