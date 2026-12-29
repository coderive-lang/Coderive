package cod.umgr;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

/**
 * SHA-1 hash computation for source files.
 * Java 7 compatible, no external dependencies.
 */
public final class SourceHash {
    
    private static final char[] HEX_CHARS = "0123456789abcdef".toCharArray();
    private static final int BUFFER_SIZE = 8192;
    
    private SourceHash() {}

    /**
     * Digest of the compiler and VM bytecode. Folded into every source hash so that
     * cached artifacts are rebuilt whenever the toolchain changes, not only when the
     * source changes. Falls back to a fixed marker when the classes are not resources.
     */
    private static byte[] toolchainFingerprint() {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-1");
            // The safety checker and purity analysis shape what the compiler stores, so they count too.
            // Nested classes are separate files and must be listed themselves.
            String[] classes = { "cod/compiler/Compiler.class", "cod/vm/Executor.class",
                    "cod/pattern/FormulaSafety.class", "cod/pattern/FormulaSafety$Check.class",
                    "cod/pattern/FormulaSafety$Env.class", "cod/compiler/pattern/Purity.class",
                    "cod/compiler/pattern/Purity$Check.class" };
            ClassLoader loader = SourceHash.class.getClassLoader();
            for (int c = 0; c < classes.length; c++) {
                java.io.InputStream in = loader == null ? null : loader.getResourceAsStream(classes[c]);
                if (in == null) {
                    md.update("missing:".getBytes("UTF-8"));
                    md.update(classes[c].getBytes("UTF-8"));
                    continue;
                }
                try {
                    byte[] buf = new byte[BUFFER_SIZE];
                    int n;
                    while ((n = in.read(buf)) != -1) md.update(buf, 0, n);
                } finally {
                    in.close();
                }
            }
            return md.digest();
        } catch (IOException e) {
            return new byte[0];
        } catch (NoSuchAlgorithmException e) {
            return new byte[0];
        }
    }

    /** Hex identity of the current compiler and VM bytecode. Stamped into every index. */
    public static synchronized String toolchainId() {
        StringBuilder sb = new StringBuilder();
        for (byte b : fingerprint()) sb.append(String.format("%02x", b & 0xff));
        return sb.toString();
    }

    private static byte[] fingerprintCache;

    private static synchronized byte[] fingerprint() {
        if (fingerprintCache == null) fingerprintCache = toolchainFingerprint();
        return fingerprintCache;
    }
    
    public static String compute(File file) throws IOException {
        if (file == null || !file.exists()) {
            return null;
        }
        
        MessageDigest md;
        try {
            md = MessageDigest.getInstance("SHA-1");
        } catch (NoSuchAlgorithmException e) {
            throw new IOException("SHA-1 algorithm not available", e);
        }
        md.update(fingerprint());
        
        FileInputStream fis = null;
        try {
            fis = new FileInputStream(file);
            byte[] buffer = new byte[BUFFER_SIZE];
            int bytesRead;
            while ((bytesRead = fis.read(buffer)) != -1) {
                md.update(buffer, 0, bytesRead);
            }
            return toHexString(md.digest());
        } finally {
            if (fis != null) {
                try { fis.close(); } catch (IOException ignored) {}
            }
        }
    }
    
    private static String toHexString(byte[] bytes) {
        char[] hex = new char[bytes.length * 2];
        for (int i = 0; i < bytes.length; i++) {
            int v = bytes[i] & 0xFF;
            hex[i * 2] = HEX_CHARS[v >>> 4];
            hex[i * 2 + 1] = HEX_CHARS[v & 0x0F];
        }
        return new String(hex);
    }
}