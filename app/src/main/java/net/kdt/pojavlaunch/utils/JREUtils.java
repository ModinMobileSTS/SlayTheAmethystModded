/*
 * Derived from PojavLauncher project sources.
 * Source: https://github.com/AngelAuraMC/Amethyst-Android (branch: v3_openjdk)
 * License: LGPL-3.0
 * Modifications: adapted for the SlayTheAmethystModded Android integration.
 */

package net.kdt.pojavlaunch.utils;

import android.app.Activity;
import android.app.ActivityManager;
import android.content.Context;
import android.content.pm.ConfigurationInfo;
import android.system.ErrnoException;
import android.system.Os;
import android.util.Log;

import io.stamethyst.backend.render.RendererDecision;
import io.stamethyst.config.LauncherConfig;
import io.stamethyst.config.RuntimePaths;
import io.stamethyst.backend.render.RendererBackend;
import io.stamethyst.ui.preferences.LauncherPreferences;

import java.io.File;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;

public final class JREUtils {
    private static final String TAG = "STS-JRE";

    public static String LD_LIBRARY_PATH;
    public static String jvmLibraryPath;
    private static String runtimeLibDir;
    private static RendererBackend currentRendererBackend;

    private JREUtils() {
    }

    public static ArrayList<File> locateLibs(File path) {
        ArrayList<File> output = new ArrayList<>();
        File[] list = path.listFiles();
        if (list == null) {
            return output;
        }
        for (File file : list) {
            if (file.isFile() && file.getName().endsWith(".so")) {
                output.add(file);
            } else if (file.isDirectory()) {
                output.addAll(locateLibs(file));
            }
        }
        return output;
    }

    public static String findInLdLibPath(String libName) {
        String ldPath = safeGetEnv("LD_LIBRARY_PATH");
        if (ldPath == null || ldPath.isEmpty()) {
            return libName;
        }
        for (String path : ldPath.split(":")) {
            File candidate = new File(path, libName);
            if (candidate.isFile()) {
                return candidate.getAbsolutePath();
            }
        }
        return libName;
    }

    public static void relocateLibPath(String nativeLibDir, String javaHome) {
        relocateLibPath(nativeLibDir, javaHome, null);
    }

    public static void relocateLibPath(String nativeLibDir, String javaHome, String[] extraLibDirs) {
        runtimeLibDir = findRuntimeLibDir(javaHome);
        ArrayList<String> pathEntries = new ArrayList<>();
        appendUniquePathEntry(pathEntries, javaHome + "/" + runtimeLibDir + "/jli");
        appendUniquePathEntry(pathEntries, javaHome + "/" + runtimeLibDir);
        if (is64BitRuntimeLibDir(runtimeLibDir)) {
            appendUniquePathEntry(pathEntries, "/system/lib64");
            appendUniquePathEntry(pathEntries, "/vendor/lib64");
            appendUniquePathEntry(pathEntries, "/vendor/lib64/hw");
        } else {
            appendUniquePathEntry(pathEntries, "/system/lib");
            appendUniquePathEntry(pathEntries, "/vendor/lib");
            appendUniquePathEntry(pathEntries, "/vendor/lib/hw");
        }
        // Keep APK libraries ahead of optional resource-pack, patch, and market libraries.
        // Core LWJGL binaries must be resolved from the same APK generation as their Java
        // classes; GDX explicitly loads its external runtime libraries when needed.
        appendUniquePathEntry(pathEntries, nativeLibDir);
        if (extraLibDirs != null) {
            for (String extraLibDir : extraLibDirs) {
                appendUniquePathEntry(pathEntries, extraLibDir);
            }
        }
        LD_LIBRARY_PATH = joinPathEntries(pathEntries);

        try {
            Os.setenv("LD_LIBRARY_PATH", LD_LIBRARY_PATH, true);
        } catch (ErrnoException e) {
            throw new RuntimeException(e);
        }
    }

    private static void appendUniquePathEntry(ArrayList<String> entries, String path) {
        if (path == null || path.isEmpty() || entries.contains(path)) {
            return;
        }
        entries.add(path);
    }

