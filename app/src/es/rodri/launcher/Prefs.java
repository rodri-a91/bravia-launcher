package es.rodri.launcher;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Ajustes guardados del launcher (SharedPreferences). Mismos valores y nombres que la maqueta v10. */
final class Prefs {
    static final int MAX_FAVS = 6;

    /** Favoritos por defecto la primera vez (los que estén instalados): los de la maqueta. */
    static final List<String> DEFAULT_FAVS = Arrays.asList(
            "com.netflix.ninja", "com.google.android.youtube.tv", "com.disney.disneyplus",
            "com.movistarplus.androidtv", "com.amazon.amazonvideo.livingroom", "com.sony.dtv.tvx");

    /** Valores por defecto de cada opción. */
    static final Map<String, String> DEF = new HashMap<>();
    static {
        DEF.put("theme", "auto");     DEF.put("glass", "frosted");
        DEF.put("season", "auto");    DEF.put("every", "day");
        DEF.put("order", "manual");   DEF.put("size", "m");         DEF.put("labels", "focus");
        DEF.put("iconStyle", "color"); DEF.put("pos", "center");    DEF.put("row", "always");
        DEF.put("clock", "tl");       DEF.put("font", "ui");        DEF.put("wx", "off");
    }

    private final SharedPreferences sp, uses, recent;

    Prefs(Context c) {
        sp = c.getSharedPreferences("launcher", Context.MODE_PRIVATE);
        uses = c.getSharedPreferences("usos", Context.MODE_PRIVATE);
        recent = c.getSharedPreferences("recientes", Context.MODE_PRIVATE);
    }

    /** Valor de una opción; si lo guardado ya no es válido, vuelve al de por defecto. */
    String get(String key) {
        String v = sp.getString(key, DEF.get(key));
        List<String> ok = SettingsModel.choicesFor(key);
        return ok != null && !ok.contains(v) ? DEF.get(key) : v;
    }

    void set(String key, String value) { sp.edit().putString(key, value).apply(); }

    boolean is(String key, String value) { return value.equals(get(key)); }

    // ---------- favoritos (paquetes, en orden manual) ----------

    boolean hasFavs() { return sp.contains("favs"); }

    List<String> favs() {
        String raw = sp.getString("favs", "");
        List<String> out = new ArrayList<>();
        for (String p : raw.split(",")) if (!p.isEmpty() && !out.contains(p)) out.add(p);
        return out;
    }

    void setFavs(List<String> favs) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < favs.size() && i < MAX_FAVS; i++) { if (i > 0) b.append(','); b.append(favs.get(i)); }
        sp.edit().putString("favs", b.toString()).apply();
    }

    /** Quita una app de la fila (solo cuando se ha desinstalado de verdad). */
    synchronized void removeFav(String pkg) {
        List<String> f = favs();
        if (f.remove(pkg)) setFavs(f);
    }

    // ---------- "Más usadas" / "Más recientes": aperturas apuntadas por el propio launcher ----------

    int uses(String pkg) { return uses.getInt(pkg, 0); }

    /** Momento de la última apertura desde el launcher (0 = nunca). */
    long lastUse(String pkg) { return recent.getLong(pkg, 0); }

    void countUse(String pkg) {
        uses.edit().putInt(pkg, uses.getInt(pkg, 0) + 1).apply();
        recent.edit().putLong(pkg, System.currentTimeMillis()).apply();
    }

    // ---------- ¿estaba el launcher a la vista? (para volver a él tras actualizar la app) ----------

    boolean wasVisible() { return sp.getBoolean("visible", false); }

    void setVisible(boolean v) { sp.edit().putBoolean("visible", v).apply(); }

    /** Momento en que una actualización pidió volver a abrir el launcher (0 = nada pendiente). */
    long reopenAt() { return sp.getLong("reopenAt", 0); }

    void setReopenAt(long t) { sp.edit().putLong("reopenAt", t).commit(); }

    // ---------- ciudad y tiempo ----------

    String city() { return sp.getString("city", ""); }

    void setCity(String city) {
        // al cambiar la ciudad se olvidan sus coordenadas y el último parte
        sp.edit().putString("city", city).remove("geoFor").remove("geoLat").remove("geoLon").remove("geoName")
                .remove("geoMissing").remove("wxTime").apply();
    }

    /** Coordenadas ya buscadas para la ciudad actual, o null. */
    double[] geo() {
        if (!city().equals(sp.getString("geoFor", null)) || !sp.contains("geoLat")) return null;
        return new double[] { sp.getFloat("geoLat", 0), sp.getFloat("geoLon", 0) };
    }

    String geoName() { return sp.getString("geoName", city()); }

    boolean geoMissing() { return city().equals(sp.getString("geoMissing", null)); }

    void setGeo(String forCity, double lat, double lon, String name) {
        sp.edit().putString("geoFor", forCity).putFloat("geoLat", (float) lat).putFloat("geoLon", (float) lon)
                .putString("geoName", name).remove("geoMissing").apply();
    }

    void setGeoMissing(String forCity) { sp.edit().putString("geoMissing", forCity).apply(); }

    long wxTime() { return sp.getLong("wxTime", 0); }

    float wxTemp() { return sp.getFloat("wxTemp", 0); }

    int wxCode() { return sp.getInt("wxCode", -1); }

    boolean wxDay() { return sp.getBoolean("wxDay", true); }

    void setWeather(float temp, int code, boolean day, long when) {
        sp.edit().putFloat("wxTemp", temp).putInt("wxCode", code).putBoolean("wxDay", day).putLong("wxTime", when).apply();
    }
}
