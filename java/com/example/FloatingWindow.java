package com.example;

import android.content.Context;
import android.graphics.PixelFormat;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.media.AudioManager;
import android.media.MediaPlayer;
import android.os.Looper;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.PrintWriter;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

public class FloatingWindow {

    public static final String VERSION = "__BUILD_TAG__";

    private static final String WORK_DIR   = "/data/local/tmp/floating_window";
    private static final String LOG_FILE   = WORK_DIR + "/floating_window.log";
    private static final String ERR_FILE   = WORK_DIR + "/floating_window.err";
    private static final String AUDIO_PATH = WORK_DIR + "/audio.mp3";

    private static final int COL_BG        = 0xFF0F0F0F;
    private static final int COL_TITLE_BG  = 0xFF4296FA;
    private static final int COL_BORDER    = 0xFF3C3C3C;
    private static final int COL_TEXT      = 0xFFF0F0F0;
    private static final int COL_TEXT_DIM  = 0xFF9A9A9A;
    private static final int COL_SEP       = 0xFF2A2A2A;
    private static final int COL_ACCENT    = 0xFF4296FA;
    private static final int COL_BTN_HOV   = 0xFFD83B3B;
    private static final int COL_BTN_PRS   = 0xFFA82C2C;

    /** 猜测表：小米/红米 ROM 上 FontSymbolUtils 可能读的 Settings key。 */
    private static final String[] SYMBOL_KEYS = {
        "miui_symbol_engine_enable", "miui_symbol_engine_enabled",
        "miui_symbol_engine_switch", "miui_symbol_engine_switch_state",
        "miui_symbol_engine_support", "miui_symbol_engine_supported",
        "miui_symbol_engine_disable", "miui_symbol_engine_disabled",
        "miui_font_symbol_engine", "miui_font_symbol_engine_enable",
        "miui_font_symbol_engine_enabled", "miui_font_symbol_engine_switch",
        "miui_font_symbol_engine_support", "miui_font_symbol",
        "miui_symbol_support", "miui_symbol_engine", "miui_symbol",
        "font_symbol_engine", "font_symbol_engine_enable",
        "font_symbol_engine_enabled", "font_symbol_engine_switch",
        "font_symbol_engine_support", "font_symbol_engine_supported",
        "font_symbol_switch", "font_symbol_enable", "font_symbol_support",
        "font_symbol", "font_symbol_supported", "font_switch", "font_enable",
        "symbol_engine", "symbol_engine_enable", "symbol_engine_enabled",
        "symbol_engine_switch", "symbol_engine_switch_state",
        "symbol_engine_support", "symbol_engine_supported",
        "symbol_support", "symbol_enable", "symbol",
        "is_symbol_engine_enabled", "is_font_symbol_engine_enabled",
        "miui_symbol_engine_enabled_flag", "font_symbol_engine_enabled_flag",
    };

    private static MediaPlayer sAudioPlayer;
    private static FileInputStream sAudioFis;

    private static void log(String msg) {
        String line = System.currentTimeMillis() + " [FW:" + VERSION + "] " + msg + "\n";
        try (FileOutputStream fos = new FileOutputStream(LOG_FILE, true)) {
            fos.write(line.getBytes("UTF-8"));
        } catch (Throwable ignored) {}
        System.err.print(line);
    }

    private static void logErr(Throwable t) {
        try (PrintWriter pw = new PrintWriter(new FileOutputStream(ERR_FILE, true))) {
            pw.println("=== " + System.currentTimeMillis() + " version=" + VERSION + " ===");
            t.printStackTrace(pw);
        } catch (Throwable ignored) {}
        log("ERR: " + t);
    }

    private static void setOomAdj() {
        try (FileOutputStream fos = new FileOutputStream("/proc/self/oom_score_adj")) {
            fos.write("-1000".getBytes());
            log("oom_score_adj=-1000 ok");
        } catch (Throwable t) {
            log("oom_score_adj failed: " + t);
        }
    }

    private static int dp(Context ctx, float v) {
        try {
            return Math.round(TypedValue.applyDimension(
                    TypedValue.COMPLEX_UNIT_DIP, v,
                    ctx.getResources().getDisplayMetrics()));
        } catch (Throwable t) {
            return Math.round(v * 3);
        }
    }

