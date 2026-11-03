package es.rodri.launcher;

import android.accessibilityservice.AccessibilityService;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.util.Log;
import android.view.accessibility.AccessibilityEvent;

/**
 * Tapa la pantalla de inicio de Google TV (launcherx) con la nuestra.
 *
 * Reglas (probadas en la KD-85X85J):
 *  - launcherx sigue ACTIVADO; solo lo tapamos cuando su pantalla de inicio pasa a primer plano.
 *  - NO se filtran teclas (rompería el volumen mantenido). El botón Inicio se detecta por el aviso del sistema
 *    CLOSE_SYSTEM_DIALOGS con reason=homekey, que esta TV envía al pulsarlo.
 *  - Al encender la TV, launcherx abre DispatchActivity para ir a la última entrada (HDMI). Durante eso y unos
 *    segundos después de encender la pantalla NO tapamos nada (si no, se rompe el arranque: "dispatch timeout").
 *  - Si el usuario abre Google TV desde nuestro botón de arriba, dejamos de tapar hasta la próxima pulsación de Inicio
 *    (o hasta que se apague la pantalla). Nada más la termina: así la búsqueda por voz u otros paneles no nos devuelven aquí.
 *  - Google TV, si lo tapamos justo después de pulsar Inicio, se vuelve a poner delante él solo (su BootModeAppToForeground:
 *    "Background timeout reached, starting home intent") y esa vez su ventana no lleva el nombre de la pantalla de inicio.
 *    Por eso, tras tapar, se comprueba al poco si seguimos delante y, si no, se tapa otra vez (como mucho 2 veces).
 *  - Las pantallas de inicio de Google TV se preguntan a Android (categoría HOME) al arrancar y cuando Google TV se
 *    actualiza, por si cambian de nombre; las dos conocidas se mantienen como reserva.
 */
public class HomeWatcher extends AccessibilityService {
    static final String TAG = "Vigilante";
    static final String GTV = "com.google.android.apps.tv.launcherx";
    static final String GTV_HOME = GTV + ".home.HomeActivity";
    static final String GTV_HOME_BASIC = GTV + ".home.VanillaModeHomeActivity";
    static final String GTV_DISPATCH = GTV + ".coreservices.bootmode.DispatchActivity";

    // Medido en la TV (2026-11-03): el reparto de Google TV al encender acaba ~1,2 s después del encendido.
    // 2,5 s deja más del doble de margen. Al conectarse el servicio (arranque en frío, tras actualizar) se esperan 5 s.
    private static final long QUIET_AFTER_SCREEN_ON_MS = 2500;
    private static final long QUIET_AFTER_DISPATCH_MS = 2500;
    private static final long QUIET_AFTER_CONNECT_MS = 5000;

    /** Google TV abierto a propósito desde nuestro botón: no tapar hasta la próxima pulsación de Inicio. */
    private static volatile boolean pausedForGoogleTv;

    static void pauseForGoogleTv() {
        pausedForGoogleTv = true;
        Log.i(TAG, "pausa: Google TV abierto desde el launcher");
    }

    private final Handler handler = new Handler(Looper.getMainLooper());
    private java.util.Set<String> gtvHomes = defaultHomes();
    private long quietUntil;           // no tapar antes de este instante (uptimeMillis)
    private boolean gtvHomeOnTop;      // la última ventana de primer plano es el inicio de Google TV
    private long lastCover;
    private String lastPkg = "", lastCls = ""; // última ventana de primer plano (sin contar teclado, sistema…)
    private int retries;                         // veces que hemos vuelto a tapar en este mismo Inicio
    private static final int MAX_RETRIES = 2;
    private static final long VERIFY_MS = 900;

    /** Tras tapar: ¿seguimos delante? Si Google TV se ha vuelto a poner encima, tapar otra vez. */
    private final Runnable verify = () -> {
        if (HomeActivity.isResumed() || !gtvShowing()) return;
        if (retries >= MAX_RETRIES) { Log.w(TAG, "Google TV sigue delante tras " + retries + " reintentos: lo dejo"); return; }
        retries++;
        lastCover = 0;
        cover("Google TV se volvió a poner delante, reintento " + retries, true);
    };

    /** Inicio pulsado y aún sin tapar (p. ej. aplazado por una espera): la recomprobación lo tiene en cuenta. */
    private boolean homePending;

    private final Runnable recheck = () -> {
        if (gtvShowing() || homePending) cover("recomprobación", false);
    };

