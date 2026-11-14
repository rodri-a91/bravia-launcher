package es.rodri.launcher;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.BlurMaskFilter;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorMatrix;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.view.KeyEvent;
import android.view.View;
import android.view.animation.Interpolator;
import android.view.animation.PathInterpolator;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Toda la pantalla del launcher, dibujada como la maqueta: un escenario de 1920x1080 escalado a la pantalla.
 * Lleva la misma máquina de estados de teclas que la maqueta v10 (fila, arriba, todas las apps, menú, mover, ajustes).
 */
@SuppressLint("ViewConstructor")
final class StageView extends View {

    /** Lo que la vista pide a la actividad (abrir apps, ajustes del sistema, teclado para la ciudad…). */
    interface Host {
        void launch(AppRepo.App a);
        void openGoogleTv();
        void openNetworkSettings();
        void openTvSettings();
        void openAppInfo(AppRepo.App a);
        void uninstall(AppRepo.App a);
        void editCity(RectF fieldDesign, boolean light);
        void settingChanged(String key);
    }

    enum Mode { DOCK, IDLE, TOP, GRID, MENU, MOVE, SET }

    static final float W = 1920f, H = 1080f;
    private static final int HOLD_MS = 550, COLS = 6;
    /** La fila: tus apps (máx. 6) + las entradas HDMI encendidas delante (hay 4 HDMI). */
    private static final int MAX_ROW = Prefs.MAX_FAVS + 4;
    private static final Interpolator EASE = new PathInterpolator(.2f, .8f, .2f, 1f);
    private static final String[] TOP_NAMES = { "Google TV", "Ajustes de red", "Ajustes de la TV", "Ajustes del launcher" };
    private static final int[] TOP_ICONS = { R.drawable.ic_tv, R.drawable.ic_wifi, R.drawable.ic_gear, R.drawable.ic_sliders };

    // ---------- animaciones sencillas (valor que va de A a B con la curva de la maqueta) ----------
    private final List<Anim> anims = new ArrayList<>();

    private final class Anim {
        float from, to, value;
        long start, dur;
        boolean running;

        Anim(float v) { from = to = value = v; anims.add(this); }

        void set(float target, long ms) {
            if (target == to) return;
            from = value; to = target; start = SystemClock.uptimeMillis(); dur = ms; running = true;
        }

        void snap(float v) { from = to = value = v; running = false; }

        float get() { return value; }

        void step(long now) {
            if (!running) { value = to; return; }
            float t = dur <= 0 ? 1 : (now - start) / (float) dur;
            if (t >= 1) { running = false; value = to; return; }
            value = from + (to - from) * EASE.getInterpolation(Math.max(0, t));
        }
    }

    private final Prefs prefs;
    private final Host host;
    private final Handler handler = new Handler(Looper.getMainLooper());

    // ---------- estado (igual que en la maqueta) ----------
    private Mode mode = Mode.DOCK, menuFrom = Mode.DOCK;
    private boolean rowVisible = true;
    private int di, gi, ti;
    private int setCol, setCi, setIi;
    private boolean editingCity;
    private List<AppRepo.App> apps = Collections.emptyList();
    private List<AppRepo.App> row = new ArrayList<>(); // la fila tal como se ve: entradas HDMI encendidas + apps
    private List<AppRepo.App> inputs = Collections.emptyList(); // entradas HDMI encendidas (Inputs.active)

    private Backgrounds.Loaded photo, prevPhoto;
    private String weatherText = "";
    private String toastText = "";
    private String notice = ""; // aviso fijo abajo a la izquierda (p. ej. servicio de Inicio apagado)

    private static final class MenuItem {
        final String text; final boolean off; final Runnable action;
        MenuItem(String t, boolean o, Runnable a) { text = t; off = o; action = a; }
    }
    private final List<MenuItem> menu = new ArrayList<>();
    private String menuTitle = "";
    private int menuIndex;
    private final RectF menuRect = new RectF();

    private boolean holdPending, holdConsumed;
    private final Runnable holdRunnable = () -> { holdPending = false; holdConsumed = true; openMenu(); };
    private final Runnable hideToast = () -> { this.toastA.set(0, 300); invalidate(); }; // this.: se declara más abajo

    // ---------- valores animados ----------
    private final Anim photoA = new Anim(1), rowA = new Anim(1), gridA = new Anim(0), setA = new Anim(0), topA = new Anim(1),
            topTipA = new Anim(0), hintA = new Anim(0), toastA = new Anim(0), tipX = new Anim(-1), gridScroll = new Anim(0);
    private final Anim[] dockF = new Anim[MAX_ROW], topF = new Anim[4];
    private Anim[] gridF = new Anim[0];

