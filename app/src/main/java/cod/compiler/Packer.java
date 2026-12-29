package cod.compiler;

import cod.bytecode.Instruction;
import cod.bytecode.Instruction.Opcode;
import cod.bytecode.Artifact;
import cod.bytecode.Function;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Map;
import java.util.Set;

/**
 * Storage compressor for compiled artifacts.
 * * Packer reduces artifact size without affecting execution speed by:
 * - Constant propagation and folding
 * - Copy propagation
 * - Redundant load elimination
 * - Strength reduction
 * - Dead store elimination
 * - Peephole optimization
 * - NOP elimination
 * * All transformations are storage-only - they don't change execution behavior.
 * Java 7 compatible.
 */
public final class Packer {

    private static final byte TYPE_NUMERIC = 1;
    private static final byte TYPE_STRING = 2;
    
    public Packer() {
    }
    
    public Artifact optimize(Artifact artifact) {
        if (artifact == null || artifact.functions == null) return artifact;
        
        for (Function fn : artifact.functions) {
            if (fn == null) continue;
            optimizeFunction(fn, artifact);
        }
        
        return artifact;
    }
    
    private void optimizeFunction(Function fn, Artifact artifact) {
        if (fn.instructionCount == 0) return;
        
        boolean changed;
        int maxPasses = 10;
        
        do {
            changed = false;
            changed |= constantPropagation(fn, artifact);
            changed |= copyPropagation(fn);
            changed |= redundantLoadElimination(fn);
            changed |= strengthReduction(fn, artifact);
            changed |= deadStoreElimination(fn);
            changed |= peephole(fn);
            changed |= nopElimination(fn);
            maxPasses--;
        } while (changed && maxPasses > 0);
    }
    
    // ========== PASS 1: CONSTANT PROPAGATION + FOLDING ==========
    
    private boolean constantPropagation(Function fn, Artifact artifact) {
        Map<Integer, Integer> constants = new HashMap<Integer, Integer>();
        Map<Integer, Byte> types = new HashMap<Integer, Byte>();
        boolean changed = false;
        int instrCount = fn.instructionCount;
        
        Set<Integer> blockStarts = findBasicBlockStarts(fn);
        
        for (int i = 0; i < instrCount; i++) {
            if (blockStarts.contains(i)) {
                constants.clear();
                types.clear();
            }
            
            int opcode = fn.op(i);
            int dest = fn.dest(i);
            
            boolean instChanged = false;
            int[] newKinds = new int[3];
            int[] newValues = new int[3];
            
            for (int pos = 0; pos < 3; pos++) {
                newKinds[pos] = fn.kind(i, pos);
                newValues[pos] = fn.value(i, pos);
                
                if (newKinds[pos] == Instruction.Kinds.REG) {
                    Integer constVal = constants.get(newValues[pos]);
                    if (constVal != null) {
                        newKinds[pos] = Instruction.Kinds.IMM;
                        newValues[pos] = constVal;
                        instChanged = true;
                    }
                }
            }
            
            if (instChanged) {
                rewriteInstruction(fn, i, opcode, dest, 
                                  newKinds[0], newValues[0],
                                  newKinds[1], newValues[1],
                                  newKinds[2], newValues[2]);
                changed = true;
                
                if (isFoldableOpcode(opcode) &&
                    newKinds[0] == Instruction.Kinds.IMM &&
                    newKinds[1] == Instruction.Kinds.IMM) {
                    
                    int left = newValues[0];
                    int right = newValues[1];
                    
                    if ((opcode == Opcode.DIV || opcode == Opcode.MOD) && right == 0) {
                        continue;
                    }
                    
                    int result = computeOpcode(opcode, left, right);
                    
                    rewriteInstruction(fn, i, Opcode.ASSIGN, dest,
                                      Instruction.Kinds.IMM, result,
                                      Instruction.Kinds.NONE, 0,
                                      Instruction.Kinds.NONE, 0);
                    changed = true;
                    opcode = Opcode.ASSIGN;
                }
            }
            
            if (dest >= 0) {
                constants.remove(dest);
                types.remove(dest);
            }
            
            if (dest >= 0) {
                if (opcode == Opcode.ASSIGN) {
                    int kind = fn.kind(i, 0);
                    if (kind == Instruction.Kinds.IMM) {
                        constants.put(dest, fn.value(i, 0));
                        types.put(dest, TYPE_NUMERIC);
                    } else if (kind == Instruction.Kinds.LITERAL) {
                        int litIdx = fn.value(i, 0);
                        if (artifact != null && litIdx >= 0 && litIdx < artifact.getLiteralCount()) {
                            String lit = artifact.getLiteral(litIdx);
                            if (lit != null && (lit.startsWith("#NUM#") || lit.startsWith("#FLT#"))) {
                                types.put(dest, TYPE_NUMERIC);
                            } else {
                                types.put(dest, TYPE_STRING);
                            }
                        }
                    } else if (kind == Instruction.Kinds.REG) {
                        int srcReg = fn.value(i, 0);
                        Byte srcType = types.get(srcReg);
                        if (srcType != null) {
                            types.put(dest, srcType);
                        }
                    }
                } else if (opcode == Opcode.SUB || 
                           opcode == Opcode.MUL || opcode == Opcode.DIV || 
                           opcode == Opcode.MOD || opcode == Opcode.AND || 
                           opcode == Opcode.SHL || opcode == Opcode.SHR) {
                    types.put(dest, TYPE_NUMERIC);
                }
            }
        }
        
        return changed;
    }
    