    /**
     * Tras pulsar Inicio, Android SIEMPRE pone delante el inicio de Google TV (START ...launcherx/.home.HomeActivity),
     * pero si Google TV ya estaba delante a veces no llega ningún evento de ventana (visto en la TV, 2026-11-03).
     * Así que no hace falta adivinar: si no estamos delante, tapamos. cover() ya respeta la pausa, la espera y la
     * pantalla apagada; mantener Inicio (panel de Google TV) no manda este aviso.
     */
    private final Runnable afterHome = () -> { homePending = true; cover("Inicio pulsado", false); };

    /** Pantalla apagada y aún sin el aviso de "pantalla encendida": un Inicio ahora es el que la TV manda al encenderse. */
    private boolean awaitingScreenOn;

    /**
     * ¿Está Google TV delante en su pantalla de inicio? Vale el evento de HomeActivity o, si Google TV ya estaba delante
     * (al pulsar Inicio ahí solo cambian ventanas internas, FrameLayout), cualquier ventana suya salvo la de arranque
     * (DispatchActivity) y el panel de mantener Inicio (DashboardActivity).
     */
    private boolean gtvShowing() {
        if (gtvHomeOnTop) return true;
        return GTV.equals(lastPkg) && !GTV_DISPATCH.equals(lastCls)
                && !lastCls.toLowerCase(java.util.Locale.ROOT).contains("dashboard");
    }

