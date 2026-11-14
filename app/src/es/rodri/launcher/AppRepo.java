package es.rodri.launcher;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.res.Resources;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.drawable.AdaptiveIconDrawable;
import android.graphics.drawable.Drawable;
import android.util.DisplayMetrics;

import java.text.Collator;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Apps con icono en el launcher de la TV (categoría LEANBACK_LAUNCHER), con sus iconos y banners ya pintados. */
final class AppRepo {
    static final int ICON_PX = 192;               // cabe el icono grande enfocado (160 × 1,14)
    static final int BANNER_W = 320, BANNER_H = 180;

    static final class App {
        String pkg, label;
        ComponentName component;
        boolean system;
        Bitmap icon;    // cuadrado, ya con su "baldosa" de color si el icono original no la tiene
        Bitmap banner;  // 16:9
        int color;      // color medio, para el banner de reserva
        String input;   // solo entradas HDMI (Inputs): id de la entrada de TV; null en las apps
    }

    /**
     * Herramientas de Sony que el usuario no quiere ver en el launcher (elegidas el 2026-11-03). Solo se ocultan aquí:
     * siguen instaladas y activadas, y Google TV y los Ajustes las siguen mostrando.
     */
    static final java.util.Set<String> HIDDEN = new java.util.HashSet<>(java.util.Arrays.asList(
            "com.sony.dtv.calibrationmonitor",  // Calman for BRAVIA
            "com.sony.dtv.ecodashboard",        // Panel Eco
            "com.sony.dtv.notificationcenter",  // Notificaciones BRAVIA
            "com.sony.dtv.timers",              // Temporizadores
            "com.sony.dtv.recapp"));            // Lista de títulos grabados

    /**
     * Apps que usan el icono y el banner de otra (petición del usuario, 2026-11-03): TizenTube con el de YouTube.
     * Clave = app que cambia de icono; valor = app de la que se toma. Si la de origen no está instalada, se deja el propio.
     */
    static final Map<String, String> ICON_FROM = new HashMap<>();
    static {
        ICON_FROM.put("io.gh.reisxd.tizentube.cobalt", "com.google.android.youtube.tv");
    }

    private static List<App> cache;
    private static volatile boolean dirty = true;

    static void markDirty() { dirty = true; }

    /**
     * Aviso de Android de que una app se instaló, cambió o se quitó. Solo una desinstalación de verdad la saca de la
     * fila: cuando Play Store actualiza una app, Android la quita y la vuelve a poner (EXTRA_REPLACING), y eso no cuenta.
     */
    static void onPackageBroadcast(Context c, Intent i) {
        markDirty();
        if (Intent.ACTION_PACKAGE_REMOVED.equals(i.getAction()) && !i.getBooleanExtra(Intent.EXTRA_REPLACING, false)
                && i.getData() != null) {
            new Prefs(c).removeFav(i.getData().getSchemeSpecificPart());
        }
    }

    static boolean isDirty() { return dirty || cache == null; }

    static synchronized List<App> cached() { return cache == null ? Collections.<App>emptyList() : cache; }