    // ========== PASS 2: COPY PROPAGATION ==========
    
    private boolean copyPropagation(Function fn) {
        Map<Integer, Integer> reachingDef = new HashMap<Integer, Integer>();
        boolean changed = false;
        int instrCount = fn.instructionCount;
        
        Set<Integer> blockStarts = findBasicBlockStarts(fn);
        
        boolean anyChanged;
        do {
            anyChanged = false;
            reachingDef.clear();
            
            for (int i = 0; i < instrCount; i++) {
                if (blockStarts.contains(i)) {
                    reachingDef.clear();
                }
                
                int opcode = fn.op(i);
                int dest = fn.dest(i);
                
                boolean isSimpleCopy = (opcode == Opcode.ASSIGN && fn.kind(i, 0) == Instruction.Kinds.REG);
                
                boolean instChanged = false;
                int[] newKinds = new int[3];
                int[] newValues = new int[3];
                
                for (int pos = 0; pos < 3; pos++) {
                    newKinds[pos] = fn.kind(i, pos);
                    newValues[pos] = fn.value(i, pos);
                    
                    if (newKinds[pos] == Instruction.Kinds.REG) {
                        Integer original = reachingDef.get(newValues[pos]);
                        if (original != null && original.intValue() != newValues[pos]) {
                            newValues[pos] = original;
                            instChanged = true;
                        }
                    }
                }
                
                if (instChanged) {
                    rewriteInstruction(fn, i, opcode, dest,
                                      newKinds[0], newValues[0],
                                      newKinds[1], newValues[1],
                                      newKinds[2], newValues[2]);
                    anyChanged = true;
                    changed = true;
                }
                
                if (dest >= 0) {
                    reachingDef.remove(dest);
                    Iterator<Map.Entry<Integer, Integer>> it = reachingDef.entrySet().iterator();
                    while (it.hasNext()) {
                        if (it.next().getValue().equals(dest)) {
                            it.remove();
                        }
                    }
                }
                
                if (isSimpleCopy && dest >= 0) {
                    int finalSrc = newValues[0];
                    if (dest != finalSrc) {
                        reachingDef.put(dest, finalSrc);
                    }
                }
            }
        } while (anyChanged);
        
        return changed;
    }

    // ========== PASS 3: REDUNDANT LOAD ELIMINATION (RLE) ==========
    
    private boolean redundantLoadElimination(Function fn) {
        boolean changed = false;
        Map<LoadKey, Integer> loadCache = new HashMap<LoadKey, Integer>();
        Set<Integer> blockStarts = findBasicBlockStarts(fn);
        
        for (int i = 0; i < fn.instructionCount; i++) {
            if (blockStarts.contains(i)) {
                loadCache.clear();
            }
            
            int opcode = fn.op(i);
            int dest = fn.dest(i);
            boolean isLoad = (opcode == Opcode.LOAD);
            
            LoadKey currentKey = null;
            Integer cachedReg = null;
            
            if (isLoad) {
                currentKey = new LoadKey(
                    fn.kind(i, 0), fn.value(i, 0),
                    fn.kind(i, 1), fn.value(i, 1)
                );
                cachedReg = loadCache.get(currentKey);
                
                if (cachedReg != null) {
                    rewriteInstruction(fn, i, Opcode.ASSIGN, dest,
                                      Instruction.Kinds.REG, cachedReg,
                                      Instruction.Kinds.NONE, 0,
                                      Instruction.Kinds.NONE, 0);
                    changed = true;
                }
            } 
            
            if (dest >= 0) {
                Iterator<Map.Entry<LoadKey, Integer>> it = loadCache.entrySet().iterator();
                while (it.hasNext()) {
                    Map.Entry<LoadKey, Integer> entry = it.next();
                    LoadKey k = entry.getKey();
                    
                    if (entry.getValue().equals(dest) ||
                       (k.objKind == Instruction.Kinds.REG && k.objVal == dest) ||
                       (k.keyKind == Instruction.Kinds.REG && k.keyVal == dest)) {
                        it.remove();
                    }
                }
            }
            
            if (opcode == Opcode.STORE || opcode == Opcode.CALL) {
                loadCache.clear();
            } else if (isLoad && cachedReg == null && dest >= 0) {
                loadCache.put(currentKey, dest);
            }
        }
        
        return changed;
    }
    
