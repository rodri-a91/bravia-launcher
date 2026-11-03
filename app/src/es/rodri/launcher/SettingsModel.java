package es.rodri.launcher;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Categorías y opciones de "Ajustes del launcher", tal cual se acordaron en la maqueta v10. */
final class SettingsModel {

    static final class Item {
        final String key, title, help;
        final String[][] options; // {valor, texto}; null = campo de texto (Ciudad)

        Item(String key, String title, String[][] options, String help) {
            this.key = key; this.title = title; this.options = options; this.help = help;
        }

        boolean isInput() { return options == null; }

        String labelOf(String value) {
            for (String[] o : options) if (o[0].equals(value)) return o[1];
            return "";
        }
    }

    static final class Cat {
        final String title, help;
        final List<Item> items;

        Cat(String title, String help, Item... items) { this.title = title; this.help = help; this.items = Arrays.asList(items); }
    }

    private static String[][] o(String... kv) {
        String[][] r = new String[kv.length / 2][];
        for (int i = 0; i < r.length; i++) r[i] = new String[] { kv[2 * i], kv[2 * i + 1] };
        return r;
    }

    static final List<Cat> CATS = Arrays.asList(
        new Cat("Estilo", "Tema y cristal.",
            new Item("theme", "Tema", o("auto", "Automático", "light", "Claro", "dark", "Oscuro"),
                "Automático es claro de día y oscuro de noche. Con el tiempo encendido sigue la salida y la puesta de sol de tu ciudad; si no, de 7:00 a 19:00."),
            new Item("glass", "Cristal", o("frosted", "Esmerilado", "clear", "Transparente", "none", "Sin cristal"),
                "Esmerilado: la foto desenfocada detrás de los paneles. Transparente: la foto nítida detrás. Sin cristal: paneles sólidos.")),
        new Cat("Fondo", "Las fotos de cada estación y cada cuánto cambian.",
            new Item("season", "Estación", o("auto", "Automática", "spring", "Primavera", "summer", "Verano", "autumn", "Otoño", "winter", "Invierno"),
                "Automática cambia sola el 20 de marzo, el 21 de junio, el 22 de septiembre y el 21 de diciembre."),
            new Item("every", "Cambiar de foto", o("day", "Cada día", "60", "Cada hora", "30", "Cada 30 min", "10", "Cada 10 min", "1", "Cada minuto"),
                "Cada cuánto pasa a otra foto de la estación.")),
        new Cat("Fila de apps", "En qué orden van las apps de la fila y cómo se ven.",
            new Item("order", "Orden", o("manual", "Manual", "used", "Más usadas", "recent", "Más recientes"),
                "Manual respeta tu orden. Más usadas pone primero las que más abres; Más recientes, la última que abriste. Solo cuentan las que abres desde el launcher (no las de los botones del mando)."),
            new Item("size", "Tamaño", o("s", "Pequeño", "m", "Mediano", "l", "Grande"), "Tamaño de los iconos de la fila."),
            new Item("labels", "Nombres", o("focus", "Al enfocar", "always", "Siempre", "never", "Nunca"), "Cuándo se ve el nombre de cada app."),
            new Item("iconStyle", "Estilo de icono", o("color", "Color", "mono", "Monocromo", "banner", "Banner", "monobanner", "Banner monocromo"),
                "Banner usa la imagen apaisada que trae cada app de TV."),
            new Item("pos", "Posición", o("left", "Izquierda", "center", "Centro", "right", "Derecha"), "Dónde se coloca la fila en la pantalla."),
            new Item("row", "Cuándo se ve", o("always", "Siempre", "down", "Al pulsar ↓"),
                "Al pulsar ↓ deja solo la foto y el reloj, como un marco. La fila aparece al pulsar abajo y se esconde con Atrás.")),
        new Cat("Reloj y tiempo", "Dónde va el reloj y, si quieres, el tiempo de tu ciudad.",
            new Item("clock", "Posición del reloj", o("tl", "Arriba izquierda", "tr", "Arriba derecha", "c", "Centro grande"), ""),
            new Item("font", "Letra del reloj", o("ui", "Moderna", "serif", "Clásica"), ""),
            new Item("wx", "El tiempo", o("off", "Apagado", "on", "Encendido"),
                "Muestra el tiempo bajo la fecha. Es lo único que usa internet: consulta Open-Meteo como mucho cada 30 minutos y solo con esta pantalla a la vista. Apagado, el launcher no se conecta a nada."),
            new Item("city", "Ciudad", null,
                "Escríbela una vez (pulsa OK). Solo se envía el nombre de la ciudad para buscarla y después sus coordenadas redondeadas; nunca se usa tu IP para localizarte."))
    );

    private static final java.util.Map<String, List<String>> CHOICES = new java.util.HashMap<>();
    static {
        for (Cat c : CATS) for (Item it : c.items) if (it.options != null) {
            List<String> l = new ArrayList<>();
            for (String[] op : it.options) l.add(op[0]);
            CHOICES.put(it.key, l);
        }
    }

    /** Valores válidos de una opción, o null si no es de elegir (p. ej. la ciudad). */
    static List<String> choicesFor(String key) { return CHOICES.get(key); }

    private SettingsModel() {}
}
