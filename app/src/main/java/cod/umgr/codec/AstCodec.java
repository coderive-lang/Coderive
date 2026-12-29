// AstCodec.java
package cod.umgr.codec;

import cod.value.Numeric;

import cod.compiler.ast.node.Base;
import cod.source.TokenType;
import cod.compiler.ast.node.Decl;
import java.io.DataInput;
import java.io.DataOutput;
import java.io.IOException;
import java.util.*;

/**
 * AST serialization using VM-style binary protocol.
 * 
 * Just like VM instructions:
 * - Each node has a marker byte (like opcode)
 * - Fields are written in fixed order (like operands)
 * - No strings, no names, no reflection (enums go through a small registry)
 * - Uses visitor pattern for compile-time dispatch
 * 
 * Container format:
 *   int32 magic = 0xC0D1EB1
 *   int32 type  = TYPE_AST (1 = bytecode, 2 = AST)
 *   int32 version
 *   string sourceHash
 *   <payload>
 * 
 * Java 7 compatible.
 */
public final class AstCodec {
    
    public static final int MAGIC = 0xC0D1EB1;
    public static final int TYPE_AST = 2;
    public static final int VERSION = 3;
    
    private static final int MAX_DEPTH = 512;
    private static final int MAX_COLLECTION_SIZE = 1_000_000;
    
    private static final byte TAG_NULL = 0;
    private static final byte TAG_STRING = 1;
    private static final byte TAG_BOOL = 2;
    private static final byte TAG_INT = 3;
    private static final byte TAG_LONG = 4;
    private static final byte TAG_DOUBLE = 5;
    private static final byte TAG_ENUM = 6;
    private static final byte TAG_LIST = 7;
    private static final byte TAG_MAP = 8;
    private static final byte TAG_NODE = 9;
    private static final byte TAG_NUMERIC = 10;
    
    private AstCodec() {}
    
    // ========== PUBLIC API ==========
    
    public static void writeAstWithHeader(DataOutput out, Base ast, String sourceHash) 
            throws IOException {
        out.writeInt(MAGIC);
        out.writeInt(TYPE_AST);
        out.writeInt(VERSION);
        StringCodec.writeString(out, sourceHash);
        writeAst(out, ast, 0);
    }
    
    public static Object[] readAstWithHeader(DataInput in, String expectedHash) 
            throws IOException {
        int magic = in.readInt();
        if (magic != MAGIC) {
            throw new IOException("Invalid AST magic: expected 0x" + 
                Integer.toHexString(MAGIC) + ", got 0x" + Integer.toHexString(magic));
        }
        
        int type = in.readInt();
        if (type != TYPE_AST) {
            throw new IOException("Expected AST container (type " + TYPE_AST +
                "), got type " + type + " — file may be a bytecode artifact");
        }
        
        int version = in.readInt();
        if (version != VERSION) {
            throw new IOException("Unsupported AST version: " + version + 
                " (expected " + VERSION + ")");
        }
        
        String actualHash = StringCodec.readString(in);
        
        if (expectedHash != null && !expectedHash.equals(actualHash)) {
            return null;
        }
        
        Base ast = readAst(in, 0);
        return new Object[] { ast, actualHash };
    }
    
    public static void writeAst(DataOutput out, Base node, int depth) throws IOException {
        if (depth > MAX_DEPTH) {
            throw new IOException("AST exceeds maximum depth: " + MAX_DEPTH);
        }
        
        if (node == null) {
            out.writeByte(TAG_NULL);
            return;
        }
        
        out.writeByte(TAG_NODE);
        
        AstSerializer serializer = new AstSerializer(out, depth + 1);
        serializer.visit(node);
    }
    
    public static Base readAst(DataInput in, int depth) throws IOException {
        if (depth > MAX_DEPTH) {
            throw new IOException("AST exceeds maximum depth: " + MAX_DEPTH);
        }
        
        byte tag = in.readByte();
        
        if (tag == TAG_NULL) {
            return null;
        }
        
        if (tag != TAG_NODE) {
            throw new IOException("Expected node tag, got: " + tag);
        }
        
        AstDeserializer deserializer = new AstDeserializer(in, depth + 1);
        return deserializer.readNode();
    }
    
    // ========== VALUE SERIALIZATION ==========
    