    // ========== PASS 4: STRENGTH REDUCTION ==========
    
    private boolean strengthReduction(Function fn, Artifact artifact) {
        boolean changed = false;
        int instrCount = fn.instructionCount;
        
        Map<Integer, Byte> knownTypes = new HashMap<Integer, Byte>();
        Set<Integer> blockStarts = findBasicBlockStarts(fn);
        
        for (int i = 0; i < instrCount; i++) {
            if (blockStarts.contains(i)) {
                knownTypes.clear();
            }
            
            int opcode = fn.op(i);
            int dest = fn.dest(i);
            int leftReg = fn.value(i, 0);
            
            if (opcode == Opcode.ADD) {
                int rightKind = fn.kind(i, 1);
                int rightVal = fn.value(i, 1);
                
                if (rightKind == Instruction.Kinds.IMM && rightVal == 0) {
                    Byte leftType = knownTypes.get(leftReg);
                    if (leftType != null && leftType == TYPE_NUMERIC) {
                        rewriteInstruction(fn, i, Opcode.ASSIGN, dest,
                                          fn.kind(i, 0), leftReg,
                                          Instruction.Kinds.NONE, 0,
                                          Instruction.Kinds.NONE, 0);
                        changed = true;
                        continue;
                    }
                }
            }
            
            if (opcode == Opcode.SUB) {
                int rightKind = fn.kind(i, 1);
                int rightVal = fn.value(i, 1);
                
                if (rightKind == Instruction.Kinds.IMM && rightVal == 0) {
                    rewriteInstruction(fn, i, Opcode.ASSIGN, dest,
                                      fn.kind(i, 0), leftReg,
                                      Instruction.Kinds.NONE, 0,
                                      Instruction.Kinds.NONE, 0);
                    changed = true;
                    continue;
                }
            }
            
            if (opcode == Opcode.MOD) {
                int rightKind = fn.kind(i, 1);
                int rightVal = fn.value(i, 1);
                
                if (rightKind == Instruction.Kinds.IMM && isPowerOfTwo(rightVal)) {
                    int andVal = rightVal - 1;
                    rewriteInstruction(fn, i, Opcode.AND, dest,
                                      fn.kind(i, 0), leftReg,
                                      Instruction.Kinds.IMM, andVal,
                                      Instruction.Kinds.NONE, 0);
                    changed = true;
                    continue;
                }
            }
            
            if (opcode == Opcode.MUL) {
                int rightKind = fn.kind(i, 1);
                int rightVal = fn.value(i, 1);
                
                if (rightKind == Instruction.Kinds.IMM && rightVal == 0) {
                    rewriteInstruction(fn, i, Opcode.ASSIGN, dest,
                                      Instruction.Kinds.IMM, 0,
                                      Instruction.Kinds.NONE, 0,
                                      Instruction.Kinds.NONE, 0);
                    changed = true;
                    continue;
                } else if (rightKind == Instruction.Kinds.IMM && isPowerOfTwo(rightVal)) {
                    int shift = log2(rightVal);
                    rewriteInstruction(fn, i, Opcode.SHL, dest,
                                      fn.kind(i, 0), leftReg,
                                      Instruction.Kinds.IMM, shift,
                                      Instruction.Kinds.NONE, 0);
                    changed = true;
                    continue;
                }
            }
            
            if (opcode == Opcode.DIV) {
                int rightKind = fn.kind(i, 1);
                int rightVal = fn.value(i, 1);
                
                if (rightKind == Instruction.Kinds.IMM && isPowerOfTwo(rightVal)) {
                    int shift = log2(rightVal);
                    rewriteInstruction(fn, i, Opcode.SHR, dest,
                                      fn.kind(i, 0), leftReg,
                                      Instruction.Kinds.IMM, shift,
                                      Instruction.Kinds.NONE, 0);
                    changed = true;
                    continue;
                }
            }
            
            if (dest >= 0) {
                knownTypes.remove(dest);
                
                if (opcode == Opcode.ASSIGN) {
                    int kind = fn.kind(i, 0);
                    if (kind == Instruction.Kinds.IMM) {
                        knownTypes.put(dest, TYPE_NUMERIC);
                    } else if (kind == Instruction.Kinds.LITERAL) {
                        int litIdx = fn.value(i, 0);
                        if (artifact != null && litIdx >= 0 && litIdx < artifact.getLiteralCount()) {
                            String lit = artifact.getLiteral(litIdx);
                            if (lit != null && (lit.startsWith("#NUM#") || lit.startsWith("#FLT#"))) {
                                knownTypes.put(dest, TYPE_NUMERIC);
                            } else {
                                knownTypes.put(dest, TYPE_STRING);
                            }
                        }
                    }
                } else if (opcode == Opcode.SUB || 
                           opcode == Opcode.MUL || opcode == Opcode.DIV || 
                           opcode == Opcode.MOD || opcode == Opcode.AND || 
                           opcode == Opcode.SHL || opcode == Opcode.SHR) {
                    knownTypes.put(dest, TYPE_NUMERIC);
                }
            }
        }
        
        return changed;
    }
    
