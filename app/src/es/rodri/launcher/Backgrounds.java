package es.rodri.launcher;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;

/** Las 57 fotos de fondo (assets/fondos), la estación del día y qué foto toca en cada momento. */
final class Backgrounds {

    static final class Photo {
        final String id, season, place, author;
        Photo(String id, String season, String place, String author) {
            this.id = id; this.season = season; this.place = place; this.author = author;
        }
    }

    /** Una foto ya decodificada, con su versión desenfocada pequeña para el cristal esmerilado. */
    static final class Loaded {
        final Photo photo;
        final Bitmap sharp, blurred;
        Loaded(Photo p, Bitmap s, Bitmap b) { photo = p; sharp = s; blurred = b; }
    }

    private static List<Photo> all;

    static synchronized List<Photo> all(Context c) {
        if (all != null) return all;
        List<Photo> l = new ArrayList<>();
        try (InputStream in = c.getAssets().open("fondos/fondos.json")) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            JSONArray a = new JSONArray(out.toString("UTF-8"));
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.getJSONObject(i);
                l.add(new Photo(o.getString("id"), o.getString("season"), o.getString("place"), o.getString("author")));
            }
        } catch (Exception e) {
            android.util.Log.e("Launcher", "no se pudo leer fondos.json", e);
        }
        all = l;
        return l;
    }

    /** Estación astronómica con fechas fijas: 20 mar, 21 jun, 22 sep, 21 dic. */
    static String seasonFor(Calendar d) {
        int md = (d.get(Calendar.MONTH) + 1) * 100 + d.get(Calendar.DAY_OF_MONTH);
        if (md >= 1221 || md < 320) return "winter";
        if (md < 621) return "spring";
        if (md < 922) return "summer";
        return "autumn";
    }

    static String currentSeason(Prefs p) {
        String s = p.get("season");
        return "auto".equals(s) ? seasonFor(Calendar.getInstance()) : s;
    }

    /** Número de "turno": cambia cada día o cada N minutos, según "Cambiar de foto". */
    static long slot(Prefs p) {
        String every = p.get("every");
        if ("day".equals(every)) {
            Calendar c = Calendar.getInstance();
            return c.get(Calendar.YEAR) * 400L + c.get(Calendar.DAY_OF_YEAR);
        }
        long min = Long.parseLong(every);
        // en hora local, para que "cada hora" cambie a en punto
        long local = System.currentTimeMillis() + Calendar.getInstance().getTimeZone().getOffset(System.currentTimeMillis());
        return local / (min * 60_000L);
    }

    /** Foto que toca ahora. El orden se baraja de forma fija (mismo orden siempre) para no ver fotos parecidas seguidas. */
    static Photo pick(Context c, Prefs p) {
        String season = currentSeason(p);
        List<Photo> pool = new ArrayList<>();
        for (Photo ph : all(c)) if (ph.season.equals(season)) pool.add(ph);
        if (pool.isEmpty()) return null;
        java.util.Collections.shuffle(pool, new java.util.Random(season.hashCode()));
        return pool.get((int) (slot(p) % pool.size()));
    }

    /** Decodifica la foto y prepara su versión desenfocada. Lento (~0,2 s): llamar en un hilo de fondo. */
    static Loaded load(Context c, Photo p) {
        try (InputStream in = c.getAssets().open("fondos/" + p.id + ".webp")) {
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inPreferredConfig = Bitmap.Config.ARGB_8888;
            Bitmap sharp = BitmapFactory.decodeStream(in, null, o);
            if (sharp == null) return null;
            Bitmap small = Bitmap.createScaledBitmap(sharp, 240, 135, true);
            Bitmap blurred = small.copy(Bitmap.Config.ARGB_8888, true);
            if (small != blurred) small.recycle();
            boxBlur(blurred, 4, 3);
            return new Loaded(p, sharp, blurred);
        } catch (Exception | OutOfMemoryError e) {
            android.util.Log.e("Launcher", "no se pudo cargar " + p.id, e);
            return null;
        }
    }

    /**
     * Desenfoque de caja repetido (3 pasadas ≈ desenfoque gaussiano) sobre la foto reducida a 1/8.
     * Equivale al blur(28px) de la maqueta a tamaño completo.
     */
    static void boxBlur(Bitmap b, int radius, int passes) {
        int w = b.getWidth(), h = b.getHeight();
        int[] px = new int[w * h], tmp = new int[w * h];
        b.getPixels(px, 0, w, 0, 0, w, h);
        for (int pass = 0; pass < passes; pass++) {
            blurLine(px, tmp, w, h, radius, true);
            blurLine(tmp, px, w, h, radius, false);
        }
        b.setPixels(px, 0, w, 0, 0, w, h);
    }

    private static void blurLine(int[] src, int[] dst, int w, int h, int r, boolean horizontal) {
        int len = horizontal ? w : h, lines = horizontal ? h : w, div = 2 * r + 1;
        for (int line = 0; line < lines; line++) {
            int sr = 0, sg = 0, sb = 0;
            for (int i = -r; i <= r; i++) {
                int c = src[idx(clamp(i, len), line, w, horizontal)];
                sr += (c >> 16) & 255; sg += (c >> 8) & 255; sb += c & 255;
            }
            for (int i = 0; i < len; i++) {
                dst[idx(i, line, w, horizontal)] = 0xFF000000 | ((sr / div) << 16) | ((sg / div) << 8) | (sb / div);
                int out = src[idx(clamp(i - r, len), line, w, horizontal)];
                int in = src[idx(clamp(i + r + 1, len), line, w, horizontal)];
                sr += ((in >> 16) & 255) - ((out >> 16) & 255);
                sg += ((in >> 8) & 255) - ((out >> 8) & 255);
                sb += (in & 255) - (out & 255);
            }
        }
    }

    private static int clamp(int i, int len) { return i < 0 ? 0 : (i >= len ? len - 1 : i); }

    private static int idx(int i, int line, int w, boolean horizontal) { return horizontal ? line * w + i : i * w + line; }

    private Backgrounds() {}
}
