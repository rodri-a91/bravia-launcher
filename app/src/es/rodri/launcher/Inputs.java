package es.rodri.launcher;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.drawable.Drawable;
import android.media.tv.TvInputInfo;
import android.media.tv.TvInputManager;
import android.util.Log;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Entradas HDMI con el aparato ENCENDIDO (petición del usuario, 2026-11-14): salen las primeras en la fila mientras
 * lo están, aunque la fila ya tenga sus 6 apps, y desaparecen al apagarlo.
 *
 * Medido en la KD-85X85J: el estado de la entrada lo da Android (TvInputManager.getInputState) y cambia solo:
 * PS5 encendida → INPUT_STATE_CONNECTED; en reposo → INPUT_STATE_CONNECTED_STANDBY; sin cable → DISCONNECTED.
 * Los ids "…/HWn" son fijos en esta TV: HW2 = HDMI 1, HW3 = HDMI 2, HW4 = HDMI 3, HW5 = HDMI 4.
 */
final class Inputs {
    /** Prefijo del "paquete" de una entrada, para que nunca se confunda con una app (favoritos, usos, menús). */
    static final String PREFIX = "hdmi:";
    private static final String TAG = "Launcher";
    private static final String EXT = "com.sony.dtv.tvinput.external/.ExternalTvInputService/";

    private static final class Known {
        final String label; final int logo, color; final float logoScale;
        Known(String l, int logo, int color, float s) { label = l; this.logo = logo; this.color = color; logoScale = s; }
    }

    /** Lo que hay en cada HDMI de casa (las dos entradas se llaman "Videoconsola" en la TV, así que se nombran aquí). */
    private static final Map<String, Known> KNOWN = new HashMap<>();
    static {
        KNOWN.put(EXT + "HW4", new Known("PS5", R.drawable.logo_playstation, 0xFF0070D1, .62f));     // HDMI 3
        KNOWN.put(EXT + "HW2", new Known("Switch 2", R.drawable.logo_switch, 0xFFE60012, .56f));     // HDMI 1
    }

    /** Baldosas ya pintadas, por id de entrada (son siempre las mismas). */
    private static final Map<String, AppRepo.App> painted = new HashMap<>();

    /** Las entradas HDMI con el aparato encendido, por número de puerto. Rápido: se puede llamar en el hilo principal. */
    static List<AppRepo.App> active(Context c) {
        List<AppRepo.App> out = new ArrayList<>();
        try {
            TvInputManager tm = c.getSystemService(TvInputManager.class);
            if (tm == null) return out;
            List<TvInputInfo> list = new ArrayList<>(tm.getTvInputList());
            Collections.sort(list, (x, y) -> x.getId().compareTo(y.getId())); // HW2 < HW3 < HW4 < HW5 = orden de puertos
            for (TvInputInfo info : list) {
                if (info.getType() != TvInputInfo.TYPE_HDMI || info.getParentId() != null) continue;
                if (tm.getInputState(info.getId()) != TvInputManager.INPUT_STATE_CONNECTED) continue;
                out.add(tile(c, info));
            }
        } catch (Exception e) {
            Log.w(TAG, "no se pudieron leer las entradas HDMI: " + e);
        }
        return out;
    }

    private static AppRepo.App tile(Context c, TvInputInfo info) {
        String id = info.getId();
        AppRepo.App a = painted.get(id);
        if (a != null) return a;
        Known k = KNOWN.get(id);
        a = new AppRepo.App();
        a.input = id;
        a.pkg = PREFIX + id;
        a.system = true;
        if (k != null) {
            a.label = k.label;
            a.color = k.color;
            a.icon = paint(c, k.logo, k.color, AppRepo.ICON_PX, AppRepo.ICON_PX, k.logoScale);
            a.banner = paint(c, k.logo, k.color, AppRepo.BANNER_W, AppRepo.BANNER_H, k.logoScale);
        } else { // otro aparato: nombre que le dé la TV ("HDMI 2" o el que se le haya puesto) e icono de pantalla
            CharSequence l = null;
            try { l = info.loadCustomLabel(c); } catch (Exception ignored) { }
            if (l == null || l.toString().trim().isEmpty()) l = info.loadLabel(c);
            a.label = l == null ? "HDMI" : l.toString().trim();
            a.color = 0xFF3A4150;
            a.icon = paint(c, R.drawable.ic_tv, a.color, AppRepo.ICON_PX, AppRepo.ICON_PX, .5f);
            a.banner = paint(c, R.drawable.ic_tv, a.color, AppRepo.BANNER_W, AppRepo.BANNER_H, .5f);
        }
        painted.put(id, a);
        return a;
    }

    /** Baldosa del color de la marca con el logo blanco centrado (lado del logo = scale × lado corto). */
    private static Bitmap paint(Context c, int logoRes, int color, int w, int h, float scale) {
        Bitmap b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas cv = new Canvas(b);
        cv.drawColor(color);
        Drawable d = c.getDrawable(logoRes).mutate();
        int s = Math.round(Math.min(w, h) * scale);
        int l = (w - s) / 2, t = (h - s) / 2;
        d.setBounds(l, t, l + s, t + s);
        d.draw(cv);
        return b;
    }

    private Inputs() {}
}