    /** Lee todas las apps y pinta sus iconos. Lento: llamar en un hilo de fondo. */
    static List<App> load(Context c) {
        dirty = false;
        PackageManager pm = c.getPackageManager();
        Intent i = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER);
        List<ResolveInfo> ris = pm.queryIntentActivities(i, 0);
        Map<String, App> byPkg = new HashMap<>();
        for (ResolveInfo ri : ris) {
            ActivityInfo ai = ri.activityInfo;
            if (ai == null || c.getPackageName().equals(ai.packageName) || byPkg.containsKey(ai.packageName)
                    || HIDDEN.contains(ai.packageName)) continue;
            try {
                App a = new App();
                a.pkg = ai.packageName;
                a.component = new ComponentName(ai.packageName, ai.name);
                CharSequence l = ri.loadLabel(pm);
                a.label = l == null ? ai.packageName : l.toString().trim();
                a.system = (ai.applicationInfo.flags & (ApplicationInfo.FLAG_SYSTEM | ApplicationInfo.FLAG_UPDATED_SYSTEM_APP)) != 0;
                paintIcon(pm, ri, a);
                paintBanner(pm, ai, a);
                byPkg.put(a.pkg, a);
            } catch (Throwable t) {
                android.util.Log.w("Launcher", "app ignorada " + ai.packageName, t);
            }
        }
        for (Map.Entry<String, String> e : ICON_FROM.entrySet()) {
            App target = byPkg.get(e.getKey());
            if (target == null) continue;
            App src = byPkg.get(e.getValue());
            if (src == null) src = loadOne(pm, e.getValue()); // p. ej. si está oculta
            if (src == null) continue;
            target.icon = src.icon;
            target.banner = src.banner;
            target.color = src.color;
        }
        List<App> list = new ArrayList<>(byPkg.values());
        final Collator col = Collator.getInstance(new Locale("es", "ES"));
        col.setStrength(Collator.PRIMARY);
        Collections.sort(list, (x, y) -> col.compare(x.label, y.label));
        synchronized (AppRepo.class) { cache = list; }
        return list;
    }

    /** Una sola app (solo para tomar prestado su icono), o null si no está instalada. */
    private static App loadOne(PackageManager pm, String pkg) {
        try {
            Intent i = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER).setPackage(pkg);
            List<ResolveInfo> ris = pm.queryIntentActivities(i, 0);
            if (ris.isEmpty() || ris.get(0).activityInfo == null) return null;
            App a = new App();
            a.pkg = pkg;
            CharSequence l = ris.get(0).loadLabel(pm);
            a.label = l == null ? pkg : l.toString(); // lo usa el banner de reserva
            paintIcon(pm, ris.get(0), a);
            paintBanner(pm, ris.get(0).activityInfo, a);
            return a;
        } catch (Throwable t) {
            return null;
        }
    }

    static App find(String pkg) {
        for (App a : cached()) if (a.pkg.equals(pkg)) return a;
        return null;
    }

    // ---------- iconos ----------

    private static Drawable bestIcon(PackageManager pm, ResolveInfo ri) {
        try { // la versión de más densidad que tenga la app, para que se vea nítido a 136-182 px
            int res = ri.getIconResource();
            if (res != 0) {
                Resources r = pm.getResourcesForApplication(ri.activityInfo.applicationInfo);
                Drawable d = r.getDrawableForDensity(res, DisplayMetrics.DENSITY_XXXHIGH, null);
                if (d != null) return d;
            }
        } catch (Exception ignored) { }
        return ri.loadIcon(pm);
    }

    private static void paintIcon(PackageManager pm, ResolveInfo ri, App a) {
        Drawable d = bestIcon(pm, ri);
        Bitmap raw = Bitmap.createBitmap(ICON_PX, ICON_PX, Bitmap.Config.ARGB_8888);
        Canvas cv = new Canvas(raw);
        if (d instanceof AdaptiveIconDrawable) {
            // icono adaptable: fondo + primer plano a sangre (Android deja un 25 % de margen alrededor)
            AdaptiveIconDrawable ad = (AdaptiveIconDrawable) d;
            int pad = ICON_PX / 4;
            if (ad.getBackground() != null) { ad.getBackground().setBounds(-pad, -pad, ICON_PX + pad, ICON_PX + pad); ad.getBackground().draw(cv); }
            if (ad.getForeground() != null) { ad.getForeground().setBounds(-pad, -pad, ICON_PX + pad, ICON_PX + pad); ad.getForeground().draw(cv); }
            a.color = averageColor(raw);
            a.icon = raw;
            return;
        }
        d.setBounds(0, 0, ICON_PX, ICON_PX);
        d.draw(cv);
        a.color = averageColor(raw);
        if (opaqueCorners(raw)) { a.icon = raw; return; } // ya es un cuadrado lleno: se usa tal cual
        // icono con transparencia: lo ponemos centrado sobre una baldosa de su color medio
        Bitmap tile = Bitmap.createBitmap(ICON_PX, ICON_PX, Bitmap.Config.ARGB_8888);
        Canvas tc = new Canvas(tile);
        tc.drawColor(darken(a.color, 0.55f));
        int m = Math.round(ICON_PX * 0.14f);
        tc.drawBitmap(raw, null, new RectF(m, m, ICON_PX - m, ICON_PX - m), new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG));
        raw.recycle();
        a.icon = tile;
    }

    private static void paintBanner(PackageManager pm, ActivityInfo ai, App a) {
        Drawable b = null;
        try { b = ai.loadBanner(pm); } catch (Exception ignored) { }
        if (b == null) try { b = ai.applicationInfo.loadBanner(pm); } catch (Exception ignored) { }
        Bitmap bm = Bitmap.createBitmap(BANNER_W, BANNER_H, Bitmap.Config.ARGB_8888);
        Canvas cv = new Canvas(bm);
        if (b != null) {
            b.setBounds(0, 0, BANNER_W, BANNER_H);
            b.draw(cv);
        } else { // sin banner: color de la app + icono + nombre (lo pinta StageView encima si hace falta)
            cv.drawColor(darken(a.color, 0.5f));
            int s = 104;
            cv.drawBitmap(a.icon, null, new RectF(24, (BANNER_H - s) / 2f, 24 + s, (BANNER_H + s) / 2f),
                    new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG));
            Paint tp = new Paint(Paint.ANTI_ALIAS_FLAG);
            tp.setColor(Color.WHITE);
            tp.setTextSize(28);
            tp.setFakeBoldText(true);
            String t = a.label;
            float maxW = BANNER_W - 24 - s - 20 - 16;
            while (t.length() > 1 && tp.measureText(t) > maxW) t = t.substring(0, t.length() - 1);
            if (!t.equals(a.label)) t = t.trim() + "…";
            cv.drawText(t, 24 + s + 20, BANNER_H / 2f + 10, tp);
        }
        a.banner = bm;
    }

    private static boolean opaqueCorners(Bitmap b) {
        int e = 3, w = b.getWidth() - 1 - e, h = b.getHeight() - 1 - e;
        return Color.alpha(b.getPixel(e, e)) > 230 && Color.alpha(b.getPixel(w, e)) > 230
                && Color.alpha(b.getPixel(e, h)) > 230 && Color.alpha(b.getPixel(w, h)) > 230;
    }

    private static int averageColor(Bitmap b) {
        long r = 0, g = 0, bl = 0, n = 0;
        for (int y = 0; y < b.getHeight(); y += 6)
            for (int x = 0; x < b.getWidth(); x += 6) {
                int c = b.getPixel(x, y);
                if (Color.alpha(c) < 128) continue;
                r += Color.red(c); g += Color.green(c); bl += Color.blue(c); n++;
            }
        if (n == 0) return Color.rgb(53, 58, 69);
        return Color.rgb((int) (r / n), (int) (g / n), (int) (bl / n));
    }

    private static int darken(int c, float f) {
        return Color.rgb((int) (Color.red(c) * f), (int) (Color.green(c) * f), (int) (Color.blue(c) * f));
    }

    private AppRepo() {}
}