    public static void writeValue(DataOutput out, Object value, int depth) 
            throws IOException {
        if (depth > MAX_DEPTH) {
            throw new IOException("Value exceeds maximum depth: " + MAX_DEPTH);
        }
        
        if (value == null) {
            out.writeByte(TAG_NULL);
            return;
        }
        
        if (value instanceof String) {
            out.writeByte(TAG_STRING);
            StringCodec.writeString(out, (String) value);
            return;
        }
        if (value instanceof Boolean) {
            out.writeByte(TAG_BOOL);
            out.writeBoolean(((Boolean) value).booleanValue());
            return;
        }
        if (value instanceof Integer) {
            out.writeByte(TAG_INT);
            out.writeInt(((Integer) value).intValue());
            return;
        }
        if (value instanceof Long) {
            out.writeByte(TAG_LONG);
            out.writeLong(((Long) value).longValue());
            return;
        }
        if (value instanceof Double) {
            out.writeByte(TAG_DOUBLE);
            out.writeDouble(((Double) value).doubleValue());
            return;
        }
        if (value instanceof Float) {
            out.writeByte(TAG_DOUBLE);
            out.writeDouble(((Float) value).doubleValue());
            return;
        }
        if (value instanceof Enum) {
            out.writeByte(TAG_ENUM);
            Enum<?> e = (Enum<?>) value;
            StringCodec.writeString(out, e.getDeclaringClass().getName());
            StringCodec.writeString(out, e.name());
            return;
        }
        if (value instanceof List) {
            out.writeByte(TAG_LIST);
            List<?> list = (List<?>) value;
            if (list.size() > MAX_COLLECTION_SIZE) {
                throw new IOException("List exceeds maximum size: " + list.size());
            }
            out.writeInt(list.size());
            for (Object item : list) {
                writeValue(out, item, depth + 1);
            }
            return;
        }
        if (value instanceof Map) {
            out.writeByte(TAG_MAP);
            Map<?, ?> map = (Map<?, ?>) value;
            if (map.size() > MAX_COLLECTION_SIZE) {
                throw new IOException("Map exceeds maximum size: " + map.size());
            }
            out.writeInt(map.size());
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                Object key = entry.getKey();
                if (!(key instanceof String)) {
                    throw new IOException("Only String map keys are supported");
                }
                StringCodec.writeString(out, (String) key);
                writeValue(out, entry.getValue(), depth + 1);
            }
            return;
        }
        if (value instanceof cod.value.Numeric) {
            out.writeByte(TAG_NUMERIC);
            StringCodec.writeString(out, value.toString());
            return;
        }
        if (value instanceof Base) {
            writeAst(out, (Base) value, depth + 1);
            return;
        }
        throw new IOException("Unsupported value type: " + value.getClass().getName());
    }
    
    public static Object readValue(DataInput in, int depth) throws IOException {
        if (depth > MAX_DEPTH) {
            throw new IOException("Value exceeds maximum depth: " + MAX_DEPTH);
        }
        
        byte tag = in.readByte();
        
        switch (tag) {
            case TAG_NULL:
                return null;
            case TAG_STRING:
                return StringCodec.readString(in);
            case TAG_BOOL:
                return Boolean.valueOf(in.readBoolean());
            case TAG_INT:
                return Integer.valueOf(in.readInt());
            case TAG_LONG:
                return Long.valueOf(in.readLong());
            case TAG_DOUBLE:
                return Double.valueOf(in.readDouble());
            case TAG_ENUM:
                return readEnum(in);
            case TAG_LIST:
                return readList(in, depth + 1);
            case TAG_MAP:
                return readMap(in, depth + 1);
            case TAG_NODE:
                return readAst(in, depth + 1);
            case TAG_NUMERIC:
                return cod.value.Numeric.valueOf(StringCodec.readString(in));
            default:
                throw new IOException("Unknown tag: " + tag);
        }
    }
    
    /**
     * Enum registry — replaces reflection.
     * Only enumerations that actually appear in serialized ASTs are registered.
     * Adding a new serialized enum means adding one case here — cheap and
     * explicit, and immune to classloader / shading hazards that
     * Class.forName() introduces.
     */
    private static Enum<?> readEnum(DataInput in) throws IOException {
        String enumClassName = StringCodec.readString(in);
        String enumName = StringCodec.readString(in);
        
        if (TokenType.Keyword.class.getName().equals(enumClassName)) {
            try {
                return TokenType.Keyword.valueOf(enumName);
            } catch (IllegalArgumentException e) {
                throw new IOException("Unknown Keyword constant: " + enumName, e);
            }
        }
        if (Decl.Kind.class.getName().equals(enumClassName)) {
            try {
                return Decl.Kind.valueOf(enumName);
            } catch (IllegalArgumentException e) {
                throw new IOException("Unknown Decl.Kind constant: " + enumName, e);
            }
        }
        
        throw new IOException("Unregistered enum class in AST payload: " + enumClassName);
    }
    
    private static List<Object> readList(DataInput in, int depth) throws IOException {
        int size = in.readInt();
        if (size < 0 || size > MAX_COLLECTION_SIZE) {
            throw new IOException("Invalid list size: " + size);
        }
        List<Object> list = new ArrayList<Object>(size);
        for (int i = 0; i < size; i++) {
            list.add(readValue(in, depth + 1));
        }
        return list;
    }
    
    private static Map<String, Object> readMap(DataInput in, int depth) throws IOException {
        int size = in.readInt();
        if (size < 0 || size > MAX_COLLECTION_SIZE) {
            throw new IOException("Invalid map size: " + size);
        }
        Map<String, Object> map = new LinkedHashMap<String, Object>(size);
        for (int i = 0; i < size; i++) {
            String key = StringCodec.readString(in);
            Object value = readValue(in, depth + 1);
            map.put(key, value);
        }
        return map;
    }
    
    // ========== EXCEPTION ==========
    
    public static final class SerializationException extends RuntimeException {
        public static final long serialVersionUID = -1L;
        public final IOException io;
        
        public SerializationException(IOException io) {
            this.io = io;
        }
    }
}