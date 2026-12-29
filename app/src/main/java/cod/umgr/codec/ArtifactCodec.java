package cod.umgr.codec;

import cod.bytecode.Artifact;
import cod.bytecode.Function;
import cod.bytecode.Instruction;

import java.io.DataInput;
import java.io.DataOutput;
import java.io.IOException;
import java.util.*;

/**
 * Serializes compiled artifacts (bytecode) to/from bytes.
 * 
 * Container format:
 *   int32 magic = 0xC0D1EB1
 *   int32 type  = TYPE_BYTECODE (1 = bytecode, 2 = AST)
 *   int32 version
 *   <payload>
 * 
 * Uses C0D1EB1 magic for compatibility.
 * Java 7 compatible.
 */
public final class ArtifactCodec {
    
    public static final int MAGIC = 0xC0D1EB1;
    public static final int TYPE_BYTECODE = 1;
    public static final int VERSION = 2;

    private static final int MAX_FUNCTIONS = 10000;
    private static final int MAX_PARAMETERS = 1000;
    private static final int MAX_INSTRUCTIONS = 1000000;
    private static final int MAX_LITERALS = 100000;
    
    private ArtifactCodec() {}
    
    public static void writeArtifact(DataOutput out, Artifact artifact) throws IOException {
        out.writeInt(MAGIC);
        out.writeInt(TYPE_BYTECODE);
        out.writeInt(VERSION);
        
        StringCodec.writeString(out, artifact.unitName);
        StringCodec.writeString(out, artifact.className);
        StringCodec.writeString(out, artifact.entryFunction);
        StringCodec.writeString(out, artifact.sourceHash);
        writeVarInt(out, artifact.unresolvedNames.size());
        for (String unresolvedName : artifact.unresolvedNames) {
            StringCodec.writeString(out, unresolvedName);
        }
        out.writeLong(artifact.timestamp);
        
        int literalCount = artifact.getLiteralCount();
        if (literalCount > MAX_LITERALS) {
            throw new IOException("Too many literals: " + literalCount);
        }
        writeVarInt(out, literalCount);
        for (int i = 0; i < literalCount; i++) {
            byte[] raw = artifact.getLiteralRaw(i);
            writeVarInt(out, raw.length);
            out.write(raw);
        }
        
        Set<Integer> allIds = collectRegisterIds(artifact);
        writeVarInt(out, allIds.size());
        for (int id : allIds) {
            writeVarInt(out, id);
            String name = artifact.registerTable.getName(id);
            if (isTempRegister(name)) {
                StringCodec.writeString(out, "");
            } else {
                StringCodec.writeString(out, name != null ? name : "");
            }
        }
        
        writeFunctions(out, artifact);
    }
    
    public static Artifact readArtifact(DataInput in) throws IOException {
        int magic = in.readInt();
        if (magic != MAGIC) {
            throw new IOException("Invalid artifact magic: expected 0x" + 
                Integer.toHexString(MAGIC) + ", got 0x" + Integer.toHexString(magic));
        }
        
        int type = in.readInt();
        if (type != TYPE_BYTECODE) {
            throw new IOException("Expected bytecode container (type " + TYPE_BYTECODE +
                "), got type " + type + " — file may be an AST artifact");
        }
        
        int version = in.readInt();
        if (version != VERSION) {
            throw new IOException("Unsupported artifact version: " + version + 
                " (expected " + VERSION + ")");
        }
        
        Artifact artifact = new Artifact();
        
        artifact.unitName = StringCodec.readString(in);
        artifact.className = StringCodec.readString(in);
        artifact.entryFunction = StringCodec.readString(in);
        artifact.sourceHash = StringCodec.readString(in);
        int unresolvedCount = readVarInt(in);
        if (unresolvedCount < 0 || unresolvedCount > MAX_LITERALS) {
            throw new IOException("Invalid unresolved name count: " + unresolvedCount);
        }
        for (int i = 0; i < unresolvedCount; i++) {
            artifact.unresolvedNames.add(StringCodec.readString(in));
        }
        artifact.timestamp = in.readLong();
        
        int literalCount = readVarInt(in);
        if (literalCount < 0 || literalCount > MAX_LITERALS) {
            throw new IOException("Invalid literal count: " + literalCount);
        }
        for (int i = 0; i < literalCount; i++) {
            int len = readVarInt(in);
            byte[] raw = new byte[len];
            in.readFully(raw);
            artifact.addLiteralRaw(raw);
        }
        
        int poolSize = readVarInt(in);
        Map<Integer, Integer> idMap = new HashMap<Integer, Integer>();
        for (int i = 0; i < poolSize; i++) {
            int oldId = readVarInt(in);
            String name = StringCodec.readString(in);
            int newId;
            if (name != null && !name.isEmpty()) {
                newId = artifact.registerTable.intern(name);
            } else {
                newId = artifact.registerTable.intern(null);
            }
            idMap.put(oldId, newId);
        }
        
        readFunctions(in, idMap, artifact);
        return artifact;
    }
    