    private static String joinPathEntries(ArrayList<String> entries) {
        StringBuilder builder = new StringBuilder();
        for (int i = 0; i < entries.size(); i++) {
            if (i > 0) {
                builder.append(":");
            }
            builder.append(entries.get(i));
        }
        return builder.toString();
    }

    public static void setJavaEnvironment(
            Context context,
            String javaHome,
            int windowWidth,
            int windowHeight,
            RendererDecision rendererDecision
    ) {
        Map<String, String> env = new LinkedHashMap<>();
        env.put("POJAV_NATIVEDIR", context.getApplicationInfo().nativeLibraryDir);
        env.put("JAVA_HOME", javaHome);
        env.put("HOME", RuntimePaths.stsHome(context).getAbsolutePath());
        env.put("SteamAppId", Integer.toString(RuntimePaths.STEAM_STS_APP_ID));
        env.put("SteamGameId", Integer.toString(RuntimePaths.STEAM_STS_APP_ID));
        env.put("TMPDIR", context.getCacheDir().getAbsolutePath());
        env.put("LD_LIBRARY_PATH", LD_LIBRARY_PATH);
        env.put("PATH", javaHome + "/bin:" + safeGetEnv("PATH"));
        env.put("FORCE_VSYNC", "false");
        env.put("LIBGL_VSYNC", "0");
        env.put("LIBGL_SHADERNOGLES", "1");
        env.put("LIBGL_NOHIGHP", "1");
        boolean performanceDeepDiagnostics =
                LauncherConfig.INSTANCE.isGamePerformanceDeepDiagnosticsEnabled(context);
        if (performanceDeepDiagnostics) {
            env.put("AMETHYST_GDX_SWAP_PROFILER", "1");
            env.put("AMETHYST_GDX_SWAP_PROFILER_SLOW_MS", "16");
        }
        Log.i(
                TAG,
                "Java env performance gates " +
                        "overlay=" + LauncherConfig.INSTANCE.isGamePerformanceOverlayEnabled(context) +
                        ", deepDiagnostics=" + performanceDeepDiagnostics +
                        ", swapProfiler=" + (performanceDeepDiagnostics ? "1" : "0")
        );
        env.put("AWTSTUB_WIDTH", Integer.toString(Math.max(1, windowWidth)));
        env.put("AWTSTUB_HEIGHT", Integer.toString(Math.max(1, windowHeight)));
        env.put("MESA_GLSL_CACHE_DIR", context.getCacheDir().getAbsolutePath());

        clearEnv("POJAVEXEC_EGL");
        clearEnv("MESA_LOADER_DRIVER_OVERRIDE");
        clearEnv("MESA_GL_VERSION_OVERRIDE");
        clearEnv("MESA_GLSL_VERSION_OVERRIDE");
        clearEnv("LIBGL_EGL");
        clearEnv("LIBGL_GLES");
        clearEnv("GALLIUM_DRIVER");
        clearEnv("MESA_ANDROID_NO_KMS_SWRAST");
        clearEnv("POJAV_RENDERER");
        clearEnv("MG_PLUGIN_STATUS");
        clearEnv("MG_DIR_PATH");
        clearEnv("FD_DEV_FEATURES");
        clearEnv("POJAV_EMUI_ITERATOR_MITIGATE");

        RendererBackend effectiveBackend = rendererDecision.getEffectiveBackend();
        currentRendererBackend = effectiveBackend;
        env.put("AMETHYST_RENDERER", effectiveBackend.rendererId());
        if (rendererDecision.getEnableEmuiIteratorMitigation()) {
            env.put("POJAV_EMUI_ITERATOR_MITIGATE", "1");
        }

        switch (effectiveBackend) {
            case OPENGL_ES_MOBILEGLUES:
                File mobileGluesDir = new File(context.getFilesDir(), "MobileGlues");
                if (!mobileGluesDir.isDirectory()) {
                    // Best effort only; MobileGlues can still initialize without preexisting cache dir.
                    //noinspection ResultOfMethodCallIgnored
                    mobileGluesDir.mkdirs();
                }
                env.put("MG_DIR_PATH", mobileGluesDir.getAbsolutePath());
                env.put("POJAVEXEC_EGL", "libmobileglues.so");
                env.put("LIBGL_ES", supportsGles3(context) ? "3" : "2");
                break;
            case OPENGL_ES2_NATIVE:
                env.put("LIBGL_ES", supportsGles3(context) ? "3" : "2");
                break;
            case OPENGL_ES2_GL4ES:
                env.put("LIBGL_ES", "2");
                break;
            case OPENGL_ES3_DESKTOPGL_ZINK_KOPPER:
                env.put("POJAVEXEC_EGL", "libEGL_mesa.so");
                env.put("MESA_LOADER_DRIVER_OVERRIDE", "zink");
                env.put("MESA_GL_VERSION_OVERRIDE", "4.6COMPAT");
                env.put("MESA_GLSL_VERSION_OVERRIDE", "460");
                env.put("LIBGL_ES", "3");
                if (rendererDecision.getEnableUbwcHint()) {
                    env.put("FD_DEV_FEATURES", "enable_tp_ubwc_flag_hint=1");
                }
                break;
            case VULKAN_ZINK:
                env.put("MESA_LOADER_DRIVER_OVERRIDE", "zink");
                env.put("MESA_GL_VERSION_OVERRIDE", "4.6COMPAT");
                env.put("MESA_GLSL_VERSION_OVERRIDE", "460");
                env.put("LIBGL_ES", "3");
                break;
        }

        for (Map.Entry<String, String> entry : env.entrySet()) {
            try {
                Os.setenv(entry.getKey(), entry.getValue(), true);
            } catch (Throwable ignored) {}
        }

        File serverFile = new File(javaHome + "/" + runtimeLibDir + "/server/libjvm.so");
        jvmLibraryPath = javaHome + "/" + runtimeLibDir + "/" + (serverFile.exists() ? "server" : "client");
        String completeLdLibraryPath = jvmLibraryPath + ":" + LD_LIBRARY_PATH;
        try {
            Os.setenv("LD_LIBRARY_PATH", completeLdLibraryPath, true);
        } catch (Throwable ignored) {
        }
        setLdLibraryPath(completeLdLibraryPath);
    }

