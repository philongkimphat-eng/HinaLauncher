package com.hatkid.mkxpz;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.ActivityManager;
import android.app.AlertDialog;
import android.app.ApplicationExitInfo;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;
import org.libsdl.app.SDLActivity;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

/**
 * Giu dung package/class com.hatkid.mkxpz.MainActivity va cac field/method static
 * de khop 100% voi JNI trong ban prebuilt libmkxp-z.so cua BookerRues9.
 */
public class MainActivity extends SDLActivity {

    public static final String EXTRA_GAME_PATH = "mkxpz.game_path";
    public static final String EXTRA_GAME_TITLE = "mkxpz.game_title";
    public static final String EXTRA_GAME_ID = "mkxpz.game_id";
    public static final String EXTRA_RGSS = "mkxpz.rgss";
    public static final String EXTRA_SCRIPTS = "mkxpz.scripts";
    public static final String EXTRA_RTP_DIR = "mkxpz.rtp_dir";
    public static final String EXTRA_PRELOAD_WIN32API = "mkxpz.preload_win32api";

    private static final String TAG = "HinaRGSS";

    // --- 4 field static ma native (main.cpp) doc khi SDL thread khoi dong ---
    private static String GAME_PATH = "";
    private static String OBB_MAIN_FILENAME = "";
    private static String CONFIG_PATH = null;
    private static boolean DEBUG = false;

    private static volatile MainActivity sInstance;

    private String mGameTitle = "RGSS Game";
    private boolean mEarlyError = false;
    private View mGamepadContainer;
    private boolean mGamepadVisible = true;

    public static MainActivity instance() {
        return sInstance;
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        sInstance = this;
        installCrashLogger();

        boolean ok = prepareLaunch(getIntent());
        writeLaunchReport(ok);

        if (!ok) {
            mEarlyError = true;
            super.onCreate(savedInstanceState);
            Toast.makeText(this, "Không tìm thấy thư mục game RPG Maker.", Toast.LENGTH_LONG).show();
            finish();
            return;
        }

        super.onCreate(savedInstanceState);

        File obbDir = getObbDir();
        if (obbDir != null) {
            OBB_MAIN_FILENAME = obbDir.getAbsolutePath() + "/main.1." + getPackageName() + ".obb";
        }

        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        applyImmersive();
        setupBasicOverlay();
    }