    /** 反射 dump FontSymbolUtils / FontSymbolSetting 的 static String 字段，收集候选 key。 */
    private static Set<String> dumpSymbolEngineKeys() {
        Set<String> keys = new HashSet<>();
        String[] classNames = {
            "android.graphics.text.fontsymbol.utils.FontSymbolUtils",
            "android.graphics.text.fontsymbol.FontSymbolSetting",
            "android.graphics.text.fontsymbol.utils.FontSymbolUtils$Companion",
        };
        for (String clsName : classNames) {
            try {
                Class<?> cls = Class.forName(clsName);
                log("  === dump " + clsName + " ===");
                for (Field f : cls.getDeclaredFields()) {
                    f.setAccessible(true);
                    try {
                        if (f.getType() == String.class) {
                            Object v = f.get(null);
                            log("    " + f.getName() + " = " + v);
                            if (v instanceof String) {
                                String s = (String) v;
                                if (!s.isEmpty()
                                        && (s.contains("symbol") || s.contains("font")
                                            || s.contains("miui") || s.contains("_"))) {
                                    keys.add(s);
                                    log("      -> candidate key: " + s);
                                }
                            }
                        } else {
                            log("    " + f.getName() + " : "
                                    + f.getType().getSimpleName() + " (skip)");
                        }
                    } catch (Throwable t) {
                        log("    " + f.getName() + " (read fail: " + t + ")");
                    }
                }
            } catch (Throwable t) {
                log("  dump " + clsName + " failed: " + t);
            }
        }
        log("  dump collected " + keys.size() + " candidate keys");
        return keys;
    }

    /**
     * 反射往 Settings$NameValueCache.mValues（ArrayMap，@hide）里 put 一批 key="0"。
     * 只要 FontSymbolUtils 用的 key 在这批里，getStringForUser 就会命中 cache，
     * 不再走 ContentProvider，从而绕过 AMS 的 "Unable to find app for caller"。
     */
    private static void hackSettingsCache(String settingsClassName, Set<String> allKeys) {
        try {
            Class<?> cls = Class.forName(settingsClassName);
            Field nvcField = cls.getDeclaredField("sNameValueCache");
            nvcField.setAccessible(true);
            Object cache = nvcField.get(null);
            if (cache == null) {
                log("hack " + settingsClassName + ": sNameValueCache is null");
                return;
            }

            Class<?> cacheCls = cache.getClass();

            // 清 mGenerationTrackers（保留对象，避免后续 NPE / 重建 tracker 时清 mValues）
            try {
                Field genField = cacheCls.getDeclaredField("mGenerationTrackers");
                genField.setAccessible(true);
                Object genMap = genField.get(cache);
                if (genMap != null) {
                    Method clear = genMap.getClass().getMethod("clear");
                    clear.invoke(genMap);
                }
            } catch (Throwable t) {
                log("clear mGenerationTrackers failed (non-fatal): " + t);
            }

            Field valuesField = cacheCls.getDeclaredField("mValues");
            valuesField.setAccessible(true);
            Object values = valuesField.get(cache);
            if (values == null) {
                log("hack " + settingsClassName + ": mValues is null");
                return;
            }

            Method put = values.getClass().getMethod("put", Object.class, Object.class);
            int count = 0;
            for (String k : allKeys) {
                try {
                    put.invoke(values, k, "0");
                    count++;
                } catch (Throwable ignore) {}
            }
            log("hacked " + settingsClassName + ": put " + count + " keys into mValues");

            // 验证：读其中一个 key
            Method get = values.getClass().getMethod("get", Object.class);
            Object v = get.invoke(values, "miui_symbol_engine_enable");
            log("  verify: mValues.get('miui_symbol_engine_enable') = " + v);
        } catch (Throwable t) {
            log("hack " + settingsClassName + " failed: " + t);
            logErr(t);
        }
    }

    private static void hackAllSettings(Set<String> extraKeys) {
        Set<String> all = new HashSet<String>(Arrays.asList(SYMBOL_KEYS));
        if (extraKeys != null) all.addAll(extraKeys);
        log("hackAllSettings: total " + all.size() + " keys");
        hackSettingsCache("android.provider.Settings$Global", all);
        hackSettingsCache("android.provider.Settings$System", all);
        hackSettingsCache("android.provider.Settings$Secure", all);
    }