    // ========== PASS 5: DEAD STORE ELIMINATION ==========
    
    private boolean deadStoreElimination(Function fn) {
        Set<Integer> readRegs = new HashSet<Integer>();
        int instrCount = fn.instructionCount;
        
        for (int i = 0; i < instrCount; i++) {
            for (int pos = 0; pos < 3; pos++) {
                if (fn.kind(i, pos) == Instruction.Kinds.REG) {
                    int reg = fn.value(i, pos);
                    if (reg >= 0) readRegs.add(reg);
                }
            }
        }
        
        boolean changed = false;
        for (int i = 0; i < instrCount; i++) {
            int opcode = fn.op(i);
            int dest = fn.dest(i);
            
            if (opcode == Opcode.ASSIGN && dest >= 0) {
                if (!readRegs.contains(dest)) {
                    rewriteInstruction(fn, i, Opcode.NOP, -1,
                                      Instruction.Kinds.NONE, 0,
                                      Instruction.Kinds.NONE, 0,
                                      Instruction.Kinds.NONE, 0);
                    changed = true;
                }
            }
        }
        
        return changed;
    }
    
    // ========== PASS 6: PEEPHOLE OPTIMIZATION ==========
    
    private boolean peephole(Function fn) {
        boolean changed = false;
        int instrCount = fn.instructionCount;
        
        for (int i = 0; i < instrCount - 1; i++) {
            int opcode = fn.op(i);
            int nextOpcode = fn.op(i + 1);
            
            if (opcode == Opcode.ASSIGN && isMovableOpcode(nextOpcode)) {
                int assignSrcKind = fn.kind(i, 0);
                int assignSrcVal = fn.value(i, 0);
                int assignDest = fn.dest(i);
                
                boolean used = false;
                for (int pos = 0; pos < 3; pos++) {
                    if (fn.kind(i + 1, pos) == Instruction.Kinds.REG &&
                        fn.value(i + 1, pos) == assignDest) {
                        used = true;
                        break;
                    }
                }
                
                if (used && assignSrcKind == Instruction.Kinds.REG) {
                    int[] newKinds = new int[3];
                    int[] newValues = new int[3];
                    
                    for (int pos = 0; pos < 3; pos++) {
                        newKinds[pos] = fn.kind(i + 1, pos);
                        newValues[pos] = fn.value(i + 1, pos);
                        
                        if (newKinds[pos] == Instruction.Kinds.REG && 
                            newValues[pos] == assignDest) {
                            newValues[pos] = assignSrcVal;
                        }
                    }
                    
                    rewriteInstruction(fn, i + 1, nextOpcode, fn.dest(i + 1),
                                      newKinds[0], newValues[0],
                                      newKinds[1], newValues[1],
                                      newKinds[2], newValues[2]);
                    changed = true;
                }
            }
        }
        
        return changed;
    }

    // ========== PASS 7: NOP ELIMINATION (NOPE) ==========
    
    private boolean nopElimination(Function fn) {
        int writeIdx = 0;
        boolean changed = false;
        
        for (int readIdx = 0; readIdx < fn.instructionCount; readIdx++) {
            int opcode = fn.op(readIdx);
            int dest = fn.dest(readIdx);
            
            if (opcode == Opcode.NOP && dest < 0) {
                changed = true;
                continue;
            }
            
            if (writeIdx != readIdx) {
                fn.code[writeIdx * 2] = fn.code[readIdx * 2];
                fn.code[writeIdx * 2 + 1] = fn.code[readIdx * 2 + 1];
            }
            writeIdx++;
        }
        
        if (fn.instructionCount != writeIdx) {
            fn.instructionCount = writeIdx;
            changed = true;
        }
        
        return changed;
    }
    
