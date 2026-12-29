package cod.umgr.codec;

import java.io.DataInput;
import java.io.DataOutput;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Shared string serialization utilities.
 *
 * Note on "scrambling": {@link #xorScramble(byte[], long)} applies a cheap
 * XOR mask derived from the payload hash. Because the hash is written into
 * the stream right next to the payload, the key is trivially recoverable —
 * this is NOT encryption, and is NOT claimed to be. Its purpose is to make
 * the byte layout hostile to naive `grep`-style scanning of the artifact
 * file. If real secrecy is needed, use a proper cipher outside this class.
 *
 * Java 7 compatible.
 */
public final class StringCodec {
    
    private static final int MAX_STRING_BYTES = 4 * 1024 * 1024;
    private static final int STRING_CACHE_LIMIT = 512;
    private static final int HASH_MASK_BYTES = 8;
    private static final long NULL_STRING_HASH = 0x9AE16A3B2F90404FL;
    private static final long FNV64_OFFSET_BASIS = 0xcbf29ce484222325L;
    private static final long FNV64_PRIME = 0x100000001b3L;
    
    // Bounded LRU cache. Access-ordered so hot identifiers stay resident.
    private static final Map<String, byte[]> STRING_BYTES_CACHE =
        new LinkedHashMap<String, byte[]>(STRING_CACHE_LIMIT + 1, 0.75f, true) {
            private static final long serialVersionUID = 1L;
            @Override
            protected boolean removeEldestEntry(Map.Entry<String, byte[]> eldest) {
                return size() > STRING_CACHE_LIMIT;
            }
        };
    private static final Object CACHE_LOCK = new Object();
    
    private StringCodec() {}
    
    public static void writeString(DataOutput out, String value, boolean scramble) 
            throws IOException {
        if (value == null) {
            out.writeLong(NULL_STRING_HASH);
            out.writeInt(-1);
            return;
        }
        
        byte[] bytes = getUtf8Bytes(value);
        if (bytes.length > MAX_STRING_BYTES) {
            throw new IOException("String exceeds maximum size: " + bytes.length);
        }
        
        long hash = hash64(bytes);
        out.writeLong(hash);
        out.writeInt(bytes.length);
        
        if (scramble) {
            out.write(xorScramble(bytes, hash));
        } else {
            out.write(bytes);
        }
    }
    
    public static String readString(DataInput in, boolean descramble) 
            throws IOException {
        long storedHash = in.readLong();
        int len = in.readInt();
        
        if (len == -1) {
            if (storedHash != NULL_STRING_HASH) {
                throw new IOException("Invalid null string hash: 0x" + 
                    Long.toHexString(storedHash));
            }
            return null;
        }
        
        if (len < 0 || len > MAX_STRING_BYTES) {
            throw new IOException("Invalid string length: " + len);
        }
        
        byte[] encoded = new byte[len];
        in.readFully(encoded);
        
        byte[] bytes = descramble ? xorScramble(encoded, storedHash) : encoded;
        
        long actualHash = hash64(bytes);
        if (actualHash != storedHash) {
            throw new IOException("String hash mismatch: expected 0x" + 
                Long.toHexString(storedHash) + ", got 0x" + 
                Long.toHexString(actualHash));
        }
        
        return new String(bytes, StandardCharsets.UTF_8);
    }
    
    public static void writeString(DataOutput out, String value) throws IOException {
        writeString(out, value, false);
    }
    
    public static String readString(DataInput in) throws IOException {
        return readString(in, false);
    }
    
    private static byte[] getUtf8Bytes(String value) {
        synchronized (CACHE_LOCK) {
            byte[] cached = STRING_BYTES_CACHE.get(value);
            if (cached != null) {
                return cached;
            }
        }
        
        byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
        
        if (isIdentifierLike(value)) {
            synchronized (CACHE_LOCK) {
                STRING_BYTES_CACHE.put(value, bytes);
            }
        }
        
        return bytes;
    }
    
    private static boolean isIdentifierLike(String value) {
        int len = value.length();
        if (len == 0 || len > 64) return false;
        
        for (int i = 0; i < len; i++) {
            char c = value.charAt(i);
            if (!((c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') ||
                  (c >= '0' && c <= '9') || c == '_' || c == '.')) {
                return false;
            }
        }
        return true;
    }
    
    private static long hash64(byte[] bytes) {
        long hash = FNV64_OFFSET_BASIS;
        for (int i = 0; i < bytes.length; i++) {
            hash ^= (bytes[i] & 0xFFL);
            hash *= FNV64_PRIME;
        }
        return hash;
    }
    
    /**
     * XOR scramble. Symmetric — same method scrambles and descrambles.
     * Not encryption; see class docs.
     */
    private static byte[] xorScramble(byte[] bytes, long hash) {
        byte[] out = new byte[bytes.length];
        int[] masks = new int[HASH_MASK_BYTES];
        for (int i = 0; i < masks.length; i++) {
            masks[i] = (int) ((hash >>> (i * 8)) & 0xFFL);
        }
        for (int i = 0; i < bytes.length; i++) {
            out[i] = (byte) (bytes[i] ^ masks[i & (HASH_MASK_BYTES - 1)]);
        }
        return out;
    }
}