    private static Context obtainSystemContext() throws Exception {
        Class<?> atCls = Class.forName("android.app.ActivityThread");
        Object at = null;

        try {
            at = atCls.getMethod("currentActivityThread").invoke(null);
            log("currentActivityThread=" + at);
        } catch (Throwable t) {
            log("currentActivityThread failed: " + t);
        }

        if (at == null) {
            try {
                at = atCls.getMethod("systemMain").invoke(null);
                log("systemMain=" + at);
            } catch (Throwable t) {
                log("systemMain failed: " + t);
            }
        }

        if (at == null) {
            try {
                Constructor<?> ctor = atCls.getDeclaredConstructor();
                ctor.setAccessible(true);
                at = ctor.newInstance();
                log("manual ActivityThread=" + at);
            } catch (Throwable t) {
                log("manual ActivityThread failed: " + t);
            }
        }

        if (at == null) throw new RuntimeException("no ActivityThread");

        Context ctx = null;

        try {
            ctx = (Context) atCls.getMethod("getSystemContext").invoke(at);
            log("ctx via getSystemContext=" + ctx);
        } catch (Throwable t) {
            log("getSystemContext failed: " + t);
        }

        if (ctx == null) {
            try {
                Class<?> ciCls = Class.forName("android.app.ContextImpl");
                ctx = (Context) ciCls.getMethod("createSystemContext", atCls).invoke(null, at);
                log("ctx via createSystemContext=" + ctx);
            } catch (Throwable t) {
                log("createSystemContext failed: " + t);
            }
        }

        if (ctx == null) {
            try {
                Class<?> agCls = Class.forName("android.app.AppGlobals");
                ctx = (Context) agCls.getMethod("getInitialApplication").invoke(null);
                log("ctx via AppGlobals=" + ctx);
            } catch (Throwable t) {
                log("AppGlobals failed: " + t);
            }
        }

        if (ctx == null) throw new RuntimeException("no Context");
        return ctx;
    }

    private static void startAudioAsync(String path) {
        try {
            File f = new File(path);
            if (!f.exists()) {
                log("audio file not found: " + path);
                return;
            }
            log("audio file found: " + f.length() + " bytes");

            sAudioFis = new FileInputStream(f);
            sAudioPlayer = new MediaPlayer();
            sAudioPlayer.setAudioStreamType(AudioManager.STREAM_MUSIC);
            sAudioPlayer.setDataSource(sAudioFis.getFD());
            sAudioPlayer.setLooping(true);
            sAudioPlayer.setOnPreparedListener(m -> {
                try {
                    m.start();
                    log("audio started: duration=" + m.getDuration() + "ms");
                } catch (Throwable t) {
                    log("audio start failed: " + t);
                }
            });
            sAudioPlayer.setOnErrorListener((m, what, extra) -> {
                log("audio error: what=" + what + " extra=" + extra);
                return true;
            });
            sAudioPlayer.prepareAsync();
            log("audio prepareAsync called: " + path);
        } catch (Throwable t) {
            log("audio setup failed: " + t);
            logErr(t);
        }
    }

    public static void main(String[] args) {
        try {
            runMain();
        } catch (Throwable t) {
            logErr(t);
            log("FATAL in runMain: " + t);
            System.exit(1);
        }
    }

