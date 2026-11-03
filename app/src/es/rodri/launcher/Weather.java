package es.rodri.launcher;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.URL;
import java.net.URLEncoder;
import java.util.Locale;

import javax.net.ssl.HttpsURLConnection;

/**
 * El tiempo, desde Open-Meteo (sin clave). Lo único del launcher que usa internet:
 * solo HTTPS, solo estos dos servidores, nunca descarga código y nunca usa la IP para localizar.
 * Todas las llamadas son bloqueantes: se hacen siempre en un hilo de fondo.
 */
final class Weather {
    private static final String GEO = "https://geocoding-api.open-meteo.com/v1/search";
    private static final String FORECAST = "https://api.open-meteo.com/v1/forecast";

    static final class Place { double lat, lon; String name; }
    static final class Now { float temp; int code; boolean day; }

    /** Busca la ciudad. Devuelve null si no existe. Lanza excepción si falla la red. */
    static Place geocode(String city) throws Exception {
        String url = GEO + "?count=1&language=es&format=json&name=" + URLEncoder.encode(city, "UTF-8");
        JSONObject o = new JSONObject(get(url));
        JSONArray r = o.optJSONArray("results");
        if (r == null || r.length() == 0) return null;
        JSONObject p = r.getJSONObject(0);
        Place pl = new Place();
        pl.lat = p.getDouble("latitude");
        pl.lon = p.getDouble("longitude");
        pl.name = p.optString("name", city);
        return pl;
    }

    /** Tiempo actual. Las coordenadas se mandan redondeadas a 2 decimales (~1 km). */
    static Now current(double lat, double lon) throws Exception {
        String url = String.format(Locale.US, "%s?latitude=%.2f&longitude=%.2f&current=temperature_2m,weather_code,is_day&timezone=auto",
                FORECAST, lat, lon);
        JSONObject c = new JSONObject(get(url)).getJSONObject("current");
        Now n = new Now();
        n.temp = (float) c.getDouble("temperature_2m");
        n.code = c.getInt("weather_code");
        n.day = c.optInt("is_day", 1) == 1;
        return n;
    }

    private static String get(String url) throws Exception {
        URL u = new URL(url);
        if (!"https".equals(u.getProtocol())) throw new SecurityException("solo https");
        String host = u.getHost();
        if (!host.equals("api.open-meteo.com") && !host.equals("geocoding-api.open-meteo.com"))
            throw new SecurityException("servidor no permitido: " + host);
        HttpsURLConnection c = (HttpsURLConnection) u.openConnection();
        c.setConnectTimeout(10_000);
        c.setReadTimeout(10_000);
        c.setInstanceFollowRedirects(false);
        c.setRequestProperty("User-Agent", "LauncherBravia/1.0 (uso personal)");
        try {
            if (c.getResponseCode() != 200) throw new Exception("HTTP " + c.getResponseCode());
            try (InputStream in = c.getInputStream(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
                byte[] buf = new byte[8192];
                int n, total = 0;
                while ((n = in.read(buf)) > 0) {
                    total += n;
                    if (total > 256 * 1024) throw new Exception("respuesta demasiado grande");
                    out.write(buf, 0, n);
                }
                return out.toString("UTF-8");
            }
        } finally {
            c.disconnect();
        }
    }

    /** Texto del parte: "☀ 21° · Despejado". Códigos WMO de Open-Meteo. */
    static String describe(float temp, int code, boolean day) {
        String sym, txt;
        switch (code) {
            case 0: sym = day ? "☀" : "☾"; txt = "Despejado"; break;
            case 1: sym = day ? "☀" : "☾"; txt = "Casi despejado"; break;
            case 2: sym = "⛅"; txt = "Algunas nubes"; break;
            case 3: sym = "☁"; txt = "Nublado"; break;
            case 45: case 48: sym = "☁"; txt = "Niebla"; break;
            case 51: case 53: case 55: sym = "☂"; txt = "Llovizna"; break;
            case 56: case 57: sym = "☂"; txt = "Llovizna helada"; break;
            case 61: sym = "☂"; txt = "Lluvia débil"; break;
            case 63: sym = "☂"; txt = "Lluvia"; break;
            case 65: sym = "☂"; txt = "Lluvia fuerte"; break;
            case 66: case 67: sym = "☂"; txt = "Lluvia helada"; break;
            case 71: sym = "❄"; txt = "Nieve débil"; break;
            case 73: sym = "❄"; txt = "Nieve"; break;
            case 75: sym = "❄"; txt = "Nieve fuerte"; break;
            case 77: sym = "❄"; txt = "Granizo fino"; break;
            case 80: case 81: case 82: sym = "☂"; txt = "Chubascos"; break;
            case 85: case 86: sym = "❄"; txt = "Chubascos de nieve"; break;
            case 95: sym = "⚡"; txt = "Tormenta"; break;
            case 96: case 99: sym = "⚡"; txt = "Tormenta con granizo"; break;
            default: sym = "·"; txt = ""; break;
        }
        String t = Math.round(temp) + "°";
        return txt.isEmpty() ? sym + " " + t : sym + " " + t + " · " + txt;
    }

    private Weather() {}
}