    // ========== PRIVATE ==========
    
    private static Set<Integer> collectRegisterIds(Artifact artifact) {
        Set<Integer> ids = new HashSet<Integer>();
        if (artifact.functions != null) {
            for (Function fn : artifact.functions) {
                if (fn.parameters != null) {
                    for (int p : fn.parameters) {
                        if (p >= 0) ids.add(p);
                    }
                }
                for (int i = 0; i < fn.instructionCount; i++) {
                    int dest = fn.dest(i);
                    if (dest >= 0) ids.add(dest);
                    for (int pos = 0; pos < 3; pos++) {
                        int kind = fn.kind(i, pos);
                        int val = fn.value(i, pos);
                        if ((kind == Instruction.Kinds.REG || 
                             kind == Instruction.Kinds.FUNC || 
                             kind == Instruction.Kinds.SLOT || 
                             kind == Instruction.Kinds.ID ||
                             kind == Instruction.Kinds.LABEL) && val >= 0) {
                            ids.add(val);
                        }
                    }
                }
            }
        }
        return ids;
    }
    
    private static boolean isTempRegister(String name) {
        if (name == null || name.isEmpty()) return false;
        return name.startsWith("%") || name.startsWith("$");
    }
    
    private static void writeFunctions(DataOutput out, Artifact artifact) throws IOException {
        int functionCount = artifact.functions != null ? artifact.functions.size() : 0;
        if (functionCount > MAX_FUNCTIONS) {
            throw new IOException("Too many functions: " + functionCount);
        }
        writeVarInt(out, functionCount);
        if (artifact.functions != null) {
            for (Function fn : artifact.functions) {
                writeFunction(out, fn);
            }
        }
    }
    
    private static void readFunctions(DataInput in, Map<Integer, Integer> idMap, Artifact artifact) 
            throws IOException {
        int count = readVarInt(in);
        if (count < 0 || count > MAX_FUNCTIONS) {
            throw new IOException("Invalid function count: " + count);
        }
        artifact.functions = new ArrayList<Function>(count);
        for (int i = 0; i < count; i++) {
            artifact.functions.add(readFunction(in, idMap, artifact));
        }
    }
    
    private static void writeFunction(DataOutput out, Function fn) throws IOException {
        StringCodec.writeString(out, fn.name);
        
        int paramCount = fn.parameters != null ? fn.parameters.length : 0;
        if (paramCount > MAX_PARAMETERS) {
            throw new IOException("Too many parameters: " + paramCount);
        }
        writeVarInt(out, paramCount);
        if (fn.parameters != null) {
            for (int p : fn.parameters) {
                writeVarInt(out, p);
            }
        }
        
        writeVarInt(out, fn.entryPoint);
        writeVarInt(out, fn.instructionCount);
        
        for (int i = 0; i < fn.instructionCount; i++) {
            long inst0 = fn.code[i * 2];
            long inst1 = fn.code[i * 2 + 1];
            
            writeVarLong(out, inst0);
            
            int k0 = (int)((inst0 >> 16) & 0xF);
            int k1 = (int)((inst0 >> 20) & 0xF);
            int k2 = (int)((inst0 >> 24) & 0xF);
            
            if (k0 != Instruction.Kinds.NONE || 
                k1 != Instruction.Kinds.NONE || 
                k2 != Instruction.Kinds.NONE) {
                writeVarLong(out, inst1);
            }
        }
    }
    
