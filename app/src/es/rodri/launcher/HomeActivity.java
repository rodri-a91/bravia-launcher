package es.rodri.launcher;

import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.ComponentCallbacks2;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Color;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.media.tv.TvContract;
import android.media.tv.TvInputManager;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.InputType;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;

import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** La pantalla del launcher. Carga fotos, apps y el tiempo en segundo plano y se lo pasa a StageView. */
public class HomeActivity extends Activity implements StageView.Host {
    static final String EXTRA_FROM_WATCHER = "desdeVigilante";
    private static final String TAG = "Launcher";
    private static final long WEATHER_EVERY_MS = 30 * 60_000L, WEATHER_RETRY_MS = 5 * 60_000L, WEATHER_MAX_AGE_MS = 3 * 3600_000L;

    private static volatile boolean resumed;

    static boolean isResumed() { return resumed; }

    /** Última foto cargada: sobrevive mientras viva el proceso, para que tapar Google TV sea instantáneo. */
    private static Backgrounds.Loaded cachedPhoto;

    private final ExecutorService bg = Executors.newSingleThreadExecutor();
    private final Handler ui = new Handler(Looper.getMainLooper());
    private Prefs prefs;
    private StageView stage;
    private EditText cityEdit;
    private String loadingPhotoId;
    private boolean weatherBusy, weatherPending;
    /** Se abrió una app desde aquí: al volver (con Atrás, sin pasar por Inicio) se empieza otra vez en la primera app. */
    private boolean appLaunched;
    private long weatherLastTry;

