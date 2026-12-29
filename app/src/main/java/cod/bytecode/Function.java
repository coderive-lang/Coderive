package cod.bytecode;

import java.util.Arrays;

/**
 * A function represented as a flat, bitpacked primitive array.
 * Uses 2 longs (128 bits) per instruction for ultimate L1 cache efficiency.
 */
public final class Function {
    public String name;
    public int[] parameters;
    public int entryPoint;
    
    // The single DOD bitpacked instruction array. Stride = 2 longs per instruction.
    public long[] code;
    public int instructionCount;
    
    // Cached labels array for O(1) branch resolution (computed once)
    public transient int[] resolvedLabels;
    
    private static final int INITIAL_CAPACITY = 64;
    
    public Function(String name) {
        this.name = name;
        this.parameters = new int[0];
        this.entryPoint = 0;
        this.code = new long[INITIAL_CAPACITY * 2];
        this.instructionCount = 0;
        this.resolvedLabels = null;
    }

    public void i0(int opcode, int dest, int flags) {
        ensureCapacity(1);
        pack(opcode, flags, dest, Instruction.Kinds.NONE, 0, Instruction.Kinds.NONE, 0, Instruction.Kinds.NONE, 0);
    }

    public void i1(int opcode, int dest, int flags, int op1_kind, int op1_value) {
        ensureCapacity(1);
        pack(opcode, flags, dest, op1_kind, op1_value, Instruction.Kinds.NONE, 0, Instruction.Kinds.NONE, 0);
    }

    public void i2(int opcode, int dest, int flags, int op1_kind, int op1_value, int op2_kind, int op2_value) {
        ensureCapacity(1);
        pack(opcode, flags, dest, op1_kind, op1_value, op2_kind, op2_value, Instruction.Kinds.NONE, 0);
    }

    public void i3(int opcode, int dest, int flags, int op1_kind, int op1_value, int op2_kind, int op2_value, int op3_kind, int op3_value) {
        ensureCapacity(1);
        pack(opcode, flags, dest, op1_kind, op1_value, op2_kind, op2_value, op3_kind, op3_value);
    }
    
    /**
     * Emit an NCALL instruction for fast global function dispatch
     */
    public void nCall(int dest, int funcId) {
        i1(Instruction.Opcode.NCALL, dest, 0, Instruction.Kinds.ID, funcId);
    }
    
    /**
     * Emit an NCALL instruction with 1 argument
     */
    public void nCall1(int dest, int funcId, int argKind, int argValue) {
        i2(Instruction.Opcode.NCALL, dest, 0, Instruction.Kinds.ID, funcId, argKind, argValue);
    }
    
    /**
     * Emit an NCALL instruction with 2 arguments
     */
    public void nCall2(int dest, int funcId, int arg1Kind, int arg1Value, int arg2Kind, int arg2Value) {
        i3(Instruction.Opcode.NCALL, dest, 0, Instruction.Kinds.ID, funcId, arg1Kind, arg1Value, arg2Kind, arg2Value);
    }

    private static void checkImmediate(int kind, int value) {
        if (kind == Instruction.Kinds.IMM && !Instruction.fitsImmediate(value)) {
            throw new InternalError("Immediate " + value + " does not fit the 21-bit operand field; use a literal");
        }
    }

    private void pack(int opcode, int flags, int dest, int k1, int v1, int k2, int v2, int k3, int v3) {
        checkImmediate(k1, v1);
        checkImmediate(k2, v2);
        checkImmediate(k3, v3);
        // long0: Opcode(8) | Flags(8) | Kinds(12) | Dest(32)
        long inst0 = (opcode & 0xFFL) | 
                     ((flags & 0xFFL) << 8) | 
                     ((k1 & 0xFL) << 16) | 
                     ((k2 & 0xFL) << 20) | 
                     ((k3 & 0xFL) << 24) | 
                     (((long) dest) << 32);
                     
        // long1: Val1(21) | Val2(21) | Val3(21)
        long inst1 = (v1 & 0x1FFFFFL) | 
                     ((v2 & 0x1FFFFFL) << 21) | 
                     ((v3 & 0x1FFFFFL) << 42);
                     
        int base = instructionCount * 2;
        code[base] = inst0;
        code[base + 1] = inst1;
        instructionCount++;
    }

    private void ensureCapacity(int additional) {
        if ((instructionCount + additional) * 2 > code.length) {
            int newCap = Math.max(code.length * 2, (instructionCount + additional) * 2);
            code = Arrays.copyOf(code, newCap);
        }
    }
    
    // Extractor Methods
    public int op(int idx) {
        return (int)(code[idx * 2] & 0xFF);
    }
    
    public int dest(int idx) {
        return (int)(code[idx * 2] >> 32);
    }

    public int kind(int idx, int pos) {
        long inst0 = code[idx * 2];
        switch (pos) {
            case 0: return (int)((inst0 >> 16) & 0xF);
            case 1: return (int)((inst0 >> 20) & 0xF);
            case 2: return (int)((inst0 >> 24) & 0xF);
            default: return Instruction.Kinds.NONE;
        }
    }
    
    public int value(int idx, int pos) {
        long inst1 = code[idx * 2 + 1];
        switch (pos) {
            case 0: return (int)(inst1 << 43 >> 43);
            case 1: return (int)(inst1 << 22 >> 43);
            case 2: return (int)(inst1 << 1 >> 43);
            default: return 0;
        }
    }
}