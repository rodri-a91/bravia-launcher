package es.rodri.launcher;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.PowerManager;
import android.util.Log;

/**
 * Tras instalar una versión nueva, Android mata la vieja y se ve lo que hubiera debajo (normalmente Google TV).
 * Si el launcher estaba a la vista en ese momento, lo volvemos a abrir. Android deja abrirlo desde aquí porque
 * nuestro servicio de accesibilidad está conectado. Si aún no lo está (Android lo reconecta unas décimas después;
 * pasó en la TV el 2026-11-03), lo dejamos apuntado y HomeWatcher lo abre en cuanto se conecta.
 */
public class UpdatedReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context c, Intent i) {
        if (!Intent.ACTION_MY_PACKAGE_REPLACED.equals(i.getAction())) return;
        if (!new Prefs(c).wasVisible()) return;
        PowerManager pm = (PowerManager) c.getSystemService(Context.POWER_SERVICE);
        if (pm != null && !pm.isInteractive()) return;
        new Prefs(c).setReopenAt(System.currentTimeMillis());
        try {
            c.startActivity(new Intent(c, HomeActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_NO_ANIMATION));
        } catch (Exception e) {
            Log.w(HomeWatcher.TAG, "no se pudo volver al launcher tras actualizar", e);
        }
    }
}
