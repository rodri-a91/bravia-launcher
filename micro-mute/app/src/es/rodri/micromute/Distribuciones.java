package es.rodri.micromute;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** Receptor vacío: solo existe para que el sistema encuentre la distribución declarada en el manifiesto. */
public final class Distribuciones extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        // Nada: el sistema lee los metadatos, no llama aquí.
    }
}