    private boolean prepareLaunch(Intent intent) {
        File extBase = getExternalFilesDir(null);
        File fallbackRoot = new File(extBase != null ? extBase : getFilesDir(), "rpgmaker");
        fallbackRoot.mkdirs();

        String path = intent == null ? null : intent.getStringExtra(EXTRA_GAME_PATH);
        if (path == null || path.trim().isEmpty()) {
            GAME_PATH = fallbackRoot.getAbsolutePath();
            return false;
        }

        File gameDir = new File(path);
        if (!gameDir.isDirectory()) {
            GAME_PATH = fallbackRoot.getAbsolutePath();
            return false;
        }
        GAME_PATH = gameDir.getAbsolutePath();

        String title = intent.getStringExtra(EXTRA_GAME_TITLE);
        String id = intent.getStringExtra(EXTRA_GAME_ID);
        int rgss = intent.getIntExtra(EXTRA_RGSS, 0);
        String scripts = intent.getStringExtra(EXTRA_SCRIPTS);
        String customRtp = intent.getStringExtra(EXTRA_RTP_DIR);
        boolean preloadWin32 = intent.getBooleanExtra(EXTRA_PRELOAD_WIN32API, true);

        GameInfo info = detectGameInfo(gameDir);
        if (rgss <= 0) rgss = info.rgssVersion;
        if (scripts == null || scripts.trim().isEmpty()) scripts = info.scriptsPath;
        if (title == null || title.trim().isEmpty()) {
            title = (info.title != null && !info.title.trim().isEmpty()) ? info.title : gameDir.getName();
        }
        mGameTitle = title;

        if (id == null || id.trim().isEmpty()) {
            id = gameDir.getName();
        }
        String safeId = id.replaceAll("[^a-zA-Z0-9._-]", "_");

        File runtimeDir = new File(getFilesDir(), "rgss_runtime");
        runtimeDir.mkdirs();

        try {
            JSONObject conf = new JSONObject();
            if (rgss > 0) conf.put("rgssVersion", rgss);
            if (scripts != null && !scripts.isEmpty()) conf.put("gameScripts", scripts);
            conf.put("gameTitle", mGameTitle);
            conf.put("windowTitle", mGameTitle);
            conf.put("fullscreen", true);
            conf.put("subImageFix", true);

            JSONArray preload = new JSONArray();
            if (preloadWin32) {
                File win32 = extractAsset("patches/win32api.rb", new File(runtimeDir, "patch_win32api.rb"));
                if (win32 != null) {
                    preload.put(win32.getAbsolutePath());
                }
            }
            if (preload.length() > 0) {
                conf.put("preloadScript", preload);
            }

            // Quet thu muc RTP: uu tien Intent extra -> ext/rpgmaker/RTP -> files/rpgmaker/RTP
            JSONArray rtp = new JSONArray();
            int rv = rgss > 0 ? rgss : 3;
            String rtpName = rv == 3 ? "RPGVXAce" : (rv == 2 ? "RPGVX" : "Standard");
            List<File> rtpRoots = new ArrayList<>();
            if (customRtp != null && !customRtp.trim().isEmpty()) {
                rtpRoots.add(new File(customRtp));
            }
            if (extBase != null) {
                rtpRoots.add(new File(extBase, "rpgmaker/RTP"));
            }
            rtpRoots.add(new File(getFilesDir(), "rpgmaker/RTP"));

            for (File base : rtpRoots) {
                File named = new File(base, rtpName);
                if (new File(named, "Graphics").isDirectory()) {
                    rtp.put(named.getAbsolutePath());
                } else if (new File(base, "Graphics").isDirectory()) {
                    rtp.put(base.getAbsolutePath());
                }
            }
            if (rtp.length() > 0) {
                conf.put("RTP", rtp);
            }

            File out = new File(runtimeDir, "launch_" + safeId + ".json");
            try (OutputStream os = new FileOutputStream(out)) {
                os.write(conf.toString(2).getBytes(StandardCharsets.UTF_8));
            }
            CONFIG_PATH = out.getAbsolutePath();
        } catch (Throwable t) {
            appendLog("FAILED write launch config: " + t.getClass().getSimpleName() + ": " + t.getMessage());
            CONFIG_PATH = null;
        }
        return true;
    }

    private static class GameInfo {
        int rgssVersion = 0;
        String scriptsPath = null;
        String title = null;
    }