    private static Function readFunction(DataInput in, Map<Integer, Integer> idMap, Artifact artifact) 
            throws IOException {
        Function fn = new Function(StringCodec.readString(in));
        
        int pCount = readVarInt(in);
        if (pCount < 0 || pCount > MAX_PARAMETERS) {
            throw new IOException("Invalid parameter count: " + pCount);
        }
        fn.parameters = new int[pCount];
        for (int i = 0; i < pCount; i++) {
            int oldVal = readVarInt(in);
            Integer newVal = idMap.get(oldVal);
            fn.parameters[i] = (newVal != null) ? newVal : oldVal;
        }
        
        fn.entryPoint = readVarInt(in);
        fn.instructionCount = readVarInt(in);
        if (fn.instructionCount < 0 || fn.instructionCount > MAX_INSTRUCTIONS) {
            throw new IOException("Invalid instruction count: " + fn.instructionCount);
        }
        fn.code = new long[Math.max(64, fn.instructionCount * 2)];
        
        for (int i = 0; i < fn.instructionCount; i++) {
            long inst0 = readVarLong(in);
            long inst1 = 0;
            
            int dest = (int)(inst0 >> 32);
            if (dest >= 0 && idMap.containsKey(dest)) {
                dest = idMap.get(dest);
                inst0 = (inst0 & 0xFFFFFFFFL) | ((long)dest << 32);
            }
            
            int k0 = (int)((inst0 >> 16) & 0xF);
            int k1 = (int)((inst0 >> 20) & 0xF);
            int k2 = (int)((inst0 >> 24) & 0xF);
            
            if (k0 != Instruction.Kinds.NONE || 
                k1 != Instruction.Kinds.NONE || 
                k2 != Instruction.Kinds.NONE) {
                inst1 = readVarLong(in);
            }
            
            int v0 = (int)(inst1 << 43 >> 43);
            int v1 = (int)(inst1 << 22 >> 43);
            int v2 = (int)(inst1 << 1 >> 43);
            
            if ((k0 == Instruction.Kinds.REG || k0 == Instruction.Kinds.LABEL || 
                 k0 == Instruction.Kinds.FUNC || k0 == Instruction.Kinds.SLOT || 
                 k0 == Instruction.Kinds.ID) && idMap.containsKey(v0)) {
                v0 = idMap.get(v0);
            }
            if ((k1 == Instruction.Kinds.REG || k1 == Instruction.Kinds.LABEL || 
                 k1 == Instruction.Kinds.FUNC || k1 == Instruction.Kinds.SLOT || 
                 k1 == Instruction.Kinds.ID) && idMap.containsKey(v1)) {
                v1 = idMap.get(v1);
            }
            if ((k2 == Instruction.Kinds.REG || k2 == Instruction.Kinds.LABEL || 
                 k2 == Instruction.Kinds.FUNC || k2 == Instruction.Kinds.SLOT || 
                 k2 == Instruction.Kinds.ID) && idMap.containsKey(v2)) {
                v2 = idMap.get(v2);
            }
            
            inst1 = (v0 & 0x1FFFFFL) | 
                    ((v1 & 0x1FFFFFL) << 21) | 
                    ((v2 & 0x1FFFFFL) << 42);
            
            fn.code[i * 2] = inst0;
            fn.code[i * 2 + 1] = inst1;
        }
        
        return fn;
    }
    
    // ========== LEB128 ENCODING ==========
    
    private static void writeVarLong(DataOutput out, long value) throws IOException {
        long zigzag = (value << 1) ^ (value >> 63);
        while (true) {
            if ((zigzag & ~0x7FL) == 0) {
                out.writeByte((int) zigzag);
                return;
            } else {
                out.writeByte((int) ((zigzag & 0x7F) | 0x80));
                zigzag >>>= 7;
            }
        }
    }
    
    private static long readVarLong(DataInput in) throws IOException {
        long zigzag = 0;
        int shift = 0;
        while (shift < 64) {
            byte b = in.readByte();
            zigzag |= ((long) (b & 0x7F)) << shift;
            if ((b & 0x80) == 0) {
                break;
            }
            shift += 7;
        }
        return (zigzag >>> 1) ^ -(zigzag & 1);
    }
    
    private static void writeVarInt(DataOutput out, int value) throws IOException {
        int zigzag = (value << 1) ^ (value >> 31);
        while (true) {
            if ((zigzag & ~0x7F) == 0) {
                out.writeByte(zigzag);
                return;
            } else {
                out.writeByte((zigzag & 0x7F) | 0x80);
                zigzag >>>= 7;
            }
        }
    }
    
    private static int readVarInt(DataInput in) throws IOException {
        int zigzag = 0;
        int shift = 0;
        while (shift < 32) {
            byte b = in.readByte();
            zigzag |= (b & 0x7F) << shift;
            if ((b & 0x80) == 0) {
                break;
            }
            shift += 7;
        }
        return (zigzag >>> 1) ^ -(zigzag & 1);
    }
}