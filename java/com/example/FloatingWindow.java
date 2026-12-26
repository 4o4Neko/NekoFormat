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
import java.util.HashMap;
import java.util.Map;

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

    private static MediaPlayer sAudioPlayer;
    private static FileInputStream sAudioFis;

    private static class AllHitMap extends HashMap {
        @Override public Object get(Object key) { return "0"; }
        @Override public boolean containsKey(Object key) { return true; }
    }

    private static Object sUnsafe;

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

    private static Object getUnsafe() throws Exception {
        if (sUnsafe != null) return sUnsafe;
        Class<?> unsafeClass = Class.forName("sun.misc.Unsafe");
        Field theUnsafeField = unsafeClass.getDeclaredField("theUnsafe");
        theUnsafeField.setAccessible(true);
        sUnsafe = theUnsafeField.get(null);
        return sUnsafe;
    }

    private static void unsafeWriteObject(Object target, Field field, Object value)
            throws Exception {
        Object u = getUnsafe();
        Class<?> unsafeClass = Class.forName("sun.misc.Unsafe");
        Method objectFieldOffset = unsafeClass.getMethod("objectFieldOffset", Field.class);
        long offset = ((Long) objectFieldOffset.invoke(u, field)).longValue();
        Method putObject =
                unsafeClass.getMethod("putObject", Object.class, long.class, Object.class);
        putObject.invoke(u, target, Long.valueOf(offset), value);
    }

    private static void hackSettingsCache(String settingsClassName) {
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
            Field[] fields = cacheCls.getDeclaredFields();

            // 1) 打印字段清单（方便后续排查 / 应对 ROM 差异）
            log("  " + settingsClassName + " fields: " + fields.length);
            for (Field f : fields) {
                log("    " + f.getName() + " : " + f.getType().getSimpleName());
            }

            // 2) 遍历处理 generation 相关字段（不做字段名硬编码）
            for (Field f : fields) {
                String name = f.getName().toLowerCase();
                if (!name.contains("generation") && !name.contains("tracker")) continue;

                f.setAccessible(true);
                Class<?> t = f.getType();
                try {
                    if (!t.isPrimitive()) {
                        f.set(cache, null);
                        log("set " + f.getName() + "=null");
                    } else if (t == int.class) {
                        f.setInt(cache, -1);
                        log("set " + f.getName() + "=-1");
                    } else if (t == long.class) {
                        f.setLong(cache, -1L);
                        log("set " + f.getName() + "=-1L");
                    } else if (t == boolean.class) {
                        f.setBoolean(cache, false);
                        log("set " + f.getName() + "=false");
                    }
                } catch (Throwable ex) {
                    log("set " + f.getName() + " failed: " + ex);
                }
            }

            // 3) 打印现有 mValues 里已有的 key（信息用）
            Field valuesField = cacheCls.getDeclaredField("mValues");
            valuesField.setAccessible(true);
            try {
                Object existing = valuesField.get(cache);
                if (existing instanceof Map) {
                    Map<?, ?> m = (Map<?, ?>) existing;
                    log("  existing mValues keys: " + m.size());
                    int n = 0;
                    for (Object k : m.keySet()) {
                        log("    " + k);
                        if (++n >= 15) { log("    ..."); break; }
                    }
                }
            } catch (Throwable ex) {
                log("read existing mValues failed: " + ex);
            }

            // 4) Unsafe 强写 mValues = AllHitMap（绕过 ArrayMap / HashMap 类型检查）
            unsafeWriteObject(cache, valuesField, new AllHitMap());
            log("hacked " + settingsClassName + " via Unsafe");
        } catch (Throwable t) {
            log("hack " + settingsClassName + " failed: " + t);
            logErr(t);
        }
    }

    private static void hackAllSettings() {
        hackSettingsCache("android.provider.Settings$Global");
        hackSettingsCache("android.provider.Settings$System");
        hackSettingsCache("android.provider.Settings$Secure");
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

        log("hacking Settings cache...");
        hackAllSettings();

        try {
            int test = android.provider.Settings.Global.getInt(
                    ctx.getContentResolver(), "fake.test.key", -1);
            log("Settings.Global test=" + test + " (expect 0)");
        } catch (Throwable t) {
            log("Settings.Global test failed: " + t);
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
