package cod.config;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.Properties;

/**
 * Machine-specific settings, so no machine path is written into the source.
 *
 * Lookup order for a key such as {@code storage.root}:
 *   1. system property  -Dcoderive.storage.root=...
 *   2. environment      CODERIVE_STORAGE_ROOT=...
 *   3. properties file  coderive.properties (path from -Dcoderive.config, then
 *                       CODERIVE_CONFIG, then ./coderive.properties)
 *
 * Keys:
 *   storage.root  base directory for test data (Android: /storage/emulated/0)
 *   project.root  source root of the project opened by ProjectOverview
 *   demo.root     the demo folder; the tests use it as their working directory
 *   test.output   file where NumericTest writes its results (optional)
 */
public final class CoderiveConfig {

    private static Properties fileProps;
    private static boolean fileLoaded;

    private CoderiveConfig() {}

    private static Boolean optimizerOn;

    /**
     * Whether loop reductions (closed-form sums, sequence and conditional formulas) may be used.
     * Setting {@code optimize=false} (also off, 0, no) makes every pattern extractor decline, so loops run as
     * plain loops in both modes. That is what the differential check compares against. Default: on.
     */
    public static synchronized boolean optimizerEnabled() {
        if (optimizerOn == null) {
            String v = get("optimize");
            boolean off = v != null && ("false".equalsIgnoreCase(v) || "off".equalsIgnoreCase(v)
                    || "0".equals(v) || "no".equalsIgnoreCase(v));
            optimizerOn = off ? Boolean.FALSE : Boolean.TRUE;
        }
        return optimizerOn.booleanValue();
    }

    /** The value for key, or null when it is not set anywhere. */
    public static synchronized String get(String key) {
        String prop = System.getProperty("coderive." + key);
        if (isSet(prop)) return prop.trim();

        String env = System.getenv(toEnvName(key));
        if (isSet(env)) return env.trim();

        loadFileOnce();
        if (fileProps != null) {
            String fromFile = fileProps.getProperty(key);
            if (isSet(fromFile)) return fromFile.trim();
        }
        return null;
    }

    /**
     * The value for key. Order: -D, environment, properties file, then an automatic
     * guess for known keys. Fails with a message only when nothing can be found.
     */
    public static String require(String key) {
        String value = get(key);
        if (value == null) value = autoDetect(key);
        if (value == null) {
            throw new IllegalStateException(
                "Setting '" + key + "' is not set. Provide it as -Dcoderive." + key + "=..., "
                + "the environment variable " + toEnvName(key) + ", "
                + "or a line '" + key + "=...' in coderive.properties.");
        }
        return value;
    }

    /** Best-effort guess for settings that have an obvious location; null if none. */
    private static String autoDetect(String key) {
        if ("storage.root".equals(key)) {
            String[] candidates = { "/storage/emulated/0", "/sdcard" };
            for (int i = 0; i < candidates.length; i++) {
                if (new File(candidates[i]).isDirectory()) return candidates[i];
            }
            String home = System.getProperty("user.home");
            return isSet(home) ? home : System.getProperty("user.dir");
        }
        if ("demo.root".equals(key)) {
            // Android layout used by JavaNIDE.
            String storage = autoDetect("storage.root");
            File android = new File(storage, "JavaNIDE/Programming-Language/Coderive/demo");
            if (android.isDirectory()) return android.getPath();
            // Otherwise walk up from the working directory looking for <dir>/demo/src/main.
            File dir = new File(System.getProperty("user.dir", ".")).getAbsoluteFile();
            while (dir != null) {
                File d = new File(dir, "demo/src/main");
                if (d.isDirectory()) return new File(dir, "demo").getPath();
                dir = dir.getParentFile();
            }
            return android.getPath();
        }
        if ("project.root".equals(key)) {
            // Walk up from the working directory looking for <dir>/app/src/main or <dir>/src/main.
            File dir = new File(System.getProperty("user.dir", ".")).getAbsoluteFile();
            while (dir != null) {
                File a = new File(dir, "app/src/main");
                if (a.isDirectory()) return a.getPath();
                File b = new File(dir, "src/main");
                if (b.isDirectory()) return b.getPath();
                dir = dir.getParentFile();
            }
            // Android default location used by JavaNIDE.
            String storage = autoDetect("storage.root");
            File c = new File(storage, "JavaNIDE/Programming-Language/Coderive/app/src/main");
            if (c.isDirectory()) return c.getPath();
        }
        return null;
    }

    /** The value for key, or defaultValue when it is not set. */
    public static String get(String key, String defaultValue) {
        String value = get(key);
        return value != null ? value : defaultValue;
    }

    static String toEnvName(String key) {
        return "CODERIVE_" + key.replace('.', '_').toUpperCase();
    }

    private static boolean isSet(String s) {
        return s != null && !s.trim().isEmpty();
    }

    private static void loadFileOnce() {
        if (fileLoaded) return;
        fileLoaded = true;
        File file = configFile();
        if (file == null || !file.isFile()) return;
        InputStream in = null;
        try {
            in = new FileInputStream(file);
            Properties p = new Properties();
            p.load(in);
            fileProps = p;
        } catch (IOException e) {
            throw new IllegalStateException("Cannot read " + file.getPath() + ": " + e.getMessage(), e);
        } finally {
            if (in != null) {
                try { in.close(); } catch (IOException ignored) { }
            }
        }
    }

    private static File configFile() {
        String prop = System.getProperty("coderive.config");
        if (isSet(prop)) return new File(prop.trim());
        String env = System.getenv("CODERIVE_CONFIG");
        if (isSet(env)) return new File(env.trim());
        return new File("coderive.properties");
    }
}