    private final BroadcastReceiver receiver = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            String a = i.getAction();
            if (Intent.ACTION_SCREEN_ON.equals(a)) {
                awaitingScreenOn = false;
                quiet(QUIET_AFTER_SCREEN_ON_MS, "pantalla encendida");
            } else if (Intent.ACTION_SCREEN_OFF.equals(a)) {
                awaitingScreenOn = true;
                pausedForGoogleTv = false;
                handler.removeCallbacks(recheck);
                handler.removeCallbacks(afterHome);
                homePending = false;
            } else if (Intent.ACTION_CLOSE_SYSTEM_DIALOGS.equals(a) && "homekey".equals(i.getStringExtra("reason"))) {
                Log.i(TAG, pausedForGoogleTv ? "Inicio pulsado: se acaba la pausa" : "Inicio pulsado");
                pausedForGoogleTv = false;
                if (awaitingScreenOn) {
                    // la TV se está encendiendo: Google TV va a repartir a la última entrada (HDMI); no tocar nada aún
                    quiet(QUIET_AFTER_SCREEN_ON_MS, "Inicio al encender");
                } else {
                    handler.removeCallbacks(afterHome);
                    handler.postDelayed(afterHome, 400);
                }
            } else if (Intent.ACTION_PACKAGE_ADDED.equals(a) || Intent.ACTION_PACKAGE_REMOVED.equals(a)
                    || Intent.ACTION_PACKAGE_CHANGED.equals(a) || Intent.ACTION_PACKAGE_REPLACED.equals(a)) {
                AppRepo.onPackageBroadcast(c, i);
                Uri d = i.getData();
                if (d != null && GTV.equals(d.getSchemeSpecificPart())) loadHomes();
            }
        }
    };

    @Override protected void onServiceConnected() {
        CrashGuard.install(this);
        IntentFilter f = new IntentFilter();
        f.addAction(Intent.ACTION_SCREEN_ON);
        f.addAction(Intent.ACTION_SCREEN_OFF);
        f.addAction(Intent.ACTION_CLOSE_SYSTEM_DIALOGS);
        registerReceiver(receiver, f);
        IntentFilter pf = new IntentFilter();
        pf.addAction(Intent.ACTION_PACKAGE_ADDED);
        pf.addAction(Intent.ACTION_PACKAGE_REMOVED);
        pf.addAction(Intent.ACTION_PACKAGE_CHANGED);
        pf.addAction(Intent.ACTION_PACKAGE_REPLACED);
        pf.addDataScheme("package");
        registerReceiver(receiver, pf);
        loadHomes();
        // recién activado o reiniciado (p. ej. tras actualizar la app): margen por si la TV está arrancando
        quiet(QUIET_AFTER_CONNECT_MS, "servicio conectado");
        Log.i(TAG, "servicio conectado");
        reopenAfterUpdate();
    }

    @Override public void onAccessibilityEvent(AccessibilityEvent e) {
        try {
            if (e == null || e.getEventType() != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return;
            CharSequence p = e.getPackageName(), k = e.getClassName();
            if (p == null) return;
            String pkg = p.toString(), cls = k == null ? "" : k.toString();
            Log.d(TAG, "ventana: " + pkg + " / " + cls);
            if (!isTransient(pkg)) { lastPkg = pkg; lastCls = cls; }

            if (GTV.equals(pkg)) {
                if (GTV_DISPATCH.equals(cls)) {
                    gtvHomeOnTop = false;
                    quiet(QUIET_AFTER_DISPATCH_MS, "DispatchActivity");
                } else if (gtvHomes.contains(cls)) {
                    gtvHomeOnTop = true;
                    cover("inicio de Google TV", false);
                }
                // otras ventanas de Google TV (paneles, menús): no cambian nada
                return;
            }
            if (isTransient(pkg)) return; // teclado, barra del sistema, diálogos: no son "otra app"
            gtvHomeOnTop = false;
        } catch (Throwable t) {
            Log.e(TAG, "error en evento", t); // un fallo aquí nunca debe tumbar el servicio
        }
    }

    /** Tras actualizar la app con el launcher a la vista: si UpdatedReceiver no pudo abrirlo, lo abrimos aquí. */
    private void reopenAfterUpdate() {
        Prefs p = new Prefs(this);
        long at = p.reopenAt();
        if (at == 0) return;
        p.setReopenAt(0);
        if (System.currentTimeMillis() - at > 30_000 || HomeActivity.isResumed()) return;
        Log.i(TAG, "volviendo al launcher tras actualizar");
        try {
            startActivity(new Intent(this, HomeActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_NO_ANIMATION));
        } catch (Throwable t) {
            Log.e(TAG, "no se pudo volver al launcher tras actualizar", t);
        }
    }

    private static java.util.Set<String> defaultHomes() {
        java.util.Set<String> s = new java.util.HashSet<>();
        s.add(GTV_HOME);
        s.add(GTV_HOME_BASIC);
        return s;
    }

    /** Pantallas de inicio que Google TV declara ahora mismo (nombre y, si es un alias, la actividad real). */
    private void loadHomes() {
        java.util.Set<String> s = defaultHomes();
        try {
            Intent home = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).setPackage(GTV);
            for (ResolveInfo ri : getPackageManager().queryIntentActivities(home, PackageManager.MATCH_DISABLED_COMPONENTS)) {
                if (ri.activityInfo == null) continue;
                s.add(ri.activityInfo.name);
                if (ri.activityInfo.targetActivity != null) s.add(ri.activityInfo.targetActivity);
            }
        } catch (Exception e) {
            Log.w(TAG, "no se pudieron leer las pantallas de inicio de Google TV", e);
        }
        gtvHomes = s;
        Log.i(TAG, "pantallas de inicio de Google TV: " + s);
    }

    private static boolean isTransient(String pkg) {
        return pkg.equals("android") || pkg.equals("com.android.systemui")
                || pkg.startsWith("com.google.android.inputmethod") || pkg.equals("com.google.android.tvrecommendations");
    }

    private void quiet(long ms, String why) {
        long until = SystemClock.uptimeMillis() + ms;
        if (until > quietUntil) quietUntil = until;
        handler.removeCallbacks(recheck);
        handler.postAtTime(recheck, quietUntil + 150);
        Log.i(TAG, "sin tapar " + ms + " ms (" + why + ")");
    }

    private void cover(String why, boolean retry) {
        if (!retry) retries = 0;
        if (pausedForGoogleTv) { homePending = false; return; }
        if (CrashGuard.backingOff(this)) return;
        long now = SystemClock.uptimeMillis();
        if (now < quietUntil) { // esperar a que acabe el margen y volver a mirar
            handler.removeCallbacks(recheck);
            handler.postAtTime(recheck, quietUntil + 150);
            return;
        }
        PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
        if (pm != null && !pm.isInteractive()) return;
        if (HomeActivity.isResumed()) { homePending = false; return; }
        if (now - lastCover < 600) { // dos eventos seguidos: uno basta, pero se comprueba otra vez por si acaso
            handler.removeCallbacks(recheck);
            handler.postDelayed(recheck, 700);
            return;
        }
        lastCover = now;
        Log.i(TAG, "tapando Google TV (" + why + ")");
        try {
            Intent i = new Intent(this, HomeActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_NO_ANIMATION)
                    .putExtra(HomeActivity.EXTRA_FROM_WATCHER, true);
            startActivity(i);
            homePending = false;
            handler.removeCallbacks(verify);
            handler.postDelayed(verify, VERIFY_MS);
        } catch (Throwable t) {
            Log.e(TAG, "no se pudo abrir el launcher", t);
        }
    }

    @Override public void onInterrupt() { }

    @Override public void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        try { unregisterReceiver(receiver); } catch (Exception ignored) { }
        super.onDestroy();
    }
}
