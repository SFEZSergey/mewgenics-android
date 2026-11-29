package org.anyps5.android;

import android.os.Build;
import android.os.Bundle;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import org.libsdl.app.SDLActivity;

public final class GameActivity extends SDLActivity {
    // Состояние виртуального геймпада (TouchControlsView) для libSceVideoOut; реализовано в libmain.
    static native void nativeVirtualPad(int buttons, int leftX, int leftY, int rightX, int rightY);
    // Сенсорная мышь: сдвиг курсора и кнопка (1 — левая, 2 — правая; 0 — только сдвиг).
    static native void nativeTouchMouse(int dx, int dy, int button, boolean pressed);
    // Прямой тач: абсолютные координаты [0..1920, 0..1080] и кнопка (1 — левая, 2 — правая; 0 — только позиция).
    static native void nativeTouchDirect(int x, int y, int button, boolean pressed);
    // Ввод текста для игры (sceImeDialog): запрос (начальный текст или null), предел длины, ещё нужен ли
    // показанный диалог, ответ (null — отмена). Реализовано в libmain.
    static native String nativeTextInputRequest();
    static native int nativeTextInputMaxLength();
    static native boolean nativeTextInputPending();
    static native void nativeTextInputDone(String text);
    // Сохранить кэш трансляции box64 (в фоне, отдельным потоком libmain); реализовано в libmain.
    static native void nativeSaveDynacache();
    // Текущий FPS из libaps5sdlgpu.so (через libmain); возвращает < 0, если ещё не готов.
    static native float nativeCurrentFps();

    private final android.os.Handler textPoll = new android.os.Handler(android.os.Looper.getMainLooper());
    private android.app.AlertDialog textDialog;
    private android.widget.TextView fpsText;
    private TouchControlsView touchControls;
    private final Runnable pollText = new Runnable() { @Override public void run() {
        try {
            if (fpsText != null && fpsText.getVisibility() == View.VISIBLE) {
                final float fps = nativeCurrentFps();
                if (fps >= 0.0f) {
                    fpsText.setText(String.format(java.util.Locale.US, "%.1f FPS", fps));
                    fpsText.setTextColor(fps >= 45.0f ? 0xff7dff9b : (fps >= 25.0f ? 0xffffe066 : 0xffff7070));
                }
            }
            if (textDialog != null && !nativeTextInputPending()) {
                // Игра прервала ввод.
                textDialog.dismiss();
                textDialog = null;
            }
            if (textDialog == null) {
                final String initial = nativeTextInputRequest();
                if (initial != null) showTextInput(initial, nativeTextInputMaxLength());
            }
        } catch (UnsatisfiedLinkError ignored) {
            return;
        }
        textPoll.postDelayed(this, 200);
    } };