    private static void clearEnv(String key) {
        try {
            Os.unsetenv(key);
        } catch (Throwable ignored) {
        }
    }

    public static void initJavaRuntime(String javaHome) {
        dlopenResolved(javaHome, "libjli.so");
        dlopenResolved(javaHome, "libjsig.so");
        dlopenResolved(javaHome, "libjvm.so");
        dlopenResolved(javaHome, "libverify.so");
        dlopenResolved(javaHome, "libjava.so");
        dlopenResolved(javaHome, "libtinyiconv.so");
        dlopenResolved(javaHome, "libinstrument.so");
        dlopenResolved(javaHome, "libnet.so");
        dlopenResolved(javaHome, "libnio.so");
        dlopenResolved(javaHome, "libawt.so");
        dlopenResolved(javaHome, "libawt_headless.so");
        dlopenResolved(javaHome, "libfreetype.so");
        dlopenResolved(javaHome, "libfontmanager.so");
        loadGraphicsLibrary();
        dlopen(findInLdLibPath("libopenal.so"));
    }

    public static void initJavaRuntime(Context context, String javaHome) {
        initJavaRuntime(javaHome);
        if (context != null && LauncherPreferences.isPreloadAllJreLibrariesEnabled(context)) {
            preloadAllRuntimeLibraries(javaHome);
        }
    }

    private static void preloadAllRuntimeLibraries(String javaHome) {
        File runtimeRoot = new File(javaHome, runtimeLibDir);
        for (File file : locateLibs(runtimeRoot)) {
            dlopen(file.getAbsolutePath());
        }
    }

    private static void loadGraphicsLibrary() {
        if (currentRendererBackend == null) {
            return;
        }
        for (String libName : getRendererLibraryLoadOrder(currentRendererBackend)) {
            if (libName == null || libName.isEmpty()) {
                continue;
            }
            if (dlopen(libName)) {
                continue;
            }
            String resolved = findInLdLibPath(libName);
            if (!resolved.equals(libName)) {
                dlopen(resolved);
            }
        }
    }