    // ========== HELPER METHODS & CLASSES ==========
    
    private Set<Integer> findBasicBlockStarts(Function fn) {
        Set<Integer> blockStarts = new HashSet<Integer>();
        blockStarts.add(0);
        
        Map<Integer, Integer> labelMap = new HashMap<Integer, Integer>();
        
        for (int i = 0; i < fn.instructionCount; i++) {
            int dest = fn.dest(i);
            if (fn.op(i) == Opcode.NOP && dest >= 0) {
                labelMap.put(dest, i);
            }
        }
        
        for (int i = 0; i < fn.instructionCount; i++) {
            int opcode = fn.op(i);
            
            if (opcode == Opcode.BRANCH) {
                int targetLabel = fn.value(i, 0);
                Integer targetIdx = labelMap.get(targetLabel);
                if (targetIdx != null) {
                    blockStarts.add(targetIdx);
                }
                if (i + 1 < fn.instructionCount) {
                    blockStarts.add(i + 1);
                }
            } else if (opcode == Opcode.BRANCH_IF) {
                int targetLabel = fn.value(i, 1);
                Integer targetIdx = labelMap.get(targetLabel);
                if (targetIdx != null) {
                    blockStarts.add(targetIdx);
                }
                if (i + 1 < fn.instructionCount) {
                    blockStarts.add(i + 1);
                }
            }
        }
        
        return blockStarts;
    }
    
    private boolean isFoldableOpcode(int opcode) {
        return opcode == Opcode.ADD ||
               opcode == Opcode.SUB ||
               opcode == Opcode.MUL ||
               opcode == Opcode.DIV ||
               opcode == Opcode.MOD;
    }
    
    private boolean isComparisonOpcode(int opcode) {
        return opcode == Opcode.EQ || opcode == Opcode.NE ||
               opcode == Opcode.GT || opcode == Opcode.LT ||
               opcode == Opcode.GTE || opcode == Opcode.LTE;
    }
    
    private boolean isMovableOpcode(int opcode) {
        return isFoldableOpcode(opcode) || isComparisonOpcode(opcode);
    }
    
    private int computeOpcode(int opcode, int left, int right) {
        if (opcode == Opcode.ADD) return left + right;
        if (opcode == Opcode.SUB) return left - right;
        if (opcode == Opcode.MUL) return left * right;
        if (opcode == Opcode.DIV) return right == 0 ? 0 : left / right;
        if (opcode == Opcode.MOD) return right == 0 ? 0 : left % right;
        return 0;
    }
    
    private boolean isPowerOfTwo(int x) {
        return x > 0 && (x & (x - 1)) == 0;
    }
    
    private int log2(int x) {
        return 31 - Integer.numberOfLeadingZeros(x);
    }
    
    private void rewriteInstruction(Function fn, int idx, int opcode, int dest,
                                    int k1, int v1, int k2, int v2, int k3, int v3) {
        long inst0 = (opcode & 0xFFL) | 
                     (0L << 8) |
                     ((k1 & 0xFL) << 16) | 
                     ((k2 & 0xFL) << 20) | 
                     ((k3 & 0xFL) << 24) | 
                     (((long) dest) << 32);
                     
        long inst1 = (v1 & 0x1FFFFFL) | 
                     ((v2 & 0x1FFFFFL) << 21) | 
                     ((v3 & 0x1FFFFFL) << 42);
                     
        fn.code[idx * 2] = inst0;
        fn.code[idx * 2 + 1] = inst1;
    }

    private static final class LoadKey {
        final int objKind, objVal, keyKind, keyVal;
        
        LoadKey(int objKind, int objVal, int keyKind, int keyVal) {
            this.objKind = objKind;
            this.objVal = objVal;
            this.keyKind = keyKind;
            this.keyVal = keyVal;
        }
        
        @Override
        public boolean equals(Object o) {
            if (this == o) return true;
            if (!(o instanceof LoadKey)) return false;
            LoadKey that = (LoadKey) o;
            return objKind == that.objKind && objVal == that.objVal &&
                   keyKind == that.keyKind && keyVal == that.keyVal;
        }
        
        @Override
        public int hashCode() {
            int result = objKind;
            result = 31 * result + objVal;
            result = 31 * result + keyKind;
            result = 31 * result + keyVal;
            return result;
        }
    }
}