    @Override protected String[] getLibraries() {
        return new String[] { "c++_shared", "SDL2", "main" };
    }
    @Override protected String[] getArguments() {
        java.io.File game = new java.io.File(getFilesDir(), "game");
        java.io.File executable = new java.io.File(game, "app.elf");
        return new String[] { executable.getAbsolutePath(), getApplicationInfo().nativeLibraryDir, getFilesDir().getAbsolutePath() };
    }

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        // Рисуем и под вырезом камеры: игра занимает весь экран.
        if (Build.VERSION.SDK_INT >= 28) {
            WindowManager.LayoutParams attributes = getWindow().getAttributes();
            attributes.layoutInDisplayCutoutMode = Build.VERSION.SDK_INT >= 30 ? WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS : WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
            getWindow().setAttributes(attributes);
        }
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        // Тестовый прогон автопилота (tools/autopilot.sh кладёт сценарий): игра включает экран и
        // показывается поверх экрана блокировки, пока идёт прогон.
        if (new java.io.File(new java.io.File(getFilesDir(), "game"), "autopilot.txt").isFile() && Build.VERSION.SDK_INT >= 27) {
            setShowWhenLocked(true);
            setTurnScreenOn(true);
        }
        hideSystemBars();
        // Сенсорное управление поверх поверхности SDL (касания мимо элементов уходят в игру).
        if (mLayout != null) {
            mLayout.setMotionEventSplittingEnabled(true);
            touchControls = new TouchControlsView(this);
            mLayout.addView(touchControls, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

            final float dp = getResources().getDisplayMetrics().density;
            final android.widget.FrameLayout overlay = new android.widget.FrameLayout(this);
            overlay.setClickable(false);
            overlay.setFocusable(false);

            fpsText = new android.widget.TextView(this);
            fpsText.setText("-- FPS");
            fpsText.setTextColor(0xffffffff);
            fpsText.setTextSize(12);
            fpsText.setTypeface(android.graphics.Typeface.MONOSPACE, android.graphics.Typeface.BOLD);
            fpsText.setBackgroundColor(0x99000000);
            fpsText.setPadding((int)(8 * dp), (int)(4 * dp), (int)(8 * dp), (int)(4 * dp));
            fpsText.setClickable(false);
            fpsText.setFocusable(false);
            fpsText.setVisibility(getSharedPreferences("MainActivity", MODE_PRIVATE).getBoolean("show_fps", false) ? View.VISIBLE : View.GONE);
            final android.widget.FrameLayout.LayoutParams fpsLp = new android.widget.FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                android.view.Gravity.TOP | android.view.Gravity.START);
            fpsLp.leftMargin = (int)(16 * dp);
            fpsLp.topMargin = (int)(12 * dp);
            overlay.addView(fpsText, fpsLp);

            final android.widget.TextView menuBtn = new android.widget.TextView(this);
            menuBtn.setText("≡");
            menuBtn.setTextColor(0xccffffff);
            menuBtn.setTextSize(16);
            menuBtn.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
            menuBtn.setBackgroundColor(0x66000000);
            menuBtn.setPadding((int)(11 * dp), (int)(4 * dp), (int)(11 * dp), (int)(4 * dp));
            menuBtn.setFocusable(false);
            menuBtn.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { showQuickMenu(); }
            });
            final android.widget.FrameLayout.LayoutParams menuLp = new android.widget.FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                android.view.Gravity.TOP | android.view.Gravity.END);
            menuLp.rightMargin = (int)(16 * dp);
            menuLp.topMargin = (int)(12 * dp);
            overlay.addView(menuBtn, menuLp);

            mLayout.addView(overlay, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        }
    }

    // С root (настройка «Не выгружать Dolby Atmos»): пока процесс игры жив, процессы Dolby получают
    // oom_score_adj -800, чтобы система при нехватке памяти выгружала другие фоновые приложения.
    // Система пересчитывает приоритет при смене состояния процессов, поэтому раз в 5 с повторяется.
    private static boolean backgroundProtected = false;
    private void protectBackground() {
        if (backgroundProtected || !getSharedPreferences("MainActivity", MODE_PRIVATE).getBoolean("protect_dolby", false)) return;
        backgroundProtected = true;
        final int self = android.os.Process.myPid();
        new Thread(new Runnable() { @Override public void run() {
            try {
                Process su = Runtime.getRuntime().exec("su");
                java.io.OutputStream in = su.getOutputStream();
                in.write(("while [ -d /proc/" + self + " ]; do for p in $(ps -A -o PID,NAME | grep -i dolby | awk '{print $1}'); do echo -800 > /proc/$p/oom_score_adj; done; sleep 5; done; exit\n").getBytes());
                in.flush();
                in.close();
            } catch (Exception e) {
                backgroundProtected = false;
            }
        } }).start();
    }

    @Override protected void onResume() {
        super.onResume();
        if (touchControls != null) touchControls.reloadFromPrefs();
        if (fpsText != null) {
            fpsText.setVisibility(getSharedPreferences("MainActivity", MODE_PRIVATE).getBoolean("show_fps", false) ? View.VISIBLE : View.GONE);
        }
        protectBackground();
        textPoll.removeCallbacks(pollText);
        textPoll.postDelayed(pollText, 500);
    }

    private void showQuickMenu() {
        final float dp = getResources().getDisplayMetrics().density;
        final android.content.SharedPreferences mainPrefs = getSharedPreferences("MainActivity", MODE_PRIVATE);
        final android.widget.LinearLayout list = new android.widget.LinearLayout(this);
        list.setOrientation(android.widget.LinearLayout.VERTICAL);
        list.setPadding((int)(18 * dp), (int)(10 * dp), (int)(18 * dp), (int)(6 * dp));

        final android.widget.CheckBox fpsBox = new android.widget.CheckBox(this);
        fpsBox.setText("Show FPS counter");
        fpsBox.setChecked(mainPrefs.getBoolean("show_fps", false));
        fpsBox.setOnCheckedChangeListener(new android.widget.CompoundButton.OnCheckedChangeListener() {
            @Override public void onCheckedChanged(android.widget.CompoundButton b, boolean on) {
                mainPrefs.edit().putBoolean("show_fps", on).apply();
                if (fpsText != null) fpsText.setVisibility(on ? View.VISIBLE : View.GONE);
            }
        });
        list.addView(fpsBox);

        if (touchControls != null) {
            final android.widget.CheckBox padBox = new android.widget.CheckBox(this);
            padBox.setText("PS5 Virtual Controller");
            padBox.setChecked(touchControls.isPadVisible());
            padBox.setOnCheckedChangeListener(new android.widget.CompoundButton.OnCheckedChangeListener() {
                @Override public void onCheckedChanged(android.widget.CompoundButton b, boolean on) {
                    touchControls.setPadVisible(on);
                }
            });
            list.addView(padBox);

            final android.widget.CheckBox mouseBtnBox = new android.widget.CheckBox(this);
            mouseBtnBox.setText("Mouse Click Buttons (L, R)");
            mouseBtnBox.setChecked(touchControls.isMouseButtonsVisible());
            mouseBtnBox.setOnCheckedChangeListener(new android.widget.CompoundButton.OnCheckedChangeListener() {
                @Override public void onCheckedChanged(android.widget.CompoundButton b, boolean on) {
                    touchControls.setMouseButtonsVisible(on);
                }
            });
            list.addView(mouseBtnBox);

            final android.widget.CheckBox touchpadBox = new android.widget.CheckBox(this);
            touchpadBox.setText("Touchpad Mode (hover without blocking view)");
            touchpadBox.setChecked(touchControls.isTouchpadMode());
            touchpadBox.setOnCheckedChangeListener(new android.widget.CompoundButton.OnCheckedChangeListener() {
                @Override public void onCheckedChanged(android.widget.CompoundButton b, boolean on) {
                    touchControls.setTouchpadMode(on);
                }
            });
            list.addView(touchpadBox);

            final android.widget.CheckBox disableTouchBox = new android.widget.CheckBox(this);
            disableTouchBox.setText("Disable screen touch when PS5 Controller is ON");
            disableTouchBox.setChecked(touchControls.isDisableTouchWithPad());
            disableTouchBox.setOnCheckedChangeListener(new android.widget.CompoundButton.OnCheckedChangeListener() {
                @Override public void onCheckedChanged(android.widget.CompoundButton b, boolean on) {
                    touchControls.setDisableTouchWithPad(on);
                }
            });
            list.addView(disableTouchBox);

            final android.widget.TextView sensLabel = new android.widget.TextView(this);
            sensLabel.setPadding(0, (int)(8 * dp), 0, 0);
            sensLabel.setText(String.format(java.util.Locale.US, "Touchpad sensitivity: %.1fx", touchControls.getTouchpadSensitivity()));
            list.addView(sensLabel);
            final android.widget.SeekBar sensBar = new android.widget.SeekBar(this);
            sensBar.setMax(21); // 0.4 .. 2.5
            sensBar.setProgress(Math.round((touchControls.getTouchpadSensitivity() - 0.4f) * 10f));
            sensBar.setOnSeekBarChangeListener(new android.widget.SeekBar.OnSeekBarChangeListener() {
                @Override public void onProgressChanged(android.widget.SeekBar bar, int p, boolean fromUser) {
                    final float v = 0.4f + p * 0.1f;
                    touchControls.setTouchpadSensitivity(v);
                    sensLabel.setText(String.format(java.util.Locale.US, "Touchpad sensitivity: %.1fx", v));
                }
                @Override public void onStartTrackingTouch(android.widget.SeekBar bar) {}
                @Override public void onStopTrackingTouch(android.widget.SeekBar bar) {}
            });
            list.addView(sensBar);

            final android.widget.TextView opLabel = new android.widget.TextView(this);
            opLabel.setPadding(0, (int)(8 * dp), 0, 0);
            opLabel.setText(String.format(java.util.Locale.US, "Button opacity: %d%%", Math.round(touchControls.opacity() * 100f)));
            list.addView(opLabel);
            final android.widget.SeekBar opBar = new android.widget.SeekBar(this);
            opBar.setMax(80); // 20% .. 100%
            opBar.setProgress(Math.round((touchControls.opacity() - 0.2f) * 100f));
            opBar.setOnSeekBarChangeListener(new android.widget.SeekBar.OnSeekBarChangeListener() {
                @Override public void onProgressChanged(android.widget.SeekBar bar, int p, boolean fromUser) {
                    final float v = 0.2f + p * 0.01f;
                    touchControls.setOpacity(v);
                    opLabel.setText(String.format(java.util.Locale.US, "Button opacity: %d%%", Math.round(v * 100f)));
                }
                @Override public void onStartTrackingTouch(android.widget.SeekBar bar) {}
                @Override public void onStopTrackingTouch(android.widget.SeekBar bar) {}
            });
            list.addView(opBar);
        }

        final android.widget.ScrollView scroll = new android.widget.ScrollView(this);
        scroll.addView(list);
        new android.app.AlertDialog.Builder(this)
            .setTitle("Quick Menu")
            .setView(scroll)
            .setNeutralButton("Edit Layout...", new android.content.DialogInterface.OnClickListener() {
                @Override public void onClick(android.content.DialogInterface d, int w) {
                    startActivity(new android.content.Intent(GameActivity.this, TouchLayoutActivity.class));
                }
            })
            .setPositiveButton("Close", null)
            .show();
    }

    @Override protected void onPause() {
        textPoll.removeCallbacks(pollText);
        try { nativeSaveDynacache(); } catch (UnsatisfiedLinkError ignored) {}
        super.onPause();
    }

    private boolean russian() {
        final String chosen = getSharedPreferences("MainActivity", MODE_PRIVATE).getString("ui_language", "en");
        if (chosen.equals("ru")) return true;
        if (chosen.equals("en")) return false;
        return java.util.Locale.getDefault().getLanguage().equals("ru");
    }

    // Поле ввода с клавиатурой телефона; «Готово» на клавиатуре или OK отдают текст игре.
    private void showTextInput(String initial, int maxLength) {
        final boolean ru = russian();
        final android.widget.EditText field = new android.widget.EditText(this);
        field.setSingleLine(true);
        field.setFilters(new android.text.InputFilter[] { new android.text.InputFilter.LengthFilter(Math.max(1, maxLength)) });
        field.setText(initial);
        field.setSelection(field.getText().length());
        field.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_DONE | android.view.inputmethod.EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        final float dp = getResources().getDisplayMetrics().density;
        android.widget.FrameLayout box = new android.widget.FrameLayout(this);
        box.setPadding((int)(20*dp), (int)(8*dp), (int)(20*dp), 0);
        box.addView(field);
        final boolean[] answered = {false};
        textDialog = new android.app.AlertDialog.Builder(this)
            .setTitle(ru ? "Ввод текста" : "Enter text")
            .setView(box)
            .setPositiveButton("OK", new android.content.DialogInterface.OnClickListener() { @Override public void onClick(android.content.DialogInterface d, int w) {
                answered[0] = true;
                nativeTextInputDone(field.getText().toString());
            } })
            .setNegativeButton(ru ? "Отмена" : "Cancel", new android.content.DialogInterface.OnClickListener() { @Override public void onClick(android.content.DialogInterface d, int w) {
                answered[0] = true;
                nativeTextInputDone(null);
            } })
            .create();
        textDialog.setOnDismissListener(new android.content.DialogInterface.OnDismissListener() { @Override public void onDismiss(android.content.DialogInterface d) {
            if (!answered[0]) { answered[0] = true; nativeTextInputDone(null); }
            textDialog = null;
            hideSystemBars();
        } });
        field.setOnEditorActionListener(new android.widget.TextView.OnEditorActionListener() { @Override public boolean onEditorAction(android.widget.TextView v, int action, android.view.KeyEvent e) {
            if (action != android.view.inputmethod.EditorInfo.IME_ACTION_DONE && e == null) return false;
            answered[0] = true;
            nativeTextInputDone(field.getText().toString());
            if (textDialog != null) textDialog.dismiss();
            return true;
        } });
        textDialog.getWindow().setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE);
        textDialog.show();
        field.requestFocus();
    }

    @Override public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) hideSystemBars();
    }

    // Полноэкранный immersive-режим: строка состояния и навигационная полоса скрыты, появляются
    // временно по свайпу от края.
    private void hideSystemBars() {
        getWindow().getDecorView().setSystemUiVisibility(
            View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY | View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
            | View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
    }
}