    private GameInfo detectGameInfo(File gameDir) {
        GameInfo info = new GameInfo();

        // 1. Doc Game.ini neu co (doi "\" thanh "/" cho Linux/Android)
        File ini = findChildIgnoreCase(gameDir, "Game.ini");
        if (ini != null && ini.isFile()) {
            try (BufferedReader br = new BufferedReader(new InputStreamReader(new FileInputStream(ini), StandardCharsets.UTF_8))) {
                String line;
                while ((line = br.readLine()) != null) {
                    line = line.replace("\uFEFF", "").trim();
                    int eq = line.indexOf('=');
                    if (eq <= 0) continue;
                    String key = line.substring(0, eq).trim().toLowerCase(Locale.US);
                    String val = line.substring(eq + 1).trim();
                    if ("scripts".equals(key) && !val.isEmpty()) {
                        info.scriptsPath = val.replace('\\', '/');
                    } else if ("title".equals(key) && !val.isEmpty() && !val.contains("\uFFFD")) {
                        info.title = val;
                    }
                }
            } catch (Throwable ignored) {}
        }

        // 2. Suy ra phien ban RGSS tu duoi file Scripts
        if (info.scriptsPath != null) {
            String lower = info.scriptsPath.toLowerCase(Locale.US);
            if (lower.endsWith(".rvdata2")) info.rgssVersion = 3;
            else if (lower.endsWith(".rvdata")) info.rgssVersion = 2;
            else if (lower.endsWith(".rxdata")) info.rgssVersion = 1;
        }

        // 3. Neu khong co trong Game.ini thi do qua archive ma hoa (ho tro Black Souls Game.rgss3a)
        if (info.rgssVersion == 0) {
            if (findChildIgnoreCase(gameDir, "Game.rgss3a") != null) {
                info.rgssVersion = 3;
                if (info.scriptsPath == null) info.scriptsPath = "Data/Scripts.rvdata2";
            } else if (findChildIgnoreCase(gameDir, "Game.rgss2a") != null) {
                info.rgssVersion = 2;
                if (info.scriptsPath == null) info.scriptsPath = "Data/Scripts.rvdata";
            } else if (findChildIgnoreCase(gameDir, "Game.rgssad") != null) {
                info.rgssVersion = 1;
                if (info.scriptsPath == null) info.scriptsPath = "Data/Scripts.rxdata";
            }
        }

        // 4. Fallback do trong thu muc Data/
        if (info.rgssVersion == 0) {
            File dataDir = findChildIgnoreCase(gameDir, "Data");
            if (dataDir != null && dataDir.isDirectory()) {
                if (findChildIgnoreCase(dataDir, "Scripts.rvdata2") != null) {
                    info.rgssVersion = 3;
                    info.scriptsPath = "Data/Scripts.rvdata2";
                } else if (findChildIgnoreCase(dataDir, "Scripts.rvdata") != null) {
                    info.rgssVersion = 2;
                    info.scriptsPath = "Data/Scripts.rvdata";
                } else if (findChildIgnoreCase(dataDir, "Scripts.rxdata") != null) {
                    info.rgssVersion = 1;
                    info.scriptsPath = "Data/Scripts.rxdata";
                }
            }
        }
        return info;
    }

    private File findChildIgnoreCase(File dir, String name) {
        File[] files = dir.listFiles();
        if (files == null) return null;
        for (File f : files) {
            if (f.getName().equalsIgnoreCase(name)) return f;
        }
        return null;
    }

    private File extractAsset(String assetPath, File outFile) {
        try (InputStream in = getAssets().open(assetPath);
             OutputStream os = new FileOutputStream(outFile)) {
            byte[] buf = new byte[16384];
            int r;
            while ((r = in.read(buf)) > 0) {
                os.write(buf, 0, r);
            }
            return outFile;
        } catch (Throwable t) {
            Log.w(TAG, "Skip extract asset " + assetPath + ": " + t.getMessage());
            return null;
        }
    }

    // --- Ghi de nap thu vien (su dung librgss_openal.so da doi SONAME) ---
    @Override
    public String[] getLibraries() {
        return new String[] {
            "SDL2",
            "SDL2_image",
            "SDL2_ttf",
            "SDL2_sound",
            "rgss_openal",
            "ruby",
            "mkxp-z"
        };
    }

    @Override
    public void loadLibraries() {
        for (String lib : getLibraries()) {
            try {
                System.loadLibrary(lib);
            } catch (Throwable t) {
                appendLog("FAILED lib" + lib + ".so: " + t.getClass().getName() + ": " + t.getMessage());
                if (t instanceof RuntimeException) throw (RuntimeException) t;
                if (t instanceof Error) throw (Error) t;
                throw new UnsatisfiedLinkError(t.getMessage());
            }
        }
    }

    @Override
    public String getMainSharedObject() {
        File candidate = new File(getApplicationInfo().nativeLibraryDir, "libmkxp-z.so");
        return candidate.exists() ? candidate.getAbsolutePath() : "libmkxp-z.so";
    }

