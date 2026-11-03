package es.rodri.micromute;

import android.hardware.input.InputManager;
import android.view.InputDevice;
import java.lang.reflect.Method;

/**
 * Herramienta de línea de comandos: NO la usa la app, se lanza desde el PC con adb (como usuario "shell",
 * que tiene el permiso SET_KEYBOARD_LAYOUT) mediante app_process:
 *
 *   adb shell "CLASSPATH=$(pm path es.rodri.micromute | cut -d: -f2) app_process / es.rodri.micromute.Activar <acción>"
 *
 * Acciones: estado | activar | quitar
 * Las llamadas de InputManager que se usan están ocultas en el SDK, por eso van por reflexión.
 */
public final class Activar {
    private static final String MANDO = "SONY TV VRC 001";
    private static final String DISTRIBUCION = "es.rodri.micromute/es.rodri.micromute.Distribuciones/micro_mute";

    public static void main(String[] args) {
        try {
            System.exit(ejecutar(args.length > 0 ? args[0] : "estado"));
        } catch (Throwable t) {
            System.out.println("ERROR: " + t);
            Throwable c = t.getCause();
            if (c != null) System.out.println("  causa: " + c);
            System.exit(1);
        }
    }

    private static int ejecutar(String accion) throws Exception {
        Class<?> imClase = InputManager.class;
        InputManager im = (InputManager) imClase.getMethod("getInstance").invoke(null);

        Object identificador = null;
        for (int id : im.getInputDeviceIds()) {
            InputDevice d = im.getInputDevice(id);
            if (d != null && MANDO.equals(d.getName())) {
                identificador = InputDevice.class.getMethod("getIdentifier").invoke(d);
                break;
            }
        }
        if (identificador == null) {
            System.out.println("No encuentro el mando \"" + MANDO + "\". Pulsa cualquier botón del mando y repite.");
            return 2;
        }

        Class<?> idClase = Class.forName("android.hardware.input.InputDeviceIdentifier");
        Method actual = imClase.getMethod("getCurrentKeyboardLayoutForInputDevice", idClase);

        switch (accion) {
            case "activar":
                imClase.getMethod("addKeyboardLayoutForInputDevice", idClase, String.class)
                        .invoke(im, identificador, DISTRIBUCION);
                imClase.getMethod("setCurrentKeyboardLayoutForInputDevice", idClase, String.class)
                        .invoke(im, identificador, DISTRIBUCION);
                break;
            case "quitar":
                imClase.getMethod("removeKeyboardLayoutForInputDevice", idClase, String.class)
                        .invoke(im, identificador, DISTRIBUCION);
                break;
            case "estado":
                break;
            default:
                System.out.println("Acción desconocida: " + accion + " (usa estado, activar o quitar)");
                return 3;
        }

        Object ahora = actual.invoke(im, identificador);
        System.out.println("Mando: " + MANDO);
        System.out.println("Distribución actual: " + (ahora == null ? "(ninguna)" : ahora));
        System.out.println(DISTRIBUCION.equals(ahora) ? "El micro funciona como MUTE." : "El micro NO está remapeado.");
        return 0;
    }
}
