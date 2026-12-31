package com.hatkid.mkxpz;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.ActivityManager;
import android.app.ApplicationExitInfo;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.os.Build;
import android.os.Bundle;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.util.Log;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.Toast;

import com.hinalauncher.indie2d.IndieHudController;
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
    private IndieHudController mHud;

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
            "rgssal",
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

    // --- HUD phim ao (IndieHudController) ---
    private void setupBasicOverlay() {
        FrameLayout root = new FrameLayout(this);
        addContentView(root, new ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
        ));
        String gameKey = new File(GAME_PATH).getName();
        mHud = new IndieHudController(this, root, gameKey, mGameTitle, new IndieHudController.Host() {
            @Override
            public void onSendKey(int keyCode, boolean down) {
                try {
                    if (down) SDLActivity.onNativeKeyDown(keyCode);
                    else SDLActivity.onNativeKeyUp(keyCode);
                } catch (Throwable ignored) {}
            }

            @Override
            public void onExitConfirmed() {
                try { SDLActivity.nativeSendQuit(); } catch (Throwable ignored) {}
                finish();
            }

            @Override
            public void onApplyImmersive() {
                applyImmersive();
            }
        });
    }

    @Override
    @SuppressWarnings("deprecation")
    public void onBackPressed() {
        if (mHud != null) mHud.openExitConfirm();
        else finish();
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
    protected void onPause() {
        if (mHud != null) mHud.pauseAutomation();
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        boolean exiting = isFinishing();
        if (mHud != null) {
            mHud.release();
            mHud = null;
        }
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