    @Override
    public String getMainFunction() {
        return "SDL_main";
    }

    @Override
    public String[] getArguments() {
        ArrayList<String> args = new ArrayList<>();
        if (DEBUG) args.add("debug");
        if (CONFIG_PATH != null) args.add("--conf=" + CONFIG_PATH);
        return args.toArray(new String[0]);
    }

    // --- Phim ao toi thieu cho RPG Maker VX Ace (Black Souls) ---
    private void setupBasicOverlay() {
        FrameLayout root = new FrameLayout(this);

        FrameLayout pad = new FrameLayout(this);
        mGamepadContainer = pad;

        // Cum D-Pad ben trai duoi
        LinearLayout dpad = new LinearLayout(this);
        dpad.setOrientation(LinearLayout.VERTICAL);
        dpad.setGravity(Gravity.CENTER_HORIZONTAL);

        dpad.addView(makeKeyButton("▲", KeyEvent.KEYCODE_DPAD_UP, 52, 52));
        LinearLayout mid = new LinearLayout(this);
        mid.setOrientation(LinearLayout.HORIZONTAL);
        mid.addView(makeKeyButton("◀", KeyEvent.KEYCODE_DPAD_LEFT, 52, 52));
        View spacer = new View(this);
        mid.addView(spacer, new LinearLayout.LayoutParams(dp(44), dp(52)));
        mid.addView(makeKeyButton("▶", KeyEvent.KEYCODE_DPAD_RIGHT, 52, 52));
        dpad.addView(mid);
        dpad.addView(makeKeyButton("▼", KeyEvent.KEYCODE_DPAD_DOWN, 52, 52));

        FrameLayout.LayoutParams dpadLp = new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.BOTTOM | Gravity.START
        );
        dpadLp.setMargins(dp(18), 0, 0, dp(18));
        pad.addView(dpad, dpadLp);

        // Nut SHIFT (chay nhanh) phia tren D-Pad
        FrameLayout.LayoutParams shiftLp = new FrameLayout.LayoutParams(
            dp(68), dp(42), Gravity.BOTTOM | Gravity.START
        );
        shiftLp.setMargins(dp(18), 0, 0, dp(188));
        pad.addView(makeKeyButton("SHIFT", KeyEvent.KEYCODE_SHIFT_LEFT, 68, 42), shiftLp);

        // Cum nut hanh dong ben phai duoi: Z (OK), X (Huy/Menu)
        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setGravity(Gravity.BOTTOM);
        TextView btnX = makeKeyButton("X", KeyEvent.KEYCODE_X, 60, 60);
        LinearLayout.LayoutParams xLp = new LinearLayout.LayoutParams(dp(60), dp(60));
        xLp.setMargins(0, 0, dp(14), dp(28));
        actions.addView(btnX, xLp);
        TextView btnZ = makeKeyButton("Z", KeyEvent.KEYCODE_Z, 64, 64);
        actions.addView(btnZ, new LinearLayout.LayoutParams(dp(64), dp(64)));

