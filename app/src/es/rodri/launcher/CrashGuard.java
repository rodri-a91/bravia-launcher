package es.rodri.launcher;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

/**
 * Seguro contra bucles: si la app se cierra por un error varias veces seguidas, el vigilante deja de tapar
 * Google TV un rato. Así un fallo nuestro nunca deja la TV atrapada en "se ha detenido" una y otra vez.
 */
final class CrashGuard {
    private static final int MAX_CRASHES = 3;
    private static final long WINDOW_MS = 2 * 60_000L, BACKOFF_MS = 10 * 60_000L;
    private static boolean installed;

    /** Apunta cada cierre por error (con commit síncrono: el proceso muere justo después). */
    static synchronized void install(Context c) {
        if (installed) return;
        installed = true;
        final SharedPreferences sp = c.getApplicationContext().getSharedPreferences("seguro", Context.MODE_PRIVATE);
        final Thread.UncaughtExceptionHandler prev = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((t, e) -> {
            try {
                long now = System.currentTimeMillis();
                long first = sp.getLong("primero", 0);
                int n = now - first > WINDOW_MS ? 1 : sp.getInt("n", 0) + 1;
                SharedPreferences.Editor ed = sp.edit().putInt("n", n).putLong("primero", n == 1 ? now : first);
                if (n >= MAX_CRASHES) ed.putLong("pausaHasta", now + BACKOFF_MS).putInt("n", 0);
                ed.commit();
            } catch (Throwable ignored) { }
            if (prev != null) prev.uncaughtException(t, e);
        });
    }

    /** true si hay que dejar en paz a Google TV porque hemos fallado varias veces seguidas. */
    static boolean backingOff(Context c) {
        long until = c.getApplicationContext().getSharedPreferences("seguro", Context.MODE_PRIVATE).getLong("pausaHasta", 0);
        boolean b = System.currentTimeMillis() < until;
        if (b) Log.w(HomeWatcher.TAG, "varios fallos seguidos: sin tapar Google TV hasta dentro de "
                + (until - System.currentTimeMillis()) / 1000 + " s");
        return b;
    }

    private CrashGuard() {}
}
