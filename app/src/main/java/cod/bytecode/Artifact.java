package cod.bytecode;

import cod.value.Numeric;

import cod.compiler.ast.node.Type;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * Complete compilation unit containing bytecode, optional AST metadata,
 * and cache validation information.
 */
public final class Artifact {
    // Core execution data
    public String unitName;
    public String className;
    public String entryFunction;
    public List<Function> functions = new ArrayList<Function>();
    
    // Instance RegisterTable - each artifact has its own isolated name space
    public transient RegisterTable registerTable = new RegisterTable();
    
    // LAZY LITERAL DECODING: Store raw bytes instead of Strings
    private List<byte[]> literalsRaw = new ArrayList<byte[]>();
    private transient List<String> literalsDecoded = null;  // Decoded on demand
    
    // Metadata for caching and debugging
    public Type typeSnapshot;     // AST for debugging/IDE features
    public String sourceHash;     // SHA-1 hash for cache validation
    // Bare names read in this artifact that no declaration in its type binds. Checked before run
    // against the import resolver (the same lookup AST mode uses); unresolved ones are errors.
    public java.util.Set<String> unresolvedNames = new java.util.TreeSet<String>();
    public long timestamp;        // Compilation timestamp
    
    /**
     * Add a literal as raw UTF-8 bytes (no decoding)
     */
    public void addLiteralRaw(byte[] bytes) {
        literalsRaw.add(bytes);
    }
    
    /**
     * Add a literal from String (encodes to UTF-8)
     * No fallback - UTF-8 is always available in Java.
     */
    public void addLiteral(String literal) {
        byte[] bytes = literal.getBytes(StandardCharsets.UTF_8);
        literalsRaw.add(bytes);
    }
    
    /**
     * Get literal as String - decodes on first access
     */
    public String getLiteral(int index) {
        if (index < 0 || index >= literalsRaw.size()) {
            return null;
        }
        
        // Lazy initialize decoded cache
        if (literalsDecoded == null) {
            literalsDecoded = new ArrayList<String>(literalsRaw.size());
            for (int i = 0; i < literalsRaw.size(); i++) {
                literalsDecoded.add(null);
            }
        }
        
        String decoded = literalsDecoded.get(index);
        if (decoded == null) {
            decoded = new String(literalsRaw.get(index), StandardCharsets.UTF_8);
            literalsDecoded.set(index, decoded);
        }
        return decoded;
    }
    
    /**
     * Get literal as raw bytes (no decoding)
     */
    public byte[] getLiteralRaw(int index) {
        if (index < 0 || index >= literalsRaw.size()) {
            return null;
        }
        return literalsRaw.get(index);
    }
    
    /**
     * Get number of literals
     */
    public int getLiteralCount() {
        return literalsRaw.size();
    }
    
    /**
     * Check if literal is numeric (starts with #NUM# or #FLT#)
     */
    public boolean isNumericLiteral(int index) {
        if (index < 0 || index >= literalsRaw.size()) {
            return false;
        }
        byte[] raw = literalsRaw.get(index);
        if (raw.length < 5) return false;
        // Check for #NUM# or #FLT#
        return (raw[0] == '#' && raw[1] == 'N' && raw[2] == 'U' && raw[3] == 'M' && raw[4] == '#') ||
               (raw[0] == '#' && raw[1] == 'F' && raw[2] == 'L' && raw[3] == 'T' && raw[4] == '#');
    }
    
    /**
     * Get numeric value from literal (for #NUM# or #FLT#)
     */
    public Numeric getNumericLiteral(int index) {
        String literal = getLiteral(index);
        if (literal != null && literal.length() >= 5) {
            if (literal.startsWith("#NUM#") || literal.startsWith("#FLT#")) {
                return Numeric.valueOf(literal.substring(5));
            }
        }
        return null;
    }
    
    public boolean hasMetadata() {
        return typeSnapshot != null || sourceHash != null;
    }
    
    public boolean hasExecutableUnit() {
        return functions != null && !functions.isEmpty();
    }
    
    @Override
    public String toString() {
        return "Artifact{" +
               "unitName='" + unitName + '\'' +
               ", className='" + className + '\'' +
               ", entryFunction='" + entryFunction + '\'' +
               ", functions=" + (functions != null ? functions.size() : 0) +
               ", literals=" + literalsRaw.size() +
               ", decoded=" + (literalsDecoded != null ? countDecoded() : 0) +
               ", hasAst=" + (typeSnapshot != null) +
               ", sourceHash='" + sourceHash + '\'' +
               ", timestamp=" + timestamp +
               ", registerTableSize=" + (registerTable != null ? registerTable.size() : 0) +
               '}';
    }
    
    private int countDecoded() {
        if (literalsDecoded == null) return 0;
        int count = 0;
        for (String s : literalsDecoded) {
            if (s != null) count++;
        }
        return count;
    }
}