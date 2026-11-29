package org.anyps5.android;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import org.json.JSONObject;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.provider.DocumentsContract;
import android.system.ErrnoException;
import android.system.Os;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.CompoundButton;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.io.OutputStream;

public final class MainActivity extends Activity {
    private static final int PICK_GAME_DIRECTORY = 10;
    private static final int PICK_DRIVER_PACKAGE = 11;
    private static final int SAVE_LOGS = 12;
    private static final int PICK_GAME_ZIP = 13;
    private static final int PICK_SAVE_FILE = 14;
    private static final int EXPORT_SAVE_FILE = 15;
    private static final int EXPORT_SAVE_ZIP = 16;
    private int pendingSaveSlot = 1;
    private String pendingExportFileName;
    private Button driverButton, gameLanguageButton, uiLanguageButton;
    private TextView status, title, subtitle;
    private Button start;
    private android.widget.ImageView icon;
    private final Object elfPatchLock = new Object();
    private boolean elfPatchCheckRunning;

    static { System.loadLibrary("anyps5_android"); }
    private static native String nativeGetStatus();
    private static native String nativeProbeRuntime();

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        // Как в теме Theme.Replanted (на случай, если тема не подхвачена): окно и под вырезом камеры.
        if (android.os.Build.VERSION.SDK_INT >= 28) {
            android.view.WindowManager.LayoutParams attributes = getWindow().getAttributes();
            attributes.layoutInDisplayCutoutMode = android.os.Build.VERSION.SDK_INT >= 30 ? android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS : android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
            getWindow().setAttributes(attributes);
        }
        if (state != null) {
            pendingSaveSlot = state.getInt("pending_save_slot", 1);
            pendingExportFileName = state.getString("pending_export_file");
        } else {
            pendingSaveSlot = getPreferences(MODE_PRIVATE).getInt("pending_save_slot", 1);
            pendingExportFileName = getPreferences(MODE_PRIVATE).getString("pending_export_file", null);
        }
        hideSystemBars();
        migrateLibrary();
        ensureActiveGame();
        initDefaultDiagnostics();
        applyResolutionCanvas();
        // Хаб: слева иконка выбранной игры, справа её название, статус, «Играть», библиотека игр, настройки.
        final float dp = getResources().getDisplayMetrics().density;
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.HORIZONTAL); root.setGravity(Gravity.CENTER); root.setPadding((int)(24*dp), (int)(12*dp), (int)(24*dp), (int)(12*dp));
        root.setBackground(new android.graphics.drawable.GradientDrawable(android.graphics.drawable.GradientDrawable.Orientation.TL_BR, new int[] {0xff1e1a29, 0xff100d18}));
        icon = new android.widget.ImageView(this);
        LinearLayout.LayoutParams iconSize = new LinearLayout.LayoutParams((int)(112*dp), (int)(112*dp)); iconSize.rightMargin = (int)(24*dp);
        root.addView(icon, iconSize);
        LinearLayout panel = new LinearLayout(this); panel.setOrientation(LinearLayout.VERTICAL); panel.setGravity(Gravity.CENTER_VERTICAL);
        title = new TextView(this); title.setTextColor(0xfff8f5ee); title.setTextSize(28); title.setTypeface(android.graphics.Typeface.DEFAULT_BOLD); panel.addView(title);
        subtitle = new TextView(this); subtitle.setTextColor(0xffc5b4d6); subtitle.setTextSize(12); panel.addView(subtitle);
        status = new TextView(this); status.setTextColor(0xffe2d9ec); status.setTextSize(13); status.setPadding(0, (int)(8*dp), 0, (int)(8*dp)); panel.addView(status);
        LinearLayout actions = new LinearLayout(this); actions.setOrientation(LinearLayout.HORIZONTAL); actions.setGravity(Gravity.CENTER_VERTICAL);
        start = new Button(this); start.setText(t("Играть", "Play")); styleButton(start, 0xffd32f2f, 18);
        start.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { importAndStart(false); } });
        LinearLayout.LayoutParams startSize = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT); startSize.rightMargin = (int)(12*dp);
        actions.addView(start, startSize);
        Button library = new Button(this); library.setText(t("🎮 Игры", "🎮 Games")); styleButton(library, 0xff352b46, 14);
        library.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { showLibrary(); } }); actions.addView(library);
        Button settings = new Button(this); settings.setText(t("⚙ Настройки", "⚙ Settings")); styleButton(settings, 0xff352b46, 14);
        settings.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { showSettings(true); } });
        LinearLayout.LayoutParams settingsSize = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT); settingsSize.leftMargin = (int)(12*dp);
        actions.addView(settings, settingsSize);
        panel.addView(actions);
        root.addView(panel);
        homeView = root;
        settingsView = buildSettings();
        keepOutOfCutout(homeView); keepOutOfCutout(settingsView);
        refreshGameDisplay();
        showSettings(state != null && state.getBoolean("settings", false));
        // Тестовый прогон (tools/autopilot.sh): лаунчер поверх экрана блокировки сам обновляет рантайм
        // и запускает игру, как кнопка «Играть».
        final boolean autopilot = new File(new File(getFilesDir(), "game"), "autopilot.txt").isFile();
        if (autopilot && android.os.Build.VERSION.SDK_INT >= 27) {
            setShowWhenLocked(true);
            setTurnScreenOn(true);
        }
        if (state == null && autopilot && getIntent().getBooleanExtra("autostart", false) && start.isEnabled()) importAndStart(false);
    }

    @Override public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) hideSystemBars();
    }

    // Лаунчер во весь экран телефона, как и игра: строка состояния и навигация скрыты, окно заходит под вырез камеры
    // (тема Theme.Replanted), фон рисуется до краёв панели.
    private void hideSystemBars() {
        getWindow().getDecorView().setSystemUiVisibility(
            View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY | View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
            | View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
    }

    // Кнопки и текст не под вырезом: к собственным отступам вида добавляется безопасная зона выреза.
    private static void keepOutOfCutout(final View view) {
        if (android.os.Build.VERSION.SDK_INT < 28) return;
        final int left = view.getPaddingLeft(), top = view.getPaddingTop(), right = view.getPaddingRight(), bottom = view.getPaddingBottom();
        view.setOnApplyWindowInsetsListener(new View.OnApplyWindowInsetsListener() { @Override public android.view.WindowInsets onApplyWindowInsets(View v, android.view.WindowInsets insets) {
            android.view.DisplayCutout cutout = insets.getDisplayCutout();
            if (cutout == null) v.setPadding(left, top, right, bottom);
            else v.setPadding(left + cutout.getSafeInsetLeft(), top + cutout.getSafeInsetTop(), right + cutout.getSafeInsetRight(), bottom + cutout.getSafeInsetBottom());
            return insets;
        } });
    }

    // ---- Фон: размытая обложка игры (sce_sys/pic0.png из импортированного дампа; до импорта — иконка). ----
    private void loadBackground() {
        new Thread(new Runnable() { @Override public void run() {
            final android.graphics.Bitmap blurred = blurredCover();
            if (blurred == null) return;
            runOnUiThread(new Runnable() { @Override public void run() {
                homeView.setBackground(backgroundDrawable(blurred));
                settingsView.setBackground(backgroundDrawable(blurred));
            } });
        } }).start();
    }

    private android.graphics.drawable.Drawable backgroundDrawable(android.graphics.Bitmap blurred) {
        android.graphics.drawable.BitmapDrawable image = new android.graphics.drawable.BitmapDrawable(getResources(), blurred);
        image.setFilterBitmap(true);
        // Затемнение, чтобы текст читался.
        android.graphics.drawable.GradientDrawable shade = new android.graphics.drawable.GradientDrawable(android.graphics.drawable.GradientDrawable.Orientation.LEFT_RIGHT, new int[] {0xcc14101e, 0x9014101e, 0xcc14101e});
        return new android.graphics.drawable.LayerDrawable(new android.graphics.drawable.Drawable[] {image, shade});
    }

    private android.graphics.Bitmap blurredCover() {
        try {
            android.graphics.Bitmap source = null;
            for (String path : new String[] {"game/app0/sce_sys/pic0.png", "game/sce_sys/pic0.png", "game/app0/sce_sys/pic1.png"}) {
                File file = new File(getFilesDir(), path);
                if (!file.isFile()) continue;
                android.graphics.BitmapFactory.Options bounds = new android.graphics.BitmapFactory.Options(); bounds.inJustDecodeBounds = true;
                android.graphics.BitmapFactory.decodeFile(file.getPath(), bounds);
                android.graphics.BitmapFactory.Options options = new android.graphics.BitmapFactory.Options();
                options.inSampleSize = Math.max(1, Integer.highestOneBit(Math.max(1, bounds.outWidth / 640)));
                source = android.graphics.BitmapFactory.decodeFile(file.getPath(), options);
                if (source != null) break;
            }
            if (source == null) {
                final int id = getResources().getIdentifier("mewgenics_icon", "drawable", getPackageName());
                if (id != 0) source = android.graphics.BitmapFactory.decodeResource(getResources(), id);
            }
            if (source == null) return null;
            // Обрезка под пропорции экрана, уменьшение до 320 px и лёгкое размытие: картинка узнаётся, но не отвлекает.
            android.util.DisplayMetrics metrics = new android.util.DisplayMetrics();
            getWindowManager().getDefaultDisplay().getRealMetrics(metrics);
            final float aspect = (float) Math.max(metrics.widthPixels, metrics.heightPixels) / Math.max(1, Math.min(metrics.widthPixels, metrics.heightPixels));
            int cropWidth = source.getWidth(), cropHeight = Math.round(cropWidth / aspect);
            if (cropHeight > source.getHeight()) { cropHeight = source.getHeight(); cropWidth = Math.round(cropHeight * aspect); }
            final int width = 320, height = Math.max(1, Math.round(width / aspect));
            android.graphics.Bitmap small = android.graphics.Bitmap.createBitmap(width, height, android.graphics.Bitmap.Config.ARGB_8888);
            android.graphics.Canvas canvas = new android.graphics.Canvas(small);
            final int x = (source.getWidth() - cropWidth) / 2, y = (source.getHeight() - cropHeight) / 2;
            canvas.drawBitmap(source, new android.graphics.Rect(x, y, x + cropWidth, y + cropHeight), new android.graphics.Rect(0, 0, width, height), new android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG));
            source.recycle();
            int[] pixels = new int[width * height];
            small.getPixels(pixels, 0, width, 0, 0, width, height);
            for (int pass = 0; pass < 2; pass++) pixels = boxBlur(pixels, width, height, 2);
            small.setPixels(pixels, 0, width, 0, 0, width, height);
            return small;
        } catch (Throwable e) {
            return null;
        }
    }

    // Размытие прямоугольником по строкам и столбцам (с прижатием к краям).
    private static int[] boxBlur(int[] in, int width, int height, int radius) {
        int[] tmp = new int[in.length], out = new int[in.length];
        for (int pass = 0; pass < 2; pass++) {
            final int[] src = pass == 0 ? in : tmp, dst = pass == 0 ? tmp : out;
            final int lines = pass == 0 ? height : width, length = pass == 0 ? width : height;
            for (int line = 0; line < lines; line++) {
                for (int i = 0; i < length; i++) {
                    int r = 0, g = 0, b = 0, n = 0;
                    for (int k = -radius; k <= radius; k++) {
                        final int j = Math.max(0, Math.min(length - 1, i + k));
                        final int c = pass == 0 ? src[line * width + j] : src[j * width + line];
                        r += (c >> 16) & 0xff; g += (c >> 8) & 0xff; b += c & 0xff; n++;
                    }
                    final int color = 0xff000000 | (r / n) << 16 | (g / n) << 8 | (b / n);
                    if (pass == 0) dst[line * width + i] = color; else dst[i * width + line] = color;
                }
            }
        }
        return out;
    }

    // ---- Вкладка «Настройки» ----
    private View homeView, settingsView;
    private boolean settingsShown;

    private void showSettings(boolean shown) {
        settingsShown = shown;
        setContentView(shown ? settingsView : homeView);
        if (shown) refreshSettingButtons();
        else { checkActiveGamePatchAsync(); showStatus(); }
    }

    @Override public void onBackPressed() {
        if (settingsShown) showSettings(false);
        else super.onBackPressed();
    }

    @Override protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putBoolean("settings", settingsShown);
        out.putInt("pending_save_slot", pendingSaveSlot);
        if (pendingExportFileName != null) out.putString("pending_export_file", pendingExportFileName);
    }

    // Сообщение и на главном экране, и всплывающее (во вкладке настроек строки статуса нет).
    private void notice(String text) {
        status.setText(text);
        android.widget.Toast.makeText(this, text, android.widget.Toast.LENGTH_LONG).show();
    }

    private View buildSettings() {
        final float dp = getResources().getDisplayMetrics().density;
        android.widget.ScrollView scroll = new android.widget.ScrollView(this);
        scroll.setBackground(new android.graphics.drawable.GradientDrawable(android.graphics.drawable.GradientDrawable.Orientation.TL_BR, new int[] {0xff1e1a29, 0xff100d18}));
        LinearLayout list = new LinearLayout(this); list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding((int)(32*dp), (int)(12*dp), (int)(32*dp), (int)(24*dp));
        scroll.addView(list);
        LinearLayout header = new LinearLayout(this); header.setGravity(Gravity.CENTER_VERTICAL);
        Button back = new Button(this); back.setText("←"); styleButton(back, 0xff352b46, 18);
        back.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { showSettings(false); } });
        header.addView(back);
        TextView title = new TextView(this); title.setText(t("Настройки", "Settings")); title.setTextColor(0xfff8f5ee); title.setTextSize(24); title.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        title.setPadding((int)(16*dp), 0, 0, 0);
        header.addView(title);
        list.addView(header);

        section(list, t("Графика", "Graphics"));
        driverButton = new Button(this);
        driverButton.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { chooseDriver(); } });
        row(list, t("Драйвер GPU (Snapdragon: Turnip, Mali/другие: System)", "GPU driver (Snapdragon: Turnip, Mali/other: System)"), driverButton);
        CheckBox turboBox = option("", launcherSetting("APS5_GPU_TURBO"));
        turboBox.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() { @Override public void onCheckedChanged(CompoundButton b, boolean on) { setLauncherSetting("APS5_GPU_TURBO", on); } });
        row(list, t("Турбо GPU (только Snapdragon/Turnip; больше нагрев)", "GPU turbo (Snapdragon/Turnip only; more heat)"), turboBox);
        // Лимит кадров против нагрева: 60 (без лимита) → 45 → 30.
        final Button fps = new Button(this);
        final String[] limits = {"60", "45", "30"};
        String saved = launcherValue("APS5_FPS_LIMIT"); if (saved == null) saved = "60";
        fps.setText(saved + " FPS");
        fps.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) {
            String current = launcherValue("APS5_FPS_LIMIT"); if (current == null) current = "60";
            int next = 0; for (int i = 0; i < limits.length; i++) if (limits[i].equals(current)) next = (i + 1) % limits.length;
            setLauncherValue("APS5_FPS_LIMIT", limits[next].equals("60") ? null : limits[next]);
            fps.setText(limits[next] + " FPS");
        }});
        row(list, t("Лимит кадров (45 — меньше нагрев)", "Frame limit (45 = less heat)"), fps);
        CheckBox showFpsBox = option("", getPreferences(MODE_PRIVATE).getBoolean("show_fps", false));
        showFpsBox.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() { @Override public void onCheckedChanged(CompoundButton b, boolean on) {
            getPreferences(MODE_PRIVATE).edit().putBoolean("show_fps", on).apply();
        }});
        row(list, t("Показывать FPS в игре", "Show FPS counter in game"), showFpsBox);
        // Разрешение вывода: авто — пропорции экрана, не выше кадра игры (1080p); экран — полное разрешение панели; 720p; 540p.
        final Button resolution = new Button(this);
        final String[] resolutions = {"auto", "native", "720", "540"};
        resolution.setText(resolutionLabel(launcherValue("APS5_OUTPUT_RES")));
        resolution.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) {
            String current = launcherValue("APS5_OUTPUT_RES"); if (current == null) current = "auto";
            int next = 0; for (int i = 0; i < resolutions.length; i++) if (resolutions[i].equals(current)) next = (i + 1) % resolutions.length;
            setLauncherValue("APS5_OUTPUT_RES", next == 0 ? null : resolutions[next]);
            applyResolutionCanvas();
            resolution.setText(resolutionLabel(launcherValue("APS5_OUTPUT_RES")));
        }});
        row(list, t("Разрешение вывода (внутри игры всегда 1080p)", "Resolution (output display only; internal stays 1080p)"), resolution);
        CheckBox maliRobustBox = option("", "1".equals(launcherValue("APS5_SDLGPU_ROBUST")));
        maliRobustBox.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() { @Override public void onCheckedChanged(CompoundButton b, boolean on) {
            setLauncherValue("APS5_SDLGPU_ROBUST", on ? "1" : null);
        }});
        row(list, t("Включить robustBufferAccess на Mali (обход вылетов)", "Enable Mali robustBufferAccess (crash workaround)"), maliRobustBox);
        CheckBox keepDontCareBox = option("", launcherSetting("APS5_SDLGPU_KEEP_DONT_CARE"));
        keepDontCareBox.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() { @Override public void onCheckedChanged(CompoundButton b, boolean on) {
            setLauncherSetting("APS5_SDLGPU_KEEP_DONT_CARE", on);
        }});
        row(list, t("[Debug] Сохранять DONT_CARE проходы (эксперимент для Mali)", "Keep DONT_CARE render ops (Debug / experimental)"), keepDontCareBox);
        // Вписывание кадра 16:9 в экран: с полосами → заполнить (обрезка краёв) → растянуть.
        final Button scale = new Button(this);
        final String[] scales = {"fit", "fill", "stretch"};
        scale.setText(scaleLabel(launcherValue("APS5_SCALE_MODE")));
        scale.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) {
            String current = launcherValue("APS5_SCALE_MODE"); if (current == null) current = "fit";
            int next = 0; for (int i = 0; i < scales.length; i++) if (scales[i].equals(current)) next = (i + 1) % scales.length;
            setLauncherValue("APS5_SCALE_MODE", next == 0 ? null : scales[next]);
            scale.setText(scaleLabel(launcherValue("APS5_SCALE_MODE")));
        }});
        row(list, t("Картинка на широком экране", "Image on a wide screen"), scale);

        section(list, t("Управление", "Controls"));
        final android.content.SharedPreferences touch = getSharedPreferences("touch_controls", MODE_PRIVATE);
        CheckBox touchBox = option("", touch.getBoolean("visible", !TouchControlsView.hasPhysicalGamepad()));
        touchBox.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() { @Override public void onCheckedChanged(CompoundButton b, boolean on) { touch.edit().putBoolean("visible", on).apply(); } });
        row(list, t("Сенсорное управление", "Touch controls"), touchBox);
        CheckBox mouseBox = option("", touch.getBoolean("mouse", true));
        mouseBox.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() { @Override public void onCheckedChanged(CompoundButton b, boolean on) { touch.edit().putBoolean("mouse", on).apply(); } });
        row(list, t("Касания — мышь (как тачпад): ведите пальцем мимо кнопок, тап — клик, двумя пальцами — правый клик, удержание и ведение — перетаскивание",
            "Touch as a mouse (like a touchpad): slide a finger away from the buttons, tap to click, two-finger tap to right-click, hold and slide to drag"), mouseBox);
        CheckBox touchpadModeBox = option("", touch.getBoolean("touchpad_mode", false));
        touchpadModeBox.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() { @Override public void onCheckedChanged(CompoundButton b, boolean on) { touch.edit().putBoolean("touchpad_mode", on).apply(); } });
        row(list, t("Режим тачпада (наведение без закрытия экрана пальцем)", "Touchpad mode (hover without blocking view)"), touchpadModeBox);
        CheckBox mouseBtnsBox = option("", touch.getBoolean("mouse_buttons", false));
        mouseBtnsBox.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() { @Override public void onCheckedChanged(CompoundButton b, boolean on) { touch.edit().putBoolean("mouse_buttons", on).apply(); } });
        row(list, t("Кнопки мыши (L, R)", "Mouse Click buttons (L, R)"), mouseBtnsBox);
        CheckBox disableTouchWithPadBox = option("", touch.getBoolean("disable_touch_with_pad", true));
        disableTouchWithPadBox.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() { @Override public void onCheckedChanged(CompoundButton b, boolean on) { touch.edit().putBoolean("disable_touch_with_pad", on).apply(); } });
        row(list, t("Отключать касания экрана при включённом контроллере PS5", "Disable screen touch when PS5 Controller is ON"), disableTouchWithPadBox);
        Button editLayout = new Button(this); editLayout.setText(t("Изменить…", "Edit…"));
        editLayout.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { startActivity(new Intent(MainActivity.this, TouchLayoutActivity.class)); } });
        row(list, t("Раскладка: положение, размер, кнопки, правый стик", "Layout: position, size, buttons, right stick"), editLayout);

        section(list, t("Язык", "Language"));
        gameLanguageButton = new Button(this);
        gameLanguageButton.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { chooseGameLanguage(); } });
        row(list, t("Язык игры", "Game language"), gameLanguageButton);
        uiLanguageButton = new Button(this);
        uiLanguageButton.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { chooseUiLanguage(); } });
        row(list, t("Язык лаунчера", "Launcher language"), uiLanguageButton);

        section(list, t("Сохранения", "Save Data"));
        Button importSave = new Button(this); importSave.setText(t("Импорт (.sav)…", "Import (.sav)…"));
        importSave.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { chooseImportSaveSlot(); } });
        row(list, t("Импорт сохранения ПК/PS5 (campaign01–03.sav)", "Import PC/PS5 save (campaign01–03.sav)"), importSave);
        Button exportSave = new Button(this); exportSave.setText(t("Экспорт…", "Export…"));
        exportSave.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { chooseExportSave(); } });
        row(list, t("Экспорт сохранений (.sav / .zip)", "Export saves (.sav / .zip)"), exportSave);

        section(list, t("Отладка (только для диагностики)", "Diagnostics (Debug only)"));
        CheckBox affinityBox = option("", launcherSetting("APS5_CPU_AFFINITY"));
        affinityBox.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() { @Override public void onCheckedChanged(CompoundButton b, boolean on) {
            setLauncherSetting("APS5_CPU_AFFINITY", on);
        }});
        row(list, t("[Debug] Привязка потоков app.elf к CPU 4-7", "Pin app.elf threads to big cores (Debug only)"), affinityBox);
        CheckBox sampleBox = option("", launcherValue("APS5_SAMPLE") != null && !"0".equals(launcherValue("APS5_SAMPLE")));
        sampleBox.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() { @Override public void onCheckedChanged(CompoundButton b, boolean on) {
            setLauncherValue("APS5_SAMPLE", on ? "all" : null);
        }});
        row(list, t("[Debug] Профайлер CPU (sample.log / sample-total.txt)", "CPU hotspot profiler (Debug only — turn off when playing)"), sampleBox);
        CheckBox countsBox = option("", launcherSetting("APS5_SDLGPU_COUNTS"));
        countsBox.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() { @Override public void onCheckedChanged(CompoundButton b, boolean on) {
            setLauncherSetting("APS5_SDLGPU_COUNTS", on);
        }});
        row(list, t("[Debug] Счётчики вызовов SDL_GPU каждые 5с в box64.log", "SDL_GPU call counters in box64.log (Debug only)"), countsBox);

        section(list, t("Система", "System"));
        // Игра занимает много памяти, и система выгружает фоновые приложения; Dolby Atmos при этом
        // отключается. С root игра держит процессы Dolby в приоритете (GameActivity.protectBackground).
        CheckBox dolbyBox = option("", getPreferences(MODE_PRIVATE).getBoolean("protect_dolby", false));
        dolbyBox.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() { @Override public void onCheckedChanged(CompoundButton b, boolean on) { getPreferences(MODE_PRIVATE).edit().putBoolean("protect_dolby", on).apply(); } });
        row(list, t("Не выгружать Dolby Atmos во время игры (нужен root)", "Keep Dolby Atmos loaded while playing (needs root)"), dolbyBox);

        section(list, t("Помощь", "Help"));
        Button logs = new Button(this); logs.setText(t("Сохранить…", "Save…"));
        logs.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { chooseLogsTarget(); } });
        row(list, t("Логи для отчёта об ошибке (zip)", "Logs for a bug report (zip)"), logs);
        Button report = new Button(this); report.setText("GitHub");
        report.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) {
            try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/SFEZSergey/mewgenics-android/issues"))); } catch (Exception e) { notice(e.toString()); }
        }});
        row(list, t("Сообщить об ошибке", "Report a problem"), report);
        String version = "";
        try { version = getPackageManager().getPackageInfo(getPackageName(), 0).versionName; } catch (Exception ignored) {}
        TextView about = new TextView(this); about.setText("Mewgenics " + version + " · AnyPS5 + box64 + Vulkan"); about.setTextColor(0xffa494b8); about.setTextSize(12);
        about.setPadding(0, (int)(16*dp), 0, 0);
        list.addView(about);
        return scroll;
    }

    private void section(LinearLayout list, String name) {
        final float dp = getResources().getDisplayMetrics().density;
        TextView label = new TextView(this); label.setText(name); label.setTextColor(0xffc5b4d6); label.setTextSize(14); label.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        label.setPadding(0, (int)(18*dp), 0, (int)(4*dp));
        list.addView(label);
    }

    private void row(LinearLayout list, String name, View control) {
        final float dp = getResources().getDisplayMetrics().density;
        LinearLayout line = new LinearLayout(this); line.setGravity(Gravity.CENTER_VERTICAL); line.setPadding(0, (int)(4*dp), 0, (int)(4*dp));
        TextView label = new TextView(this); label.setText(name); label.setTextColor(0xffe2d9ec); label.setTextSize(15);
        line.addView(label, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        if (control instanceof CheckBox) ((CheckBox) control).setPadding(0, 0, 0, 0);
        else if (control instanceof Button) styleButton((Button) control, 0xff352b46, 14);
        line.addView(control);
        list.addView(line);
    }


    // ---- Язык лаунчера: "system" (по языку телефона), "ru", "en". ----
    private String uiLanguage() { return getPreferences(MODE_PRIVATE).getString("ui_language", "en"); }
    private boolean russian() {
        final String chosen = uiLanguage();
        if (chosen.equals("ru")) return true;
        if (chosen.equals("en")) return false;
        return Locale.getDefault().getLanguage().equals("ru");
    }
    private String t(String ru, String en) { return russian() ? ru : en; }
    private String runtimeStatus() {
        final String probe = nativeProbeRuntime();
        return probe.startsWith("Box64 Android runtime") ? t("Box64 готов", "Box64 runtime ready") : probe;
    }
    private void chooseUiLanguage() {
        final String[] values = {"system", "en", "ru"};
        final String[] labels = {t("Как в системе", "System"), "English", "Русский"};
        int current = java.util.Arrays.asList(values).indexOf(uiLanguage());
        new AlertDialog.Builder(this).setTitle(t("Язык лаунчера", "Launcher language")).setSingleChoiceItems(labels, current, new DialogInterface.OnClickListener() {
            @Override public void onClick(DialogInterface dialog, int which) {
                getPreferences(MODE_PRIVATE).edit().putString("ui_language", values[which]).apply();
                dialog.dismiss();
                recreate();
            }
        }).show();
    }

    // ---- Язык игры: номер языка консоли PS5 (ANYPS5_LANGUAGE), "auto" — по языку телефона. ----
    private static final int[] GAME_LANGUAGE_CODES = {1, 18, 8, 30, 4, 2, 22, 3, 20, 5, 6, 7, 17, 16, 19, 23, 24, 25, 26, 12, 13, 14, 15, 0, 9, 11, 10, 21, 27, 28, 29};
    private static final String[] GAME_LANGUAGE_NAMES = {"English (US)", "English (UK)", "Русский", "Українська", "Deutsch", "Français", "Français (Canada)", "Español (España)", "Español (Latinoamérica)", "Italiano", "Nederlands", "Português (Portugal)", "Português (Brasil)", "Polski", "Türkçe", "Čeština", "Magyar", "Ελληνικά", "Română", "Suomi", "Svenska", "Dansk", "Norsk", "日本語", "한국어", "简体中文", "繁體中文", "العربية", "ไทย", "Tiếng Việt", "Bahasa Indonesia"};
    private String gameLanguageSetting() { return getPreferences(MODE_PRIVATE).getString("game_language", "1"); }
    private static int consoleLanguageFor(Locale locale) {
        final String language = locale.getLanguage(), country = locale.getCountry();
        switch (language) {
            case "ru": return 8; case "uk": return 30; case "de": return 4; case "it": return 5; case "nl": return 6;
            case "pl": return 16; case "tr": return 19; case "cs": return 23; case "hu": return 24; case "el": return 25;
            case "ro": return 26; case "fi": return 12; case "sv": return 13; case "da": return 14; case "nb": case "no": case "nn": return 15;
            case "ja": return 0; case "ko": return 9; case "ar": return 21; case "th": return 27; case "vi": return 28; case "in": case "id": return 29;
            case "fr": return country.equals("CA") ? 22 : 2;
            case "es": return country.equals("ES") || country.isEmpty() ? 3 : 20;
            case "pt": return country.equals("BR") ? 17 : 7;
            case "zh": return country.equals("TW") || country.equals("HK") || country.equals("MO") ? 10 : 11;
            case "en": return country.equals("GB") || country.equals("IE") || country.equals("AU") || country.equals("NZ") ? 18 : 1;
            default: return 1;
        }
    }
    // Языки, на которые переведена игра: ключи localizedParameters в sce_sys/param.json дампа, и язык по
    // умолчанию (defaultLanguage). Без param.json — все языки, по умолчанию English (US).
    private static final String[][] PARAM_LOCALES = {{"ja-JP", "0"}, {"en-US", "1"}, {"fr-FR", "2"}, {"es-ES", "3"}, {"de-DE", "4"}, {"it-IT", "5"}, {"nl-NL", "6"}, {"pt-PT", "7"}, {"ru-RU", "8"}, {"ko-KR", "9"}, {"zh-Hant", "10"}, {"zh-Hans", "11"}, {"fi-FI", "12"}, {"sv-SE", "13"}, {"da-DK", "14"}, {"no-NO", "15"}, {"pl-PL", "16"}, {"pt-BR", "17"}, {"en-GB", "18"}, {"tr-TR", "19"}, {"es-419", "20"}, {"ar-AE", "21"}, {"fr-CA", "22"}, {"cs-CZ", "23"}, {"hu-HU", "24"}, {"el-GR", "25"}, {"ro-RO", "26"}, {"th-TH", "27"}, {"vi-VN", "28"}, {"id-ID", "29"}, {"uk-UA", "30"}};
    private static int localeCode(String locale) {
        for (String[] entry : PARAM_LOCALES) if (entry[0].equalsIgnoreCase(locale)) return Integer.parseInt(entry[1]);
        return -1;
    }
    private java.util.Set<Integer> supportedLanguages = null;
    private int defaultGameLanguage = 1;
    private java.util.Set<Integer> gameLanguages() {
        if (supportedLanguages != null) return supportedLanguages;
        supportedLanguages = new java.util.LinkedHashSet<>();
        final File game = new File(getFilesDir(), "game");
        for (File param : new File[] {new File(game, "sce_sys/param.json"), new File(game, "app0/sce_sys/param.json")}) {
            try {
                final JSONObject json = new JSONObject(new String(Files.readAllBytes(param.toPath()), "UTF-8"));
                final JSONObject localized = json.optJSONObject("localizedParameters");
                if (localized != null) {
                    final java.util.Iterator<String> keys = localized.keys();
                    while (keys.hasNext()) { final int code = localeCode(keys.next()); if (code >= 0) supportedLanguages.add(code); }
                    final int fallback = localeCode(localized.optString("defaultLanguage", json.optString("defaultLanguage", "en-US")));
                    if (fallback >= 0) { defaultGameLanguage = fallback; supportedLanguages.add(fallback); }
                }
                if (!supportedLanguages.isEmpty()) break;
            } catch (Exception ignored) {}
        }
        return supportedLanguages;
    }
    private boolean gameSupports(int code) { return gameLanguages().isEmpty() || gameLanguages().contains(code); }
    // Язык телефона, если игра на него переведена (английский — британский/американский взаимозаменяемы), иначе язык игры по умолчанию.
    private int autoGameLanguage() {
        final int wanted = consoleLanguageFor(Locale.getDefault());
        if (gameSupports(wanted)) return wanted;
        if (wanted == 18 && gameSupports(1)) return 1;
        if (wanted == 20 && gameSupports(3)) return 3;
        if (wanted == 22 && gameSupports(2)) return 2;
        if (wanted == 7 && gameSupports(17)) return 17;
        gameLanguages();
        return defaultGameLanguage;
    }
    private int gameLanguageCode() {
        final String setting = gameLanguageSetting();
        if (setting.equals("auto")) return autoGameLanguage();
        try { return Integer.parseInt(setting); } catch (NumberFormatException e) { return 1; }
    }
    private String gameLanguageName(int code) {
        for (int i = 0; i < GAME_LANGUAGE_CODES.length; i++) if (GAME_LANGUAGE_CODES[i] == code) return GAME_LANGUAGE_NAMES[i];
        return "English (US)";
    }
    // Записывается перед каждым запуском: "как в системе" следует за языком телефона.
    private void applyGameLanguage() { setLauncherValue("ANYPS5_LANGUAGE", Integer.toString(gameLanguageCode())); }
    private void chooseGameLanguage() { chooseGameLanguage(false); }
    // Сначала языки, на которые переведена игра; «Другие» открывают весь список языков PS5.
    private void chooseGameLanguage(final boolean all) {
        final java.util.List<Integer> codes = new java.util.ArrayList<>();
        final java.util.List<String> labels = new java.util.ArrayList<>();
        codes.add(-1);
        labels.add(t("Как в системе", "System") + " (" + gameLanguageName(autoGameLanguage()) + ")");
        for (int i = 0; i < GAME_LANGUAGE_CODES.length; i++) {
            if (!all && !gameSupports(GAME_LANGUAGE_CODES[i])) continue;
            codes.add(GAME_LANGUAGE_CODES[i]);
            labels.add(GAME_LANGUAGE_NAMES[i] + (all && !gameSupports(GAME_LANGUAGE_CODES[i]) ? t(" — нет в игре", " — not in the game") : ""));
        }
        final boolean offerAll = !all && !gameLanguages().isEmpty();
        if (offerAll) { codes.add(-2); labels.add(t("Другие (могут не поддерживаться)…", "Other (may be unsupported)…")); }
        int current = 0;
        if (!gameLanguageSetting().equals("auto")) for (int i = 0; i < codes.size(); i++) if (Integer.toString(codes.get(i)).equals(gameLanguageSetting())) current = i;
        new AlertDialog.Builder(this).setTitle(t("Язык игры", "Game language")).setSingleChoiceItems(labels.toArray(new String[0]), current, new DialogInterface.OnClickListener() {
            @Override public void onClick(DialogInterface dialog, int which) {
                dialog.dismiss();
                final int code = codes.get(which);
                if (code == -2) { chooseGameLanguage(true); return; }
                getPreferences(MODE_PRIVATE).edit().putString("game_language", code == -1 ? "auto" : Integer.toString(code)).apply();
                applyGameLanguage();
                refreshSettingButtons();
            }
        }).show();
    }

    // ---- Драйвер GPU: встроенный Turnip, системный, или пакет adrenotools (zip с meta.json). ----
    private File driversDir() { return new File(getFilesDir(), "drivers"); }
    private static final class DriverPackage {
        final File dir; final String name; final String library;
        DriverPackage(File dir, String name, String library) { this.dir = dir; this.name = name; this.library = library; }
    }
    private static DriverPackage readDriver(File dir) {
        String name = dir.getName(), library = null;
        try {
            final JSONObject meta = new JSONObject(new String(Files.readAllBytes(new File(dir, "meta.json").toPath()), "UTF-8"));
            name = meta.optString("name", name);
            final String version = meta.optString("driverVersion", "");
            if (!version.isEmpty() && !name.contains(version)) name += " " + version;
            library = meta.optString("libraryName", null);
        } catch (Exception ignored) {}
        if (library == null || !new File(dir, library).isFile()) {
            final File[] files = dir.listFiles();
            if (files != null) for (File file : files) if (file.getName().endsWith(".so") && file.getName().contains("vulkan")) library = file.getName();
        }
        return library != null && new File(dir, library).isFile() ? new DriverPackage(dir, name, library) : null;
    }
    private java.util.List<DriverPackage> installedDrivers() {
        final java.util.List<DriverPackage> drivers = new java.util.ArrayList<>();
        final File[] dirs = driversDir().listFiles();
        if (dirs != null) for (File dir : dirs) { if (!dir.isDirectory()) continue; final DriverPackage driver = readDriver(dir); if (driver != null) drivers.add(driver); }
        return drivers;
    }
    private String driverLabel() {
        final String driver = launcherValue("APS5_GPU_DRIVER");
        if (driver == null) return "Turnip";
        if (driver.equals("system")) return t("Системный", "System");
        final DriverPackage custom = readDriver(new File(driver));
        return custom != null ? custom.name : "Turnip";
    }
    private void chooseDriver() {
        final java.util.List<DriverPackage> drivers = installedDrivers();
        final java.util.List<String> labels = new java.util.ArrayList<>();
        labels.add(t("Turnip (встроенный — только Snapdragon)", "Turnip (built-in — Snapdragon only)"));
        labels.add(t("Системный драйвер (Mali / Exynos / не Snapdragon)", "Phone's system driver (Mali / Exynos / non-Snapdragon)"));
        for (DriverPackage driver : drivers) labels.add(driver.name);
        labels.add(t("+ Добавить драйвер (.zip)", "+ Add a driver (.zip)"));
        if (!drivers.isEmpty()) labels.add(t("Удалить драйвер…", "Remove a driver…"));
        final String active = launcherValue("APS5_GPU_DRIVER");
        int current = active == null ? 0 : active.equals("system") ? 1 : -1;
        for (int i = 0; i < drivers.size(); i++) if (drivers.get(i).dir.getAbsolutePath().equals(active)) current = i + 2;
        new AlertDialog.Builder(this).setTitle(t("Драйвер GPU", "GPU driver")).setSingleChoiceItems(labels.toArray(new String[0]), current, new DialogInterface.OnClickListener() {
            @Override public void onClick(DialogInterface dialog, int which) {
                dialog.dismiss();
                if (which == 0) { setLauncherValue("APS5_GPU_DRIVER", null); setLauncherValue("APS5_GPU_DRIVER_LIB", null); }
                else if (which == 1) { setLauncherValue("APS5_GPU_DRIVER", "system"); setLauncherValue("APS5_GPU_DRIVER_LIB", null); }
                else if (which < drivers.size() + 2) {
                    final DriverPackage driver = drivers.get(which - 2);
                    setLauncherValue("APS5_GPU_DRIVER", driver.dir.getAbsolutePath()); setLauncherValue("APS5_GPU_DRIVER_LIB", driver.library);
                } else if (which == drivers.size() + 2) {
                    final Intent pick = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                    pick.addCategory(Intent.CATEGORY_OPENABLE);
                    pick.setType("*/*");
                    pick.putExtra(Intent.EXTRA_MIME_TYPES, new String[] {"application/zip", "application/x-zip-compressed", "application/octet-stream"});
                    startActivityForResult(pick, PICK_DRIVER_PACKAGE);
                    return;
                } else {
                    removeDriver(drivers);
                    return;
                }
                refreshSettingButtons();
            }
        }).show();
    }
    private void removeDriver(final java.util.List<DriverPackage> drivers) {
        final String[] labels = new String[drivers.size()];
        for (int i = 0; i < labels.length; i++) labels[i] = drivers.get(i).name;
        new AlertDialog.Builder(this).setTitle(t("Удалить драйвер", "Remove a driver")).setItems(labels, new DialogInterface.OnClickListener() {
            @Override public void onClick(DialogInterface dialog, int which) {
                final DriverPackage driver = drivers.get(which);
                if (driver.dir.getAbsolutePath().equals(launcherValue("APS5_GPU_DRIVER"))) { setLauncherValue("APS5_GPU_DRIVER", null); setLauncherValue("APS5_GPU_DRIVER_LIB", null); }
                clearDirectory(driver.dir);
                refreshSettingButtons();
            }
        }).show();
    }
    // Распаковка пакета в files/drivers/<имя>; пути внутри архива не выходят за каталог пакета.
    private void importDriver(final Uri uri) {
        status.setText(t("Устанавливаю драйвер…", "Installing the driver…"));
        new Thread(new Runnable() { @Override public void run() {
            String error = null;
            final File target = new File(driversDir(), "driver-" + System.currentTimeMillis());
            try {
                target.mkdirs();
                final String root = target.getCanonicalPath() + File.separator;
                try (InputStream in = getContentResolver().openInputStream(uri); ZipInputStream zip = new ZipInputStream(in)) {
                    ZipEntry entry;
                    final byte[] buffer = new byte[65536];
                    while ((entry = zip.getNextEntry()) != null) {
                        final File out = new File(target, entry.getName());
                        if (!out.getCanonicalPath().startsWith(root)) throw new Exception("bad path in archive: " + entry.getName());
                        if (entry.isDirectory()) { out.mkdirs(); continue; }
                        out.getParentFile().mkdirs();
                        try (OutputStream file = new FileOutputStream(out)) { int count; while ((count = zip.read(buffer)) > 0) file.write(buffer, 0, count); }
                    }
                }
                final DriverPackage driver = readDriver(target);
                if (driver == null) throw new Exception(t("в архиве нет библиотеки Vulkan (meta.json / libraryName)", "no Vulkan library in the archive (meta.json / libraryName)"));
                setLauncherValue("APS5_GPU_DRIVER", target.getAbsolutePath());
                setLauncherValue("APS5_GPU_DRIVER_LIB", driver.library);
            } catch (Exception e) {
                clearDirectory(target);
                error = e.getMessage();
            }
            final String failure = error;
            runOnUiThread(new Runnable() { @Override public void run() {
                if (failure != null) status.setText(t("Драйвер не установлен: ", "Driver not installed: ") + failure);
                else showStatus();
                refreshSettingButtons();
            }});
        }}).start();
    }

    private void refreshSettingButtons() {
        if (driverButton == null) return;
        driverButton.setText(driverLabel());
        gameLanguageButton.setText(gameLanguageSetting().equals("auto") ? t("Как в системе", "System") + " (" + gameLanguageName(gameLanguageCode()) + ")" : gameLanguageName(gameLanguageCode()));
        uiLanguageButton.setText(uiLanguage().equals("system") ? t("Системный", "System") : uiLanguage().equals("ru") ? "Русский" : "English");
        refreshGameDisplay();
    }

    private void styleButton(Button button, int color, int textSize) {
        final float dp = getResources().getDisplayMetrics().density;
        android.graphics.drawable.GradientDrawable shape = new android.graphics.drawable.GradientDrawable();
        shape.setColor(color); shape.setCornerRadius(12 * dp);
        button.setBackground(shape); button.setTextColor(0xffffffff); button.setTextSize(textSize); button.setAllCaps(false);
        button.setPadding((int)(20*dp), (int)(8*dp), (int)(20*dp), (int)(8*dp));
    }

    private CheckBox option(String label, boolean checked) {
        CheckBox box = new CheckBox(this); box.setText(label); box.setTextColor(0xffe2d9ec); box.setTextSize(13); box.setChecked(checked);
        box.setPadding(0, 0, (int)(16 * getResources().getDisplayMetrics().density), 0);
        return box;
    }

    // Настройки хаба — files/launcher.env (NAME=1), общие для всех игр; в папке каждой игры — ссылка launcher.env на
    // него: libmain читает <game>/launcher.env до env.txt.
    private File launcherEnv() { return new File(getFilesDir(), "launcher.env"); }
    private String launcherValue(String name) {
        try { for (String line : Files.readAllLines(launcherEnv().toPath())) if (line.startsWith(name + "=")) return line.substring(name.length() + 1); } catch (Exception ignored) {}
        return null;
    }
    private boolean launcherSetting(String name) { return "1".equals(launcherValue(name)); }
    private void setLauncherSetting(String name, boolean on) { setLauncherValue(name, on ? "1" : null); }
    private void setLauncherValue(String name, String value) {
        try {
            java.util.List<String> lines = new java.util.ArrayList<>();
            try { for (String line : Files.readAllLines(launcherEnv().toPath())) if (!line.startsWith(name + "=")) lines.add(line); } catch (Exception ignored) {}
            if (value != null) lines.add(name + "=" + value);
            launcherEnv().getParentFile().mkdirs();
            Files.write(launcherEnv().toPath(), lines);
        } catch (Exception e) { notice(t("Не удалось сохранить настройку: ", "Could not save the setting: ") + e.getMessage()); }
    }

    // После обновления APK рантайм в game/libs и game/x64lib устарел (нативная часть уже новая): он
    // раскладывается заново, если метка обновления пакета изменилась.
    private void refreshRuntimeIfUpdated(File game) throws Exception {
        long updated = getPackageManager().getPackageInfo(getPackageName(), 0).lastUpdateTime;
        File stamp = new File(game, ".runtime-stamp");
        String current = Long.toString(updated);
        try { if (current.equals(new String(Files.readAllBytes(stamp.toPath())).trim())) return; } catch (Exception ignored) {}
        copyPackagedRuntime("runtime/prx", new File(game, "libs"));
        copyPackagedRuntime("runtime/x64lib", new File(game, "x64lib"));
        postRelinkGame(game);
        // box64's translation cache (DynaCache) is keyed by each library's version: after an update the
        // old files are never used again, so they go (the cache refills while playing).
        File[] cached = new File(getFilesDir(), ".cache/box64").listFiles();
        if (cached != null) for (File file : cached) if (file.getName().contains(".box64")) file.delete();
        Files.write(stamp.toPath(), current.getBytes());
    }

    private String selectedTree() { return getPreferences(MODE_PRIVATE).getString("game_tree", null); }

    private void refreshGameDisplay() {
        File game = activeGame();
        String gameName = readTitleName(game);
        String actId = activeId();
        if (title != null) title.setText(gameName != null ? gameName : (actId != null ? actId : "Mewgenics"));
        if (subtitle != null) subtitle.setText((actId != null ? actId + " · " : "") + "PS5 · AnyPS5 + box64 · " + driverLabel());
        if (icon != null) {
            android.graphics.Bitmap gameIcon = null;
            for (String path : new String[] {"sce_sys/icon0.png", "app0/sce_sys/icon0.png"}) {
                File file = new File(game, path);
                if (gameIcon == null && file.isFile()) gameIcon = android.graphics.BitmapFactory.decodeFile(file.getAbsolutePath());
            }
            if (gameIcon != null) icon.setImageBitmap(gameIcon);
            else icon.setImageDrawable(getApplicationInfo().loadIcon(getPackageManager()));
        }
        showStatus();
        loadBackground();
    }

    private void ensureActiveGame() {
        File current = activeGame();
        if (current.exists() && (new File(current, "app.elf").isFile() || new File(current, "eboot.bin").isFile())) {
            return;
        }

        // 1. Поиск игры прямо в корне файлов лаунчера files/
        File rootElf = new File(getFilesDir(), "app.elf");
        File rootEboot = new File(getFilesDir(), "eboot.bin");
        if (rootElf.isFile() || rootEboot.isFile()) {
            String rootId = readTitleId(getFilesDir());
            if (rootId == null) rootId = "PPSA37318";
            gamesDir().mkdirs();
            File target = new File(gamesDir(), rootId);
            if (!target.exists()) target.mkdirs();
            File[] files = getFilesDir().listFiles();
            if (files != null) {
                for (File f : files) {
                    String name = f.getName();
                    if ("games".equals(name) || "game".equals(name) || ".cache".equals(name) || "drivers".equals(name) || "launcher.env".equals(name)) continue;
                    File dest = new File(target, name);
                    if (!dest.exists()) f.renameTo(dest);
                }
            }
            try { activate(rootId); return; } catch (Exception ignored) {}
        }

        // 2. Поиск в каталоге библиотек игр games/
        java.util.List<File> list = games();
        if (!list.isEmpty()) {
            String toActivate = list.get(0).getName();
            for (File g : list) {
                if ("PPSA37318".equals(g.getName()) || new File(g, "app.elf").isFile()) {
                    toActivate = g.getName();
                    break;
                }
            }
            try {
                activate(toActivate);
            } catch (Exception ignored) {}
        }
    }

    private void showStatus() {
        File gameDir = activeGame();
        if (new File(gameDir, "app.elf").isFile() && new File(gameDir, "libs").isDirectory()) {
            File elf = new File(gameDir, "app.elf");
            String details = runtimeStatus();
            String id = readTitleId(gameDir);
            if ("PPSA37318".equals(id) || elf.length() > 30000000) {
                String patchLine;
                boolean checking;
                synchronized (elfPatchLock) { checking = elfPatchCheckRunning; }
                if (checking) {
                    patchLine = t("Автоматическая проверка игры…", "Checking game optimization…");
                } else {
                    ElfPatchStatus patches = inspectMewgenicsElf(elf, false);
                    if (patches.isComplete()) {
                        patchLine = t("Автоматическая проверка игры завершена", "Automatic game check complete");
                    } else if (patches.incompatible > 0 || patches.error != null) {
                        patchLine = t("Автопатч не поддерживает эту версию игры; файл не изменён", "This game version is not supported by the automatic patch; the file was not changed");
                    } else {
                        patchLine = t("Оптимизация игры будет применена автоматически", "Game optimization will be applied automatically");
                    }
                }
                details += "\n" + patchLine;
            }
            status.setText(t("Игра готова", "Game is ready") + "\n" + details);
            start.setText(t("Играть", "Play")); start.setEnabled(true); return;
        }
        if (findExecutableOrEboot(gameDir) != null) {
            normalizeEbootName(gameDir);
            status.setText(t("Дамп скопирован, подготовка не закончена", "The dump is copied, preparation is not finished") + "\n" + runtimeStatus());
            start.setText(t("Продолжить импорт", "Continue the import")); start.setEnabled(true); return;
        }
        status.setText(t("Игр пока нет: «Игры» → «+ Добавить игру» (папка или .zip-архив с дампом)", "No games yet: Games → Add a game (dump folder or .zip archive)") + "\n" + runtimeStatus());
        start.setText(t("Играть", "Play")); start.setEnabled(false);
    }

    // ---- Библиотека игр: files/games/<ID игры>, files/game — ссылка на выбранную (её и запускает GameActivity). ----
    private File gamesDir() { return new File(getFilesDir(), "games"); }
    private File activeGame() { return new File(getFilesDir(), "game"); }
    private String activeId() {
        try { return Files.readSymbolicLink(activeGame().toPath()).getFileName().toString(); } catch (Exception e) { return null; }
    }
    private static JSONObject readParam(File dir) {
        for (String path : new String[] {
            "sce_sys/param.json", "app0/sce_sys/param.json", "dump/sce_sys/param.json",
            "SCE_SYS/param.json", "SCE_SYS/PARAM.JSON", "sce_sys/PARAM.JSON", "PARAM.JSON", "param.json"
        }) {
            try { return new JSONObject(new String(Files.readAllBytes(new File(dir, path).toPath()), "UTF-8")); } catch (Exception ignored) {}
        }
        return null;
    }
    private static String readTitleId(File dir) {
        JSONObject param = readParam(dir);
        String id = param == null ? "" : param.optString("titleId", "").replaceAll("[^A-Za-z0-9_-]", "");
        return id.isEmpty() ? null : id;
    }
    // Название игры: titleName языка по умолчанию из localizedParameters.
    private static String readTitleName(File dir) {
        JSONObject param = readParam(dir);
        JSONObject localized = param == null ? null : param.optJSONObject("localizedParameters");
        if (localized == null) return null;
        JSONObject language = localized.optJSONObject(localized.optString("defaultLanguage", "en-US"));
        if (language == null) language = localized.optJSONObject("en-US");
        String name = language == null ? "" : language.optString("titleName", "").trim();
        return name.isEmpty() ? null : name;
    }
    private java.util.List<File> games() {
        java.util.List<File> list = new java.util.ArrayList<>();
        File[] entries = gamesDir().listFiles();
        if (entries != null) for (File entry : entries) if (!entry.getName().startsWith(".") && entry.isDirectory()) list.add(entry);
        java.util.Collections.sort(list);
        return list;
    }
    private void activate(String id) throws Exception {
        File link = activeGame();
        if (Files.exists(link.toPath(), java.nio.file.LinkOption.NOFOLLOW_LINKS) && !Files.isSymbolicLink(link.toPath())) {
            if (link.isDirectory()) {
                String oldId = readTitleId(link);
                if (oldId == null) oldId = id != null ? id : "PPSA37318";
                File target = new File(gamesDir(), oldId);
                if (!target.exists()) {
                    target.mkdirs();
                    File[] sub = link.listFiles();
                    if (sub != null) for (File f : sub) f.renameTo(new File(target, f.getName()));
                }
                clearDirectory(link);
            }
            link.delete();
        }
        Files.deleteIfExists(link.toPath());
        if (id == null) return;
        Os.symlink("games/" + id, link.getAbsolutePath());
        File env = new File(new File(gamesDir(), id), "launcher.env");
        if (!Files.isSymbolicLink(env.toPath())) { Files.deleteIfExists(env.toPath()); Os.symlink("../../launcher.env", env.getAbsolutePath()); }
    }
    // Раньше игра лежала прямо в files/game: она переезжает в files/games/<ID> (относительные ссылки внутри остаются
    // верными), её launcher.env становится общим.
    private void migrateLibrary() {
        File old = activeGame();
        if (Files.isSymbolicLink(old.toPath()) || !old.isDirectory()) return;
        try {
            File env = new File(old, "launcher.env");
            if (env.isFile() && !launcherEnv().exists()) Files.move(env.toPath(), launcherEnv().toPath()); else Files.deleteIfExists(env.toPath());
            String[] rest = old.list();
            if (rest == null || rest.length == 0) { old.delete(); return; }
            String id = readTitleId(old); if (id == null) id = "game";
            gamesDir().mkdirs();
            File target = new File(gamesDir(), id);
            if (target.exists()) clearDirectory(target);
            Files.move(old.toPath(), target.toPath());
            activate(id);
        } catch (Exception e) { notice(t("Не удалось перенести игру в библиотеку: ", "Could not move the game into the library: ") + e.getMessage()); }
    }
    private boolean refreshOnReturn;
    @Override protected void onRestart() {
        super.onRestart();
        if (refreshOnReturn) { refreshOnReturn = false; recreate(); }
    }
    @Override protected void onResume() {
        super.onResume();
        ensureActiveGame();
        checkActiveGamePatchAsync();
        refreshGameDisplay();
    }

    private void checkActiveGamePatchAsync() {
        final File game = activeGame();
        final File elf = new File(game, "app.elf");
        String id = readTitleId(game);
        if (id == null) id = game.getName();
        if (!elf.isFile() || !("PPSA37318".equals(id) || elf.length() > 30000000)) return;
        synchronized (elfPatchLock) {
            if (elfPatchCheckRunning) return;
            elfPatchCheckRunning = true;
        }
        Thread checker = new Thread(new Runnable() { @Override public void run() {
            try {
                patchGameElf(game);
            } finally {
                runOnUiThread(new Runnable() { @Override public void run() {
                    synchronized (elfPatchLock) { elfPatchCheckRunning = false; }
                    if (!isFinishing()) showStatus();
                }});
            }
        }}, "app-elf-auto-patch");
        checker.start();
    }
    private void showLibrary() {
        final java.util.List<File> list = games();
        final String active = activeId();
        AlertDialog.Builder dialog = new AlertDialog.Builder(this).setTitle(t("Игры", "Games"));
        if (list.isEmpty()) dialog.setMessage(t("Игр пока нет. Добавьте расшифрованный дамп игры PS5 — папку, где лежит eboot.bin или app.elf.", "No games yet. Add a decrypted PS5 game dump: the folder with eboot.bin or app.elf."));
        else {
            String[] labels = new String[list.size()];
            for (int i = 0; i < labels.length; i++) {
                String name = readTitleName(list.get(i));
                labels[i] = (list.get(i).getName().equals(active) ? "✓ " : "    ") + (name != null ? name + "  ·  " : "") + list.get(i).getName();
            }
            dialog.setItems(labels, new DialogInterface.OnClickListener() { @Override public void onClick(DialogInterface d, int which) { gameActions(list.get(which)); } });
        }
        dialog.setPositiveButton(t("+ Добавить игру", "+ Add a game"), new DialogInterface.OnClickListener() { @Override public void onClick(DialogInterface d, int w) { showAddGameDialog(); } })
            .setNegativeButton(t("Закрыть", "Close"), null).show();
    }
    private void showAddGameDialog() {
        String[] options = {
            t("📁 Папка с дампом (где лежит eboot.bin)", "📁 Dump folder (with eboot.bin)"),
            t("📦 Архив дампа (.zip)", "📦 Dump archive (.zip)")
        };
        new AlertDialog.Builder(this)
            .setTitle(t("Добавить игру", "Add a game"))
            .setItems(options, new DialogInterface.OnClickListener() {
                @Override public void onClick(DialogInterface d, int which) {
                    if (which == 0) chooseDirectory();
                    else chooseZipArchive();
                }
            })
            .setNegativeButton(t("Отмена", "Cancel"), null)
            .show();
    }
    private void chooseZipArchive() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*");
        i.putExtra(Intent.EXTRA_MIME_TYPES, new String[] {
            "application/zip", "application/x-zip-compressed", "application/octet-stream"
        });
        startActivityForResult(i, PICK_GAME_ZIP);
    }
    private void gameActions(final File dir) {
        String name = readTitleName(dir);
        new AlertDialog.Builder(this).setTitle(name != null ? name : dir.getName())
            .setItems(new String[] {t("Выбрать", "Select"), t("Удалить из приложения", "Remove from the app")}, new DialogInterface.OnClickListener() { @Override public void onClick(DialogInterface d, int which) {
                if (which == 0) {
                    try { activate(dir.getName()); } catch (Exception e) { notice(t("Не удалось выбрать игру: ", "Could not select the game: ") + e.getMessage()); return; }
                    recreate();
                } else confirmRemove(dir);
            } }).show();
    }
    private void confirmRemove(final File dir) {
        new AlertDialog.Builder(this).setTitle(t("Удалить игру?", "Remove the game?"))
            .setMessage(t("Игра и её сохранения будут удалены из приложения. Дамп на телефоне останется, его можно добавить снова.", "The game and its saves are removed from the app. The dump on the phone stays and can be added again."))
            .setPositiveButton(t("Удалить", "Remove"), new DialogInterface.OnClickListener() { @Override public void onClick(DialogInterface d, int w) {
                boolean wasActive = dir.getName().equals(activeId());
                clearDirectory(dir);
                if (wasActive) {
                    java.util.List<File> left = games();
                    try { activate(left.isEmpty() ? null : left.get(0).getName()); } catch (Exception ignored) {}
                }
                recreate();
            } })
            .setNegativeButton(t("Отмена", "Cancel"), null).show();
    }
    private boolean storagePermissionRequested = false;
    private void chooseDirectory() {
        if (!storagePermissionRequested) {
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
                if (!android.os.Environment.isExternalStorageManager()) {
                    storagePermissionRequested = true;
                    try {
                        Intent intent = new Intent(android.provider.Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION);
                        intent.setData(Uri.parse("package:" + getPackageName()));
                        startActivity(intent);
                        android.widget.Toast.makeText(this, t("Разрешите доступ к файлам для быстрого копирования дампа (15 секунд)", "Allow file access for fast dump copying (15 seconds)"), android.widget.Toast.LENGTH_LONG).show();
                        return;
                    } catch (Exception e) {
                        try {
                            Intent intent = new Intent(android.provider.Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION);
                            startActivity(intent);
                            return;
                        } catch (Exception ignored) {}
                    }
                }
            } else if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.M) {
                if (checkSelfPermission(android.Manifest.permission.READ_EXTERNAL_STORAGE) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                    storagePermissionRequested = true;
                    requestPermissions(new String[]{android.Manifest.permission.READ_EXTERNAL_STORAGE}, 101);
                    return;
                }
            }
        }
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        startActivityForResult(i, PICK_GAME_DIRECTORY);
    }
    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request == SAVE_LOGS && result == RESULT_OK && data != null && data.getData() != null) {
            saveLogs(data.getData());
            return;
        }
        if (request == PICK_DRIVER_PACKAGE && result == RESULT_OK && data != null && data.getData() != null) {
            importDriver(data.getData());
            return;
        }
        if (request == PICK_GAME_DIRECTORY && result == RESULT_OK && data != null && data.getData() != null) {
            Uri uri = data.getData();
            int flags = data.getFlags() & (Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
            try { getContentResolver().takePersistableUriPermission(uri, flags); } catch (Exception ignored) {}
            getPreferences(MODE_PRIVATE).edit().putString("game_tree", uri.toString()).apply();
            importAndStart(true);
            return;
        }
        if (request == PICK_GAME_ZIP && result == RESULT_OK && data != null && data.getData() != null) {
            Uri uri = data.getData();
            int flags = data.getFlags() & (Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
            try { getContentResolver().takePersistableUriPermission(uri, flags); } catch (Exception ignored) {}
            importZipArchive(uri);
            return;
        }
        if (request == PICK_SAVE_FILE && result == RESULT_OK && data != null && data.getData() != null) {
            importSaveFile(data.getData(), pendingSaveSlot);
            return;
        }
        if (request == EXPORT_SAVE_FILE && result == RESULT_OK && data != null && data.getData() != null) {
            exportSingleSaveFile(data.getData(), pendingExportFileName);
            return;
        }
        if (request == EXPORT_SAVE_ZIP && result == RESULT_OK && data != null && data.getData() != null) {
            exportSaveStorageZip(data.getData());
            return;
        }
    }

    private void initDefaultDiagnostics() {
        final android.content.SharedPreferences prefs = getPreferences(MODE_PRIVATE);
        if (!prefs.getBoolean("k50_diag_reset_v4", false)) {
            setLauncherValue("APS5_CPU_AFFINITY", null);
            setLauncherValue("APS5_SAMPLE", null);
            setLauncherValue("APS5_SDLGPU_COUNTS", null);
            setLauncherValue("APS5_SDLGPU_ROBUST", null);
            prefs.edit().putBoolean("k50_diag_reset_v4", true).apply();
        }
    }

    private String desiredResProfile() {
        return "1080";
    }

    private void applyResolutionCanvas() {
        // Keep app.elf + SDL_GPU canvas at 1920x1080 so touch/mouse coordinates stay aligned;
        // APS5_OUTPUT_RES scales the physical Android swapchain via hostwin.c.
        setLauncherValue("APS5_SDLGPU_CANVAS", null);
    }

    private String resolutionLabel(String value) {
        if ("native".equals(value)) return t("Экран ", "Screen ") + displaySize(0);
        if ("720".equals(value)) return "720p " + displaySize(720);
        if ("540".equals(value)) return "540p " + displaySize(540);
        return t("Авто ", "Auto ") + displaySize(1080);
    }

    // Размер вывода в альбомной ориентации: экран, уменьшенный до заданной высоты (0 — без уменьшения).
    private String displaySize(int rows) {
        int width, height;
        if (android.os.Build.VERSION.SDK_INT >= 30) {
            // Вся панель, включая вырез (getRealMetrics на новых Android отдаёт область без выреза: 2344 вместо 2400).
            android.graphics.Rect bounds = getWindowManager().getMaximumWindowMetrics().getBounds();
            width = Math.max(bounds.width(), bounds.height()); height = Math.min(bounds.width(), bounds.height());
        } else {
            android.util.DisplayMetrics metrics = new android.util.DisplayMetrics();
            getWindowManager().getDefaultDisplay().getRealMetrics(metrics);
            width = Math.max(metrics.widthPixels, metrics.heightPixels); height = Math.min(metrics.widthPixels, metrics.heightPixels);
        }
        if (rows > 0 && height > rows) { width = Math.round(width * (float) rows / height / 2) * 2; height = rows; }
        return width + "×" + height;
    }

    private String scaleLabel(String value) {
        if ("fill".equals(value)) return t("Заполнить (обрезает края)", "Fill (crops edges)");
        if ("stretch".equals(value)) return t("Растянуть (искажает)", "Stretch (distorts)");
        return t("Целиком, с полосами", "Fit, with bars");
    }

    // Логи для отчёта о вылете (на телефонах без root папка приложения закрыта): zip с box64.log, relinker.log,
    // logcat приложения, сведениями об устройстве и причинами последних завершений процесса (Android 11+, с трассой нативного вылета).
    private void chooseLogsTarget() {
        Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("application/zip");
        i.putExtra(Intent.EXTRA_TITLE, "mewgenics-logs-" + new java.text.SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(new java.util.Date()) + ".zip");
        startActivityForResult(i, SAVE_LOGS);
    }

    private void saveLogs(final Uri target) {
        status.setText(t("Собираю логи…", "Collecting logs…"));
        new Thread(new Runnable() { @Override public void run() {
            String message;
            try (OutputStream raw = getContentResolver().openOutputStream(target); java.util.zip.ZipOutputStream zip = new java.util.zip.ZipOutputStream(raw)) {
                File game = new File(getFilesDir(), "game");
                for (String name : new String[] {"box64.log", "sample.log", "sample-total.txt", "watch.log", "relinker.log", "relinker-modules.log", "relinker.log.to-intel", "launcher.env", "env.txt"}) {
                    File file = new File(game, name);
                    if (file.isFile()) { zip.putNextEntry(new ZipEntry(name)); Files.copy(file.toPath(), zip); zip.closeEntry(); }
                }
                zip.putNextEntry(new ZipEntry("device.txt")); zip.write(deviceInfo().getBytes("UTF-8")); zip.closeEntry();
                zip.putNextEntry(new ZipEntry("logcat.txt"));
                Process logcat = new ProcessBuilder("logcat", "-d", "-v", "threadtime").redirectErrorStream(true).start();
                try (InputStream in = logcat.getInputStream()) { copyStream(in, zip); }
                zip.closeEntry();
                if (android.os.Build.VERSION.SDK_INT >= 30) {
                    android.app.ActivityManager am = (android.app.ActivityManager) getSystemService(ACTIVITY_SERVICE);
                    StringBuilder exits = new StringBuilder();
                    int index = 0;
                    for (android.app.ApplicationExitInfo info : am.getHistoricalProcessExitReasons(null, 0, 5)) {
                        exits.append(info.toString()).append("\n");
                        try (InputStream trace = info.getTraceInputStream()) {
                            if (trace != null) { zip.putNextEntry(new ZipEntry("exit-trace-" + index + ".txt")); copyStream(trace, zip); zip.closeEntry(); }
                        } catch (Exception ignored) {}
                        index++;
                    }
                    zip.putNextEntry(new ZipEntry("exit-reasons.txt")); zip.write(exits.toString().getBytes("UTF-8")); zip.closeEntry();
                }
                message = t("Логи сохранены. Приложите zip к отчёту об ошибке.", "Logs saved. Attach the zip to a bug report.");
            } catch (Exception e) {
                message = t("Не удалось сохранить логи: ", "Could not save logs: ") + e;
            }
            final String text = message;
            runOnUiThread(new Runnable() { @Override public void run() { notice(text); } });
        } }).start();
    }

    private File resolveSaveGameDir() {
        File game = activeGame();
        if (game.isDirectory() && (new File(game, "app.elf").isFile() || new File(game, "eboot.bin").isFile() || new File(game, "_sd").isDirectory())) {
            return game;
        }
        File defaultGame = new File(gamesDir(), "PPSA37318");
        if (defaultGame.isDirectory()) return defaultGame;
        java.util.List<File> all = games();
        return all.isEmpty() ? null : all.get(0);
    }

    private static File saveStorageDir(File gameDir) {
        return new File(new File(gameDir, "_sd"), "SDLStorage");
    }

    private static File savesDir(File gameDir) {
        return new File(saveStorageDir(gameDir), "saves");
    }

    private static String saveSlotFileName(int slot) {
        return String.format(Locale.US, "campaign%02d.sav", slot);
    }

    private void showSaveResultDialog(final String heading, final String message) {
        notice(message);
        if (isFinishing() || isDestroyed()) return;
        new AlertDialog.Builder(this)
            .setTitle(heading)
            .setMessage(message)
            .setPositiveButton("OK", null)
            .show();
    }

    private void chooseImportSaveSlot() {
        final File game = resolveSaveGameDir();
        if (game == null) {
            showSaveResultDialog(
                t("Импорт сохранения", "Import Save"),
                t("Игра ещё не добавлена. Сначала добавьте дамп игры.", "No game installed yet. Add the game dump first."));
            return;
        }
        final File saves = savesDir(game);
        final String[] labels = new String[3];
        for (int i = 0; i < 3; i++) {
            final String fileName = saveSlotFileName(i + 1);
            final File existing = new File(saves, fileName);
            final String detail = existing.isFile()
                ? formatBytes(existing.length())
                : t("пусто", "empty");
            labels[i] = t("Слот ", "Slot ") + (i + 1) + " (" + fileName + " — " + detail + ")";
        }
        new AlertDialog.Builder(this)
            .setTitle(t("Выберите слот для импорта (.sav)", "Choose target slot for import (.sav)"))
            .setItems(labels, new DialogInterface.OnClickListener() {
                @Override public void onClick(DialogInterface dialog, int which) {
                    pendingSaveSlot = which + 1;
                    getPreferences(MODE_PRIVATE).edit().putInt("pending_save_slot", pendingSaveSlot).apply();
                    Intent pick = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                    pick.addCategory(Intent.CATEGORY_OPENABLE);
                    pick.setType("*/*");
                    startActivityForResult(pick, PICK_SAVE_FILE);
                }
            })
            .setNegativeButton(t("Отмена", "Cancel"), null)
            .show();
    }

    private void importSaveFile(final Uri sourceUri, final int slot) {
        final File game = resolveSaveGameDir();
        if (game == null) {
            showSaveResultDialog(
                t("Импорт сохранения", "Import Save"),
                t("Папка игры не найдена.", "Game directory not found."));
            return;
        }
        final int targetSlot = (slot >= 1 && slot <= 3) ? slot : 1;
        final String fileName = saveSlotFileName(targetSlot);
        status.setText(t("Импортирую сохранение…", "Importing save file…"));
        new Thread(new Runnable() { @Override public void run() {
            File tmp = null;
            boolean backedUp = false;
            String error = null;
            long writtenBytes = 0;
            try {
                final byte[] expectedHeader = "SQLite format 3\0".getBytes(java.nio.charset.StandardCharsets.US_ASCII);
                final File saves = savesDir(game);
                if (!saves.isDirectory() && !saves.mkdirs()) {
                    throw new Exception(t("Не удалось создать папку saves", "Could not create saves directory"));
                }
                final File target = new File(saves, fileName);
                tmp = new File(saves, fileName + ".tmp");
                try (InputStream raw = getContentResolver().openInputStream(sourceUri)) {
                    if (raw == null) throw new Exception(t("Не удалось открыть выбранный файл", "Could not open selected file"));
                    final byte[] header = new byte[expectedHeader.length];
                    int headerRead = 0;
                    while (headerRead < header.length) {
                        int n = raw.read(header, headerRead, header.length - headerRead);
                        if (n < 0) break;
                        headerRead += n;
                    }
                    if (headerRead != header.length || !java.util.Arrays.equals(header, expectedHeader)) {
                        throw new Exception(t(
                            "Файл не является корректной базой SQLite 3 (ожидается .sav с заголовком SQLite format 3).",
                            "Selected file is not a valid SQLite 3 save (expected SQLite format 3 header)."));
                    }
                    try (FileOutputStream fos = new FileOutputStream(tmp)) {
                        fos.write(header, 0, headerRead);
                        writtenBytes += headerRead;
                        final byte[] buffer = new byte[65536];
                        int n;
                        while ((n = raw.read(buffer)) > 0) {
                            fos.write(buffer, 0, n);
                            writtenBytes += n;
                        }
                        fos.getFD().sync();
                    }
                }
                if (writtenBytes < 100) {
                    throw new Exception(t("Файл сохранения слишком мал или повреждён", "Save file is too small or truncated"));
                }
                if (target.isFile()) {
                    final File backup = new File(saves, fileName + ".bak");
                    Files.copy(target.toPath(), backup.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                    backedUp = true;
                }
                // Clear stale SQLite journal/WAL files so the imported database is never paired with prior slot state.
                for (String suffix : new String[] {"-wal", "-shm", "-journal"}) {
                    Files.deleteIfExists(new File(saves, fileName + suffix).toPath());
                }
                Files.move(tmp.toPath(), target.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                tmp = null;
            } catch (Exception e) {
                error = e.getMessage() != null ? e.getMessage() : e.toString();
            } finally {
                if (tmp != null && tmp.exists()) tmp.delete();
            }
            final String failure = error;
            final long bytes = writtenBytes;
            final boolean hadBackup = backedUp;
            runOnUiThread(new Runnable() { @Override public void run() {
                if (failure != null) {
                    showSaveResultDialog(t("Ошибка импорта сохранения", "Save Import Failed"), failure);
                } else {
                    String ok = t("Импортировано ", "Imported ") + formatBytes(bytes) + " -> " + fileName + " (" + t("Слот ", "Slot ") + targetSlot + ")";
                    if (hadBackup) ok += "\n" + t("Предыдущее сохранение скопировано в ", "Previous save backed up as ") + fileName + ".bak";
                    showSaveResultDialog(t("Сохранение импортировано", "Save Imported"), ok);
                }
            }});
        }}).start();
    }

    private void chooseExportSave() {
        final File game = resolveSaveGameDir();
        if (game == null) {
            showSaveResultDialog(
                t("Экспорт сохранений", "Export Saves"),
                t("Папка игры не найдена.", "Game directory not found."));
            return;
        }
        final File storage = saveStorageDir(game);
        final File saves = savesDir(game);
        final File param = new File(new File(game, "_sd"), "SDLStorage.param");
        final java.util.List<String> fileNames = new java.util.ArrayList<>();
        final java.util.List<String> labels = new java.util.ArrayList<>();
        final File[] entries = saves.listFiles();
        if (entries != null) {
            java.util.Arrays.sort(entries, new java.util.Comparator<File>() {
                @Override public int compare(File a, File b) { return a.getName().compareTo(b.getName()); }
            });
            for (File f : entries) {
                if (!f.isFile()) continue;
                final String name = f.getName();
                final boolean hasWal = new File(saves, name + "-wal").length() > 0;
                fileNames.add(name);
                labels.add(name + " (" + formatBytes(f.length()) + (hasWal ? ", +WAL" : "") + ")");
            }
        }
        final boolean hasStorage = storage.isDirectory() || param.isFile();
        if (hasStorage) {
            fileNames.add(null);
            labels.add(t("Весь каталог SDLStorage (.zip)", "Entire SDLStorage folder (.zip)"));
        }
        if (labels.isEmpty()) {
            showSaveResultDialog(
                t("Экспорт сохранений", "Export Saves"),
                t("Сохранения ещё не найдены. Запустите игру или импортируйте .sav.", "No save files found yet. Launch the game once or import a .sav."));
            return;
        }
        new AlertDialog.Builder(this)
            .setTitle(t("Экспорт сохранений", "Export Saves"))
            .setItems(labels.toArray(new String[0]), new DialogInterface.OnClickListener() {
                @Override public void onClick(DialogInterface dialog, int which) {
                    final String chosen = fileNames.get(which);
                    if (chosen == null) {
                        Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT);
                        i.addCategory(Intent.CATEGORY_OPENABLE);
                        i.setType("application/zip");
                        i.putExtra(Intent.EXTRA_TITLE, "mewgenics-savedata-" + new java.text.SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(new java.util.Date()) + ".zip");
                        startActivityForResult(i, EXPORT_SAVE_ZIP);
                    } else {
                        pendingExportFileName = chosen;
                        getPreferences(MODE_PRIVATE).edit().putString("pending_export_file", chosen).apply();
                        Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT);
                        i.addCategory(Intent.CATEGORY_OPENABLE);
                        i.setType("application/octet-stream");
                        i.putExtra(Intent.EXTRA_TITLE, chosen);
                        startActivityForResult(i, EXPORT_SAVE_FILE);
                    }
                }
            })
            .setNegativeButton(t("Отмена", "Cancel"), null)
            .show();
    }

    private void exportSingleSaveFile(final Uri targetUri, final String fileName) {
        final File game = resolveSaveGameDir();
        if (game == null || fileName == null) {
            showSaveResultDialog(
                t("Экспорт сохранения", "Export Save"),
                t("Не удалось определить файл сохранения.", "Could not resolve save file."));
            return;
        }
        final File source = new File(savesDir(game), fileName);
        status.setText(t("Экспортирую сохранение…", "Exporting save file…"));
        new Thread(new Runnable() { @Override public void run() {
            String error = null;
            long bytes = 0;
            try {
                if (!source.isFile()) throw new Exception(t("Файл не найден: ", "File not found: ") + fileName);
                try (InputStream in = new java.io.FileInputStream(source); OutputStream out = getContentResolver().openOutputStream(targetUri)) {
                    if (out == null) throw new Exception(t("Не удалось открыть файл назначения", "Could not open target document"));
                    copyStream(in, out);
                    out.flush();
                }
                bytes = source.length();
            } catch (Exception e) {
                error = e.getMessage() != null ? e.getMessage() : e.toString();
            }
            final String failure = error;
            final long exportedBytes = bytes;
            runOnUiThread(new Runnable() { @Override public void run() {
                if (failure != null) {
                    showSaveResultDialog(t("Ошибка экспорта сохранения", "Save Export Failed"), failure);
                } else {
                    showSaveResultDialog(t("Сохранение экспортировано", "Save Exported"),
                        t("Экспортировано ", "Exported ") + fileName + " (" + formatBytes(exportedBytes) + ")");
                }
            }});
        }}).start();
    }

    private void exportSaveStorageZip(final Uri targetUri) {
        final File game = resolveSaveGameDir();
        if (game == null) {
            showSaveResultDialog(
                t("Экспорт сохранений", "Export Saves"),
                t("Папка игры не найдена.", "Game directory not found."));
            return;
        }
        final File sdDir = new File(game, "_sd");
        final File storage = saveStorageDir(game);
        final File param = new File(sdDir, "SDLStorage.param");
        status.setText(t("Архивирую сохранения…", "Archiving save data…"));
        new Thread(new Runnable() { @Override public void run() {
            String error = null;
            final long[] stats = {0, 0};
            try (OutputStream raw = getContentResolver().openOutputStream(targetUri)) {
                if (raw == null) throw new Exception(t("Не удалось открыть файл назначения", "Could not open target document"));
                try (java.util.zip.ZipOutputStream zip = new java.util.zip.ZipOutputStream(raw)) {
                    if (storage.isDirectory()) zipSaveDirectory(zip, storage, "SDLStorage/", stats);
                    if (param.isFile()) {
                        zip.putNextEntry(new ZipEntry("SDLStorage.param"));
                        Files.copy(param.toPath(), zip);
                        zip.closeEntry();
                        stats[0]++;
                        stats[1] += param.length();
                    }
                }
            } catch (Exception e) {
                error = e.getMessage() != null ? e.getMessage() : e.toString();
            }
            final String failure = error;
            runOnUiThread(new Runnable() { @Override public void run() {
                if (failure != null) {
                    showSaveResultDialog(t("Ошибка экспорта сохранений", "Save Export Failed"), failure);
                } else {
                    showSaveResultDialog(t("Сохранения экспортированы", "Saves Exported"),
                        t("Экспортировано файлов: ", "Exported files: ") + stats[0] + " (" + formatBytes(stats[1]) + ")");
                }
            }});
        }}).start();
    }

    private static void zipSaveDirectory(java.util.zip.ZipOutputStream zip, File dir, String prefix, long[] stats) throws Exception {
        final File[] children = dir.listFiles();
        if (children == null) return;
        java.util.Arrays.sort(children, new java.util.Comparator<File>() {
            @Override public int compare(File a, File b) { return a.getName().compareTo(b.getName()); }
        });
        for (File child : children) {
            if (Files.isSymbolicLink(child.toPath())) continue;
            final String entryName = prefix + child.getName();
            if (child.isDirectory()) {
                zipSaveDirectory(zip, child, entryName + "/", stats);
            } else if (child.isFile()) {
                zip.putNextEntry(new ZipEntry(entryName));
                Files.copy(child.toPath(), zip);
                zip.closeEntry();
                stats[0]++;
                stats[1] += child.length();
            }
        }
    }

    private static void copyStream(InputStream in, OutputStream out) throws java.io.IOException {
        byte[] buffer = new byte[65536];
        for (int n; (n = in.read(buffer)) > 0; ) out.write(buffer, 0, n);
    }

    private String deviceInfo() {
        StringBuilder b = new StringBuilder();
        b.append("model: ").append(android.os.Build.MANUFACTURER).append(' ').append(android.os.Build.MODEL).append(" (").append(android.os.Build.DEVICE).append(")\n");
        b.append("android: ").append(android.os.Build.VERSION.RELEASE).append(" sdk ").append(android.os.Build.VERSION.SDK_INT).append("\n");
        b.append("board: ").append(android.os.Build.BOARD).append(" hardware: ").append(android.os.Build.HARDWARE).append("\n");
        if (android.os.Build.VERSION.SDK_INT >= 31) b.append("soc: ").append(android.os.Build.SOC_MANUFACTURER).append(' ').append(android.os.Build.SOC_MODEL).append("\n");
        b.append("abis: ").append(java.util.Arrays.toString(android.os.Build.SUPPORTED_ABIS)).append("\n");
        try { b.append("app: ").append(getPackageManager().getPackageInfo(getPackageName(), 0).versionName).append("\n"); } catch (Exception ignored) {}
        b.append("display: ").append(displaySize(0)).append("\n");
        android.app.ActivityManager.MemoryInfo memory = new android.app.ActivityManager.MemoryInfo();
        ((android.app.ActivityManager) getSystemService(ACTIVITY_SERVICE)).getMemoryInfo(memory);
        b.append("ram: total ").append(memory.totalMem >> 20).append(" MB, available ").append(memory.availMem >> 20).append(" MB\n");
        b.append("free storage: ").append(getFilesDir().getUsableSpace() >> 20).append(" MB\n");
        for (String path : new String[] {"/proc/cpuinfo", "/proc/meminfo"}) {
            try { b.append("\n== ").append(path).append("\n").append(new String(Files.readAllBytes(new File(path).toPath()), "UTF-8")); } catch (Exception ignored) {}
        }
        return b.toString();
    }

    // fresh — добавить игру из выбранной папки дампа (game_tree); иначе запустить выбранную или доделать её импорт.
    private void importAndStart(final boolean fresh) {
        applyResolutionCanvas();
        final String value = selectedTree();
        final File game = activeGame();
        if (new File(game, "app.elf").isFile() && new File(game, "libs").isDirectory() && (new File(game, "eboot.bin").isFile() || findEbootDirect(game) != null) && (hasUnlinkedGameModules(game) || staleRelinkLayout(game))) {
            normalizeEbootName(game);
            // app.elf собран без модулей игры из Media или по старой раскладке: перелинковка заново из eboot.bin.
            new File(game, "app.elf").delete();
        }
        if (!fresh && new File(game, "app.elf").isFile() && new File(game, "libs").isDirectory()) {
            // Готовая раскладка (app.elf + libs): запуск без импорта, рантайм обновляется после обновления APK.
            start.setEnabled(false);
            status.setText(t("Проверяю рантайм…", "Checking the runtime…"));
            new Thread(new Runnable() { @Override public void run() {
                try {
                    refreshRuntimeIfUpdated(game);
                    postRelinkGame(game);
                    runOnUiThread(new Runnable() { @Override public void run() {
                        start.setEnabled(true); showStatus();
                        applyGameLanguage();
                        startActivity(new Intent(MainActivity.this, GameActivity.class));
                    }});
                } catch (final Exception e) {
                    runOnUiThread(new Runnable() { @Override public void run() {
                        status.setText(t("Не удалось обновить рантайм:\n", "Could not update the runtime:\n") + e.getMessage()); start.setEnabled(true);
                    }});
                }
            }}).start();
            return;
        }
        final boolean dumpAlreadyPresent = !fresh && (findExecutableOrEboot(game) != null);
        if (!dumpAlreadyPresent && (!fresh || value == null)) return;
        start.setEnabled(false);
        status.setText(dumpAlreadyPresent ? t("Дамп найден в папке игры; использую имеющиеся файлы…", "Dump found in the game folder; using the existing files…") : t("Подготовка к копированию…", "Preparing to copy…"));
        new Thread(new Runnable() { @Override public void run() {
            try {
                if (!dumpAlreadyPresent) {
                    File staging = new File(gamesDir(), ".importing");
                    clearDirectory(staging); staging.mkdirs();
                    Uri tree = Uri.parse(value);
                    String rootId = DocumentsContract.getTreeDocumentId(tree);
                    File directSource = resolveDocIdToFile(rootId);
                    final CopyProgress p = new CopyProgress();
                    if (directSource != null && directSource.isDirectory() && directSource.canRead()) {
                        File dumpDir = new File(directSource, "dump");
                        File effective = (dumpDir.isDirectory() && findExecutableOrEboot(directSource) == null) ? dumpDir : directSource;
                        statusOnUi(t("Подсчитываю файлы…", "Scanning files…"));
                        countDirect(effective, p);
                        statusOnUi(t("Копирование напрямую (Direct I/O)…", "Copying via Direct I/O…"));
                        copyDirect(effective, staging, p);
                    } else {
                        String dumpId = findDumpDocument(tree, rootId);
                        copyTreeSAF(tree, dumpId == null ? rootId : dumpId, staging, p);
                    }
                    updateCopyStatus(p, true);
                    findAndFlattenDumpRoot(staging);
                    if (findExecutableOrEboot(staging) == null) {
                        clearDirectory(staging);
                        throw new Exception(t("В выбранной папке не найден eboot.bin или app.elf. Выберите сам каталог дампа.", "No eboot.bin or app.elf in the chosen folder. Pick the dump folder itself."));
                    }
                    normalizeEbootName(staging);
                    String id = readTitleId(staging);
                    if (id == null) id = "game-" + (System.currentTimeMillis() / 1000);
                    File target = new File(gamesDir(), id);
                    for (String kept : new String[] {"_sd", "_sd_mem", "download0"}) {
                        File old = new File(target, kept), copy = new File(staging, kept);
                        if (old.exists() && !copy.exists()) Files.move(old.toPath(), copy.toPath());
                    }
                    clearDirectory(target);
                    if (!staging.renameTo(target)) throw new Exception("Не удалось перенести игру в games/" + id);
                    activate(id);
                }
                setupAndStartGame(activeGame(), fresh);
            } catch (final Throwable e) {
                runOnUiThread(new Runnable() { @Override public void run() {
                    status.setText(t("Импорт не удался:\n", "Import failed:\n") + e.getMessage()); start.setEnabled(true);
                }});
            }
        }}).start();
    }

    private void setupAndStartGame(File game, final boolean fresh) throws Exception {
        normalizeEbootName(game);
        File self = new File(game, "eboot.bin");
        File executable = new File(game, "app.elf");
        if (!executable.isFile() && !self.isFile()) throw new Exception(t("В выбранной папке не найден eboot.bin или app.elf. Выберите сам каталог дампа.", "No eboot.bin or app.elf in the chosen folder. Pick the dump folder itself."));

        // Условие 1: если будет eboot.bin (и нет app.elf), то применяется релинк и делаются патчи
        if (!executable.isFile() && self.isFile()) {
            statusOnUi(t("Извлекаю ELF из eboot.bin…", "Extracting the ELF from eboot.bin…"));
            extractSelf(self, new File(game, "eboot.elf"));
            stageGameModules(game);
            extractSelfModules(game);
            statusOnUi(t("Запускаю AnyPS5 relinker…", "Running the AnyPS5 relinker…"));
            runRelinker(game);
            Files.write(new File(game, ".relink-layout").toPath(), relinkLayout(game).getBytes());
        }

        // Условие 2: если будет app.elf, то релинк не применяется
        if (!executable.isFile()) throw new Exception("app.elf не найден и не был создан");
        linkGameResources(game);
        if (!executable.setExecutable(true, false)) throw new Exception("Не удалось разрешить запуск app.elf");
        copyPackagedRuntime("runtime/prx", new File(game, "libs"));
        linkGuestPrxLibraries(game);
        copyPackagedRuntime("runtime/x64lib", new File(game, "x64lib"));

        // Применяются патчи (через postRelinkGame)
        postRelinkGame(game);
        Files.write(new File(game, ".runtime-stamp").toPath(), Long.toString(getPackageManager().getPackageInfo(getPackageName(), 0).lastUpdateTime).getBytes());
        runOnUiThread(new Runnable() { @Override public void run() {
            if (fresh) refreshOnReturn = true;
            applyGameLanguage();
            startActivity(new Intent(MainActivity.this, GameActivity.class));
        }});
    }


    private static long u64(byte[] b, int p) { return ByteBuffer.wrap(b, p, 8).order(ByteOrder.LITTLE_ENDIAN).getLong(); }
    private static int u16(byte[] b, int p) { return ByteBuffer.wrap(b, p, 2).order(ByteOrder.LITTLE_ENDIAN).getShort() & 0xffff; }
    private static void putU16(byte[] b, int p, int v) { ByteBuffer.wrap(b, p, 2).order(ByteOrder.LITTLE_ENDIAN).putShort((short)v); }
    private static boolean isSelf(File f) throws Exception {
        if (!f.isFile() || f.length() < 4) return false;
        InputStream in = new java.io.FileInputStream(f);
        try {
            int b0 = in.read(), b1 = in.read(), b2 = in.read(), b3 = in.read();
            return (b0==0x54 && b1==0x14 && b2==0xf5 && b3==0xee) || (b0==0x4f && b1==0x15 && b2==0x3d && b3==0x1d);
        } finally { in.close(); }
    }
    // Потоково, без чтения SELF в память: модули игры (Il2cppUserAssemblies.prx ~100 МБ) не помещаются в кучу Java
    // (256 МБ) вместе с копией образа. Сегменты копируются с диска на диск, нули между ними — разреженный файл.
    private static void extractSelf(File source, File destination) throws Exception {
        File parent=destination.getParentFile();if(parent!=null)parent.mkdirs();
        try(java.io.RandomAccessFile in=new java.io.RandomAccessFile(source,"r");java.io.RandomAccessFile out=new java.io.RandomAccessFile(destination,"rw")){
            long length=in.length();
            byte[] head=new byte[(int)Math.min(length,0x40)];in.readFully(head);
            // Дамп уже расшифрован до ELF (так сохраняют часть дамперов): копия как есть, с тем же e_type, что у SELF.
            if (head.length >= 0x40 && head[0]==0x7f && head[1]=='E' && head[2]=='L' && head[3]=='F') {
                out.setLength(0);
                java.nio.channels.FileChannel from=in.getChannel(), to=out.getChannel();
                for(long done=0;done<length;){long n=to.transferFrom(from.position(done),done,length-done);if(n<=0)throw new Exception("Не удалось скопировать ELF");done+=n;}
                if(u16(head,16)==0xfe18){byte[] type=new byte[2];putU16(type,0,3);out.seek(16);out.write(type);}
                return;
            }
            String magic = head.length >= 4 ? String.format(Locale.US, "%02X %02X %02X %02X", head[0], head[1], head[2], head[3]) : "?";
            long magicU32 = u64(head, 0) & 0xffffffffL;
            if (head.length < 0x20 || (magicU32 != 0xEEF51454L && magicU32 != 0x1D3D154FL)) {
                throw new Exception(source.getName() + " не является ни SELF, ни ELF (первые байты " + magic + "): похоже, дамп зашифрован или повреждён");
            }
            int count=u16(head,0x18); long tableLong=0x20L+(long)count*0x20L;
            if (tableLong+64>length) throw new Exception("Повреждена таблица сегментов SELF");
            int table=(int)tableLong;
            byte[] data=new byte[table+64];in.seek(0);in.readFully(data);
            if (data[table]!=0x7f || data[table+1]!='E' || data[table+2]!='L' || data[table+3]!='F') throw new Exception("SELF зашифрован: внутри не найден ELF-заголовок");
            long phoffLong=u64(data,table+32); int phentsize=u16(data,table+54), phnum=u16(data,table+56);
            if (phentsize<56 || phoffLong<0 || phoffLong+(long)phentsize*phnum>length-table) throw new Exception("Повреждены ELF program headers внутри SELF");
            int phoff=(int)phoffLong, headerSpan=phoff+phentsize*phnum; long maxSpan=headerSpan;
            byte[] header=new byte[headerSpan];in.seek(table);in.readFully(header);
            long[] offsets=new long[phnum], sizes=new long[phnum];
            for(int i=0;i<phnum;i++){int h=phoff+i*phentsize;long off=u64(header,h+8),size=u64(header,h+32);if(off<0||size<0||off+size>Integer.MAX_VALUE)throw new Exception("SELF содержит неверные ELF offsets");offsets[i]=off;sizes[i]=size;maxSpan=Math.max(maxSpan,off+size);}
            if(maxSpan>Integer.MAX_VALUE)throw new Exception("Извлечённый ELF слишком велик");
            out.setLength(0);out.setLength(maxSpan);out.seek(0);out.write(header);boolean placed=false;
            java.nio.channels.FileChannel from=in.getChannel(), to=out.getChannel();
            for(int i=0;i<count;i++){
                int entry=0x20+i*0x20;long flags=u64(data,entry),sourceOff=u64(data,entry+8),encoded=u64(data,entry+16),decoded=u64(data,entry+24);
                if((flags&2)!=0)throw new Exception("SELF содержит сжатый сегмент; такой дамп пока не поддержан");
                if(encoded!=decoded)throw new Exception("SELF содержит зашифрованный сегмент; нужен расшифрованный дамп");
                if((flags&0x800)==0)continue;int index=(int)((flags>>>20)&0xfff);if(index>=phnum||sizes[index]==0)continue;
                long amount=Math.min(sizes[index],decoded);if(sourceOff<0||sourceOff+amount>length||offsets[index]+amount>maxSpan)throw new Exception("Повреждены данные сегмента SELF");
                for(long done=0;done<amount;){long n=to.transferFrom(from.position(sourceOff+done),offsets[index]+done,amount-done);if(n<=0)throw new Exception("Не удалось скопировать сегмент SELF");done+=n;}
                placed=true;
            }
            if(!placed)throw new Exception("SELF не содержит ELF-сегментов для извлечения");
            byte[] type=new byte[2];out.seek(16);out.readFully(type);
            if(u16(type,0)==0xfe18){putU16(type,0,3);out.seek(16);out.write(type);}
        }
    }
    private static void extractSelfModules(File game) throws Exception {
        for(String dirName:new String[]{"sce_module","sce_modules","prx"}){File dir=new File(game,dirName);File[] modules=dir.listFiles();if(modules==null)continue;for(File module:modules){if(!module.isFile()||!isSelf(module))continue;File temp=new File(module.getParentFile(),module.getName()+".elftmp");extractSelf(module,temp);if(!module.delete()||!temp.renameTo(module))throw new Exception("Не удалось заменить SELF-модуль: "+module.getName());}}
    }
    // relinker делает каждый модуль из <game>/prx зависимостью app.elf: он загружается при старте и его init
    // получает пустые аргументы. Модули, которые игра грузит сама (sceKernelLoadStartModule с аргументами: SaveData,
    // PSN, CommonDialog у PvZ), так падают в init. Поэтому два прохода: первый со всеми модулями — ради их
    // .guest.prx для загрузки игрой (его app-modules.elf не нужен), второй — app.elf только с модулями, нужными с
    // самого старта (DT_NEEDED eboot.elf и, по цепочке, самих модулей). Экспорты модулей получают суффикс #guest в
    // обоих проходах, так что .guest.prx первого прохода сходятся с app.elf второго.
    private void runRelinker(File game) throws Exception {
        File prx=new File(game,"prx"), later=new File(game,"prx-dynamic");
        File[] parked=later.listFiles();
        if(parked!=null)for(File module:parked){if(!prx.isDirectory()&&!prx.mkdirs())throw new Exception("Не удалось создать prx");if(!module.renameTo(new File(prx,module.getName())))throw new Exception("Не удалось вернуть модуль "+module.getName());}
        File[] modules=prx.listFiles();
        java.util.List<File> loadedLater=new java.util.ArrayList<>();
        if(modules!=null&&modules.length>0){
            java.util.Set<String> startup=startupModules(new File(game,"eboot.elf"),modules);
            for(File module:modules)if(!startup.contains(module.getName()))loadedLater.add(module);
        }
        if(!loadedLater.isEmpty()){
            File scratch=new File(game,"app-modules.elf");
            relink(game,scratch,"relinker-modules.log");
            scratch.delete();
            if(!later.isDirectory()&&!later.mkdirs())throw new Exception("Не удалось создать prx-dynamic");
            for(File module:loadedLater)if(!module.renameTo(new File(later,module.getName())))throw new Exception("Не удалось отложить модуль "+module.getName());
        }
        relink(game,new File(game,"app.elf"),"relinker.log");
    }
    // --to-intel: инструкции, которые есть только у AMD (процессор PS5) и которых нет в box64 — SSE4a INSERTQ/EXTRQ
    // (Mewgenics падал на INSERTQ с SIGILL), MONITORX, CLZERO, RDPRU, а также VRCPPS/VRSQRTPS с точностью AMD, —
    // relinker заменяет эквивалентным кодом. Если замена невозможна (relinker тогда завершается с ошибкой),
    // перелинковка повторяется без неё, как раньше.
    private void relink(File game, File result, String log) throws Exception {
        if (!relinkToIntel(game)) { relink(game, result, log, false); return; }
        try { relink(game, result, log, true); }
        catch (Exception converted) {
            try { Files.copy(new File(game, log).toPath(), new File(game, log + ".to-intel").toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING); } catch (Exception ignored) {}
            relink(game, result, log, false);
        }
    }
    private void relink(File game, File result, String log, boolean toIntel) throws Exception {
        File relinker=new File(getApplicationInfo().nativeLibraryDir,"librelinker.so");
        if(!relinker.isFile())throw new Exception("В APK не найден Android relinker");
        File elf=new File(game,"eboot.elf");
        java.util.List<String> command=new java.util.ArrayList<>();
        command.add(relinker.getAbsolutePath());
        if(toIntel)command.add("--to-intel");
        command.add(elf.getAbsolutePath());command.add(result.getAbsolutePath());
        ProcessBuilder pb=new ProcessBuilder(command);pb.directory(game);pb.redirectErrorStream(true);pb.redirectOutput(new File(game,log));pb.environment().put("LD_LIBRARY_PATH",getApplicationInfo().nativeLibraryDir);
        int code;try{code=pb.start().waitFor();}catch(Exception e){throw new Exception("Не удалось запустить relinker: "+e.getMessage());}
        if(code!=0||!result.isFile()){String detail="";try{java.util.List<String> lines=Files.readAllLines(new File(game,log).toPath());int from=Math.max(0,lines.size()-12);detail=android.text.TextUtils.join("\n",lines.subList(from,lines.size()));}catch(Exception ignored){}throw new Exception("Relinker завершился с кодом "+code+(detail.isEmpty()?"":"\n"+detail));}
        if(!result.setExecutable(true,false))throw new Exception("Не удалось разрешить запуск созданного "+result.getName());
    }
    // Имена модулей из prx, нужных с самого старта: DT_NEEDED eboot.elf и, по цепочке, самих модулей. Имя сверяется
    // целиком или без расширения (.prx/.sprx/.debug_prx), как relinker сопоставляет зависимости.
    private static java.util.Set<String> startupModules(File executable, File[] modules) throws Exception {
        java.util.Set<String> startup=new java.util.HashSet<>();
        java.util.List<String> roots=elfNeeded(executable);
        // Зависимости eboot.elf не прочитаны: все модули — при старте, как в одном проходе.
        if(roots.isEmpty()){for(File module:modules)startup.add(module.getName());return startup;}
        java.util.ArrayDeque<String> pending=new java.util.ArrayDeque<>(roots);
        java.util.Set<String> seen=new java.util.HashSet<>();
        while(!pending.isEmpty()){
            String name=pending.poll();if(!seen.add(name))continue;
            for(File module:modules){
                if(startup.contains(module.getName()))continue;
                if(!module.getName().equals(name)&&!moduleStem(module.getName()).equals(moduleStem(name)))continue;
                startup.add(module.getName());
                pending.addAll(elfNeeded(module));
            }
        }
        return startup;
    }
    private static String moduleStem(String name) {
        for(String suffix:new String[]{".debug_prx",".sprx",".prx"})if(name.length()>suffix.length()&&name.endsWith(suffix))return name.substring(0,name.length()-suffix.length());
        return name;
    }
    // DT_NEEDED ELF-файла PS5: строки — из DT_SCE_STRTAB (смещение от PT_SCE_DYNLIBDATA) или из DT_STRTAB (адрес).
    private static java.util.List<String> elfNeeded(File file) throws Exception {
        java.util.List<String> names=new java.util.ArrayList<>();
        try(java.io.RandomAccessFile in=new java.io.RandomAccessFile(file,"r")){
            byte[] header=new byte[64];if(in.length()<64)return names;in.readFully(header);
            if(header[0]!=0x7f||header[1]!='E'||header[2]!='L'||header[3]!='F')return names;
            long phoff=u64(header,32);int phentsize=u16(header,54),phnum=u16(header,56);
            if(phentsize<56||phoff<0||phoff+(long)phentsize*phnum>in.length())return names;
            byte[] table=new byte[phentsize*phnum];in.seek(phoff);in.readFully(table);
            long dynOffset=-1,dynSize=0,libOffset=-1;
            java.util.List<long[]> loads=new java.util.ArrayList<>();
            for(int i=0;i<phnum;i++){
                int h=i*phentsize;long type=ByteBuffer.wrap(table,h,4).order(ByteOrder.LITTLE_ENDIAN).getInt()&0xffffffffL;
                long offset=u64(table,h+8),vaddr=u64(table,h+16),filesz=u64(table,h+32);
                if(type==2){dynOffset=offset;dynSize=filesz;}
                else if(type==0x61000000L)libOffset=offset;
                else if(type==1)loads.add(new long[]{offset,vaddr,filesz});
            }
            if(dynOffset<0||dynSize<=0||dynOffset+dynSize>in.length()||dynSize>(16<<20))return names;
            byte[] dyn=new byte[(int)dynSize];in.seek(dynOffset);in.readFully(dyn);
            java.util.List<Long> needed=new java.util.ArrayList<>();long sceStrtab=-1,strtab=-1;
            for(int p=0;p+16<=dyn.length;p+=16){
                long tag=u64(dyn,p),value=u64(dyn,p+8);
                if(tag==0)break;
                if(tag==1)needed.add(value);else if(tag==0x61000035L)sceStrtab=value;else if(tag==5)strtab=value;
            }
            long base=-1;
            if(sceStrtab>=0&&libOffset>=0)base=libOffset+sceStrtab;
            else if(strtab>=0)for(long[] load:loads)if(strtab>=load[1]&&strtab<load[1]+load[2])base=load[0]+strtab-load[1];
            if(base<0)return names;
            for(long offset:needed){
                long at=base+offset;if(at<0||at>=in.length())continue;
                in.seek(at);StringBuilder name=new StringBuilder();
                for(int c;(c=in.read())>0&&name.length()<256;)name.append((char)c);
                if(name.length()>0)names.add(name.toString());
            }
        }
        return names;
    }
    private void linkGameResources(File game) throws Exception {
        File app0=new File(game,"app0");if(!app0.exists()&&!app0.mkdirs())throw new Exception("Не удалось создать app0");
        File[] entries=game.listFiles();if(entries==null)return;
        for(File entry:entries){
            String name=entry.getName();
            if(name.equals("app0")||name.equals("app.elf")||name.equals("eboot.bin")||name.equals("eboot.elf")||name.equals("relinker.log")||name.equals("box64.log")||name.equals("libs")||name.equals("x64lib")||name.equals("sce_module")||name.equals("sce_modules")||name.equals("prx")||name.equals("prx-dynamic")||name.equals("relinker-modules.log"))continue;
            File link=new File(app0,name);String target="../"+name;
            try{if(Files.exists(link.toPath(),java.nio.file.LinkOption.NOFOLLOW_LINKS))clearDirectory(link);Os.symlink(target,link.getAbsolutePath());}
            catch(Exception e){throw new Exception("Не удалось подключить ресурс "+name+" в app0: "+e.getMessage());}
        }
    }
    // Модули игры (Media/Modules, Media/Plugins: Il2cppUserAssemblies.prx, PS5Util.prx) relinker берёт только из
    // <game>/prx и собирает в app0/prx/<имя>.guest.prx; app.elf привязывается к их экспортам (#guest). Без этого
    // app.elf ищет эти NID без суффикса и вызывает пустые слоты (strlen(NULL) при старте).
    private static boolean isGameModule(File file) {
        String name = file.getName();
        return name.endsWith(".prx") && !name.endsWith(".guest.prx") && !Files.isSymbolicLink(file.toPath()) && file.isFile();
    }
    // Версия раскладки перелинковки: app.elf, собранный раньше, пересобирается (2 — модули, которые игра грузит сама,
    // не зависимости app.elf; 3 — замена инструкций AMD, --to-intel).
    private static final String RELINK_LAYOUT = "3";
    // APS5_RELINK_TO_INTEL=0 в env.txt игры: перелинковка без замены инструкций AMD (если замена мешает игре).
    // Значение входит в метку раскладки, так что его смена перелинковывает игру при следующем запуске.
    private static boolean relinkToIntel(File game) {
        try {
            for (String line : Files.readAllLines(new File(game, "env.txt").toPath())) {
                if (line.trim().equals("APS5_RELINK_TO_INTEL=0")) return false;
            }
        } catch (Exception ignored) {}
        return true;
    }
    private static String relinkLayout(File game) { return relinkToIntel(game) ? RELINK_LAYOUT : RELINK_LAYOUT + "-no-intel"; }
    private static boolean staleRelinkLayout(File game) {
        try { return !relinkLayout(game).equals(new String(Files.readAllBytes(new File(game, ".relink-layout").toPath())).trim()); } catch (Exception e) { return true; }
    }
    private static boolean hasUnlinkedGameModules(File game) {
        for (String folder : new String[] {"Modules", "Plugins"}) {
            File[] entries = new File(new File(game, "Media"), folder).listFiles();
            if (entries != null) for (File entry : entries) if (isGameModule(entry)) return true;
        }
        return false;
    }
    private static void stageGameModules(File game) throws Exception {
        File prx = new File(game, "prx");
        for (String folder : new String[] {"Modules", "Plugins"}) {
            File[] entries = new File(new File(game, "Media"), folder).listFiles();
            if (entries == null) continue;
            for (File entry : entries) {
                if (!isGameModule(entry)) continue;
                if (!prx.isDirectory() && !prx.mkdirs()) throw new Exception("Не удалось создать prx");
                File target = new File(prx, entry.getName());
                if (target.exists() && !target.delete()) throw new Exception("Не удалось заменить модуль " + target.getName());
                if (!entry.renameTo(target)) throw new Exception("Не удалось перенести модуль " + entry.getName() + " в prx");
                // Игра грузит модуль по пути /app0/Media/...: ссылка на результат relinker (появится после него).
                Os.symlink("../../app0/prx/" + entry.getName() + ".guest.prx", entry.getAbsolutePath());
            }
        }
    }
    // После relinker: libs/<имя> (как и Media/<папка>/<имя>) ведёт на app0/prx/<имя>.guest.prx — один и тот же файл и
    // для DT_NEEDED app.elf, и для загрузки модуля игрой по пути /app0/Media/... Старые <имя>.guest.prx в Media (артефакты
    // другой сборки с другим набором экспортов) удаляются: загрузчик AnyPS5 предпочёл бы их.
    private void linkGuestPrxLibraries(File game) throws Exception {
        File libs=new File(game,"libs");libs.mkdirs();
        File[] built=new File(new File(game,"app0"),"prx").listFiles();
        for(String folder:new String[]{"Modules","Plugins"}){
            File dir=new File(new File(game,"Media"),folder);File[] entries=dir.listFiles();if(entries==null)continue;
            for(File stale:entries)if(stale.getName().endsWith(".guest.prx"))Files.deleteIfExists(stale.toPath());
        }
        if(built==null)return;
        for(File guest:built){String filename=guest.getName();String suffix=".guest.prx";if(!guest.isFile()||!filename.endsWith(suffix))continue;
            String libraryName=filename.substring(0,filename.length()-suffix.length());
            File link=new File(libs,libraryName);String target="../app0/prx/"+filename;
            try{
                if(Files.isSymbolicLink(link.toPath())&&target.equals(Files.readSymbolicLink(link.toPath()).toString()))continue;
                Files.deleteIfExists(link.toPath());
                Os.symlink(target,link.getAbsolutePath());
            }catch(Exception e){throw new Exception("Не удалось подключить guest PRX "+filename+": "+e.getMessage());}
        }
    }
    private void statusOnUi(final String message) { runOnUiThread(new Runnable(){@Override public void run(){status.setText(message);}}); }

    private String findDumpDocument(Uri tree, String rootId) {
        Uri children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, rootId);
        Cursor cursor = getContentResolver().query(children, new String[] { DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME, DocumentsContract.Document.COLUMN_MIME_TYPE }, null, null, null);
        if (cursor == null) return null;
        try {
            boolean hasEboot = false; String dumpId = null;
            while (cursor.moveToNext()) {
                String name = cursor.getString(1), mime = cursor.getString(2);
                if ("eboot.bin".equalsIgnoreCase(name)) hasEboot = true;
                if ("dump".equalsIgnoreCase(name) && DocumentsContract.Document.MIME_TYPE_DIR.equals(mime)) dumpId = cursor.getString(0);
            }
            return hasEboot ? null : dumpId;
        } finally { cursor.close(); }
    }
    private static void clearDirectory(File file) {
        // File.isDirectory follows symlinks; remove the link without traversing it.
        if (Files.isSymbolicLink(file.toPath())) { file.delete(); return; }
        if (file.isDirectory()) { File[] children = file.listFiles(); if (children != null) for (File child : children) clearDirectory(child); }
        if (file.exists()) file.delete();
    }

    private static final class CopyProgress {
        long totalBytes = 0;
        int totalFiles = 0;
        long copiedBytes = 0;
        int copiedFiles = 0;
        long lastUpdateMs = 0;
        String currentFile = "";
    }

    private static String formatBytes(long b) {
        if (b >= 1024L * 1024L * 1024L) return String.format(Locale.US, "%.2f GB", (double) b / (1024.0 * 1024.0 * 1024.0));
        if (b >= 1024L * 1024L) return String.format(Locale.US, "%.1f MB", (double) b / (1024.0 * 1024.0));
        return String.format(Locale.US, "%.0f KB", (double) b / 1024.0);
    }

    private void updateCopyStatus(CopyProgress p, boolean force) {
        long now = System.currentTimeMillis();
        if (!force && (now - p.lastUpdateMs < 120)) return;
        p.lastUpdateMs = now;
        final String text;
        if (p.totalBytes > 0) {
            float pct = (float) p.copiedBytes * 100f / (float) p.totalBytes;
            if (pct > 100f) pct = 100f;
            text = String.format(Locale.getDefault(), t(
                "Копирование: %s / %s (%.1f%%)\nФайл %d: %s",
                "Copying: %s / %s (%.1f%%)\nFile %d: %s"),
                formatBytes(p.copiedBytes), formatBytes(p.totalBytes), pct, p.copiedFiles, p.currentFile);
        } else {
            text = String.format(Locale.getDefault(), t(
                "Копирование: %s (%d файлов)\n%s",
                "Copying: %s (%d files)\n%s"),
                formatBytes(p.copiedBytes), p.copiedFiles, p.currentFile);
        }
        statusOnUi(text);
    }

    private static File resolveDocIdToFile(String docId) {
        if (docId == null) return null;
        if (docId.startsWith("raw:")) {
            File raw = new File(docId.substring(4));
            if (raw.exists()) return raw;
        }
        int colon = docId.indexOf(':');
        if (colon < 0) {
            File direct = new File(docId);
            return direct.exists() ? direct : null;
        }
        String volume = docId.substring(0, colon);
        String relPath = docId.substring(colon + 1);
        File base;
        if ("primary".equalsIgnoreCase(volume)) {
            base = android.os.Environment.getExternalStorageDirectory();
        } else {
            base = new File("/storage/" + volume);
            if (!base.exists()) base = new File("/mnt/media_rw/" + volume);
        }
        File candidate = new File(base, relPath);
        return candidate.exists() ? candidate : null;
    }

    private static void countDirect(File file, CopyProgress p) {
        if (file.isDirectory()) {
            File[] list = file.listFiles();
            if (list != null) for (File f : list) countDirect(f, p);
        } else if (file.isFile()) {
            p.totalFiles++;
            p.totalBytes += file.length();
        }
    }

    private void copyDirect(File source, File destination, CopyProgress p) throws Exception {
        if (source.isDirectory()) {
            destination.mkdirs();
            File[] files = source.listFiles();
            if (files != null) for (File f : files) copyDirect(f, new File(destination, f.getName()), p);
        } else if (source.isFile()) {
            destination.getParentFile().mkdirs();
            p.currentFile = source.getName();
            p.copiedFiles++;
            try (java.io.FileInputStream fis = new java.io.FileInputStream(source);
                 java.io.FileOutputStream fos = new java.io.FileOutputStream(destination);
                 java.nio.channels.FileChannel from = fis.getChannel();
                 java.nio.channels.FileChannel to = fos.getChannel()) {
                long size = from.size();
                long transferred = 0;
                long chunk = 2 * 1024 * 1024L;
                while (transferred < size) {
                    long n = to.transferFrom(from, transferred, Math.min(chunk, size - transferred));
                    if (n <= 0) break;
                    transferred += n;
                    p.copiedBytes += n;
                    updateCopyStatus(p, false);
                }
            }
            updateCopyStatus(p, false);
        }
    }

    private void copyTreeSAF(Uri tree, String documentId, File destination, CopyProgress p) throws Exception {
        Uri childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(tree, documentId);
        String[] columns = { DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME, DocumentsContract.Document.COLUMN_MIME_TYPE };
        Cursor cursor = getContentResolver().query(childrenUri, columns, null, null, null);
        if (cursor == null) throw new Exception("Android не открыл выбранную папку");
        try {
            while (cursor.moveToNext()) {
                String childId = cursor.getString(0); String name = cursor.getString(1); String mime = cursor.getString(2);
                File target = new File(destination, name);
                if (DocumentsContract.Document.MIME_TYPE_DIR.equals(mime)) {
                    target.mkdirs(); copyTreeSAF(tree, childId, target, p);
                } else {
                    p.currentFile = name;
                    p.copiedFiles++;
                    Uri childUri = DocumentsContract.buildDocumentUriUsingTree(tree, childId);
                    InputStream in = getContentResolver().openInputStream(childUri);
                    if (in == null) throw new Exception("Не удалось прочитать файл: " + name);
                    OutputStream out = new FileOutputStream(target);
                    try {
                        byte[] buffer = new byte[1024 * 1024]; int count;
                        while ((count = in.read(buffer)) != -1) {
                            out.write(buffer, 0, count);
                            p.copiedBytes += count;
                            updateCopyStatus(p, false);
                        }
                    }
                    finally { in.close(); out.close(); }
                    updateCopyStatus(p, false);
                }
            }
        } finally { cursor.close(); }
    }

    // Найти eboot.bin с любым регистром прямо в папке dir
    private static File findEbootDirect(File dir) {
        if (dir == null || !dir.isDirectory()) return null;
        File[] files = dir.listFiles();
        if (files == null) return null;
        for (File f : files) {
            if (f.isFile() && "eboot.bin".equalsIgnoreCase(f.getName())) return f;
        }
        return null;
    }

    // Проверка наличия исполняемого файла игры (app.elf, eboot.bin или eboot.elf)
    private static File findExecutableOrEboot(File dir) {
        if (dir == null || !dir.isDirectory()) return null;
        File elf = new File(dir, "app.elf");
        if (elf.isFile()) return elf;
        File eboot = findEbootDirect(dir);
        if (eboot != null) return eboot;
        File ebootElf = new File(dir, "eboot.elf");
        if (ebootElf.isFile()) return ebootElf;
        return null;
    }

    // Рекурсивный поиск eboot.bin / EBOOT.BIN на глубину до maxDepth
    private static File findEbootRecursive(File dir, int maxDepth) {
        if (dir == null || !dir.isDirectory() || maxDepth < 0) return null;
        File direct = findEbootDirect(dir);
        if (direct != null) return direct;
        File[] subdirs = dir.listFiles();
        if (subdirs == null) return null;
        for (File f : subdirs) {
            if (f.isDirectory()) {
                File found = findEbootRecursive(f, maxDepth - 1);
                if (found != null) return found;
            }
        }
        return null;
    }

    private static File findFileRecursive(File dir, String filename, int maxDepth) {
        if (dir == null || !dir.isDirectory() || maxDepth < 0) return null;
        File[] files = dir.listFiles();
        if (files == null) return null;
        for (File f : files) {
            if (f.isFile() && filename.equalsIgnoreCase(f.getName())) return f;
        }
        for (File f : files) {
            if (f.isDirectory()) {
                File found = findFileRecursive(f, filename, maxDepth - 1);
                if (found != null) return found;
            }
        }
        return null;
    }

    // Приведение имени eboot.bin к нижнему регистру (EBOOT.BIN -> eboot.bin)
    private static boolean normalizeEbootName(File dir) {
        File found = findEbootDirect(dir);
        if (found == null) return false;
        if (found.getName().equals("eboot.bin")) return true;
        File target = new File(dir, "eboot.bin");
        File temp = new File(dir, ".eboot_tmp_" + System.currentTimeMillis());
        if (found.renameTo(temp)) {
            return temp.renameTo(target);
        }
        return found.renameTo(target);
    }

    private static void copyFileOrDir(File src, File dst) throws Exception {
        if (src.isDirectory()) {
            dst.mkdirs();
            File[] files = src.listFiles();
            if (files != null) for (File f : files) copyFileOrDir(f, new File(dst, f.getName()));
        } else if (src.isFile()) {
            dst.getParentFile().mkdirs();
            Files.copy(src.toPath(), dst.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private static void moveContents(File srcDir, File destDir) {
        File[] items = srcDir.listFiles();
        if (items == null) return;
        for (File item : items) {
            File target = new File(destDir, item.getName());
            if (target.exists()) clearDirectory(target);
            if (!item.renameTo(target)) {
                try {
                    copyFileOrDir(item, target);
                    clearDirectory(item);
                } catch (Exception ignored) {}
            }
        }
    }

    private static void findAndFlattenDumpRoot(File staging) {
        File exec = findEbootRecursive(staging, 4);
        if (exec == null) {
            for (String altName : new String[] {"app.elf", "eboot.elf"}) {
                File alt = findFileRecursive(staging, altName, 4);
                if (alt != null) { exec = alt; break; }
            }
        }
        if (exec == null) return;

        File dumpFolder = exec.getParentFile();
        if (dumpFolder != null && dumpFolder.getName().equalsIgnoreCase("app0") && !dumpFolder.equals(staging)) {
            File parent = dumpFolder.getParentFile();
            moveContents(dumpFolder, parent);
            clearDirectory(dumpFolder);
            dumpFolder = parent;
        }

        if (dumpFolder != null && !dumpFolder.equals(staging)) {
            moveContents(dumpFolder, staging);
            File cur = dumpFolder;
            while (cur != null && !cur.equals(staging)) {
                File p = cur.getParentFile();
                clearDirectory(cur);
                cur = p;
            }
        }

        normalizeEbootName(staging);
    }

    private void importZipArchive(final Uri uri) {
        start.setEnabled(false);
        status.setText(t("Подготовка к распаковке архива…", "Preparing archive extraction…"));
        new Thread(new Runnable() { @Override public void run() {
            try {
                File staging = new File(gamesDir(), ".importing");
                clearDirectory(staging); staging.mkdirs();
                final CopyProgress p = new CopyProgress();
                try (InputStream raw = getContentResolver().openInputStream(uri)) {
                    if (raw == null) throw new Exception("Не удалось открыть архив");
                    try (java.io.BufferedInputStream bis = new java.io.BufferedInputStream(raw, 2 * 1024 * 1024);
                         ZipInputStream zis = new ZipInputStream(bis)) {
                        ZipEntry entry;
                        byte[] buffer = new byte[1024 * 1024];
                        final String rootPath = staging.getCanonicalPath() + File.separator;
                        while ((entry = zis.getNextEntry()) != null) {
                            if (entry.isDirectory()) continue;
                            String name = entry.getName();
                            File out = new File(staging, name);
                            if (!out.getCanonicalPath().startsWith(rootPath)) continue;
                            out.getParentFile().mkdirs();
                            p.currentFile = out.getName();
                            p.copiedFiles++;
                            try (OutputStream fos = new FileOutputStream(out)) {
                                int n;
                                while ((n = zis.read(buffer)) > 0) {
                                    fos.write(buffer, 0, n);
                                    p.copiedBytes += n;
                                    updateCopyStatus(p, false);
                                }
                            }
                            zis.closeEntry();
                            updateCopyStatus(p, false);
                        }
                    }
                }
                updateCopyStatus(p, true);
                findAndFlattenDumpRoot(staging);
                if (findExecutableOrEboot(staging) == null) {
                    clearDirectory(staging);
                    throw new Exception(t("В архиве не найден eboot.bin или app.elf. Убедитесь, что внутри лежит дамп игры.", "No eboot.bin or app.elf in the archive. Make sure it contains the game dump."));
                }
                normalizeEbootName(staging);
                String id = readTitleId(staging);
                if (id == null) id = "game-" + (System.currentTimeMillis() / 1000);
                File target = new File(gamesDir(), id);
                for (String kept : new String[] {"_sd", "_sd_mem", "download0"}) {
                    File old = new File(target, kept), copy = new File(staging, kept);
                    if (old.exists() && !copy.exists()) Files.move(old.toPath(), copy.toPath());
                }
                clearDirectory(target);
                if (!staging.renameTo(target)) throw new Exception("Не удалось перенести игру в games/" + id);
                activate(id);
                setupAndStartGame(activeGame(), true);
            } catch (final Throwable e) {
                runOnUiThread(new Runnable() { @Override public void run() {
                    status.setText(t("Распаковка архива не удалась:\n", "Archive extraction failed:\n") + e.getMessage());
                    start.setEnabled(true);
                }});
            }
        }}).start();
    }
    private void copyPackagedRuntime(String assetPath, File destination) throws Exception {
        destination.mkdirs();
        for (String name : getAssets().list(assetPath)) {
            String path = assetPath + "/" + name; File target = new File(destination, name);
            String[] nested = getAssets().list(path);
            if (nested != null && nested.length > 0) copyPackagedRuntime(path, target);
            else {
                // Новый файл вместо записи поверх: ссылка не ведёт запись наружу, а работающий процесс
                // (старый mmap) не видит половину новой библиотеки.
                if (Files.exists(target.toPath(), java.nio.file.LinkOption.NOFOLLOW_LINKS)) Files.delete(target.toPath());
                InputStream in = getAssets().open(path); OutputStream out = new FileOutputStream(target);
                try { byte[] buffer = new byte[65536]; int count; while ((count = in.read(buffer)) != -1) out.write(buffer, 0, count); }
                finally { in.close(); out.close(); }
            }
        }
    }

    // ---- Автоматическая настройка Mewgenics (PPSA37318) и других игр при импорте ----
    private static final class ElfPatch {
        final long offset;
        final byte[] orig;
        final byte[] patch;
        final byte[] alt720;
        final byte[] alt540;
        ElfPatch(long offset, String origHex, String patchHex) {
            this(offset, origHex, patchHex, null, null, 0);
        }
        ElfPatch(long offset, String origHex, String patchHex, String hex720, String hex540) {
            this(offset, origHex, patchHex, hex720, hex540, 0);
        }
        ElfPatch(long offset, String origHex, String patchHex, int nopPad) {
            this(offset, origHex, patchHex, null, null, nopPad);
        }
        ElfPatch(long offset, String origHex, String patchHex, String hex720, String hex540, int nopPad) {
            this(offset, hexToBytes(origHex), padPatch(hexToBytes(patchHex), nopPad),
                 hex720 != null ? padPatch(hexToBytes(hex720), nopPad) : null,
                 hex540 != null ? padPatch(hexToBytes(hex540), nopPad) : null);
        }
        private ElfPatch(long offset, byte[] orig, byte[] patch, byte[] alt720, byte[] alt540) {
            this.offset = offset;
            this.orig = orig;
            this.patch = patch;
            this.alt720 = alt720;
            this.alt540 = alt540;
        }
        static ElfPatch revert(long offset, String brokenHex, int brokenNopPad, String cleanOrigHex) {
            return new ElfPatch(offset, padPatch(hexToBytes(brokenHex), brokenNopPad), hexToBytes(cleanOrigHex), null, null);
        }
        private static byte[] padPatch(byte[] p, int nopPad) {
            if (nopPad <= 0) return p;
            byte[] out = new byte[p.length + nopPad];
            System.arraycopy(p, 0, out, 0, p.length);
            java.util.Arrays.fill(out, p.length, out.length, (byte) 0x90);
            return out;
        }
        byte[] targetFor(String profile) {
            if ("720".equals(profile) && alt720 != null) return alt720;
            if ("540".equals(profile) && alt540 != null) return alt540;
            return patch;
        }
        boolean matchesAnyTarget(byte[] cur) {
            return java.util.Arrays.equals(cur, patch)
                || (alt720 != null && java.util.Arrays.equals(cur, alt720))
                || (alt540 != null && java.util.Arrays.equals(cur, alt540));
        }
    }

    private static final class ElfPatchStatus {
        int patched;
        int pending;
        int incompatible;
        String error;
        boolean isComplete() { return error == null && pending == 0 && incompatible == 0 && patched == MEWGENICS_PATCHES.length; }
    }

    private static byte[] hexToBytes(String s) {
        int len = s.length();
        byte[] data = new byte[len / 2];
        for (int i = 0; i < len; i += 2) {
            data[i / 2] = (byte) ((Character.digit(s.charAt(i), 16) << 4)
                                 + Character.digit(s.charAt(i + 1), 16));
        }
        return data;
    }

    private static final ElfPatch[] MEWGENICS_PATCHES = {
        // Render canvas & SDL_GPU swapchain (supports 1080p / 720p / 540p while keeping mouse bounds at 1080p)
        new ElfPatch(15222337L, "000f000070080000", "8007000038040000", "00050000d0020000", "c00300001c020000"),
        new ElfPatch(15224306L, "000f000070080000", "8007000038040000", "00050000d0020000", "c00300001c020000"),
        new ElfPatch(15231890L, "000f000070080000", "8007000038040000", "00050000d0020000", "c00300001c020000"),
        new ElfPatch(15232065L, "000f000070080000", "8007000038040000", "00050000d0020000", "c00300001c020000"),
        new ElfPatch(15234762L, "000f000070080000", "8007000038040000", "00050000d0020000", "c00300001c020000"),
        new ElfPatch(15235997L, "000f000070080000", "8007000038040000", "00050000d0020000", "c00300001c020000"),
        new ElfPatch(19424222L, "000f000070080000", "8007000038040000", "00050000d0020000", "c00300001c020000"),
        new ElfPatch(15235735L, "70080000", "38040000", "d0020000", "1c020000"),
        new ElfPatch(15235822L, "000f0000", "80070000", "00050000", "c0030000"),
        new ElfPatch(15235828L, "000f0000", "80070000", "00050000", "c0030000"),
        new ElfPatch(15235892L, "70080000", "38040000", "d0020000", "1c020000"),
        new ElfPatch(15235940L, "000f0000", "80070000", "00050000", "c0030000"),
        new ElfPatch(15235946L, "70080000", "38040000", "d0020000", "1c020000"),
        new ElfPatch(15222139L, "000000000000f03f", "000000000000e03f", "555555555555d53f", "000000000000d03f"),
        new ElfPatch(19423100L, "000f0000", "80070000", "00050000", "c0030000"),
        new ElfPatch(19423169L, "70080000", "38040000", "d0020000", "1c020000"),
        new ElfPatch(19391694L, "498b7d10488d735c488d5358e801b8faff", "c7435c80070000c74358380400000f1f00", "c7435c00050000c74358d00200000f1f00", "c7435cc0030000c743581c0200000f1f00"),
        // Mouse bounds stay at 1920x1080 so TouchControlsView + NativeMouse stay aligned across resolutions
        new ElfPatch(27708552L, "000f000070080000", "8007000038040000"),
        new ElfPatch(14837120L, "03", "01"),
        // SWF BitmapFillAtlas 4096 (против вылетов на заставках)
        new ElfPatch(15671154L, "e8b91dfaff", "b800100000"),
        // Revert buggy LinearAllocator fast paths from k50.1 (missing stack canary/bounds check) back to clean PS5 bytes
        ElfPatch.revert(17791361L,
            "4889b570ffffff4189d685d27404448b7344458d2436e935010000", 309,
            "4189d6488b00488945d085d27404448b7344458d24364531ed443b6338bf200000004889b570ffffff48c745b800000000410f96c5e8456e2c00c5f81005e7b7620048b96c6f636b73697a65488945b049b9200000002d0000004c8d05dd70610048c745c01700000048c745c81f0000004c898d78ffffff4c894580c5f811004889480fc6401700488d05e58a6300c5f857c0c5f811459048c745a00600000048c745a80f00000066c745947274c745904173736548894588488b4588488d3d1b289c00488d55b0488d4d904489ee4889442410c5f8108578ffffffc5f8110424e84995e9ff488b45a84883f8107221488b7d90488d70014881fe00100000720b488b7ff84883c0284889c6e87e6d2c00488b45c848c745a00000000048c745a80f000000c64590004883f8107221488b7db0488d70014881fe00100000720b488b7ff84883c0284889c6e83f6d2c00"),
        ElfPatch.revert(17792127L,
            "4889f3e927010000", 295,
            "418b47444531e4bf300000004889f34401f0413b473848c745b800000000410f96c4e85a6b2c00c5fc10055a6e6100488945b049b939000000360000004c8d05fc6d610048c745c02000000048c745c82f0000004c898d78ffffff4c894580c5fc1100c6402000488d056c806400c5f857c0c5f811459048c745a00600000048c745a80f00000066c745947274c745904173736548894588488b4588488d3d3e259c00488d55b0488d4d904489e64889442410c5f8108578ffffffc5f8110424e86c92e9ff488b45a84883f8107221488b7d90488d70014881fe00100000720b488b7ff84883c0284889c6e8a16a2c00488b45c848c745a00000000048c745a80f000000c64590004883f8107221488b7db0488d70014881fe00100000720b488b7ff84883c0284889c6e8626a2c00"),
        // Оптимизации аллокатора TLSF (lzcnt/tzcnt)
        new ElfPatch(14832975L, "b93f00000031d2662e0f1f840000000000480fa3c8721348ffc9ffc283fa4075f0", "f3480fbdd0b93f0000004829d183fa4075180f1f8400000000000f1f8000000000"),
        new ElfPatch(14833209L, "b83f0000006690480fa3c1721548ffc841ffc74183ff4075ee", "f34c0fbdf9b83f0000004c29f84183ff40750f660f1f440000"),
        new ElfPatch(14834747L, "ba3f000000480fa3d1721a48ffca41ffc74183ff4075ee", "f34c0fbdf9ba3f0000004c29fa4183ff4075120f1f4000"),
        new ElfPatch(14832723L, "ba3f00000031c9660f1f440000480fa3d0721448ffcaffc183f94075f0", "f3480fbdc8ba3f0000004829ca83f94075150f1f8400000000000f1f00"),
        new ElfPatch(14834115L, "bf3f00000031f6660f1f440000480fa3f8721448ffcfffc683fe4075f0", "f3480fbdf0bf3f0000004829f783fe4075150f1f8400000000000f1f00"),
        new ElfPatch(14834371L, "b83f00000031d2660f1f440000480fa3c1721448ffc8ffc283fa4075f0", "f3480fbdd1b83f0000004829d083fa4075150f1f8400000000000f1f00"),
        new ElfPatch(14834946L, "ba3f0000004531c0660f1f440000480fa3d1721648ffca41ffc04183f84075ee", "f34c0fbdc1ba3f0000004c29c24183f84075170f1f8400000000000f1f440000"),
        new ElfPatch(14835245L, "ba3f0000004531c966662e0f1f840000000000480fa3d1721648ffca41ffc14183f94075ee", "f34c0fbdc9ba3f0000004c29ca4183f940751c0f1f8400000000000f1f8400000000006690"),
        new ElfPatch(14835587L, "ba3f00000031c0660f1f440000480fa3d1720f48ffcaffc083f84075f0", "f3480fbdc1ba3f0000004829c283f84075100f1f8400000000000f1f00"),
        new ElfPatch(14833775L, "bf3f00000031f64989070f1f8000000000480fa3fa721348ffcfffc683fe4075f0", "498907f3480fbdf2bf3f0000004829f783fe4075150f1f8400000000000f1f4000"),
        new ElfPatch(14833494L, "ba3f00000049890631c941c646200166662e0f1f840000000000480fa3d0723048ffcaffc183f94075f0", "49890641c6462001f3480fbdc8ba3f0000004829ca83f94075360f1f8400000000000f1f840000000000"),
        new ElfPatch(14835635L, "31c066662e0f1f840000000000480fa3c1720e48ffc04883f84075f1", "f3480fbcc1c30f1f8400000000000f1f840000000000660f1f440000"),
        new ElfPatch(14833097L, "ba0100000031c9c4e2f1f7f285c6750e48ffc14883f94075ee", "f30fbcc87213eb160f1f8400000000000f1f84000000000090"),
        new ElfPatch(14833138L, "be0100000031c04c8975980f1f00c4e2f9f7fe85d7750e48ffc04883f84075ee", "4c897598f30fbcc27216eb190f1f8400000000000f1f8400000000000f1f4000"),
        new ElfPatch(14834261L, "41b80100000031c00f1f00c442f9f7c84185c9750e48ffc04883f84075ed", "f30fbcc17218eb1b0f1f8400000000000f1f840000000000660f1f440000"),
        new ElfPatch(14834309L, "41b80100000031c00f1f00c442f9f7c84185c9750e48ffc04883f84075ed", "f30fbcc17218eb1b0f1f8400000000000f1f840000000000660f1f440000"),
        // Линеаризация и знак координат мыши
        new ElfPatch(14835881L, "83faff0f84fb000000", "e9ff0000000f1f4000"),
        new ElfPatch(14837357L, "0fb7bd2affffff", "0fbfbd2affffff"),
        new ElfPatch(14837364L, "0fb78528ffffff", "0fbf8528ffffff"),
        // Anti-slowmo: raise max accumulated frame-time clamp from 8 frames (133ms) to 32 frames (533ms)
        new ElfPatch(15216624L, "488d14cd00000000", "4889ca48c1e20590"),
        new ElfPatch(15245302L, "488d14c500000000", "4889c248c1e20590")
    };

    private ElfPatchStatus inspectMewgenicsElf(File elf, boolean apply) {
        ElfPatchStatus result = new ElfPatchStatus();
        if (elf == null || !elf.isFile()) {
            result.error = "app.elf is missing";
            return result;
        }
        final String resProfile = desiredResProfile();
        boolean modified = false;
        try (java.io.RandomAccessFile raf = new java.io.RandomAccessFile(elf, apply ? "rw" : "r")) {
            if (raf.length() < 64) throw new Exception("ELF header is truncated");
            byte[] header = new byte[20];
            raf.seek(0);
            raf.readFully(header);
            if (header[0] != 0x7f || header[1] != 'E' || header[2] != 'L' || header[3] != 'F' || header[4] != 2 || header[5] != 1 || u16(header, 18) != 62)
                throw new Exception("expected little-endian ELF64 x86-64");

            java.util.ArrayList<ElfPatch> pending = new java.util.ArrayList<>();
            for (ElfPatch p : MEWGENICS_PATCHES) {
                if (p.offset + p.orig.length > raf.length()) {
                    result.incompatible++;
                    continue;
                }
                raf.seek(p.offset);
                byte[] cur = new byte[p.orig.length];
                raf.readFully(cur);
                byte[] target = p.targetFor(resProfile);
                if (java.util.Arrays.equals(cur, target)) result.patched++;
                else if (java.util.Arrays.equals(cur, p.orig) || p.matchesAnyTarget(cur)) pending.add(p);
                else result.incompatible++;
            }

            // Preflight the whole patch set before writing. A new game build or Relinker output must
            // never receive a partial set of offsets that only happens to match by chance.
            if (apply && result.incompatible == 0) {
                for (ElfPatch p : pending) {
                    raf.seek(p.offset);
                    raf.write(p.targetFor(resProfile));
                    modified = true;
                }
                if (modified) raf.getFD().sync();
                result.patched = 0;
                result.pending = 0;
                for (ElfPatch p : MEWGENICS_PATCHES) {
                    byte[] target = p.targetFor(resProfile);
                    raf.seek(p.offset);
                    byte[] cur = new byte[target.length];
                    raf.readFully(cur);
                    if (java.util.Arrays.equals(cur, target)) result.patched++;
                    else result.pending++;
                }
                if (result.patched != MEWGENICS_PATCHES.length) result.error = "post-patch verification failed";
            } else {
                result.pending = pending.size();
            }
        } catch (Exception e) {
            result.error = e.getMessage() == null ? e.toString() : e.getMessage();
            android.util.Log.e("AnyPS5", "app.elf patch check failed", e);
        }
        if (modified) {
            File cacheDir = new File(getFilesDir(), ".cache/box64");
            File[] files = cacheDir.listFiles();
            if (files != null) for (File f : files) if (f.getName().contains("app.elf")) f.delete();
        }
        android.util.Log.i("AnyPS5", "app.elf patches (" + resProfile + "p): " + result.patched + "/" + MEWGENICS_PATCHES.length
                + " verified, " + result.pending + " pending, " + result.incompatible + " incompatible"
                + (result.error == null ? "" : " (" + result.error + ")"));
        return result;
    }

    private void extractGameShaders(File game, String titleId) {
        String assetPath = "games/" + titleId + "/sdlgpu.zip";
        try (InputStream in = getAssets().open(assetPath);
             ZipInputStream zip = new ZipInputStream(in)) {
            File targetDir = new File(game, "sdlgpu");
            targetDir.mkdirs();
            byte[] buf = new byte[65536];
            ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                if (entry.isDirectory()) continue;
                File out = new File(targetDir, entry.getName());
                out.getParentFile().mkdirs();
                try (OutputStream os = new FileOutputStream(out)) {
                    int n;
                    while ((n = zip.read(buf)) > 0) os.write(buf, 0, n);
                }
                zip.closeEntry();
            }
        } catch (Exception ignored) {}
    }

    private void ensureGameEnv(File game, String titleId) {
        File env = new File(game, "env.txt");
        if (!env.isFile()) {
            try {
                java.util.List<String> lines = java.util.Arrays.asList(
                    "APS5_SDLGPU_VULKAN=1",
                    "APS5_TEXTURE_CACHE_MIB=512",
                    "TU_MUTABLE_UBWC=1",
                    "APS5_NO_SUBMISSION_REAPER=1"
                );
                Files.write(env.toPath(), lines);
            } catch (Exception ignored) {}
        } else {
            try {
                java.util.List<String> lines = Files.readAllLines(env.toPath());
                java.util.List<String> updated = new java.util.ArrayList<>();
                boolean hasSdlGpu = false;
                for (String l : lines) {
                    if (l.trim().startsWith("APS5_PRESENT_CROP=")) continue;
                    if (l.trim().startsWith("APS5_SDLGPU_VULKAN=")) hasSdlGpu = true;
                    updated.add(l);
                }
                if (!hasSdlGpu) updated.add("APS5_SDLGPU_VULKAN=1");
                Files.write(env.toPath(), updated);
            } catch (Exception ignored) {}
        }
    }

    private ElfPatchStatus patchGameElf(File game) {
        if (game == null) return null;
        String id = readTitleId(game);
        if (id == null) id = game.getName();
        File elf = new File(game, "app.elf");
        if (elf.isFile() && ("PPSA37318".equals(id) || elf.length() > 30000000)) {
            synchronized (elfPatchLock) { return inspectMewgenicsElf(elf, true); }
        }
        return null;
    }

    private void postRelinkGame(File game) {
        String id = readTitleId(game);
        if (id == null) id = game.getName();
        // Шаг 3: Патчинг после релинка
        patchGameElf(game);
        extractGameShaders(game, id);
        ensureGameEnv(game, id);
    }
}