    private static boolean dlopenResolved(String javaHome, String libName) {
        String resolved = resolveRuntimeLibraryPath(javaHome, libName);
        if (resolved != null && dlopen(resolved)) {
            return true;
        }
        if (jvmLibraryPath != null) {
            File candidate = new File(jvmLibraryPath, libName);
            if (candidate.isFile() && dlopen(candidate.getAbsolutePath())) {
                return true;
            }
        }
        if (dlopen(libName)) {
            return true;
        }
        Log.w(TAG, "Failed to preload JRE library: " + libName + " resolved=" + resolved);
        return false;
    }

    private static String resolveRuntimeLibraryPath(String javaHome, String libName) {
        if (javaHome != null && runtimeLibDir != null) {
            String[] relativeCandidates = {
                    runtimeLibDir + "/jli/" + libName,
                    runtimeLibDir + "/server/" + libName,
                    runtimeLibDir + "/client/" + libName,
                    runtimeLibDir + "/" + libName
            };
            for (String relativeCandidate : relativeCandidates) {
                File candidate = new File(javaHome, relativeCandidate);
                if (candidate.isFile()) {
                    return candidate.getAbsolutePath();
                }
            }
        }
        String resolved = findInLdLibPath(libName);
        return resolved.equals(libName) ? null : resolved;
    }

    private static String[] getRendererLibraryLoadOrder(RendererBackend backend) {
        switch (backend) {
            case OPENGL_ES_MOBILEGLUES:
                return new String[] {"libmobileglues.so"};
            case OPENGL_ES2_NATIVE:
                return new String[] {"libGLESv2.so", "libEGL.so"};
            case OPENGL_ES2_GL4ES:
                return new String[] {"libgl4es_114.so"};
            case OPENGL_ES3_DESKTOPGL_ZINK_KOPPER:
                return new String[] {
                        "libc++_shared.so",
                        "libcutils.so",
                        "libglapi.so",
                        "libzink_dri.so",
                        "libEGL_mesa.so",
                        "libglxshim.so"
                };
            case VULKAN_ZINK:
                return new String[] {
                        "libc++_shared.so",
                        "libglapi.so",
                        "libzink_dri.so",
                        "libOSMesa.so"
                };
            default:
                return new String[0];
        }
    }

    private static String findRuntimeLibDir(String javaHome) {
        String[] candidates = {
                "lib/aarch64",
                "lib/arm64",
                "lib"
        };
        for (String candidate : candidates) {
            File dir = new File(javaHome, candidate);
            if (dir.isDirectory()) {
                File server = new File(dir, "server/libjvm.so");
                File client = new File(dir, "client/libjvm.so");
                if (server.exists() || client.exists()) {
                    return candidate;
                }
            }
        }
        throw new IllegalStateException("Could not find runtime lib directory in " + javaHome);
    }

    private static boolean is64BitRuntimeLibDir(String runtimeDir) {
        if (runtimeDir == null) {
            return false;
        }
        return runtimeDir.contains("aarch64") || runtimeDir.contains("arm64") || runtimeDir.contains("x86_64");
    }

    private static String safeGetEnv(String key) {
        try {
            String value = Os.getenv(key);
            return value == null ? "" : value;
        } catch (Throwable t) {
            return "";
        }
    }

    private static boolean supportsGles3(Context context) {
        try {
            ActivityManager activityManager = (ActivityManager) context.getSystemService(Context.ACTIVITY_SERVICE);
            if (activityManager == null) {
                return false;
            }
            ConfigurationInfo info = activityManager.getDeviceConfigurationInfo();
            if (info == null) {
                return false;
            }
            return info.reqGlEsVersion >= 0x00030000;
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static native int chdir(String path);

    public static native boolean dlopen(String libPath);

    public static native void setLdLibraryPath(String ldLibraryPath);

    public static native void setupBridgeWindow(Object surface);

    public static native void releaseBridgeWindow();

    public static native boolean initializeSwappyFramePacing(Activity activity, float targetFps);

    public static native void destroySwappyFramePacing();

    public static native void initializeHooks();

    public static native void setupExitMethod(Context context);

    public static native boolean redirectStdioToFile(String filePath, boolean append);

    public static native int[] renderAWTScreenFrame();

    static {
        System.loadLibrary("exithook");
        System.loadLibrary("pojavexec");
        System.loadLibrary("pojavexec_awt");
    }
}