    // ---------- pintura ----------
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG), stroke = new Paint(Paint.ANTI_ALIAS_FLAG),
            bmp = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG), shadow = new Paint(Paint.ANTI_ALIAS_FLAG),
            iconP = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
    private final TextPaint tp = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final Map<String, Typeface> faces = new HashMap<>();
    private final Map<String, Bitmap> shadows = new HashMap<>();
    private final Map<String, String> ellipsized = new HashMap<>();
    private final Paint shadowP = new Paint(Paint.FILTER_BITMAP_FLAG);
    private StaticLayout helpLayout;
    private String helpText;
    private int helpColor;
    private final Map<Bitmap, BitmapShader> shaders = new java.util.WeakHashMap<>();
    private final ColorMatrixColorFilter saturate, mono;
    private final Path path = new Path(), path2 = new Path();
    private final RectF r1 = new RectF(), r2 = new RectF(), full = new RectF(0, 0, W, H);
    private final Matrix mx = new Matrix();
    private final Drawable[] topIcons = new Drawable[4];
    private final Drawable chevron;
    private LinearGradient shade;
    private final SimpleDateFormat timeFmt = new SimpleDateFormat("HH:mm", Locale.getDefault());
    private final SimpleDateFormat dateFmt = new SimpleDateFormat("EEEE, d 'de' MMMM", new Locale("es", "ES"));

    StageView(Context c, Prefs prefs, Host host) {
        super(c);
        this.prefs = prefs;
        this.host = host;
        setFocusable(true);
        setFocusableInTouchMode(true);
        for (int i = 0; i < dockF.length; i++) dockF[i] = new Anim(0);
        for (int i = 0; i < topF.length; i++) topF[i] = new Anim(0);
        for (int i = 0; i < 4; i++) topIcons[i] = c.getDrawable(TOP_ICONS[i]).mutate();
        chevron = c.getDrawable(R.drawable.ic_chevron).mutate();
        ColorMatrix s = new ColorMatrix();
        s.setSaturation(1.7f);
        saturate = new ColorMatrixColorFilter(s);
        ColorMatrix m = new ColorMatrix();
        m.setSaturation(0);
        ColorMatrix b = new ColorMatrix();
        b.setScale(1.15f, 1.15f, 1.15f, 1);
        m.postConcat(b);
        mono = new ColorMatrixColorFilter(m);
        stroke.setStyle(Paint.Style.STROKE);
        shade = new LinearGradient(0, 0, 0, H, new int[] { 0x4D000000, 0, 0, 0x66000000 }, new float[] { 0, .28f, .6f, 1 }, Shader.TileMode.CLAMP);
        resetToHome();
    }

    // =====================================================================================
    // datos que llegan de fuera
    // =====================================================================================

    void setApps(List<AppRepo.App> list) {
        apps = list;
        Anim[] g = new Anim[list.size()];
        for (int i = 0; i < g.length; i++) g[i] = i < gridF.length ? gridF[i] : new Anim(0);
        gridF = g;
        // primera vez: favoritos por defecto (los que estén instalados). Después NO se poda nada aquí: una app que
        // falta puede estar actualizándose; solo una desinstalación real la quita (AppRepo.onPackageBroadcast).
        if (!list.isEmpty() && !prefs.hasFavs()) {
            List<String> ok = new ArrayList<>();
            for (String p : Prefs.DEFAULT_FAVS) if (findApp(p) != null) ok.add(p);
            prefs.setFavs(ok);
        }
        rebuildRow();
        gi = Math.max(0, Math.min(gi, apps.size() - 1));
        sync();
    }

    /**
     * Entradas HDMI encendidas (cambian solas: encender o apagar la consola).
     * - Se enciende una y estás en la fila → el foco salta a ella (petición del usuario, 2026-11-14).
     * - Si no (se apaga, o estás en un menú, moviendo, en Todas las apps o en ajustes), el foco se queda en la misma
     *   baldosa; si esa baldosa desaparece, pasa a la primera. Al volver a Inicio el foco va a la primera igualmente.
     */
    void setInputs(List<AppRepo.App> list) {
        if (sameKeys(list, inputs)) return;
        AppRepo.App cur = inDockFocus() && di < row.size() ? row.get(di) : null;
        AppRepo.App turnedOn = null;
        for (AppRepo.App a : list) if (!inputs.contains(a)) { turnedOn = a; break; }
        boolean onRow = mode == Mode.DOCK;
        inputs = list;
        // el menú de la fila y "Mover" apuntan a posiciones que acaban de cambiar: se cierran
        if (mode == Mode.MOVE || (mode == Mode.MENU && menuFrom == Mode.DOCK)) { mode = Mode.DOCK; menu.clear(); }
        rebuildRow();
        if (onRow && turnedOn != null) cur = turnedOn;
        int i = cur == null ? -1 : row.indexOf(cur);
        di = i < 0 ? 0 : i;
        sync();
    }

    private static boolean sameKeys(List<AppRepo.App> a, List<AppRepo.App> b) {
        if (a.size() != b.size()) return false;
        for (int i = 0; i < a.size(); i++) if (!a.get(i).pkg.equals(b.get(i).pkg)) return false;
        return true;
    }

    void setPhoto(Backgrounds.Loaded p, boolean fade) {
        if (p == null) { photo = null; prevPhoto = null; invalidate(); return; } // memoria baja: se suelta
        if (photo != null && photo.photo.id.equals(p.photo.id)) return;
        prevPhoto = fade ? photo : null;
        photo = p;
        if (fade && prevPhoto != null) { photoA.snap(0); photoA.set(1, 500); } else photoA.snap(1);
        invalidate();
    }

    Backgrounds.Photo currentPhoto() { return photo == null ? null : photo.photo; }

    void setNotice(String s) {
        if (s == null) s = "";
        if (!s.equals(notice)) { notice = s; invalidate(); }
    }

    void setWeatherText(String s) {
        if (s == null) s = "";
        if (!s.equals(weatherText)) { weatherText = s; invalidate(); }
    }

    /**
     * Botón Inicio (o volver de una app): todo cerrado, en la fila y con el foco en la PRIMERA app. Con "Más usadas"
     * la fila se reordena al volver, así que conservar la posición dejaba el foco en otra app (petición del usuario).
     */
    void resetToHome() {
        cancelHold();
        if (editingCity) { editingCity = false; }
        menu.clear();
        rowVisible = !prefs.is("row", "down");
        mode = rowMode();
        di = 0;
        setCol = 0;
        gridScroll.snap(0);
        rebuildRow();
        sync();
        // sin animaciones al aparecer: la pantalla tiene que estar quieta al tapar Google TV
        for (Anim a : anims) a.snap(a.to);
        invalidate();
    }

    void onHidden() { cancelHold(); }

    void cityDone(String city) {
        editingCity = false;
        if (city != null && !city.trim().equals(prefs.city())) { prefs.setCity(city.trim()); host.settingChanged("city"); }
        sync();
    }

    boolean isEditingCity() { return editingCity; }

    void tick() { invalidate(); } // reloj, tema automático

    void toast(String msg) {
        toastText = msg;
        toastA.set(1, 300);
        handler.removeCallbacks(hideToast);
        handler.postDelayed(hideToast, 1700);
        invalidate();
    }

    // =====================================================================================
    // modelo
    // =====================================================================================

    private AppRepo.App findApp(String pkg) {
        for (AppRepo.App a : apps) if (a.pkg.equals(pkg)) return a;
        return null;
    }

    private void rebuildRow() {
        List<AppRepo.App> r = new ArrayList<>();
        for (String p : prefs.favs()) { AppRepo.App a = findApp(p); if (a != null) r.add(a); }
        if (prefs.is("order", "used")) {
            final Map<String, Integer> u = new HashMap<>();
            for (AppRepo.App a : r) u.put(a.pkg, prefs.uses(a.pkg));
            Collections.sort(r, (x, y) -> u.get(y.pkg) - u.get(x.pkg)); // estable: empates en orden manual
        } else if (prefs.is("order", "recent")) {
            final Map<String, Long> t = new HashMap<>();
            for (AppRepo.App a : r) t.put(a.pkg, prefs.lastUse(a.pkg));
            // la última abierta primero; las que nunca se han abierto, al final en orden manual (orden estable)
            Collections.sort(r, (x, y) -> Long.compare(t.get(y.pkg), t.get(x.pkg)));
        }
        r.addAll(0, inputs); // las consolas encendidas, siempre delante y fuera del máximo de 6
        row = r;
        di = Math.max(0, Math.min(di, row.size() - 1));
    }

    /** Guarda el orden de la fila; las que no se ven ahora (p. ej. actualizándose) se conservan al final. */
    private void saveRowOrder() {
        List<String> favs = new ArrayList<>();
        for (AppRepo.App a : row) if (a.input == null) favs.add(a.pkg);
        for (String p : prefs.favs()) if (!favs.contains(p)) favs.add(p);
        prefs.setFavs(favs);
    }

    private void addFav(String pkg) {
        List<String> favs = prefs.favs();
        favs.add(pkg);
        // para hacer sitio solo se descartan favoritos que ya no están instalados
        for (int i = 0; i < favs.size() && favs.size() > Prefs.MAX_FAVS; ) {
            if (findApp(favs.get(i)) == null) favs.remove(i); else i++;
        }
        prefs.setFavs(favs);
    }

    private void removeFav(String pkg) {
        List<String> favs = prefs.favs();
        favs.remove(pkg);
        prefs.setFavs(favs);
    }

    private Mode rowMode() { return prefs.is("row", "down") && !rowVisible ? Mode.IDLE : Mode.DOCK; }

    private boolean inDockFocus() { return mode == Mode.DOCK || mode == Mode.MOVE || (mode == Mode.MENU && menuFrom == Mode.DOCK); }

    private boolean inGridFocus() { return mode == Mode.GRID || (mode == Mode.MENU && menuFrom == Mode.GRID); }

    boolean isLight() {
        String t = prefs.get("theme");
        if ("light".equals(t)) return true;
        if ("dark".equals(t)) return false;
        Calendar now = Calendar.getInstance();
        double h = now.get(Calendar.HOUR_OF_DAY) + now.get(Calendar.MINUTE) / 60.0;
        double[] geo = prefs.is("wx", "on") ? prefs.geo() : null;
        if (geo != null) {
            double[] rs = SunCalc.riseSet(now, geo[0], geo[1]);
            if (rs != null) return h >= rs[0] && h < rs[1];
        }
        return h >= 7 && h < 19;
    }

    /** Pone los objetivos de todas las animaciones según el estado y redibuja. */
    private void sync() {
        boolean rowHidden = prefs.is("row", "down") && !rowVisible;
        rowA.set(inGridFocus() || mode == Mode.SET || rowHidden ? 0 : 1, 450);
        gridA.set(inGridFocus() ? 1 : 0, 450);
        setA.set(mode == Mode.SET ? 1 : 0, 400);
        topA.set(mode == Mode.SET ? 0 : 1, 300);
        topTipA.set(mode == Mode.TOP ? 1 : 0, 200);
        hintA.set(rowHidden && mode != Mode.SET && !inGridFocus() ? .8f : 0, 300);
        for (int i = 0; i < dockF.length; i++) dockF[i].set(inDockFocus() && i == di ? 1 : 0, 220);
        for (int i = 0; i < gridF.length; i++) gridF[i].set(inGridFocus() && i == gi ? 1 : 0, 220);
        for (int i = 0; i < topF.length; i++) topF[i].set(mode == Mode.TOP && i == ti ? 1 : 0, 200);
        layoutDock();
        if (inDockFocus() && di < row.size()) {
            float x = itemX[di] + itemW[di] / 2f;
            if (tipX.get() < 0) tipX.snap(x); else tipX.set(x, 220);
        }
        if (inGridFocus()) {
            // se desplaza de fila entera en fila entera: así ninguna fila queda a medias bajo el título
            int r = gi / COLS, visible = (int) ((GRID_VIEW_H + 34) / GRID_PITCH);
            int first = Math.round(gridScroll.to / GRID_PITCH);
            if (r < first) first = r;
            else if (r >= first + visible) first = r - visible + 1;
            gridScroll.set(first * GRID_PITCH, 300);
        } else if (mode != Mode.MENU) gridScroll.set(0, 300);
        invalidate();
    }

    // =====================================================================================
    // teclas (mismo comportamiento que la maqueta)
    // =====================================================================================

    boolean handleKey(KeyEvent e) {
        int k = e.getKeyCode();
        int dir = 0; // 1 izq, 2 der, 3 arriba, 4 abajo
        if (k == KeyEvent.KEYCODE_DPAD_LEFT) dir = 1;
        else if (k == KeyEvent.KEYCODE_DPAD_RIGHT) dir = 2;
        else if (k == KeyEvent.KEYCODE_DPAD_UP) dir = 3;
        else if (k == KeyEvent.KEYCODE_DPAD_DOWN) dir = 4;
        boolean enter = k == KeyEvent.KEYCODE_DPAD_CENTER || k == KeyEvent.KEYCODE_ENTER
                || k == KeyEvent.KEYCODE_NUMPAD_ENTER || k == KeyEvent.KEYCODE_BUTTON_A;
        boolean back = k == KeyEvent.KEYCODE_BACK || k == KeyEvent.KEYCODE_ESCAPE || k == KeyEvent.KEYCODE_BUTTON_B;
        if (dir == 0 && !enter && !back) return false; // volumen, canales, etc.: para el sistema

        if (e.getAction() == KeyEvent.ACTION_UP) {
            if (enter) enterUp();
            return true;
        }
        if (e.getAction() != KeyEvent.ACTION_DOWN) return true;
        boolean repeat = e.getRepeatCount() > 0;
        int n = row.size(), g = apps.size();

        switch (mode) {
            case SET: settingsKey(dir, enter, back, repeat); return true;
            case MENU:
                if (repeat) return true;
                if (dir == 3) menuIndex = Math.max(0, menuIndex - 1);
                else if (dir == 4) menuIndex = Math.min(menu.size() - 1, menuIndex + 1);
                else if (enter) { chooseMenu(menuIndex); return true; }
                else if (back) { mode = menuFrom; menu.clear(); }
                sync(); return true;
            case MOVE:
                if (dir == 1 && di > inputs.size()) { Collections.swap(row, di, di - 1); di--; } // no pasa delante de las consolas
                else if (dir == 2 && di < n - 1) { Collections.swap(row, di, di + 1); di++; }
                else if ((enter && !repeat) || back) { mode = Mode.DOCK; saveRowOrder(); toast("Orden guardado"); }
                sync(); return true;
            case TOP:
                if (dir == 1) ti = Math.max(0, ti - 1);
                else if (dir == 2) ti = Math.min(TOP_NAMES.length - 1, ti + 1);
                else if (dir == 4 || back) mode = rowMode();
                else if (enter && !repeat) { activateTop(); return true; }
                sync(); return true;
            case IDLE:
                if (dir == 4) { rowVisible = true; mode = Mode.DOCK; }
                else if (dir == 3) { mode = Mode.TOP; ti = TOP_NAMES.length - 1; }
                sync(); return true;
            default: break;
        }
        // DOCK y GRID
        if (enter) {
            if (!repeat && !holdPending && !holdConsumed && ((mode == Mode.DOCK && n > 0) || (mode == Mode.GRID && g > 0))) {
                holdPending = true;
                handler.postDelayed(holdRunnable, HOLD_MS);
            } else if (repeat && holdPending && (e.getFlags() & KeyEvent.FLAG_LONG_PRESS) != 0) {
                // Android ya ha marcado la tecla como "pulsación larga": abrimos el menú sin esperar al temporizador
                // (lo usa también `adb shell input keyevent --longpress`, que mantiene la tecla menos de 550 ms)
                handler.removeCallbacks(holdRunnable);
                holdRunnable.run();
            }
            return true;
        }
        cancelHold();
        if (mode == Mode.DOCK) {
            if (dir == 1) di = Math.max(0, di - 1);
            // → en la última vuelve a la primera (como Plume #246); manteniendo → se para en la última, no da vueltas
            else if (dir == 2) di = di < n - 1 ? di + 1 : repeat ? di : 0;
            else if (dir == 3) { mode = Mode.TOP; ti = TOP_NAMES.length - 1; } // nunca empezar en "Google TV"
            else if (dir == 4) { if (g > 0) mode = Mode.GRID; }
            else if (back && di > 0) di = 0; // Atrás: a la primera app de la fila
            else if (back && prefs.is("row", "down")) { rowVisible = false; mode = Mode.IDLE; }
        } else if (mode == Mode.GRID) {
            if (dir == 1) gi = Math.max(0, gi - 1);
            else if (dir == 2) gi = Math.min(g - 1, gi + 1);
            else if (dir == 4) gi = Math.min(g - 1, gi + COLS);
            else if (dir == 3) { if (gi < COLS) mode = Mode.DOCK; else gi -= COLS; }
            else if (back) mode = Mode.DOCK;
        }
        sync();
        return true;
    }

    private void enterUp() {
        if (holdPending) { // pulsación corta: abrir
            cancelHold();
            activate();
        }
        holdConsumed = false;
    }

    private void cancelHold() {
        handler.removeCallbacks(holdRunnable);
        holdPending = false;
    }

    private AppRepo.App current() {
        if (inGridFocus()) return gi < apps.size() ? apps.get(gi) : null;
        return di < row.size() ? row.get(di) : null;
    }

    private void activate() {
        AppRepo.App a = current();
        if (a == null) return;
        if (a.input == null) prefs.countUse(a.pkg); // "Más usadas" reordena la próxima vez que vuelvas
        host.launch(a);
    }

    private void activateTop() {
        switch (ti) {
            case 0: host.openGoogleTv(); break;
            case 1: host.openNetworkSettings(); break;
            case 2: host.openTvSettings(); break;
            default: openSettings(); break;
        }
    }

    // ---------- menú de mantener OK ----------

    private void openMenu() {
        final AppRepo.App a = current();
        if (a == null) return;
        if (a.input != null) { activate(); return; } // consola: no tiene menú, mantener OK también la abre
        final Mode from = mode;
        menu.clear();
        final int shown = row.size() - inputs.size(); // apps que se ven en la fila (las consolas no cuentan)
        if (from == Mode.DOCK) { // fila: solo mover / quitar
            boolean auto = !prefs.is("order", "manual");
            String orderName = prefs.is("order", "recent") ? "Más recientes" : "Más usadas";
            menu.add(new MenuItem(auto ? "Mover (con orden «" + orderName + "» no se puede)" : "Mover", auto, () -> mode = Mode.MOVE));
            menu.add(new MenuItem("Quitar de la fila", shown <= 1, () -> {
                removeFav(a.pkg); rebuildRow(); toast(a.label + " quitada de la fila");
            }));
            menu.add(new MenuItem("Cancelar", false, () -> { }));
        } else { // todas las apps: añadir/quitar + información + desinstalar
            if (prefs.favs().contains(a.pkg)) {
                menu.add(new MenuItem("Quitar de la fila", shown <= 1, () -> {
                    removeFav(a.pkg); rebuildRow(); toast(a.label + " quitada de la fila");
                }));
            } else {
                boolean full = shown >= Prefs.MAX_FAVS;
                menu.add(new MenuItem(full ? "Fila llena (máximo " + Prefs.MAX_FAVS + ")" : "Añadir a la fila", full, () -> {
                    addFav(a.pkg); rebuildRow(); toast(a.label + " añadida a la fila");
                }));
            }
            menu.add(new MenuItem("Información de la app", false, () -> host.openAppInfo(a)));
            menu.add(new MenuItem(a.system ? "Desinstalar (app del sistema)" : "Desinstalar", a.system, () -> host.uninstall(a)));
            menu.add(new MenuItem("Cancelar", false, () -> { }));
        }
        menuTitle = a.label;
        menuFrom = from;
        menuIndex = 0;
        while (menuIndex < menu.size() - 1 && menu.get(menuIndex).off) menuIndex++; // empezar en una opción que se pueda usar
        mode = Mode.MENU;
        placeMenu(iconRect(from == Mode.GRID, from == Mode.GRID ? gi : di, new RectF()));
        sync();
    }

    private void chooseMenu(int i) {
        MenuItem it = menu.get(i);
        if (it.off) return;
        mode = menuFrom;
        menu.clear();
        it.action.run();
        sync();
    }

    private void placeMenu(RectF app) {
        float w = 420;
        tp(28, 500, 0);
        for (MenuItem m : menu) w = Math.max(w, tp.measureText(m.text) + 44 + 28);
        tp(22, 600, 0);
        w = Math.max(w, tp.measureText(menuTitle) + 36 + 28);
        float h = 14 + 6 + 33 + 10 + menu.size() * 74 + 14;
        float left = Math.max(40, Math.min(W - 40 - w, app.centerX() - w / 2));
        float bottom = Math.min(H - 40, app.top - 30), top = bottom - h;
        if (top < 40) { top = Math.min(H - 40 - h, app.bottom + 30); }
        menuRect.set(left, top, left + w, top + h);
    }

    // ---------- ajustes del launcher ----------

    private void openSettings() { mode = Mode.SET; setCol = 0; setIi = 0; sync(); }

    private void settingsKey(int dir, boolean enter, boolean back, boolean repeat) {
        SettingsModel.Cat cat = SettingsModel.CATS.get(setCi);
        if (setCol == 0) {
            if (dir == 3) setCi = Math.max(0, setCi - 1);
            else if (dir == 4) setCi = Math.min(SettingsModel.CATS.size() - 1, setCi + 1);
            else if (dir == 2 || (enter && !repeat)) { setCol = 1; setIi = 0; }
            else if (dir == 1 || back) { mode = Mode.TOP; }
        } else {
            SettingsModel.Item it = cat.items.get(setIi);
            if (dir == 3) setIi = Math.max(0, setIi - 1);
            else if (dir == 4) setIi = Math.min(cat.items.size() - 1, setIi + 1);
            else if (back) setCol = 0;
            else if (dir == 1) { if (!it.isInput()) step(it, -1); else setCol = 0; }
            else if (dir == 2) { if (!it.isInput()) step(it, 1); }
            else if (enter && !repeat) {
                if (it.isInput()) {
                    editingCity = true;
                    host.editCity(cityFieldRect(), isLight());
                } else step(it, 1);
            }
        }
        sync();
    }

    private void step(SettingsModel.Item it, int d) {
        String v = prefs.get(it.key);
        int i = 0;
        for (int j = 0; j < it.options.length; j++) if (it.options[j][0].equals(v)) i = j;
        String nv = it.options[(i + d + it.options.length) % it.options.length][0];
        prefs.set(it.key, nv);
        if ("row".equals(it.key)) rowVisible = !"down".equals(nv);
        if ("order".equals(it.key)) { di = 0; }
        rebuildRow();
        host.settingChanged(it.key);
    }

    // =====================================================================================
    // medidas (en píxeles de diseño 1920x1080, como la maqueta)
    // =====================================================================================

    private static final float GRID_ICON = 118, GRID_ROW_H = 118 + 12 + 33, GRID_PITCH = GRID_ROW_H + 34;
    private static final float SHEET_H = 800, GRID_TOP_OFF = 50 + 60 + 34, GRID_VIEW_H = SHEET_H - GRID_TOP_OFF - 24;

    private final float[] itemX = new float[MAX_ROW], itemW = new float[MAX_ROW];
    private float dockX, dockY, dockW, dockH, iconSize, iconW, moreX, moreW;
    private boolean banner, namesInDock;

    private void layoutDock() {
        String size = prefs.get("size");
        iconSize = "s".equals(size) ? 112 : "l".equals(size) ? 160 : 136;
        String st = prefs.get("iconStyle");
        banner = st.contains("banner");
        iconW = banner ? Math.round(iconSize * 1.7f) : iconSize;
        namesInDock = prefs.is("labels", "always") && !banner;
        int n = row.size();
        tp(22, 500, 0);
        float x = 0;
        for (int pass = 0; pass < 2; pass++) {
            x = 0;
            for (int i = 0; i < n; i++) {
                itemW[i] = namesInDock ? Math.max(iconW, tp.measureText(row.get(i).label)) : iconW;
                itemX[i] = x;
                x += itemW[i] + 30;
            }
            // con consolas encendidas la fila puede pasar de 6: si no cabe (p. ej. banners grandes), encoge
            float room = W - 2 * 96 - 60 + 30;
            if (pass > 0 || x <= room) break;
            float k = (room - 30 * n) / (x - 30 * n);
            iconSize = (float) Math.floor(iconSize * k);
            iconW = banner ? Math.round(iconSize * 1.7f) : iconSize;
        }
        dockW = n == 0 ? 0 : 60 + x - 30;
        dockH = 48 + iconSize + (namesInDock ? 12 + 33 : 0);
        float dockBottom = H - 70 - 33 - 18;
        dockY = dockBottom - dockH;
        String pos = prefs.get("pos");
        dockX = "left".equals(pos) ? 96 : "right".equals(pos) ? W - 96 - dockW : (W - dockW) / 2;
        for (int i = 0; i < n; i++) itemX[i] += dockX + 30;
        tp(22, 600, 0);
        moreW = 26 + 10 + tp.measureText("Todas las apps");
        moreX = "left".equals(pos) ? 96 : "right".equals(pos) ? W - 96 - moreW : (W - moreW) / 2;
    }

    private float sheetTop() { return 1180 - 900 * gridA.get(); }

    /** Rectángulo del icono (sin la escala de foco) de la fila o de la rejilla. */
    private RectF iconRect(boolean grid, int i, RectF out) {
        if (grid) {
            float iw = banner ? Math.round(GRID_ICON * 1.7f) : GRID_ICON;
            float colX = 190 + (i % COLS) * 260, top = sheetTop() + GRID_TOP_OFF + (i / COLS) * GRID_PITCH - gridScroll.get();
            out.set(colX + 120 - iw / 2, top, colX + 120 + iw / 2, top + GRID_ICON);
        } else {
            float lift = 14 * dockF[Math.min(i, dockF.length - 1)].get();
            float slide = 60 * (1 - rowA.get());
            float x = itemX[i] + (itemW[i] - iconW) / 2, y = dockY + 24 - lift + slide;
            out.set(x, y, x + iconW, y + iconSize);
        }
        return out;
    }

    /** Hueco del campo de texto de la ciudad (fila enfocada de la columna de opciones, panel ya abierto). */
    private RectF cityFieldRect() {
        float rowTop = 142 + setIi * 84;
        return new RectF(1840 - 400, rowTop + 15, 1840, rowTop + 63);
    }

    // =====================================================================================
    // dibujo
    // =====================================================================================

    @Override protected void onDraw(Canvas c) {
        long now = SystemClock.uptimeMillis();
        for (Anim a : anims) a.step(now);
        boolean light = isLight();

        float s = getWidth() / W;
        c.save();
        c.scale(s, getHeight() / H);

        drawPhoto(c);
        fill.setShader(shade);
        c.drawRect(full, fill);
        fill.setShader(null);

        drawClock(c);
        drawCaption(c);
        drawNotice(c);
        if (topA.get() > 0.01f) drawTop(c, light);
        if (rowA.get() > 0.01f) drawDockArea(c, light);
        if (hintA.get() > 0.01f) drawRowHint(c);
        if (gridA.get() > 0.01f) drawSheet(c, light);
        if (setA.get() > 0.01f) drawSettings(c, light);
        if (mode == Mode.MENU) drawMenu(c, light);
        if (toastA.get() > 0.01f) drawToast(c, light);
        c.restore();

        boolean running = mode == Mode.MOVE; // el icono que se mueve tiembla sin parar
        for (Anim a : anims) running |= a.running;
        if (running) postInvalidateOnAnimation();
    }

    // ---------- foto ----------

    private void drawPhoto(Canvas c) {
        if (photo == null) { // mientras carga: degradado oscuro
            fill.setColor(0xFF101418);
            c.drawRect(full, fill);
            return;
        }
        if (prevPhoto != null && photoA.get() < 1) {
            bmp.setAlpha(255);
            c.drawBitmap(prevPhoto.sharp, null, full, bmp);
        }
        bmp.setAlpha((int) (255 * photoA.get()));
        c.drawBitmap(photo.sharp, null, full, bmp);
        bmp.setAlpha(255);
        if (photoA.get() >= 1) prevPhoto = null;
    }

    // ---------- cristal ----------

    private static final int GLASS = 0, SHEET = 1, PANEL = 2;

    private final RectF rs = new RectF();

    /**
     * Panel de cristal como en la maqueta: sombra, foto desenfocada y saturada, tinte, borde y brillo arriba.
     * shadowRad = radio de las esquinas para la sombra, o -1 para no ponerla. La sombra se dibuja como rectángulo
     * redondeado (la GPU lo desenfoca directamente); los dos paneles grandes no llevan: en la TV hacían ir a tirones
     * la animación y apenas se veían, porque están pegados al borde.
     */
    private void glass(Canvas c, Path shape, int kind, boolean light, float alpha, float shadowRad) {
        String g = prefs.get("glass");
        if (shadowRad >= 0) { // sombra solo por fuera (como box-shadow)
            shape.computeBounds(rs, true);
            c.save();
            c.clipOutPath(shape);
            drawShadow(c, rs.left, rs.top + 24, rs.width(), rs.height(), shadowRad, 30, .45f * alpha);
            c.restore();
        }

        if ("none".equals(g)) {
            fill.setColor(withAlpha(light ? 0xFFF4F4F6 : 0xFF1E2026, alpha));
            c.drawPath(shape, fill);
        } else {
            c.save();
            c.clipPath(shape);
            if ("frosted".equals(g) && photo != null) {
                bmp.setColorFilter(saturate);
                if (prevPhoto != null && photoA.get() < 1) {
                    bmp.setAlpha((int) (255 * alpha));
                    c.drawBitmap(prevPhoto.blurred, null, full, bmp);
                }
                bmp.setAlpha((int) (255 * alpha * (prevPhoto != null ? photoA.get() : 1)));
                c.drawBitmap(photo.blurred, null, full, bmp);
                bmp.setColorFilter(null);
                bmp.setAlpha(255);
            }
            float base = "frosted".equals(g) ? .16f : .05f, plus = 0;
            int rgb = 0xFFFFFF;
            if (kind == PANEL && !light) { rgb = 0x101216; plus = .5f; }
            else if (kind == SHEET) plus = .12f;
            float a = Math.min(1, base + plus + (light ? .5f : 0));
            // menú y ajustes van encima de iconos y texto: con cristal transparente se mezclaba todo (visto en la TV)
            if (kind == PANEL && "clear".equals(g)) a = Math.max(a, .85f);
            fill.setColor(withAlpha(0xFF000000 | rgb, a * alpha));
            c.drawPath(shape, fill);
            // brillo interior arriba (inset 0 1.5px 0)
            c.save();
            path2.set(shape);
            path2.offset(0, 1.5f);
            c.clipOutPath(path2);
            fill.setColor(withAlpha(0xFFFFFFFF, .35f * alpha));
            c.drawPath(shape, fill);
            c.restore();
            c.restore();
        }
        stroke.setStrokeWidth(1.5f);
        stroke.setColor(withAlpha(0xFFFFFFFF, .26f * alpha));
        c.drawPath(shape, stroke);
    }

    private Path round(RectF r, float rad) {
        path.reset();
        path.addRoundRect(r, rad, rad, Path.Direction.CW);
        return path;
    }

    // ---------- reloj, fecha, tiempo ----------

    private void drawClock(Canvas c) {
        Date now = new Date();
        String time = timeFmt.format(now);
        String date = dateFmt.format(now);
        date = date.substring(0, 1).toUpperCase(new Locale("es", "ES")) + date.substring(1);
        String pos = prefs.get("clock");
        boolean center = "c".equals(pos), right = "tr".equals(pos);
        int align = center ? 0 : right ? 1 : -1;
        float x = center ? W / 2 : right ? W - 96 : 96, y = center ? 150 : right ? 170 : 80;
        float ts = center ? 220 : 128, ds = center ? 40 : 34;
        boolean serif = prefs.is("font", "serif");

        tp.setTypeface(face(serif ? "n" : "m", 300));
        tp.setTextSize(ts);
        tp.setColor(Color.WHITE);
        tp.setLetterSpacing(-.02f);
        tp.setFontFeatureSettings("tnum");
        // las líneas que quedarían debajo de "Todas las apps" (su borde está en y=280) se difuminan al abrirla
        float under = gridA.get();
        shadowedLine(c, time, x, y, ts, align, y + ts > 272 ? 1 - under : 1);
        tp.setFontFeatureSettings(null);
        y += ts + (center ? 14 : 10);
        tp(ds, 500, withAlpha(Color.WHITE, .92f));
        tp.setLetterSpacing(.01f);
        shadowedLine(c, date, x, y, ds * 1.5f, align, y + ds * 1.5f > 272 ? 1 - under : 1);
        y += ds * 1.5f + 8;
        if (!weatherText.isEmpty()) {
            tp(30, 500, withAlpha(Color.WHITE, .9f));
            shadowedLine(c, weatherText, x, y, 45, align, y + 45 > 272 ? 1 - under : 1);
        }
        tp.clearShadowLayer();
    }

    /**
     * Texto sobre la foto con sombra doble para que se lea también sobre fotos claras y con mucho detalle:
     * una amplia y suave que oscurece un poco el fondo alrededor, y otra corta que perfila las letras.
     */
    private void shadowedLine(Canvas c, String s, float x, float top, float lineH, int align, float alpha) {
        if (alpha < 0.02f) return;
        // la sombra no se atenúa sola con el color del texto: se escala aparte
        tp.setColor(withAlpha(tp.getColor(), alpha));
        tp.setShadowLayer(16, 0, 2, Color.argb(Math.round(0x73 * alpha), 0, 0, 0));
        line(c, s, x, top, lineH, align);
        tp.setShadowLayer(3, 0, 1, Color.argb(Math.round(0x8C * alpha), 0, 0, 0));
        line(c, s, x, top, lineH, align);
        tp.clearShadowLayer();
    }

    private void drawCaption(Canvas c) {
        float a = 1 - Math.max(gridA.get(), setA.get()); // queda debajo de "Todas las apps" y de los ajustes
        if (photo == null || a < 0.02f) return;
        tp(18, 400, withAlpha(Color.WHITE, .72f * a));
        tp.setLetterSpacing(.01f);
        tp.setShadowLayer(3, 0, 1, Color.argb(Math.round(0x80 * a), 0, 0, 0));
        line(c, ellipsize(photo.photo.place + " · " + photo.photo.author, 900), W - 40, H - 22 - 27, 27, 1);
        tp.clearShadowLayer();
    }

    /** Aviso discreto abajo a la izquierda, con el mismo estilo que el pie de foto. */
    private void drawNotice(Canvas c) {
        float a = 1 - gridA.get();
        if (notice.isEmpty() || a < 0.02f) return;
        tp(18, 600, withAlpha(Color.WHITE, .9f * a));
        tp.setShadowLayer(3, 0, 1, Color.argb(Math.round(0x99 * a), 0, 0, 0));
        line(c, ellipsize("⚠ " + notice, 860), 40, H - 22 - 27, 27, -1);
        tp.clearShadowLayer();
    }

    // ---------- iconos de arriba a la derecha ----------

    private void drawTop(Canvas c, boolean light) {
        float a = topA.get();
        int fg = light ? 0xFF15171B : Color.WHITE;
        int selBg = light ? 0xFF15171B : 0xF2FFFFFF, selFg = light ? Color.WHITE : 0xFF15171B;
        r1.set(W - 72 - 290, 52, W - 72, 52 + 80);
        glass(c, round(r1, 40), GLASS, light, a, 40);
        for (int i = 0; i < 4; i++) {
            float f = topF[i].get(), cx = r1.left + 9 + i * 70 + 31, cy = 52 + 9 + 31, sc = 1 + .1f * f;
            if (f > 0.01f) {
                fill.setColor(withAlpha(selBg, f * a));
                c.drawCircle(cx, cy, 31 * sc, fill);
            }
            int col = blend(withAlpha(fg, .9f), selFg, f);
            Drawable d = topIcons[i];
            d.setTint(col | 0xFF000000);
            d.setAlpha((int) (255 * a * Color.alpha(col) / 255f));
            float hs = 15 * sc;
            d.setBounds((int) (cx - hs), (int) (cy - hs), (int) (cx + hs), (int) (cy + hs));
            d.draw(c);
        }
        float ta = topTipA.get() * a;
        if (ta > 0.01f) {
            tp(22, 600, withAlpha(fg, ta));
            String t = TOP_NAMES[ti];
            float w = tp.measureText(t) + 40, top = r1.bottom + 14 - 6 * (1 - topTipA.get());
            r2.set(W - 72 - w, top, W - 72, top + 51);
            glass(c, round(r2, 25.5f), GLASS, light, ta, 25.5f);
            tp(22, 600, withAlpha(fg, ta));
            line(c, t, r2.left + 20, r2.top + 9, 33, -1);
        }
    }

    // ---------- fila de apps ----------

    private void drawDockArea(Canvas c, boolean light) {
        float a = rowA.get(), slide = 60 * (1 - a);
        int layer = a < 1 ? c.saveLayerAlpha(0, 0, W, H, (int) (255 * a)) : c.save();
        c.translate(0, slide);
        int n = row.size();
        int fg = light ? 0xFF15171B : Color.WHITE;
        if (n > 0) {
            r1.set(dockX, dockY, dockX + dockW, dockY + dockH);
            glass(c, round(r1, 46), GLASS, light, 1, 46);
            for (int i = 0; i < n; i++) {
                float f = dockF[i].get();
                float x = itemX[i] + (itemW[i] - iconW) / 2, y = dockY + 24;
                float wob = mode == Mode.MOVE && i == di ? wobble() : 0;
                drawIcon(c, row.get(i), x, y, iconW, iconSize, banner ? 18 : iconSize * .26f, f, 1 + .14f * f, -14 * f, wob);
                if (namesInDock) {
                    tp(22, 500, fg);
                    line(c, row.get(i).label, itemX[i] + itemW[i] / 2, y + iconSize + 12, 33, 0);
                }
                if (mode == Mode.MOVE && i == di) { // flechas ‹ › del modo mover
                    tp(40, 700, withAlpha(fg, .9f));
                    float cy = y + iconSize / 2 - 30;
                    line(c, "‹", itemX[i] - 30, cy, 60, -1);
                    line(c, "›", itemX[i] + itemW[i] + 30, cy, 60, 1);
                }
            }
            // nombre al enfocar
            if (prefs.is("labels", "focus") && inDockFocus() && mode != Mode.MENU && di < n) { // con el menú abierto, no
                String t = row.get(di).label;
                tp(24, 600, fg);
                float w = tp.measureText(t) + 44, cx = tipX.get();
                r2.set(cx - w / 2, dockY - 14 - 56, cx + w / 2, dockY - 14);
                glass(c, round(r2, 28), GLASS, light, 1, 28);
                tp(24, 600, fg);
                line(c, t, cx, r2.top + 10, 36, 0);
            }
        }
        // "Todas las apps"
        float my = dockY + dockH + 18;
        drawChevron(c, moreX, my + 3.5f, 26, withAlpha(Color.WHITE, .85f));
        tp(22, 600, withAlpha(Color.WHITE, .85f));
        tp.setShadowLayer(4, 0, 1, 0x73000000);
        line(c, "Todas las apps", moreX + 36, my, 33, -1);
        tp.clearShadowLayer();
        c.restoreToCount(layer);
    }

    private float wobble() { // ±2° de ida y vuelta cada 0,5 s
        long t = SystemClock.uptimeMillis() % 1000;
        float p = t < 500 ? t / 500f : 1 - (t - 500) / 500f;
        p = p * p * (3 - 2 * p);
        return -2 + 4 * p;
    }

    /**
     * Icono de app: imagen recortada con esquinas redondeadas, sombra y aro blanco al enfocar.
     * f = cuánto está enfocado (0..1), scale/lift ya calculados, rot en grados (modo mover).
     */
    private void drawIcon(Canvas c, AppRepo.App app, float x, float y, float w, float h, float rad, float f, float scale, float lift, float rot) {
        c.save();
        float cx = x + w / 2, cy = y + h / 2;
        c.translate(0, lift);
        c.rotate(rot, cx, cy);
        c.scale(scale, scale, cx, cy);
        r1.set(x, y, x + w, y + h);
        // sombra (más grande al enfocar)
        // dos sombras ya pintadas (normal y enfocada) que se funden según el foco
        r2.set(r1);
        r2.inset(6, 6);
        drawShadow(c, r2.left, r2.top + 8, r2.width(), r2.height(), rad, 10, .42f * (1 - f));
        if (f > 0.01f) drawShadow(c, r2.left, r2.top + 20, r2.width(), r2.height(), rad, 20, .56f * f);
        // imagen
        boolean useBanner = banner && app.banner != null;
        Bitmap b = useBanner ? app.banner : app.icon;
        BitmapShader sh = shaders.get(b);
        if (sh == null) { sh = new BitmapShader(b, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP); shaders.put(b, sh); }
        float sx = w / b.getWidth(), sy = h / b.getHeight(), k = Math.max(sx, sy); // recorte centrado
        mx.reset();
        mx.setScale(k, k);
        mx.postTranslate(x + (w - b.getWidth() * k) / 2, y + (h - b.getHeight() * k) / 2);
        sh.setLocalMatrix(mx);
        iconP.setShader(sh);
        iconP.setColorFilter(prefs.get("iconStyle").startsWith("mono") ? mono : null);
        c.drawRoundRect(r1, rad, rad, iconP);
        iconP.setShader(null);
        // brillo arriba
        stroke.setStrokeWidth(1);
        stroke.setColor(0x2EFFFFFF);
        c.save();
        c.clipRect(r1.left, r1.top, r1.right, r1.top + rad);
        r2.set(r1); r2.inset(.5f, .5f);
        c.drawRoundRect(r2, rad, rad, stroke);
        c.restore();
        // aro de foco
        if (f > 0.01f) {
            stroke.setStrokeWidth(4);
            stroke.setColor(withAlpha(0xF2FFFFFF, f));
            r2.set(r1); r2.inset(-2, -2);
            c.drawRoundRect(r2, rad + 2, rad + 2, stroke);
        }
        c.restore();
    }

    private void drawRowHint(Canvas c) {
        float a = hintA.get();
        tp(22, 600, withAlpha(Color.WHITE, a));
        String t = "Tus apps";
        float w = 26 + 8 + tp.measureText(t), x = (W - w) / 2, y = H - 34 - 33;
        tp.setShadowLayer(4, 0, 1, 0x80000000);
        drawChevron(c, x, y + 3.5f, 26, withAlpha(Color.WHITE, a));
        line(c, t, x + 34, y, 33, -1);
        tp.clearShadowLayer();
    }

    private void drawChevron(Canvas c, float x, float y, float size, int color) {
        chevron.setTint(color | 0xFF000000);
        chevron.setAlpha(Color.alpha(color));
        chevron.setBounds((int) x, (int) y, (int) (x + size), (int) (y + size));
        chevron.draw(c);
    }

    // ---------- todas las apps ----------

    private void drawSheet(Canvas c, boolean light) {
        float top = sheetTop();
        int fg = light ? 0xFF15171B : Color.WHITE;
        r1.set(120, top, W - 120, top + SHEET_H);
        path.reset();
        path.addRoundRect(r1, new float[] { 48, 48, 48, 48, 0, 0, 0, 0 }, Path.Direction.CW);
        Path shape = new Path(path);
        glass(c, shape, SHEET, light, 1, -1);
        tp(40, 600, fg);
        line(c, "Todas las apps", 190, top + 50, 60, -1);
        // "Cerrar" alineado por la línea base con el título
        tp(40, 600, fg);
        Paint.FontMetrics fm = tp.getFontMetrics();
        float base = top + 50 + 30 - (fm.ascent + fm.descent) / 2;
        tp(22, 500, withAlpha(fg, .75f));
        tp.setTextAlign(Paint.Align.RIGHT);
        c.drawText("Cerrar", W - 190, base, tp);
        tp.setTextAlign(Paint.Align.LEFT);

        float gridTop = top + GRID_TOP_OFF;
        c.save();
        c.clipPath(shape);
        c.clipRect(120, gridTop - 30, W - 120, H);
        float iw = banner ? Math.round(GRID_ICON * 1.7f) : GRID_ICON;
        List<String> favs = prefs.favs();
        for (int i = 0; i < apps.size(); i++) {
            float colX = 190 + (i % COLS) * 260, rowTop = gridTop + (i / COLS) * GRID_PITCH - gridScroll.get();
            if (rowTop > H || rowTop + GRID_ROW_H < gridTop - 40) continue;
            AppRepo.App a = apps.get(i);
            float f = i < gridF.length ? gridF[i].get() : 0;
            drawIcon(c, a, colX + 120 - iw / 2, rowTop, iw, GRID_ICON, banner ? 18 : GRID_ICON * .26f, f, 1 + .12f * f, 0, 0);
            tp(22, 500, fg);
            line(c, ellipsize(a.label, 240), colX + 120, rowTop + GRID_ICON + 12, 33, 0);
            if (favs.contains(a.pkg)) { // estrella: está en la fila
                float sx = colX + 240 - 30 - 15, sy = rowTop - 6 + 15;
                drawShadow(c, sx - 15, sy - 15 + 2, 30, 30, 15, 4, .4f);
                fill.setColor(Color.WHITE);
                c.drawCircle(sx, sy, 15, fill);
                tp(18, 700, 0xFF1A1A1A);
                line(c, "★", sx, sy - 13.5f, 27, 0);
            }
        }
        c.restore();
    }

    // ---------- menú ----------

    private void drawMenu(Canvas c, boolean light) {
        int fg = light ? 0xFF15171B : Color.WHITE;
        int selBg = light ? 0xFF15171B : 0xF2FFFFFF, selFg = light ? Color.WHITE : 0xFF15171B;
        glass(c, new Path(round(menuRect, 30)), PANEL, light, 1, 30);
        tp(22, 600, withAlpha(fg, .7f));
        line(c, ellipsize(menuTitle, menuRect.width() - 64), menuRect.left + 14 + 18, menuRect.top + 14 + 6, 33, -1);
        float y = menuRect.top + 14 + 6 + 33 + 10;
        for (int i = 0; i < menu.size(); i++) {
            MenuItem m = menu.get(i);
            boolean f = i == menuIndex;
            if (f) {
                fill.setColor(selBg);
                r2.set(menuRect.left + 14, y, menuRect.right - 14, y + 74);
                c.drawRoundRect(r2, 18, 18, fill);
            }
            tp(28, 500, withAlpha(f ? selFg : fg, m.off ? .45f : 1));
            line(c, m.text, menuRect.left + 14 + 22, y + 16, 42, -1);
            y += 74;
        }
    }

    // ---------- ajustes ----------

    private void drawSettings(Canvas c, boolean light) {
        float p = setA.get(), x0 = W - 1180 + (1 - p) * 1180 * 1.05f;
        int fg = light ? 0xFF15171B : Color.WHITE;
        int selBg = light ? 0xFF15171B : 0xF2FFFFFF, selFg = light ? Color.WHITE : 0xFF15171B;
        int soft = light ? 0x14000000 : 0x24FFFFFF;
        c.save();
        c.translate(x0 - (W - 1180), 0);
        float L = W - 1180;
        r1.set(L, 0, W, H);
        path.reset();
        path.addRect(r1, Path.Direction.CW);
        glass(c, new Path(path), PANEL, light, 1, -1);
        // categorías
        tp(30, 600, fg);
        line(c, "Ajustes", L + 40 + 20, 84, 45, -1);
        float y = 84 + 45 + 26;
        for (int i = 0; i < SettingsModel.CATS.size(); i++) {
            boolean sel = i == setCi, f = setCol == 0 && sel;
            r2.set(L + 40, y, L + 390 - 22, y + 74);
            if (f || sel) { fill.setColor(f ? selBg : soft); c.drawRoundRect(r2, 18, 18, fill); }
            tp(28, sel ? 600 : 500, f ? selFg : withAlpha(fg, sel ? 1 : .78f));
            line(c, SettingsModel.CATS.get(i).title, r2.left + 22, y + 16, 42, -1);
            y += 80;
        }
        fill.setColor(0x40808080);
        c.drawRect(L + 390 - 1, 0, L + 390, H, fill);
        // opciones
        SettingsModel.Cat cat = SettingsModel.CATS.get(setCi);
        float ox = L + 390 + 40, ow = 1180 - 390 - 40 - 56;
        tp(20, 700, withAlpha(fg, .65f));
        tp.setLetterSpacing(.08f);
        line(c, cat.title.toUpperCase(new Locale("es", "ES")), ox + 24, 90, 30, -1);
        tp.setLetterSpacing(0);
        y = 142;
        String help = cat.help;
        for (int i = 0; i < cat.items.size(); i++) {
            SettingsModel.Item it = cat.items.get(i);
            boolean f = setCol == 1 && i == setIi;
            r2.set(ox, y, ox + ow, y + 78);
            if (f) { fill.setColor(selBg); c.drawRoundRect(r2, 18, 18, fill); help = it.help; }
            int col = f ? selFg : fg;
            tp(28, 400, col);
            line(c, it.title, ox + 24, y + 18, 42, -1);
            if (!(it.isInput() && editingCity && f)) {
                String v;
                if (it.isInput()) v = prefs.city().isEmpty() ? "Sin elegir" : prefs.city();
                else { v = it.labelOf(prefs.get(it.key)); if (f) v = "‹ " + v + " ›"; }
                tp(28, 600, withAlpha(col, f ? 1 : .75f));
                line(c, ellipsize(v, 420), ox + ow - 24, y + 18, 42, 1);
            }
            y += 84;
        }
        // ayuda
        y += -6 + 18;
        fill.setColor(0x40808080);
        c.drawRect(ox, y, ox + ow, y + 1, fill);
        if (help != null && !help.isEmpty()) {
            int hc = withAlpha(fg, .82f);
            if (helpLayout == null || !help.equals(helpText) || hc != helpColor) { // se maqueta solo si cambia
                TextPaint hp = new TextPaint(Paint.ANTI_ALIAS_FLAG);
                hp.setTypeface(face("m", 400));
                hp.setTextSize(22);
                hp.setColor(hc);
                helpLayout = StaticLayout.Builder.obtain(help, 0, help.length(), hp, (int) (ow - 48))
                        .setAlignment(Layout.Alignment.ALIGN_NORMAL).setLineSpacing(0, 1.3f).setIncludePad(false).build();
                helpText = help;
                helpColor = hc;
            }
            StaticLayout sl = helpLayout;
            c.save();
            c.translate(ox + 24, y + 18);
            sl.draw(c);
            c.restore();
        }
        c.restore();
    }

    // ---------- aviso ----------

    private void drawToast(Canvas c, boolean light) {
        float a = toastA.get();
        int fg = light ? 0xFF15171B : Color.WHITE;
        tp(28, 600, fg);
        float w = tp.measureText(toastText) + 68, top = 60 - 30 * (1 - a);
        r1.set((W - w) / 2, top, (W + w) / 2, top + 78);
        glass(c, new Path(round(r1, 39)), GLASS, light, a, 39);
        tp(28, 600, withAlpha(fg, a));
        line(c, toastText, W / 2, top + 18, 42, 0);
    }

    /**
     * Sombra difuminada de un rectángulo redondeado, pintada UNA vez en un bitmap de solo transparencia y reutilizada.
     * Antes se desenfocaba en cada fotograma, y con el zoom del foco el tamaño cambiaba siempre: eso daba los tirones.
     */
    private Bitmap shadowBitmap(float w, float h, float rad, int blur) {
        int iw = Math.max(1, Math.round(w)), ih = Math.max(1, Math.round(h)), ir = Math.round(rad);
        String key = iw + "x" + ih + "r" + ir + "b" + blur;
        Bitmap b = shadows.get(key);
        if (b == null) {
            int pad = blur * 2;
            b = Bitmap.createBitmap(iw + 2 * pad, ih + 2 * pad, Bitmap.Config.ALPHA_8);
            Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
            p.setColor(Color.BLACK);
            p.setMaskFilter(new BlurMaskFilter(blur, BlurMaskFilter.Blur.NORMAL));
            new Canvas(b).drawRoundRect(new RectF(pad, pad, pad + iw, pad + ih), ir, ir, p);
            if (shadows.size() > 64) shadows.clear();
            shadows.put(key, b);
        }
        return b;
    }

    private void drawShadow(Canvas c, float x, float y, float w, float h, float rad, int blur, float alpha) {
        if (alpha <= 0.005f) return;
        Bitmap b = shadowBitmap(w, h, rad, blur);
        int pad = blur * 2;
        shadowP.setColor(Color.BLACK);
        shadowP.setAlpha(Math.round(255 * Math.min(1, alpha)));
        c.drawBitmap(b, x - pad, y - pad, shadowP);
    }

    // =====================================================================================
    // texto
    // =====================================================================================

    private Typeface face(String fam, int w) {
        String key = fam + w;
        Typeface t = faces.get(key);
        if (t == null) {
            try {
                boolean serif = "n".equals(fam);
                t = new Typeface.Builder(getContext().getAssets(), serif ? "fuentes/Newsreader.ttf" : "fuentes/Manrope.ttf")
                        .setFontVariationSettings("'wght' " + w + (serif ? ", 'opsz' 72" : "")).build();
            } catch (Exception e) {
                t = null;
            }
            if (t == null) t = Typeface.create("n".equals(fam) ? Typeface.SERIF : Typeface.SANS_SERIF, w >= 600 ? Typeface.BOLD : Typeface.NORMAL);
            faces.put(key, t);
        }
        return t;
    }

    /** Prepara el pincel de texto (Manrope). */
    private void tp(float size, int weight, int color) {
        tp.setTypeface(face("m", weight));
        tp.setTextSize(size);
        tp.setColor(color);
        tp.setLetterSpacing(0);
        tp.setTextAlign(Paint.Align.LEFT);
    }

    /** Una línea de texto dentro de una caja de alto lineH que empieza en top, como el line-height de CSS. */
    private void line(Canvas c, String s, float x, float top, float lineH, int align) {
        Paint.FontMetrics fm = tp.getFontMetrics();
        float base = top + lineH / 2 - (fm.ascent + fm.descent) / 2;
        tp.setTextAlign(align < 0 ? Paint.Align.LEFT : align > 0 ? Paint.Align.RIGHT : Paint.Align.CENTER);
        c.drawText(s, x, base, tp);
        tp.setTextAlign(Paint.Align.LEFT);
    }

    /** Recorta con "…" para que quepa; el resultado se recuerda (se pedía en cada fotograma para cada nombre). */
    private String ellipsize(String s, float maxW) {
        String key = s + ' ' + (int) maxW + ' ' + (int) tp.getTextSize() + ' ' + System.identityHashCode(tp.getTypeface());
        String r = ellipsized.get(key);
        if (r != null) return r;
        if (tp.measureText(s) <= maxW) r = s;
        else {
            String t = s;
            while (t.length() > 1 && tp.measureText(t + "…") > maxW) t = t.substring(0, t.length() - 1);
            r = t.trim() + "…";
        }
        if (ellipsized.size() > 300) ellipsized.clear();
        ellipsized.put(key, r);
        return r;
    }

    private static int withAlpha(int color, float a) {
        int al = Math.round(Color.alpha(color) * Math.max(0, Math.min(1, a)));
        return (al << 24) | (color & 0xFFFFFF);
    }

    private static int blend(int a, int b, float t) {
        return Color.argb(
                Math.round(Color.alpha(a) + (Color.alpha(b) - Color.alpha(a)) * t),
                Math.round(Color.red(a) + (Color.red(b) - Color.red(a)) * t),
                Math.round(Color.green(a) + (Color.green(b) - Color.green(a)) * t),
                Math.round(Color.blue(a) + (Color.blue(b) - Color.blue(a)) * t));
    }
}