    private final BroadcastReceiver ticks = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) { onMinute(); }
    };

    /** Encender/apagar una consola cambia el estado de su HDMI: la fila se actualiza aunque el launcher no se vea. */
    private TvInputManager tvInputs;
    private final TvInputManager.TvInputCallback inputWatch = new TvInputManager.TvInputCallback() {
        @Override public void onInputStateChanged(String inputId, int state) { refreshInputs(); }
        @Override public void onInputAdded(String inputId) { refreshInputs(); }
        @Override public void onInputRemoved(String inputId) { refreshInputs(); }
    };

    private final BroadcastReceiver packages = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            AppRepo.onPackageBroadcast(c, i);
            if (resumed) loadApps();
        }
    };

    // =====================================================================================
    // ciclo de vida
    // =====================================================================================

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        CrashGuard.install(this);
        prefs = new Prefs(this);
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);
        stage = new StageView(this, prefs, this);
        root.addView(stage, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        cityEdit = buildCityEdit();
        root.addView(cityEdit, new FrameLayout.LayoutParams(0, 0));
        setContentView(root);

        WindowInsetsController ic = getWindow().getInsetsController();
        if (ic != null) {
            ic.hide(WindowInsets.Type.systemBars());
            ic.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
        }

        IntentFilter pf = new IntentFilter();
        pf.addAction(Intent.ACTION_PACKAGE_ADDED);
        pf.addAction(Intent.ACTION_PACKAGE_REMOVED);
        pf.addAction(Intent.ACTION_PACKAGE_CHANGED);
        pf.addAction(Intent.ACTION_PACKAGE_REPLACED);
        pf.addDataScheme("package");
        registerReceiver(packages, pf);

        tvInputs = getSystemService(TvInputManager.class);
        if (tvInputs != null) {
            try { tvInputs.registerCallback(inputWatch, ui); } catch (Exception e) { Log.w(TAG, "sin aviso de HDMI: " + e); }
        }
        refreshInputs();

        if (cachedPhoto != null) stage.setPhoto(cachedPhoto, false);
        List<AppRepo.App> cached = AppRepo.cached();
        if (!cached.isEmpty()) stage.setApps(cached);
        if (AppRepo.isDirty()) loadApps();
        stage.requestFocus();
    }

    @Override protected void onResume() {
        super.onResume();
        resumed = true;
        prefs.setVisible(true);
        if (prefs.reopenAt() != 0) prefs.setReopenAt(0); // ya estamos delante
        checkHomeService();
        refreshInputs(); // por si se perdió algún aviso
        if (appLaunched) { appLaunched = false; stage.resetToHome(); }
        IntentFilter f = new IntentFilter(Intent.ACTION_TIME_TICK);
        f.addAction(Intent.ACTION_TIME_CHANGED);
        f.addAction(Intent.ACTION_TIMEZONE_CHANGED);
        registerReceiver(ticks, f);
        if (AppRepo.isDirty()) loadApps();
        refreshPhoto(true);
        updateWeatherText();
        refreshWeather(false);
        stage.requestFocus();
        stage.tick();
    }

    @Override protected void onPause() {
        resumed = false;
        prefs.setVisible(false);
        try { unregisterReceiver(ticks); } catch (Exception ignored) { }
        if (cityEdit.getVisibility() == View.VISIBLE) finishCityEdit(false);
        stage.onHidden();
        super.onPause();
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        if (cityEdit.getVisibility() == View.VISIBLE) finishCityEdit(false);
        stage.resetToHome(); // botón Inicio: todo cerrado, en la fila
    }

    @Override protected void onDestroy() {
        try { unregisterReceiver(packages); } catch (Exception ignored) { }
        if (tvInputs != null) try { tvInputs.unregisterCallback(inputWatch); } catch (Exception ignored) { }
        bg.shutdown();
        super.onDestroy();
    }

    @Override public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        // si la TV va justa de memoria y no se nos ve, soltamos la foto (se vuelve a cargar al volver)
        boolean low = level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW || level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL
                || level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND;
        if (low && !resumed) {
            cachedPhoto = null;
            stage.setPhoto(null, false);
            Log.i(TAG, "memoria baja: foto liberada");
        }
    }

    @SuppressWarnings("deprecation")
    @Override public void onBackPressed() {
        // nunca salimos con Atrás: debajo está Google TV (StageView ya gestiona Atrás)
        if (cityEdit.getVisibility() == View.VISIBLE) finishCityEdit(false);
    }

    @Override public boolean dispatchKeyEvent(KeyEvent e) {
        if (cityEdit.getVisibility() == View.VISIBLE) {
            if (!cityEdit.hasFocus()) cityEdit.requestFocus();
            return super.dispatchKeyEvent(e);
        }
        if (stage.handleKey(e)) return true;
        return super.dispatchKeyEvent(e);
    }

    // =====================================================================================
    // cargas en segundo plano
    // =====================================================================================

    private void refreshInputs() { stage.setInputs(Inputs.active(this)); }

    private void loadApps() {
        final Context app = getApplicationContext();
        bg.execute(() -> {
            final List<AppRepo.App> l = AppRepo.load(app);
            ui.post(() -> stage.setApps(l));
        });
    }

    private void refreshPhoto(final boolean fade) {
        final Backgrounds.Photo want = Backgrounds.pick(this, prefs);
        if (want == null) return;
        Backgrounds.Photo cur = stage.currentPhoto();
        if (cur != null && cur.id.equals(want.id)) return;
        if (want.id.equals(loadingPhotoId)) return;
        loadingPhotoId = want.id;
        final Context app = getApplicationContext();
        bg.execute(() -> {
            final Backgrounds.Loaded l = Backgrounds.load(app, want);
            ui.post(() -> {
                if (want.id.equals(loadingPhotoId)) loadingPhotoId = null;
                if (l == null) return;
                cachedPhoto = l;
                stage.setPhoto(l, fade && stage.currentPhoto() != null);
            });
        });
    }

    private void onMinute() {
        stage.tick();
        refreshPhoto(true);
        refreshWeather(false);
    }

    // =====================================================================================
    // el tiempo (solo si está encendido, solo con la pantalla a la vista)
    // =====================================================================================

    private void updateWeatherText() {
        String t;
        if (!prefs.is("wx", "on")) t = "";
        else if (prefs.city().isEmpty()) t = "Elige tu ciudad en los ajustes del launcher";
        else if (prefs.geoMissing()) t = "No encuentro «" + prefs.city() + "». Revisa la ciudad en los ajustes";
        else if (prefs.geo() != null && prefs.wxTime() > 0 && System.currentTimeMillis() - prefs.wxTime() < WEATHER_MAX_AGE_MS)
            t = Weather.describe(prefs.wxTemp(), prefs.wxCode(), prefs.wxDay()) + " · " + prefs.city(); // como la escribió el usuario (GeoNames llama "Aljarafe" a Mairena del Aljarafe)
        else t = "";
        stage.setWeatherText(t);
    }

    private void refreshWeather(boolean force) {
        if (!prefs.is("wx", "on") || prefs.city().isEmpty() || !resumed) return;
        if (weatherBusy) { if (force) weatherPending = true; return; } // p. ej. ciudad cambiada a mitad de consulta
        long now = System.currentTimeMillis();
        if (!force) {
            if (prefs.geoMissing()) return;
            if (prefs.geo() != null && now - prefs.wxTime() < WEATHER_EVERY_MS) return;
            if (now - weatherLastTry < WEATHER_RETRY_MS) return; // sin red: no insistir cada minuto
        }
        weatherBusy = true;
        weatherLastTry = now;
        final String city = prefs.city();
        bg.execute(() -> {
            try {
                double[] geo = prefs.geo();
                if (geo == null) {
                    Weather.Place p = Weather.geocode(city);
                    if (p == null) { prefs.setGeoMissing(city); geo = null; }
                    else { prefs.setGeo(city, p.lat, p.lon, p.name); geo = new double[] { p.lat, p.lon }; }
                }
                if (geo != null && city.equals(prefs.city())) {
                    Weather.Now n = Weather.current(geo[0], geo[1]);
                    prefs.setWeather(n.temp, n.code, n.day, System.currentTimeMillis());
                }
            } catch (Exception e) {
                Log.w(TAG, "el tiempo no ha podido actualizarse: " + e);
            }
            ui.post(() -> {
                weatherBusy = false;
                updateWeatherText();
                stage.invalidate();
                if (weatherPending) { weatherPending = false; refreshWeather(true); }
            });
        });
    }

    /**
     * ¿Está activado nuestro servicio de accesibilidad? Si no (Android lo apaga, por ejemplo, al forzar la detención
     * de la app), el botón Inicio lleva a Google TV: lo avisamos en vez de fallar en silencio.
     */
    private void checkHomeService() {
        boolean on = false;
        try {
            ComponentName me = new ComponentName(this, HomeWatcher.class);
            String list = Settings.Secure.getString(getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
            boolean enabled = Settings.Secure.getInt(getContentResolver(), Settings.Secure.ACCESSIBILITY_ENABLED, 0) == 1;
            if (list != null && enabled)
                for (String s : list.split(":")) if (me.equals(ComponentName.unflattenFromString(s))) on = true;
        } catch (Exception e) {
            on = true; // si no se puede saber, mejor no molestar
        }
        stage.setNotice(on ? "" : "El botón Inicio no está activado: Inicio llevará a Google TV. Actívalo en Ajustes > Accesibilidad.");
    }

    // =====================================================================================
    // StageView.Host
    // =====================================================================================

    /**
     * Sin ninguna transición: la app aparece de golpe. Las transiciones las pinta el sistema y en esta TV
     * ninguna iba fluida (medido el 2026-11-03): "crecer desde el icono" iba a saltos y lo que crecía era la
     * ventana negra de arranque; el fundido estándar, ~45 fps con saltos y un parón previo de ~140 ms.
     */
    @Override public void launch(AppRepo.App a) {
        if (a.input != null) { launchInput(a); return; }
        Intent i = getPackageManager().getLeanbackLaunchIntentForPackage(a.pkg);
        if (i == null) i = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER).setComponent(a.component);
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED
                | Intent.FLAG_ACTIVITY_NO_ANIMATION);
        try {
            startActivity(i);
            appLaunched = true;
        } catch (Exception e) {
            Log.w(TAG, "no se pudo abrir " + a.pkg, e);
            stage.toast("No se pudo abrir " + a.label);
        }
    }

    /** Cambia a la entrada HDMI con el intent estándar de Android; lo abre la app de TV de Sony (tvx). */
    private void launchInput(AppRepo.App a) {
        Intent i = new Intent(Intent.ACTION_VIEW, TvContract.buildChannelUriForPassthroughInput(a.input))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_NO_ANIMATION);
        try {
            startActivity(i);
            appLaunched = true;
        } catch (Exception e) {
            Log.w(TAG, "no se pudo abrir " + a.input, e);
            stage.toast("No se pudo abrir " + a.label);
        }
    }

    @Override public void openGoogleTv() {
        HomeWatcher.pauseForGoogleTv(); // no taparlo hasta la próxima vez que se pulse Inicio
        Intent i = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
                .setComponent(new ComponentName(HomeWatcher.GTV, HomeWatcher.GTV_HOME))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        if (!start(i)) stage.toast("No se pudo abrir Google TV");
    }

    @Override public void openNetworkSettings() {
        if (!start(new Intent(Settings.ACTION_WIFI_SETTINGS)) && !start(new Intent(Settings.ACTION_WIRELESS_SETTINGS))
                && !start(new Intent(Settings.ACTION_SETTINGS))) stage.toast("No se pudieron abrir los ajustes de red");
    }

    @Override public void openTvSettings() {
        if (!start(new Intent(Settings.ACTION_SETTINGS))) stage.toast("No se pudieron abrir los ajustes");
    }

    @Override public void openAppInfo(AppRepo.App a) {
        if (!start(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", a.pkg, null))))
            stage.toast("No se pudo abrir la información de " + a.label);
    }

    @Override public void uninstall(AppRepo.App a) {
        if (!start(new Intent(Intent.ACTION_DELETE, Uri.fromParts("package", a.pkg, null))))
            stage.toast("No se pudo desinstalar " + a.label);
    }

    @Override public void settingChanged(String key) {
        switch (key) {
            case "season": case "every": refreshPhoto(true); break;
            case "wx": case "city": updateWeatherText(); refreshWeather(true); break;
            default: break;
        }
        stage.invalidate();
    }

    private boolean start(Intent i) {
        try {
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);
            return true;
        } catch (Exception e) {
            Log.w(TAG, "no se pudo abrir " + i, e);
            return false;
        }
    }

    // =====================================================================================
    // campo de la ciudad (un EditText de verdad, para que salga el teclado de la TV)
    // =====================================================================================

    private EditText buildCityEdit() {
        EditText e = new EditText(this);
        e.setVisibility(View.GONE);
        e.setSingleLine(true);
        e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_WORDS);
        e.setImeOptions(EditorInfo.IME_ACTION_DONE | EditorInfo.IME_FLAG_NO_EXTRACT_UI | EditorInfo.IME_FLAG_NO_FULLSCREEN);
        e.setHint("Escribe tu ciudad");
        e.setGravity(Gravity.CENTER_VERTICAL);
        e.setFilters(new android.text.InputFilter[] { new android.text.InputFilter.LengthFilter(40) });
        try {
            e.setTypeface(new Typeface.Builder(getAssets(), "fuentes/Manrope.ttf").setFontVariationSettings("'wght' 600").build());
        } catch (Exception ignored) { }
        e.setOnEditorActionListener((v, actionId, ev) -> {
            if (actionId == EditorInfo.IME_ACTION_DONE || actionId == EditorInfo.IME_NULL) { finishCityEdit(true); return true; }
            return false;
        });
        e.setOnKeyListener((v, keyCode, ev) -> {
            if (keyCode == KeyEvent.KEYCODE_BACK || keyCode == KeyEvent.KEYCODE_ESCAPE) {
                if (ev.getAction() == KeyEvent.ACTION_UP) finishCityEdit(false);
                return true;
            }
            if ((keyCode == KeyEvent.KEYCODE_ENTER || keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER) && ev.getAction() == KeyEvent.ACTION_UP) {
                finishCityEdit(true);
                return true;
            }
            return false;
        });
        return e;
    }

    @Override public void editCity(RectF f, boolean light) {
        float s = stage.getWidth() / StageView.W;
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams((int) (f.width() * s), (int) (f.height() * s));
        lp.leftMargin = (int) (f.left * s);
        lp.topMargin = (int) (f.top * s);
        cityEdit.setLayoutParams(lp);
        int col = light ? Color.WHITE : 0xFF15171B; // texto sobre la fila enfocada
        GradientDrawable bgd = new GradientDrawable();
        bgd.setCornerRadius(12 * s);
        bgd.setStroke(Math.max(1, Math.round(2 * s)), col);
        bgd.setColor(Color.TRANSPARENT);
        cityEdit.setBackground(bgd);
        cityEdit.setTextColor(col);
        cityEdit.setHintTextColor((col & 0xFFFFFF) | 0x99000000);
        cityEdit.setTextSize(TypedValue.COMPLEX_UNIT_PX, 26 * s);
        cityEdit.setPadding((int) (14 * s), 0, (int) (14 * s), 0);
        cityEdit.setText(prefs.city());
        cityEdit.setSelection(cityEdit.getText().length());
        cityEdit.setVisibility(View.VISIBLE);
        cityEdit.requestFocus();
        InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        cityEdit.post(() -> { if (imm != null) imm.showSoftInput(cityEdit, InputMethodManager.SHOW_IMPLICIT); });
    }

    private void finishCityEdit(boolean save) {
        if (cityEdit.getVisibility() != View.VISIBLE) return;
        String v = save ? cityEdit.getText().toString().trim() : null;
        InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        if (imm != null) imm.hideSoftInputFromWindow(cityEdit.getWindowToken(), 0);
        cityEdit.setVisibility(View.GONE);
        stage.requestFocus();
        stage.cityDone(v);
    }
}