    private static void runMain() throws Exception {
        Thread.setDefaultUncaughtExceptionHandler((t, e) -> logErr(e));

        log("main enter pid=" + android.os.Process.myPid()
                + " uid=" + android.os.Process.myUid()
                + " version=" + VERSION);

        setOomAdj();

        log("check Looper...");
        if (Looper.getMainLooper() == null) {
            log("calling prepareMainLooper()");
            Looper.prepareMainLooper();
            log("prepareMainLooper done");
        } else {
            log("main looper already exists");
        }

        log("obtaining system context...");
        final Context ctx = obtainSystemContext();
        log("got ctx=" + ctx);

        log("dumping FontSymbolUtils keys...");
        Set<String> extraKeys = dumpSymbolEngineKeys();

        log("hacking Settings cache...");
        hackAllSettings(extraKeys);

        // 验证：对 dump 到的 key 逐个 getInt，看哪些 key 命中 hack
        try {
            int test1 = android.provider.Settings.Global.getInt(
                    ctx.getContentResolver(), "miui_symbol_engine_enable", -1);
            log("getInt('miui_symbol_engine_enable') = " + test1);
        } catch (Throwable t) {
            log("getInt('miui_symbol_engine_enable') failed: " + t);
        }

        final WindowManager wm =
                (WindowManager) ctx.getSystemService(Context.WINDOW_SERVICE);
        log("wm=" + wm);
        if (wm == null) throw new RuntimeException("WindowManager is null");

        final LinearLayout root = new LinearLayout(ctx);
        root.setOrientation(LinearLayout.VERTICAL);

        GradientDrawable rootBg = new GradientDrawable();
        rootBg.setColor(COL_BG);
        rootBg.setCornerRadius(dp(ctx, 4));
        rootBg.setStroke(Math.max(1, dp(ctx, 1)), COL_BORDER);
        root.setBackground(rootBg);
        root.setClipToOutline(true);

        LinearLayout titleBar = new LinearLayout(ctx);
        titleBar.setOrientation(LinearLayout.HORIZONTAL);
        titleBar.setGravity(Gravity.CENTER_VERTICAL);
        titleBar.setPadding(dp(ctx, 10), 0, dp(ctx, 4), 0);

        GradientDrawable titleBg = new GradientDrawable();
        titleBg.setColor(COL_TITLE_BG);
        titleBg.setCornerRadii(new float[]{
                dp(ctx, 4), dp(ctx, 4),
                dp(ctx, 4), dp(ctx, 4),
                0, 0, 0, 0
        });
        titleBar.setBackground(titleBg);

        TextView title = new TextView(ctx);
        title.setText("Neko安全清理");
        title.setTextColor(COL_TEXT);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        title.setSingleLine(true);
        titleBar.addView(title, new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        TextView close = new TextView(ctx);
        close.setText("✕");
        close.setTextColor(COL_TEXT);
        close.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        close.setGravity(Gravity.CENTER);
        close.setClickable(true);

        int btnSize = dp(ctx, 22);
        LinearLayout.LayoutParams closeLp =
                new LinearLayout.LayoutParams(btnSize, btnSize);
        closeLp.leftMargin = dp(ctx, 6);
        titleBar.addView(close, closeLp);

        GradientDrawable btnNorm = new GradientDrawable();
        btnNorm.setColor(0x00000000);
        btnNorm.setCornerRadius(dp(ctx, 2));

        GradientDrawable btnHov = new GradientDrawable();
        btnHov.setColor(COL_BTN_HOV);
        btnHov.setCornerRadius(dp(ctx, 2));

        GradientDrawable btnPrs = new GradientDrawable();
        btnPrs.setColor(COL_BTN_PRS);
        btnPrs.setCornerRadius(dp(ctx, 2));

        StateListDrawable btnStates = new StateListDrawable();
        btnStates.addState(new int[]{android.R.attr.state_pressed}, btnPrs);
        btnStates.addState(new int[]{android.R.attr.state_focused}, btnHov);
        btnStates.addState(new int[]{android.R.attr.state_hovered}, btnHov);
        btnStates.addState(new int[]{}, btnNorm);
        close.setBackground(btnStates);

        close.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                log("close clicked");
                try { if (sAudioPlayer != null) sAudioPlayer.release(); } catch (Throwable ignored) {}
                try { if (sAudioFis != null) sAudioFis.close(); } catch (Throwable ignored) {}
                try { wm.removeView(root); } catch (Throwable ignored) {}
                System.exit(0);
            }
        });

        root.addView(titleBar, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(ctx, 30)));

        LinearLayout content = new LinearLayout(ctx);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(ctx, 12), dp(ctx, 10), dp(ctx, 12), dp(ctx, 12));

        TextView status = new TextView(ctx);
        status.setText("● 运行中  v=" + VERSION);
        status.setTextColor(COL_ACCENT);
        status.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        content.addView(status);

        View sep = new View(ctx);
        sep.setBackgroundColor(COL_SEP);
        LinearLayout.LayoutParams sepLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                Math.max(1, dp(ctx, 1)));
        sepLp.topMargin = dp(ctx, 8);
        sepLp.bottomMargin = dp(ctx, 8);
        content.addView(sep, sepLp);

        TextView line1 = new TextView(ctx);
        line1.setText("扫描路径: /sdcard");
        line1.setTextColor(COL_TEXT_DIM);
        line1.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        content.addView(line1);

        TextView line2 = new TextView(ctx);
        line2.setText("已清理: 0 项");
        line2.setTextColor(COL_TEXT_DIM);
        line2.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        LinearLayout.LayoutParams l2lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        l2lp.topMargin = dp(ctx, 4);
        content.addView(line2, l2lp);

        root.addView(content, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));

        log("building LayoutParams...");
        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                dp(ctx, 190),
                WindowManager.LayoutParams.WRAP_CONTENT,
                2006,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
                PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.TOP | Gravity.START;
        lp.x = 100;
        lp.y = 150;

        try {
            Field f = WindowManager.LayoutParams.class.getField("title");
            f.set(lp, "Neko安全清理");
        } catch (Throwable ignored) {}

        log("about to addView with type=2006");
        try {
            wm.addView(root, lp);
            log("addView ok (type 2006)");
        } catch (Throwable t) {
            log("addView 2006 failed: " + t);
            logErr(t);

            WindowManager.LayoutParams lp2 = new WindowManager.LayoutParams(
                    dp(ctx, 190),
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    2038,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                            | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
                    PixelFormat.TRANSLUCENT);
            lp2.gravity = Gravity.TOP | Gravity.START;
            lp2.x = 100;
            lp2.y = 150;

            log("about to addView with type=2038");
            wm.addView(root, lp2);
            log("addView ok (type 2038)");
        }

        startAudioAsync(AUDIO_PATH);

        log("entering Looper.loop()");
        Looper.loop();
    }
}