        FrameLayout.LayoutParams actLp = new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.BOTTOM | Gravity.END
        );
        actLp.setMargins(0, 0, dp(22), dp(24));
        pad.addView(actions, actLp);

        root.addView(pad, new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
        ));

        // Thanh mini tren giua: An/Hien phim & Thoat
        LinearLayout topBar = new LinearLayout(this);
        topBar.setOrientation(LinearLayout.HORIZONTAL);

        TextView toggleBtn = makeBarButton("ẨN PHÍM");
        toggleBtn.setOnClickListener(v -> {
            mGamepadVisible = !mGamepadVisible;
            if (mGamepadContainer != null) {
                mGamepadContainer.setVisibility(mGamepadVisible ? View.VISIBLE : View.GONE);
            }
            toggleBtn.setText(mGamepadVisible ? "ẨN PHÍM" : "HIỆN PHÍM");
        });
        LinearLayout.LayoutParams tbLp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
        );
        tbLp.setMargins(0, 0, dp(8), 0);
        topBar.addView(toggleBtn, tbLp);

        TextView exitBtn = makeBarButton("THOÁT");
        exitBtn.setOnClickListener(v -> confirmQuit());
        topBar.addView(exitBtn);

        FrameLayout.LayoutParams topLp = new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.TOP | Gravity.CENTER_HORIZONTAL
        );
        topLp.setMargins(0, dp(8), 0, 0);
        root.addView(topBar, topLp);

        addContentView(root, new ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
        ));
    }

    @SuppressLint("ClickableViewAccessibility")
    private TextView makeKeyButton(String label, final int keyCode, int wDp, int hDp) {
        TextView btn = new TextView(this);
        btn.setText(label);
        btn.setTextColor(Color.WHITE);
        btn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        btn.setGravity(Gravity.CENTER);
        btn.setLayoutParams(new LinearLayout.LayoutParams(dp(wDp), dp(hDp)));

        final GradientDrawable normal = new GradientDrawable();
        normal.setShape(GradientDrawable.OVAL);
        normal.setColor(0x55000000);
        normal.setStroke(dp(1), 0xAAFFFFFF);

        final GradientDrawable pressed = new GradientDrawable();
        pressed.setShape(GradientDrawable.OVAL);
        pressed.setColor(0x993B82F6);
        pressed.setStroke(dp(1), 0xFFFFFFFF);

        btn.setBackground(normal);
        btn.setOnTouchListener((v, event) -> {
            int action = event.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN) {
                v.setBackground(pressed);
                try { SDLActivity.onNativeKeyDown(keyCode); } catch (Throwable ignored) {}
                return true;
            } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                v.setBackground(normal);
                try { SDLActivity.onNativeKeyUp(keyCode); } catch (Throwable ignored) {}
                return true;
            }
            return false;
        });
        return btn;
    }

    private TextView makeBarButton(String label) {
        TextView btn = new TextView(this);
        btn.setText(label);
        btn.setTextColor(Color.WHITE);
        btn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        btn.setPadding(dp(10), dp(5), dp(10), dp(5));
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(14));
        bg.setColor(0x66000000);
        bg.setStroke(dp(1), 0x66FFFFFF);
        btn.setBackground(bg);
        return btn;
    }

    private int dp(int val) {
        return Math.round(TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP, val, getResources().getDisplayMetrics()
        ));
    }

    private void confirmQuit() {
        new AlertDialog.Builder(this)
            .setTitle("Thoát game")
            .setMessage("Thoát " + mGameTitle + "?")
            .setPositiveButton("Thoát", (d, w) -> {
                try { SDLActivity.nativeSendQuit(); } catch (Throwable ignored) {}
                finish();
            })
            .setNegativeButton("Tiếp tục", null)
            .show();
    }

    @Override
    @SuppressWarnings("deprecation")
    public void onBackPressed() {
        confirmQuit();
    }

    @Override
    protected void onResume() {
        super.onResume();
        applyImmersive();
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) applyImmersive();
    }

    @Override
    protected void onDestroy() {
        boolean exiting = isFinishing();
        if (sInstance == this) sInstance = null;
        super.onDestroy();
        // Ruby khong khoi tao lai duoc trong cung 1 process -> tat rieng process :rgss
        if (exiting && !mEarlyError) {
            android.os.Process.killProcess(android.os.Process.myPid());
        }
    }

    @SuppressWarnings("deprecation")
    private void applyImmersive() {
        getWindow().getDecorView().setSystemUiVisibility(
            View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                | View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_FULLSCREEN
        );
    }

    // --- Logging crash giong VnOnsActivity.kt ---
    private File logFile() {
        File base = getExternalFilesDir(null);
        if (base == null) base = getFilesDir();
        base.mkdirs();
        return new File(base, "rgss_last_launch.log");
    }

    private void writeLaunchReport(boolean gameDirOk) {
        String ts = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US).format(new Date());
        boolean isDebuggable = (getApplicationInfo().flags & ApplicationInfo.FLAG_DEBUGGABLE) != 0;
        StringBuilder sb = new StringBuilder();
        sb.append("=== Hina RGSS Launch Report (").append(ts).append(") ===\n");
        sb.append("sdk=").append(Build.VERSION.SDK_INT)
            .append(" debuggable=").append(isDebuggable)
            .append(" pid=").append(android.os.Process.myPid()).append("\n");
        sb.append("gamePath=").append(GAME_PATH)
            .append(" ok=").append(gameDirOk)
            .append(" conf=").append(CONFIG_PATH).append("\n");
        sb.append("lastExit=").append(dumpExitSummary()).append("\n");
        sb.append("--- Logcat (own UID, main+crash) ---\n");
        sb.append(dumpOwnLogcat()).append("\n");
        try (FileOutputStream out = new FileOutputStream(logFile(), false)) {
            out.write(sb.toString().getBytes(StandardCharsets.UTF_8));
            out.getFD().sync();
        } catch (Throwable ignored) {}
    }

    private void appendLog(String line) {
        String ts = new SimpleDateFormat("HH:mm:ss.SSS", Locale.US).format(new Date());
        String msg = "[" + ts + "] " + line + "\n";
        Log.e(TAG, msg.trim());
        try (FileOutputStream out = new FileOutputStream(logFile(), true)) {
            out.write(msg.getBytes(StandardCharsets.UTF_8));
            out.getFD().sync();
        } catch (Throwable ignored) {}
    }

    private void installCrashLogger() {
        final Thread.UncaughtExceptionHandler prev = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((thread, throwable) -> {
            StringWriter sw = new StringWriter();
            throwable.printStackTrace(new PrintWriter(sw));
            appendLog("UNCAUGHT " + thread.getName() + ":\n" + sw);
            if (prev != null) prev.uncaughtException(thread, throwable);
        });
    }

    private String dumpExitSummary() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return "exit=unsupported";
        try {
            ActivityManager am = (ActivityManager) getSystemService(Context.ACTIVITY_SERVICE);
            if (am == null) return "exit=no_am";
            List<ApplicationExitInfo> list = am.getHistoricalProcessExitReasons(getPackageName(), 0, 10);
            ApplicationExitInfo hit = null;
            for (ApplicationExitInfo info : list) {
                if (info.getProcessName().endsWith(":rgss")) {
                    hit = info;
                    break;
                }
            }
            if (hit == null) return "exit=none";
            String ts = new SimpleDateFormat("HH:mm:ss.SSS", Locale.US).format(new Date(hit.getTimestamp()));
            String reason;
            switch (hit.getReason()) {
                case ApplicationExitInfo.REASON_CRASH_NATIVE: reason = "CRASH_NATIVE"; break;
                case ApplicationExitInfo.REASON_CRASH: reason = "CRASH_JAVA"; break;
                case ApplicationExitInfo.REASON_SIGNALED: reason = "SIGNALED"; break;
                case ApplicationExitInfo.REASON_EXIT_SELF: reason = "EXIT_SELF"; break;
                case ApplicationExitInfo.REASON_ANR: reason = "ANR"; break;
                default: reason = "REASON_" + hit.getReason(); break;
            }
            return "[" + ts + "] pid=" + hit.getPid() + " reason=" + reason
                + " status=" + hit.getStatus() + " desc=" + hit.getDescription();
        } catch (Throwable t) {
            return "exit=err(" + t.getMessage() + ")";
        }
    }

    private String dumpOwnLogcat() {
        try {
            java.lang.Process proc = new ProcessBuilder(
                "logcat", "-d", "-v", "time", "-b", "main", "-b", "crash", "-t", "1500"
            ).redirectErrorStream(true).start();
            StringBuilder raw = new StringBuilder();
            try (BufferedReader br = new BufferedReader(new InputStreamReader(proc.getInputStream(), StandardCharsets.UTF_8))) {
                String l;
                while ((l = br.readLine()) != null) {
                    raw.append(l).append('\n');
                }
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                if (!proc.waitFor(2, TimeUnit.SECONDS)) proc.destroyForcibly();
            } else {
                proc.waitFor();
            }
            Pattern keep = Pattern.compile(
                "(?i)(JNI DETECTED|Abort|Fatal|SIGSEGV|SIGABRT|signal |backtrace|#[0-9]{2} pc|SDL|mkxp|ruby|rgss|openal|AndroidRuntime|Exception|Error|dlopen|dlsym|NoSuch|ClassNotFound|FindClass|EGL|OpenGL|Audio)"
            );
            Pattern skip = Pattern.compile("I/HinaRGSS");
            String[] all = raw.toString().split("\n");
            List<String> kept = new ArrayList<>();
            for (String line : all) {
                if (keep.matcher(line).find() && !skip.matcher(line).find()) {
                    kept.add(line);
                }
            }
            if (kept.isEmpty()) return "(empty, rawLen=" + raw.length() + ")";
            int start = Math.max(0, kept.size() - 120);
            StringBuilder out = new StringBuilder();
            for (int i = start; i < kept.size(); i++) {
                out.append(kept.get(i)).append('\n');
            }
            return out.toString();
        } catch (Throwable t) {
            return "(logcat error: " + t.getClass().getSimpleName() + ": " + t.getMessage() + ")";
        }
    }

    // ---------------------------------------------------------------------
    // Static methods & native declaration khop chinh xac voi libmkxp-z.so
    // ---------------------------------------------------------------------
    public static native void nativeRequestQuit();

    @SuppressWarnings("unused")
    public void reportFps(final String fps) {
        // De trong hoac bo sung TextView FPS sau
    }

    @SuppressWarnings("unused")
    private static String getSystemLanguage() {
        return Locale.getDefault().toString();
    }

    @SuppressWarnings("unused")
    public static String getUserName() {
        return "Player";
    }

    @SuppressWarnings("unused")
    public static byte[] bridge(String cmd, byte[] arg) {
        return new byte[0];
    }

    @SuppressWarnings("unused")
    private static boolean hasVibrator() {
        Context ctx = sInstance != null ? sInstance : getContext();
        if (ctx == null) return false;
        Vibrator vib = (Vibrator) ctx.getSystemService(Context.VIBRATOR_SERVICE);
        return vib != null && vib.hasVibrator();
    }

    @SuppressWarnings({"unused", "deprecation"})
    public static void vibrate(int duration) {
        Context ctx = sInstance != null ? sInstance : getContext();
        if (ctx == null) return;
        Vibrator vib = (Vibrator) ctx.getSystemService(Context.VIBRATOR_SERVICE);
        if (vib == null) return;
        if (Build.VERSION.SDK_INT >= 26) {
            vib.vibrate(VibrationEffect.createOneShot(duration, VibrationEffect.DEFAULT_AMPLITUDE));
        } else {
            vib.vibrate(duration);
        }
    }

    @SuppressWarnings("unused")
    private static void vibrateStop() {
        Context ctx = sInstance != null ? sInstance : getContext();
        if (ctx == null) return;
        Vibrator vib = (Vibrator) ctx.getSystemService(Context.VIBRATOR_SERVICE);
        if (vib != null) vib.cancel();
    }

    @SuppressWarnings("unused")
    private static boolean inMultiWindow(Activity activity) {
        return Build.VERSION.SDK_INT >= 24 && activity != null && activity.isInMultiWindowMode();
    }

    public static String gamePath() {
        return GAME_PATH;
    }
}
