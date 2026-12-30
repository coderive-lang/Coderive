// Executor.java - Complete file with all dependencies from VMEntry
package cod.vm;

import cod.runtime.Values;

import cod.vm.context.Evaluator;

import cod.runtime.FunctionInvoker;

import cod.bytecode.Instruction;
import cod.bytecode.Function;
import cod.bytecode.Artifact;

import cod.error.ProgramError;
import cod.error.InternalError;
import cod.compiler.ast.node.*;
import cod.vm.types.TypeChecker;
import cod.vm.registry.GlobalRegistry;
import cod.vm.registry.LiteralRegistry;
import cod.vm.registry.NativeRegistry;
import cod.vm.handler.IOHandler;
import cod.value.Numeric;
import cod.vm.array.LazyArray;
import cod.vm.types.ArrayMath;
import cod.runtime.Ranges;
import cod.runtime.RangeFormula;

import java.util.*;

public final class Executor implements cod.runtime.FunctionInvoker {
    private final GlobalRegistry globalRegistry;
    private final LiteralRegistry literalRegistry;
    private final IOHandler ioHandler;
    private final NativeRegistry nativeRegistry;
    private Artifact currentArtifact;
    private static final boolean ENABLE_TIMEOUT = false;

    // ===== CONSTRUCTOR =====
    private Interpreter astBridge;

    /** Lets compiled code call methods of other classes through the AST interpreter. */
    public void setAstBridge(Interpreter bridge) {
        this.astBridge = bridge;
        cod.vm.handler.LambdaHandler.bytecodeInvoker = this;
    }

    public Executor(GlobalRegistry globalRegistry,
                    LiteralRegistry literalRegistry,
                    IOHandler ioHandler,
                    NativeRegistry nativeRegistry) {
        if (globalRegistry == null) {
            throw new InternalError("Executor constructed with null globalRegistry");
        }
        if (literalRegistry == null) {
            throw new InternalError("Executor constructed with null literalRegistry");
        }
        if (ioHandler == null) {
            throw new InternalError("Executor constructed with null ioHandler");
        }
        if (nativeRegistry == null) {
            throw new InternalError("Executor constructed with null nativeRegistry");
        }
        this.globalRegistry = globalRegistry;
        this.literalRegistry = literalRegistry;
        this.ioHandler = ioHandler;
        this.nativeRegistry = nativeRegistry;
    }

    // ===== FACTORY METHOD FOR FORMULA CREATION =====
    public static RangeFormula createFormula(final Function lambda,
                                            Ranges.RangeSpec domain,
                                            final Object[] capturedObjRegs,
                                            final long[] capturedPrimRegs,
                                            final int[] capturedTypes) {
        return new RangeFormula() {
            @Override
            public Object evaluate(long index, cod.runtime.FunctionInvoker exec) {
                List<Object> args = new ArrayList<Object>();
                args.add(Numeric.fromLong(index));
                return exec.invokeFunction(lambda, args, capturedObjRegs, capturedPrimRegs, capturedTypes);
            }
        };
    }

    @Override
    public Object invokeFunction(Function fn, List<Object> args, Object[] objRegs, long[] primRegs, int[] types) {
        return executeFunction(fn, args, null, objRegs, primRegs, types);
    }

    @Override
    public Object invokeClosure(cod.bytecode.Closure closure, List<Object> args) {
        return invokeClosureInFrame(closure, args, null);
    }

    private Object invokeClosureInFrame(cod.bytecode.Closure closure, List<Object> args, RuntimeState state) {
        cod.bytecode.Closure caller = currentClosure;
        currentClosure = closure;
        try {
            return executeFunction(closure.fn, args, state, closure.objRegs, closure.primRegs, closure.types);
        } finally {
            currentClosure = caller;
        }
    }

    /** A lambda call written in the program: the argument count must match (extras curry). */
    private Object callLambda(cod.bytecode.Closure closure, List<Object> args, RuntimeState state) {
        int wanted = closure.fn.parameters.length;
        List<Object> all = args;
        if (all.size() == 1 && all.get(0) instanceof List && wanted > 1) {
            all = new ArrayList<Object>((List<?>) all.get(0));
        }
        if (all.size() < wanted) {
            throw new ProgramError("Too few arguments for lambda: expected " + wanted + ", got " + all.size());
        }
        Object result = invokeClosureInFrame(closure, new ArrayList<Object>(all.subList(0, wanted)), state);
        if (all.size() == wanted) {
            return result;
        }
        Object next = unwrapSingleSlot(result);
        if (next instanceof cod.bytecode.Closure) {
            return callLambda((cod.bytecode.Closure) next,
                    new ArrayList<Object>(all.subList(wanted, all.size())), state);
        }
        throw new ProgramError("Too many arguments for lambda: expected " + wanted + ", got " + all.size());
    }

    /** A lambda with one named return slot yields that slot's value, as in AST mode. */
    private static Object unwrapSingleSlot(Object result) {
        if (result instanceof Map && ((Map<?, ?>) result).size() == 1) {
            return ((Map<?, ?>) result).values().iterator().next();
        }
        return result;
    }

    // ===== RUNTIME STATE =====
    private static final class RuntimeState {
        final Map<Object, Object> memory = new HashMap<Object, Object>();
    }

    // ===== EXECUTION =====
    public Object execute(Artifact artifact) {
        if (artifact == null) {
            throw new InternalError("Cannot execute null Artifact");
        }
        if (currentArtifact != null) {
            throw new InternalError("Executor already executing");
        }
        this.currentArtifact = artifact;
        RuntimeState state = new RuntimeState();
        try {
            if (artifact.functions == null || artifact.functions.isEmpty()) {
                throw new InternalError("No executable functions in artifact");
            }
            Function entry = null;
            for (Function fn : artifact.functions) {
                if (artifact.entryFunction != null && artifact.entryFunction.equals(fn.name)) {
                    entry = fn;
                    break;
                }
            }
            if (entry == null && !artifact.functions.isEmpty()) {
                entry = artifact.functions.get(0);
            }
            if (entry == null) {
                throw new InternalError("No entry function found in artifact");
            }
            return executeFunction(entry, new ArrayList<Object>(), state, null, null, null);
        } finally {
            currentArtifact = null;
        }
    }

    private int findMaxRegisterId(Function fn) {
        if (fn == null) {
            throw new InternalError("Function cannot be null");
        }
        int max = -1;
        for (int id : fn.parameters) {
            if (id > max) {
                max = id;
            }
        }
        for (int i = 0; i < fn.instructionCount; i++) {
            int dest = fn.dest(i);
            if (dest > max) {
                max = dest;
            }
            long inst0 = fn.code[i * 2];
            if (Instruction.kind(inst0, 0) == Instruction.Kinds.REG && fn.value(i, 0) > max) {
                max = fn.value(i, 0);
            }
            if (Instruction.kind(inst0, 1) == Instruction.Kinds.REG && fn.value(i, 1) > max) {
                max = fn.value(i, 1);
            }
            if (Instruction.kind(inst0, 2) == Instruction.Kinds.REG && fn.value(i, 2) > max) {
                max = fn.value(i, 2);
            }
        }
        return max;
    }

    /**
     * Loop formulas (FSEQ/FCOND) attach to a LazyArray. A plain range value ("let a = 0 to 5")
     * is lifted to one here, keeping values already written to it, and stored back to its register
     * so later reads see the formula.
     */
    /** A lazy formula covers every whole number between the bounds, so the loop must step by one. */
    private boolean formulaFits(Object rangeObj, int guard) {
        if (rangeObj instanceof LazyArray) return ((LazyArray) rangeObj).isIdentity();
        if (!(rangeObj instanceof Ranges.RangeSpec)) return false;
        Ranges.RangeSpec spec = (Ranges.RangeSpec) rangeObj;
        if ((spec.mutations != null && !spec.mutations.isEmpty())
                || (spec.formulas != null && !spec.formulas.isEmpty())) {
            return false;
        }
        boolean ascending = spec.start.compareTo(spec.end) <= 0;
        if (!spec.step.equals(ascending ? cod.value.Numeric.ONE : cod.value.Numeric.MINUS_ONE)) return false;
        return ascending || (guard & ~cod.pattern.ArrayLoopGuard.MORE_FOLLOW) == cod.pattern.ArrayLoopGuard.ANY_DIRECTION;
    }

    /**
     * A LazyArray layers a new formula over its earlier contents when that is safe. A plain range with
     * writes or formulas has no layers, so such a loop runs instead.
     */
    private boolean formulaTargetAccepts(Object target) {
        if (target instanceof LazyArray) return ((LazyArray) target).canTakeFormula();
        if (!(target instanceof Ranges.RangeSpec)) return true;
        Ranges.RangeSpec spec = (Ranges.RangeSpec) target;
        return (spec.mutations == null || spec.mutations.isEmpty())
                && (spec.formulas == null || spec.formulas.isEmpty());
    }

    private final List<Runnable> pendingWatches = new ArrayList<Runnable>();

    /** Watches wait for the loop's last formula, so the loop's own arrays do not freeze each other. */
    private void watchFormulaSources(final String lambdaName, final LazyArray target, final long lo,
                                     final long hi, final Object[] objRegs, boolean moreFollow) {
        final cod.vm.array.FormulaSources.Lookup lookup = new cod.vm.array.FormulaSources.Lookup() {
            public Object get(String name) {
                int id = currentArtifact.registerTable.intern(name);
                return id >= 0 && id < objRegs.length ? objRegs[id] : null;
            }
        };
        pendingWatches.add(new Runnable() {
            public void run() {
                cod.vm.array.FormulaSources.watch(
                        readsPart(lambdaName), target, lo, hi, lookup);
            }
        });
        if (!moreFollow) {
            for (Runnable r : pendingWatches) r.run();
            pendingWatches.clear();
        }
    }

    private static String readsPart(String lambdaName) {
        int bang = lambdaName.indexOf('!');
        return lambdaName.substring(lambdaName.indexOf('#') + 1, bang < 0 ? lambdaName.length() : bang);
    }

    /** Lifts every array the loop writes, then asks whether the loop could raise an error. */
    private boolean formulaIsSafe(String lambdaName, long lo, long hi, final Object[] objRegs,
                                  final long[] primRegs, final int[] types) {
        int bang = lambdaName.indexOf('!');
        if (bang < 0) return false;
        final String description = lambdaName.substring(bang + 1);
        for (String entry : description.split(";")) {
            if (!entry.startsWith("W")) continue;
            int id = currentArtifact.registerTable.intern(entry.substring(1, entry.indexOf('=')));
            if (id >= 0 && id < objRegs.length && objRegs[id] instanceof Ranges.RangeSpec
                    && formulaTargetAccepts(objRegs[id])) {
                objRegs[id] = new LazyArray(objRegs[id], typeChecker());
            }
        }
        return cod.pattern.FormulaSafety.allows(description, lo, hi, new cod.pattern.FormulaSafety.Lookup() {
            public Object get(String name) {
                int id = currentArtifact.registerTable.intern(name);
                if (id < 0 || id >= objRegs.length) return null;
                // Numbers and bools may be held unboxed.
                int mask = types[id];
                Object value = objRegs[id];
                if (mask == TypeChecker.MASK_INT) value = Numeric.fromLong(primRegs[id]);
                else if (mask == TypeChecker.MASK_BOOL) value = Boolean.valueOf(primRegs[id] != 0);
                // An array still held as a range is wrapped only to learn its size and element type.
                return value instanceof Ranges.RangeSpec ? new LazyArray(value, typeChecker()) : value;
            }
        }, typeChecker());
    }

    private Object ensureLazyFormulaTarget(Object target, long inst0, long inst1,
                                           Object[] objRegs, long[] primRegs, int[] types) {
        if (!(target instanceof Ranges.RangeSpec)) return target;
        if (Instruction.kind(inst0, 0) != Instruction.Kinds.REG) return target;
        Ranges.RangeSpec spec = (Ranges.RangeSpec) target;
        LazyArray lifted = new LazyArray(spec, typeChecker());
        if (spec.mutations != null) {
            for (Map.Entry<Long, Object> e : spec.mutations.entrySet()) {
                lifted.set(e.getKey().longValue(), e.getValue());
            }
        }
        assignRegister(Instruction.value(inst1, 0), lifted, objRegs, primRegs, types);
        return lifted;
    }

    private void assignRegister(int dest, Object value, Object[] objRegs, long[] primRegs, int[] types) {
        if (dest < 0) {
            return;
        }

        if (objRegs == null || primRegs == null || types == null) {
            throw new InternalError("Register arrays cannot be null");
        }
        if (dest >= objRegs.length || dest >= primRegs.length || dest >= types.length) {
            throw new InternalError("Register index out of bounds: " + dest);
        }

        if (value == null) {
            objRegs[dest] = null;
            types[dest] = TypeChecker.MASK_NONE;
            primRegs[dest] = 0L;
            return;
        }

        if (value instanceof TypeChecker.Value) {
            TypeChecker.Value wrapper = (TypeChecker.Value) value;
            objRegs[dest] = wrapper;
            types[dest] = wrapper.declaredMask;
            primRegs[dest] = 0L;
            return;
        }

        if (value instanceof Numeric) {
            Numeric num = (Numeric) value;
            if (num.isCompact()) {
                primRegs[dest] = num.longValue();
                types[dest] = TypeChecker.MASK_INT;
                objRegs[dest] = null;
            } else {
                objRegs[dest] = num;
                types[dest] = TypeChecker.MASK_FLOAT;
                primRegs[dest] = 0L;
            }
            return;
        }

        int mask = typeChecker().getConcreteMask(value);
        types[dest] = mask;

        if (mask == TypeChecker.MASK_INT) {
            primRegs[dest] = Values.toLong(value);
            objRegs[dest] = null;
        } else if (mask == TypeChecker.MASK_BOOL) {
            primRegs[dest] = Values.isTruthy(value) ? 1L : 0L;
            objRegs[dest] = null;
        } else {
            objRegs[dest] = value;
            primRegs[dest] = 0L;
        }
    }

    private TypeChecker typeChecker() {
        return new TypeChecker();
    }

    private Object value(long inst0, long inst1, int pos, Object[] objRegs, long[] primRegs, int[] types, RuntimeState state) {
        int kind = Instruction.kind(inst0, pos);
        int val = Instruction.value(inst1, pos);

        switch (kind) {
            case Instruction.Kinds.REG:
                if (val < 0 || val >= types.length) {
                    throw new InternalError("Register index out of bounds: " + val);
                }
                int mask = types[val];

                if (Integer.bitCount(mask & TypeChecker.MASK_PRIMITIVE) > 1) {
                    return objRegs[val];
                }

                if (mask == TypeChecker.MASK_INT) {
                    return Numeric.fromLong(primRegs[val]);
                }
                if (mask == TypeChecker.MASK_FLOAT) {
                    return objRegs[val];
                }
                if (mask == TypeChecker.MASK_BOOL) {
                    return primRegs[val] != 0 ? Boolean.TRUE : Boolean.FALSE;
                }
                return objRegs[val];

            case Instruction.Kinds.IMM:
                return Numeric.fromLong(val);

            case Instruction.Kinds.LABEL:
                return val;

            case Instruction.Kinds.FUNC:
            case Instruction.Kinds.SLOT:
                String name = currentArtifact.registerTable.getName(val);
                if (name == null) {
                    throw new InternalError("Invalid function/slot ID: " + val);
                }
                return name;

            case Instruction.Kinds.ID: {
                if (val < 0) {
                    throw new InternalError("Invalid ID value: " + val);
                }
                String idName = currentArtifact.registerTable.getName(val);
                if (idName == null) {
                    throw new InternalError("Unknown ID: " + val);
                }
                if (idName.length() >= 5 && idName.charAt(0) == '#') {
                    if (idName.startsWith("#NUM#") || idName.startsWith("#FLT#")) {
                        return Numeric.valueOf(idName.substring(5));
                    }
                    return idName;
                }
                return idName;
            }

            case Instruction.Kinds.LITERAL: {
                if (val < 0) {
                    throw new InternalError("Invalid literal ID: " + val);
                }
                if (currentArtifact == null) {
                    throw new InternalError("No current artifact for literal access");
                }
                if (val >= currentArtifact.getLiteralCount()) {
                    throw new InternalError("Literal index out of bounds: " + val + " (size: " + currentArtifact.getLiteralCount() + ")");
                }
                String literal = currentArtifact.getLiteral(val);
                if (literal == null) {
                    throw new InternalError("Null literal at index: " + val);
                }
                if (cod.compiler.Compiler.NONE_LITERAL.equals(literal)) {
                    return cod.value.NoneValue.INSTANCE;
                }
                if (literal.length() >= 5 && literal.charAt(0) == '#') {
                    if (literal.startsWith("#NUM#") || literal.startsWith("#FLT#")) {
                        return Numeric.valueOf(literal.substring(5));
                    }
                    return literal;
                }
                return literal;
            }

            default:
                throw new InternalError("Unknown operand kind: " + kind);
        }
    }

    private boolean isPrimitiveReg(int reg, int[] types) {
        if (reg < 0 || reg >= types.length) {
            return false;
        }
        int mask = types[reg];
        return mask == TypeChecker.MASK_INT || mask == TypeChecker.MASK_BOOL;
    }

    private boolean isRawStorage(int reg, int[] types) {
        if (reg < 0 || reg >= types.length) {
            return false;
        }
        int mask = types[reg];
        return mask == TypeChecker.MASK_INT || 
               mask == TypeChecker.MASK_FLOAT || 
               mask == TypeChecker.MASK_BOOL;
    }

    private int valueInt(long inst0, long inst1, int pos, Object[] objRegs, long[] primRegs, int[] types) {
        int kind = Instruction.kind(inst0, pos);
        int value = Instruction.value(inst1, pos);

        if (kind == Instruction.Kinds.REG) {
            if (value < 0 || value >= types.length) {
                throw new InternalError("Register index out of bounds: " + value);
            }
            int mask = types[value];

            if (Integer.bitCount(mask & TypeChecker.MASK_PRIMITIVE) > 1) {
                Object wrapper = objRegs[value];
                if (wrapper instanceof TypeChecker.Value) {
                    Object inner = ((TypeChecker.Value) wrapper).value;
                    if (inner instanceof Number) {
                        return ((Number) inner).intValue();
                    }
                    if (inner instanceof Boolean) {
                        return ((Boolean) inner).booleanValue() ? 1 : 0;
                    }
                    if (inner instanceof Numeric) {
                        try {
                            return (int) Values.toLongExact(inner);
                        } catch (IllegalArgumentException e) {
                            throw new ProgramError("Cannot convert fractional/large number to integer");
                        }
                    }
                }
                throw new InternalError("Invalid union value at register " + value);
            }

            if (mask == TypeChecker.MASK_INT || mask == TypeChecker.MASK_FLOAT || mask == TypeChecker.MASK_BOOL) {
                if (mask == TypeChecker.MASK_FLOAT) {
                    Object obj = objRegs[value];
                    if (obj instanceof Numeric) {
                        try {
                            return (int) ((Numeric) obj).longValueExact();
                        } catch (ArithmeticException e) {
                            throw new ProgramError("Cannot convert fractional number to integer");
                        }
                    }
                    throw new InternalError("Invalid float value at register " + value);
                }
                return (int) primRegs[value];
            }

            Object obj = objRegs[value];
            if (obj instanceof Number) {
                return ((Number) obj).intValue();
            }
            if (obj instanceof Boolean) {
                return ((Boolean) obj).booleanValue() ? 1 : 0;
            }
            if (obj instanceof Numeric) {
                try {
                    return (int) Values.toLongExact(obj);
                } catch (IllegalArgumentException e) {
                    throw new ProgramError("Cannot convert fractional/large number to integer");
                }
            }
            if (obj instanceof String) {
                return currentArtifact.registerTable.intern((String) obj);
            }
            throw new InternalError("Invalid object type at register " + value + ": " + (obj != null ? obj.getClass().getName() : "null"));
        }
        return value;
    }

    // ============================================================
    //  Core executeFunction with int[] types
    // ============================================================
    /** Returned by a frame that ended in a tail self call; the real call continues in executeFunction. */
    private static final Object TAIL_RESTART = new Object();
    private List<Object> tailArgs;
    /** The lambda whose body is running, or null. */
    private cod.bytecode.Closure currentClosure;
    private Object[] tailObjRegs;
    private long[] tailPrimRegs;
    private int[] tailTypes;

    /**
     * Runs a function. A self call in tail position does not recurse: the frame returns
     * TAIL_RESTART and this loop starts the next frame, so depth stays constant.
     */
    private Object executeFunction(Function fn, List<Object> args, RuntimeState state,
                                   Object[] initialObjRegs, long[] initialPrimRegs, int[] initialTypes) {
        List<Object> callArgs = args;
        Object[] objIn = initialObjRegs;
        long[] primIn = initialPrimRegs;
        int[] typesIn = initialTypes;
        while (true) {
            Object result = executeFunctionOnce(fn, callArgs, state, objIn, primIn, typesIn);
            if (result != TAIL_RESTART) {
                return result;
            }
            callArgs = tailArgs;
            objIn = tailObjRegs;
            primIn = tailPrimRegs;
            typesIn = tailTypes;
            tailArgs = null;
            tailObjRegs = null;
            tailPrimRegs = null;
            tailTypes = null;
        }
    }

    private Object executeFunctionOnce(Function fn, List<Object> args, RuntimeState state,
                                   Object[] initialObjRegs, long[] initialPrimRegs, int[] initialTypes) {
        if (fn == null) {
            throw new InternalError("Function cannot be null");
        }
        if (fn.code == null) {
            throw new InternalError("Function bytecode is null: " + fn.name);
        }

        int maxReg = findMaxRegisterId(fn);
        int regCapacity = maxReg + 1;
        Object[] objRegs;
        long[] primRegs;
        int[] types;
        if (initialObjRegs != null && initialPrimRegs != null && initialTypes != null) {
            objRegs = Arrays.copyOf(initialObjRegs, Math.max(initialObjRegs.length, regCapacity));
            primRegs = Arrays.copyOf(initialPrimRegs, Math.max(initialPrimRegs.length, regCapacity));
            types = Arrays.copyOf(initialTypes, Math.max(initialTypes.length, regCapacity));
        } else {
            objRegs = new Object[regCapacity];
            primRegs = new long[regCapacity];
            types = new int[regCapacity];
            for (int i = 0; i < regCapacity; i++) {
                primRegs[i] = 0L;
                types[i] = TypeChecker.MASK_NONE;
                objRegs[i] = null;
            }
        }

        List<Object> actualArgs = args;
        if (args.size() == 1 && args.get(0) instanceof List && fn.parameters.length > 1) {
            List<?> list = (List<?>) args.get(0);
            actualArgs = new ArrayList<Object>();
            for (Object item : list) {
                actualArgs.add(item);
            }
        }
        for (int i = 0; i < fn.parameters.length && i < actualArgs.size(); i++) {
            assignRegister(fn.parameters[i], actualArgs.get(i), objRegs, primRegs, types);
        }

        int[] labels = fn.resolvedLabels;
        int maxLabelId = -1;
        if (labels == null) {
            for (int i = 0; i < fn.instructionCount; i++) {
                int dest = fn.dest(i);
                if (Instruction.op(fn.code[i * 2]) == Instruction.Opcode.NOP && dest > maxLabelId) {
                    maxLabelId = dest;
                }
            }
            if (maxLabelId >= 0) {
                labels = new int[maxLabelId + 1];
                Arrays.fill(labels, -1);
                for (int i = 0; i < fn.instructionCount; i++) {
                    int dest = fn.dest(i);
                    if (Instruction.op(fn.code[i * 2]) == Instruction.Opcode.NOP && dest >= 0) {
                        labels[dest] = i;
                    }
                }
                fn.resolvedLabels = labels;
            } else {
                labels = new int[0];
                fn.resolvedLabels = labels;
            }
        } else {
            maxLabelId = labels.length - 1;
        }

        Map<String, Object> localSlots = new LinkedHashMap<String, Object>();
        long[] code = fn.code;
        int instructionCount = fn.instructionCount;
        int pc = 0;
        long startTime = System.nanoTime();
        long budgetNanos = 2000000000L;

        // Variables to handle sequential STORE instruction logic
        Object pendingStoreTarget = null;
        Object pendingStoreField = null;

        while (pc < instructionCount) {
            if (ENABLE_TIMEOUT) {
                long elapsed = System.nanoTime() - startTime;
                if (elapsed > budgetNanos) {
                    throw new ProgramError("Execution timeout: function '" + fn.name +
                            "' exceeded " + (budgetNanos / 1000000000L) + " seconds at pc=" + pc);
                }
            }
            long inst0 = code[pc * 2];
            long inst1 = code[pc * 2 + 1];
            int opcode = Instruction.op(inst0);
            int dest = Instruction.dest(inst0);

            switch (opcode) {
                case Instruction.Opcode.NOP:
                    break;

                case Instruction.Opcode.ASSIGN: {
                    int kind = Instruction.kind(inst0, 0);
                    int val = Instruction.value(inst1, 0);
                    Object valueObj;
                    if (kind == Instruction.Kinds.IMM) {
                        valueObj = Numeric.fromLong(val);
                    } else if (kind == Instruction.Kinds.REG) {
                        if (val < 0 || val >= types.length) {
                            throw new InternalError("Register index out of bounds: " + val);
                        }
                        int mask = types[val];
                        if (mask == TypeChecker.MASK_INT) {
                            valueObj = Numeric.fromLong(primRegs[val]);
                        } else if (mask == TypeChecker.MASK_FLOAT) {
                            valueObj = objRegs[val];
                        } else if (mask == TypeChecker.MASK_BOOL) {
                            valueObj = primRegs[val] != 0 ? Boolean.TRUE : Boolean.FALSE;
                        } else {
                            valueObj = objRegs[val];
                        }
                    } else {
                        valueObj = value(inst0, inst1, 0, objRegs, primRegs, types, state);
                    }
                    assignRegister(dest, valueObj, objRegs, primRegs, types);
                    break;
                }

                case Instruction.Opcode.ADD:
                case Instruction.Opcode.SUB:
                case Instruction.Opcode.MUL:
                case Instruction.Opcode.DIV:
                case Instruction.Opcode.MOD:
                case Instruction.Opcode.AND:
                case Instruction.Opcode.SHL:
                case Instruction.Opcode.SHR: {
                    int leftKind = Instruction.kind(inst0, 0);
                    int leftVal = Instruction.value(inst1, 0);
                    int rightKind = Instruction.kind(inst0, 1);
                    int rightVal = Instruction.value(inst1, 1);

                    boolean leftPrim = (leftKind == Instruction.Kinds.REG && isPrimitiveReg(leftVal, types)) ||
                                       leftKind == Instruction.Kinds.IMM;
                    boolean rightPrim = (rightKind == Instruction.Kinds.REG && isPrimitiveReg(rightVal, types)) ||
                                        rightKind == Instruction.Kinds.IMM;

                    if (leftPrim && rightPrim) {
                        long a = (leftKind == Instruction.Kinds.IMM) ? leftVal : primRegs[leftVal];
                        long b = (rightKind == Instruction.Kinds.IMM) ? rightVal : primRegs[rightVal];
                        boolean overflow = false;
                        long result = 0;
                        try {
                            if (opcode == Instruction.Opcode.ADD) {
                                result = a + b;
                                if (((a ^ result) & (b ^ result)) < 0) {
                                    overflow = true;
                                }
                            } else if (opcode == Instruction.Opcode.SUB) {
                                result = a - b;
                                if (((a ^ b) & (a ^ result)) < 0) {
                                    overflow = true;
                                }
                            } else if (opcode == Instruction.Opcode.MUL) {
                                result = a * b;
                                long absA = Math.abs(a);
                                long absB = Math.abs(b);
                                if ((absA | absB) >>> 31 != 0) {
                                    if (((b != 0) && (result / b != a)) || (a == Long.MIN_VALUE && b == -1)) {
                                        overflow = true;
                                    }
                                }
                            } else if (opcode == Instruction.Opcode.DIV) {
                                if (b == 0) {
                                    throw new ProgramError("Division by zero");
                                }
                                if (a == Long.MIN_VALUE && b == -1) {
                                    overflow = true;
                                } else if (a % b != 0) {
                                    overflow = true;
                                } else {
                                    result = a / b;
                                }
                            } else if (opcode == Instruction.Opcode.MOD) {
                                if (b == 0) {
                                    throw new ProgramError("Modulo by zero");
                                }
                                if (a == Long.MIN_VALUE && b == -1) {
                                    overflow = true;
                                } else {
                                    result = a % b;
                                }
                            } else if (opcode == Instruction.Opcode.AND) {
                                result = a & b;
                            } else if (opcode == Instruction.Opcode.SHL) {
                                result = a << b;
                            } else if (opcode == Instruction.Opcode.SHR) {
                                result = a >>> b;
                            }
                            if (!overflow) {
                                if (dest >= 0) {
                                    primRegs[dest] = result;
                                    types[dest] = TypeChecker.MASK_INT;
                                }
                                break;
                            }
                        } catch (ProgramError e) {
                            throw e;
                        }
                    }

                    Object a = value(inst0, inst1, 0, objRegs, primRegs, types, state);
                    Object b = value(inst0, inst1, 1, objRegs, primRegs, types, state);
                    if (a instanceof TypeChecker.Value) {
                        a = ((TypeChecker.Value) a).value;
                    }
                    if (b instanceof TypeChecker.Value) {
                        b = ((TypeChecker.Value) b).value;
                    }
                    Object out = evaluateMath(opcode, a, b);
                    assignRegister(dest, out, objRegs, primRegs, types);
                    break;
                }

                case Instruction.Opcode.EQ:
                case Instruction.Opcode.NE:
                case Instruction.Opcode.GT:
                case Instruction.Opcode.LT:
                case Instruction.Opcode.GTE:
                case Instruction.Opcode.LTE: {
                    int leftKind = Instruction.kind(inst0, 0);
                    int leftVal = Instruction.value(inst1, 0);
                    int rightKind = Instruction.kind(inst0, 1);
                    int rightVal = Instruction.value(inst1, 1);

                    boolean leftPrim = (leftKind == Instruction.Kinds.REG && isPrimitiveReg(leftVal, types)) ||
                                       leftKind == Instruction.Kinds.IMM;
                    boolean rightPrim = (rightKind == Instruction.Kinds.REG && isPrimitiveReg(rightVal, types)) ||
                                        rightKind == Instruction.Kinds.IMM;

                    if (leftPrim && rightPrim) {
                        long a = (leftKind == Instruction.Kinds.IMM) ? leftVal : primRegs[leftVal];
                        long b = (rightKind == Instruction.Kinds.IMM) ? rightVal : primRegs[rightVal];
                        boolean cmp = false;
                        if (opcode == Instruction.Opcode.EQ) {
                            cmp = (a == b);
                        } else if (opcode == Instruction.Opcode.NE) {
                            cmp = (a != b);
                        } else if (opcode == Instruction.Opcode.GT) {
                            cmp = (a > b);
                        } else if (opcode == Instruction.Opcode.LT) {
                            cmp = (a < b);
                        } else if (opcode == Instruction.Opcode.GTE) {
                            cmp = (a >= b);
                        } else if (opcode == Instruction.Opcode.LTE) {
                            cmp = (a <= b);
                        }
                        if (dest >= 0) {
                            primRegs[dest] = cmp ? 1L : 0L;
                            types[dest] = TypeChecker.MASK_BOOL;
                        }
                        break;
                    }

                    Object a = value(inst0, inst1, 0, objRegs, primRegs, types, state);
                    Object b = value(inst0, inst1, 1, objRegs, primRegs, types, state);
                    if (a instanceof TypeChecker.Value) {
                        a = ((TypeChecker.Value) a).value;
                    }
                    if (b instanceof TypeChecker.Value) {
                        b = ((TypeChecker.Value) b).value;
                    }
                    Boolean out = evaluateCompare(opcode, a, b);
                    if (dest >= 0) {
                        primRegs[dest] = out.booleanValue() ? 1L : 0L;
                        types[dest] = TypeChecker.MASK_BOOL;
                    }
                    break;
                }

                case Instruction.Opcode.BRANCH: {
                    int labelId = valueInt(inst0, inst1, 0, objRegs, primRegs, types);
                    if (labelId >= 0 && labelId <= maxLabelId && labels[labelId] != -1) {
                        pc = labels[labelId];
                        continue;
                    }
                    throw new InternalError("Unknown branch label: " + labelId);
                }

                case Instruction.Opcode.BRANCH_IF: {
                    int condKind = Instruction.kind(inst0, 0);
                    int condVal = Instruction.value(inst1, 0);
                    boolean isTrue = false;
                    if (condKind == Instruction.Kinds.REG && condVal >= 0 && condVal < types.length) {
                        int mask = types[condVal];
                        if (mask == TypeChecker.MASK_INT || mask == TypeChecker.MASK_BOOL) {
                            isTrue = primRegs[condVal] != 0L;
                        } else if (mask == TypeChecker.MASK_FLOAT) {
                            Object obj = objRegs[condVal];
                            if (obj instanceof Numeric) {
                                isTrue = !((Numeric) obj).isZero();
                            } else {
                                isTrue = Values.isTruthy(obj);
                            }
                        } else {
                            isTrue = Values.isTruthy(objRegs[condVal]);
                        }
                    } else if (condKind == Instruction.Kinds.IMM) {
                        isTrue = condVal != 0;
                    } else {
                        isTrue = Values.isTruthy(value(inst0, inst1, 0, objRegs, primRegs, types, state));
                    }
                    if (isTrue) {
                        int labelId = valueInt(inst0, inst1, 1, objRegs, primRegs, types);
                        if (labelId >= 0 && labelId <= maxLabelId && labels[labelId] != -1) {
                            pc = labels[labelId];
                            continue;
                        }
                        throw new InternalError("Unknown branch-if label: " + labelId);
                    }
                    break;
                }

                case Instruction.Opcode.CLOSURE: {
                    int funcId = valueInt(inst0, inst1, 0, objRegs, primRegs, types);
                    String funcName = currentArtifact.registerTable.getName(funcId);
                    Function target = null;
                    for (Function f : currentArtifact.functions) {
                        if (funcName.equals(f.name)) {
                            target = f;
                            break;
                        }
                    }
                    if (target == null) throw new InternalError("Undefined closure function: " + funcName);
                    assignRegister(dest, new cod.bytecode.Closure(target, objRegs, primRegs, types, currentClosure), objRegs, primRegs, types);
                    break;
                }

                case Instruction.Opcode.SELF: {
                    int level = valueInt(inst0, inst1, 0, objRegs, primRegs, types);
                    if (level < 0) {
                        throw new ProgramError("Self-call level cannot be negative: " + level);
                    }
                    cod.bytecode.Closure ancestor = null;
                    if (level > 0) {
                        ancestor = currentClosure;
                        for (int up = 0; up < level && ancestor != null; up++) {
                            ancestor = ancestor.parent;
                        }
                        if (ancestor == null) {
                            throw new ProgramError("Lambda self-call level '^~" + level
                                    + "(...)' is out of range for current nesting.");
                        }
                    }
                    List<Object> selfArgs = new ArrayList<Object>();
                    if (Instruction.kind(inst0, 1) != Instruction.Kinds.NONE) {
                        selfArgs.add(value(inst0, inst1, 1, objRegs, primRegs, types, state));
                    }
                    if (Instruction.kind(inst0, 2) != Instruction.Kinds.NONE) {
                        selfArgs.add(value(inst0, inst1, 2, objRegs, primRegs, types, state));
                    }
                    if ((Instruction.flags(inst0) & Instruction.Flags.TAIL) != 0) {
                        tailArgs = selfArgs;
                        tailObjRegs = objRegs;
                        tailPrimRegs = primRegs;
                        tailTypes = types;
                        return TAIL_RESTART;
                    }
                    Object selfResult = ancestor != null
                            ? callLambda(ancestor, selfArgs, state)
                            : executeFunction(fn, selfArgs, state, objRegs, primRegs, types);
                    assignRegister(dest, selfResult, objRegs, primRegs, types);
                    break;
                }

                case Instruction.Opcode.NCALL: {
                    int funcId = valueInt(inst0, inst1, 0, objRegs, primRegs, types);
                    String funcName = currentArtifact.registerTable.getName(funcId);
                    if (funcName == null) {
                        throw new InternalError("Unknown function ID for NCALL: " + funcId);
                    }

                    List<Object> callArgs = new ArrayList<Object>();
                    if (Instruction.kind(inst0, 1) != Instruction.Kinds.NONE) {
                        callArgs.add(value(inst0, inst1, 1, objRegs, primRegs, types, state));
                    }
                    if (Instruction.kind(inst0, 2) != Instruction.Kinds.NONE) {
                        callArgs.add(value(inst0, inst1, 2, objRegs, primRegs, types, state));
                    }

                    if ("__is".equals(funcName) && callArgs.size() == 2) {
                        assignRegister(dest, cod.vm.types.IsTest.test(callArgs.get(0), callArgs.get(1)) ? Boolean.TRUE : Boolean.FALSE, objRegs, primRegs, types);
                        break;
                    }

                    // Use the shared GlobalRegistry from VMEntry
                    if (globalRegistry != null && globalRegistry.isGlobal(funcName)) {
                        try {
                            Object result = globalRegistry.executeGlobal(funcName, callArgs);
                            assignRegister(dest, result, objRegs, primRegs, types);
                            break;
                        } catch (ProgramError e) {
                            throw e;
                        } catch (Exception e) {
                            throw new InternalError("Global function execution failed: " + funcName, e);
                        }
                    }

                    // Try native registry
                    if (nativeRegistry != null && nativeRegistry.isNative(funcName)) {
                        try {
                            Object result = nativeRegistry.executeNative(funcName, callArgs);
                            assignRegister(dest, result, objRegs, primRegs, types);
                            break;
                        } catch (ProgramError e) {
                            throw e;
                        } catch (Exception e) {
                            throw new InternalError("Native function execution failed: " + funcName, e);
                        }
                    }

                    // Fall through to regular CALL
                }
                case Instruction.Opcode.CALL: {
                    int funcId = valueInt(inst0, inst1, 0, objRegs, primRegs, types);
                    String funcName = currentArtifact.registerTable.getName(funcId);
                    if (funcName == null) {
                        throw new InternalError("Undefined function ID: " + funcId);
                    }
                    List<Object> callArgs = new ArrayList<Object>();
                    if (Instruction.kind(inst0, 1) != Instruction.Kinds.NONE) {
                        callArgs.add(value(inst0, inst1, 1, objRegs, primRegs, types, state));
                    }
                    if (Instruction.kind(inst0, 2) != Instruction.Kinds.NONE) {
                        callArgs.add(value(inst0, inst1, 2, objRegs, primRegs, types, state));
                    }
                    Function target = null;
                    for (Function f : currentArtifact.functions) {
                        if (funcName.equals(f.name)) {
                            target = f;
                            break;
                        }
                    }
                    if (target == null) {
                        // name(...) with no function of that name: a local holding a lambda value.
                        if (funcId >= 0 && funcId < objRegs.length && objRegs[funcId] instanceof cod.bytecode.Closure) {
                            cod.bytecode.Closure c = (cod.bytecode.Closure) objRegs[funcId];
                            Object res = unwrapSingleSlot(callLambda(c, callArgs, state));
                            assignRegister(dest, res, objRegs, primRegs, types);
                            break;
                        }
                    }
                    if (target == null) {
                        throw new InternalError("Undefined function: " + funcName);
                    }
                    // A named function is not inside any lambda.
                    cod.bytecode.Closure callerClosure = currentClosure;
                    if (target != fn) currentClosure = null;
                    Object callResult;
                    try {
                        callResult = executeFunction(target, callArgs, state, objRegs, primRegs, types);
                    } finally {
                        currentClosure = callerClosure;
                    }
                    assignRegister(dest, callResult, objRegs, primRegs, types);
                    break;
                }
                                case Instruction.Opcode.CALLSTATIC: {
                    int funcId = valueInt(inst0, inst1, 0, objRegs, primRegs, types);
                    String qualifiedName = currentArtifact.registerTable.getName(funcId);
                    Object argsObj = value(inst0, inst1, 1, objRegs, primRegs, types, state);
                    List<Object> rawArgs = new ArrayList<Object>();
                    if (argsObj instanceof List) {
                        rawArgs.addAll((List<?>) argsObj);
                    } else if (argsObj != null) {
                        rawArgs.add(argsObj);
                    }
                    List<Object> callArgs = new ArrayList<Object>();
                    for (Object a : rawArgs) {
                        boolean skipped = a instanceof String
                                && cod.compiler.Compiler.SKIPPED_ARGUMENT_MARKER.equals(a);
                        callArgs.add(skipped ? Interpreter.SKIPPED_ARGUMENT : a);
                    }
                    if (astBridge == null) {
                        throw new InternalError("No AST bridge for static call: " + qualifiedName);
                    }
                    int dot = qualifiedName.lastIndexOf('.');
                    cod.compiler.ast.node.MethodCall staticCall =
                            cod.compiler.ast.Factory.createMethodCall(qualifiedName.substring(dot + 1), qualifiedName, null);
                    staticCall.runtimeArgs = callArgs;
                    Object staticResult;
                    astBridge.pushContext(new cod.vm.context.ExecutionContext(null, new HashMap<String, Object>(), null, null, typeChecker()));
                    try {
                        staticResult = astBridge.visit(staticCall);
                    } finally {
                        astBridge.popContext();
                    }
                    assignRegister(dest, staticResult, objRegs, primRegs, types);
                    break;
                }

                case Instruction.Opcode.UNSAFE: {
                    int allow = valueInt(inst0, inst1, 0, objRegs, primRegs, types);
                    if (allow != 0) {
                        cod.vm.context.ExecutionContext.enterUnsafeCommitAllowance();
                    } else {
                        cod.vm.context.ExecutionContext.exitUnsafeCommitAllowance();
                    }
                    break;
                }

                case Instruction.Opcode.NEW: {
                    int classId = valueInt(inst0, inst1, 0, objRegs, primRegs, types);
                    String className = currentArtifact.registerTable.getName(classId);
                    Object argsObj = value(inst0, inst1, 1, objRegs, primRegs, types, state);
                    List<Object> ctorArgs = new ArrayList<Object>();
                    if (argsObj instanceof List) {
                        for (Object a : (List<?>) argsObj) {
                            boolean skipped = a instanceof String
                                    && cod.compiler.Compiler.SKIPPED_ARGUMENT_MARKER.equals(a);
                            ctorArgs.add(skipped ? Interpreter.SKIPPED_ARGUMENT : a);
                        }
                    } else if (argsObj != null) {
                        ctorArgs.add(argsObj);
                    }
                    List<String> ctorNames = null;
                    if (Instruction.kind(inst0, 2) != Instruction.Kinds.NONE) {
                        int namesId = valueInt(inst0, inst1, 2, objRegs, primRegs, types);
                        String joined = currentArtifact.registerTable.getName(namesId);
                        ctorNames = new ArrayList<String>();
                        for (String n : joined.split(",", -1)) {
                            ctorNames.add(n.isEmpty() ? null : n);
                        }
                    }
                    if (astBridge == null) {
                        throw new InternalError("No AST bridge for constructor: " + className);
                    }
                    Object created = astBridge.constructObject(className, ctorArgs, ctorNames);
                    assignRegister(dest, created, objRegs, primRegs, types);
                    break;
                }

                case Instruction.Opcode.TCALL: {
                    int funcId = valueInt(inst0, inst1, 0, objRegs, primRegs, types);
                    String funcName = currentArtifact.registerTable.getName(funcId);
                    if (funcName == null) {
                        throw new InternalError("Undefined function ID: " + funcId);
                    }
                    Object targetObj = value(inst0, inst1, 1, objRegs, primRegs, types, state);
                    
                    List<Object> callArgs = new ArrayList<Object>();
                    if (Instruction.kind(inst0, 2) != Instruction.Kinds.NONE) {
                        Object argsObj = value(inst0, inst1, 2, objRegs, primRegs, types, state);
                        if (argsObj instanceof List) {
                            callArgs.addAll((List<?>) argsObj);
                        } else {
                            callArgs.add(argsObj);
                        }
                    }

                    if ("__invoke".equals(funcName) && targetObj instanceof cod.bytecode.Closure) {
                        Object invoked = unwrapSingleSlot(callLambda((cod.bytecode.Closure) targetObj, callArgs, state));
                        assignRegister(dest, invoked, objRegs, primRegs, types);
                        break;
                    }
                    if ("__invoke".equals(funcName) && targetObj instanceof Function) {
                        Object invoked = executeFunction((Function) targetObj, callArgs, state, objRegs, primRegs, types);
                        assignRegister(dest, invoked, objRegs, primRegs, types);
                        break;
                    }

                    if ("coerceTargetType".equals(funcName) && targetObj instanceof LazyArray) {
                        if (!callArgs.isEmpty() && callArgs.get(0) instanceof String) {
                            ((LazyArray) targetObj).coerceTargetType((String) callArgs.get(0));
                        }
                        assignRegister(dest, targetObj, objRegs, primRegs, types);
                        break;
                    }

                    // Typed declarations emit coerceTargetType for every value. Scalars need no
                    // array-specific coercion, so pass them through unchanged.
                    if ("coerceTargetType".equals(funcName)) {
                        assignRegister(dest, targetObj, objRegs, primRegs, types);
                        break;
                    }

                    // this.name() where there is no instance (such as in main) is a plain call.
                    if (targetObj == null && "this".equals(currentArtifact.registerTable.getName(
                            Instruction.value(inst1, 1)))) {
                        Function self = null;
                        for (Function f : currentArtifact.functions) {
                            if (funcName.equals(f.name)) {
                                self = f;
                                break;
                            }
                        }
                        if (self != null) {
                            cod.bytecode.Closure callerClosure = currentClosure;
                            if (self != fn) currentClosure = null;
                            Object selfResult;
                            try {
                                selfResult = executeFunction(self, callArgs, state, objRegs, primRegs, types);
                            } finally {
                                currentClosure = callerClosure;
                            }
                            assignRegister(dest, unwrapSingleSlot(selfResult), objRegs, primRegs, types);
                            break;
                        }
                    }

                    if (targetObj instanceof cod.runtime.ObjectInstance && astBridge != null) {
                        Object objResult = astBridge.invokeObjectMethod((cod.runtime.ObjectInstance) targetObj, funcName, callArgs);
                        assignRegister(dest, objResult, objRegs, primRegs, types);
                        break;
                    }

                    if (literalRegistry != null && literalRegistry.hasMethod(targetObj, funcName)) {
                        try {
                            cod.vm.context.ExecutionContext dummyCtx = new cod.vm.context.ExecutionContext(null, new HashMap<String, Object>(), null, null, typeChecker());
                            Object result = literalRegistry.handleMethod(targetObj, funcName, callArgs, dummyCtx);
                            assignRegister(dest, result, objRegs, primRegs, types);
                            break;
                        } catch (ProgramError e) {
                            throw e;
                        } catch (Exception e) {
                            throw new InternalError("Targeted literal method failed: " + funcName, e);
                        }
                    }

                    throw new ProgramError("Undefined method '" + funcName + "' on target " + (targetObj != null ? targetObj.getClass().getSimpleName() : "null"));
                }

                                     case Instruction.Opcode.LOAD: {
                    Object source = value(inst0, inst1, 0, objRegs, primRegs, types, state);
                    int fieldId = valueInt(inst0, inst1, 1, objRegs, primRegs, types);
                    String fieldName = currentArtifact.registerTable.getName(fieldId);
                    if (fieldName == null) {
                        throw new InternalError("Unknown field ID: " + fieldId);
                    }
                    
                    // Fast-paths for size/length to completely avoid Java autoboxing overhead
                    if (LiteralRegistry._SIZE.equals(fieldName) || LiteralRegistry._LENGTH.equals(fieldName)) {
                        if (source instanceof List) {
                            long sz = ((List<?>) source).size();
                            if (dest >= 0) {
                                primRegs[dest] = sz;
                                types[dest] = TypeChecker.MASK_INT;
                            }
                            break;
                        }
                        if (source instanceof Ranges.RangeSpec) {
                            long sz = ((Ranges.RangeSpec) source).size();
                            if (dest >= 0) {
                                primRegs[dest] = sz;
                                types[dest] = TypeChecker.MASK_INT;
                            }
                            break;
                        }
                        if (source instanceof LazyArray) {
                            long sz = ((LazyArray) source).size();
                            if (dest >= 0) {
                                primRegs[dest] = sz;
                                types[dest] = TypeChecker.MASK_INT;
                            }
                            break;
                        }
                        if (source instanceof String) {
                            long sz = ((String) source).length();
                            if (dest >= 0) {
                                primRegs[dest] = sz;
                                types[dest] = TypeChecker.MASK_INT;
                            }
                            break;
                        }
                    }

                    // Fallback to LiteralRegistry for complex properties
                    if (literalRegistry != null && literalRegistry.hasProperty(source, fieldName)) {
                        try {
                            cod.vm.context.ExecutionContext dummyCtx = new cod.vm.context.ExecutionContext(null, new HashMap<String, Object>(), null, null, typeChecker());
                            Object result = literalRegistry.handleProperty(source, fieldName, dummyCtx);
                            assignRegister(dest, result, objRegs, primRegs, types);
                            break;
                        } catch (ProgramError e) {
                            throw e;
                        } catch (Exception e) {
                            throw new InternalError("Literal property access failed: " + fieldName, e);
                        }
                    }
                    
                    if (source instanceof Map) {
                        Object val = ((Map<?, ?>) source).get(fieldName);
                        assignRegister(dest, val, objRegs, primRegs, types);
                        break;
                    }
                    if (source instanceof List) {
                        List<Object> list = (List<Object>) source;
                        try {
                            int index = Integer.parseInt(fieldName);
                            if (index >= 0 && index < list.size()) {
                                Object val = list.get(index);
                                assignRegister(dest, val, objRegs, primRegs, types);
                                break;
                            }
                        } catch (NumberFormatException e) {
                        }
                        if (dest >= 0) {
                            objRegs[dest] = null;
                            types[dest] = TypeChecker.MASK_NONE;
                        }
                        break;
                    }
                    if (source instanceof Ranges.RangeSpec) {
                        Ranges.RangeSpec r = (Ranges.RangeSpec) source;
                        try {
                            long index = Long.parseLong(fieldName);
                            if (index < 0) {
                                index += r.size();
                            }
                            Object val = RangeEvaluator.evaluate(r, index, this);
                            assignRegister(dest, val, objRegs, primRegs, types);
                            break;
                        } catch (NumberFormatException e) {
                            if (dest >= 0) {
                                objRegs[dest] = null;
                                types[dest] = TypeChecker.MASK_NONE;
                            }
                            break;
                        }
                    }
                    if (source instanceof cod.runtime.ObjectInstance && astBridge != null) {
                        assignRegister(dest, astBridge.readObjectField((cod.runtime.ObjectInstance) source, fieldName, currentArtifact.typeSnapshot), objRegs, primRegs, types);
                        break;
                    }
                    if (dest >= 0) {
                        objRegs[dest] = null;
                        types[dest] = TypeChecker.MASK_NONE;
                    }
                    break;
                }

                case Instruction.Opcode.STORE: {
                    Object target = value(inst0, inst1, 0, objRegs, primRegs, types, state);
                    Object fieldOrValue = value(inst0, inst1, 1, objRegs, primRegs, types, state);
                    if (pendingStoreTarget == null) {
                        pendingStoreTarget = target;
                        pendingStoreField = fieldOrValue;
                    } else {
                        if (pendingStoreTarget instanceof Map) {
                            @SuppressWarnings("unchecked")
                            Map<Object, Object> map = (Map<Object, Object>) pendingStoreTarget;
                            map.put(pendingStoreField, fieldOrValue);
                        } else if (pendingStoreTarget instanceof cod.runtime.ObjectInstance && astBridge != null) {
                            astBridge.writeObjectField((cod.runtime.ObjectInstance) pendingStoreTarget,
                                (String) pendingStoreField, fieldOrValue, currentArtifact.typeSnapshot);
                        }
                        pendingStoreTarget = null;
                        pendingStoreField = null;
                    }
                    break;
                }
                
                case Instruction.Opcode.RETURN:
                    return value(inst0, inst1, 0, objRegs, primRegs, types, state);

                                case Instruction.Opcode.RANGE: {
                    // The compiler officially uses a 1-operand RANGE instruction to allocate empty arrays.
                    if (Instruction.kind(inst0, 1) == Instruction.Kinds.NONE) {
                        assignRegister(dest, new ArrayList<Object>(), objRegs, primRegs, types);
                        break;
                    }
                    
                    Object start = value(inst0, inst1, 0, objRegs, primRegs, types, state);
                    Object end = value(inst0, inst1, 1, objRegs, primRegs, types, state);
                    Numeric startNum = toNumeric(start);
                    Numeric endNum = toNumeric(end);
                    Numeric stepNum = Ranges.resolveStep(startNum, endNum, null);
                    Ranges.RangeSpec range = new Ranges.RangeSpec(startNum, endNum, stepNum);
                    assignRegister(dest, range, objRegs, primRegs, types);
                    break;
                }

                case Instruction.Opcode.RANGE_S: {
                    Object start = value(inst0, inst1, 0, objRegs, primRegs, types, state);
                    Object end = value(inst0, inst1, 1, objRegs, primRegs, types, state);
                    Object step = value(inst0, inst1, 2, objRegs, primRegs, types, state);
                    Numeric startNum = toNumeric(start);
                    Numeric endNum = toNumeric(end);
                    Numeric stepNum = toNumeric(step);
                    stepNum = Ranges.resolveStep(startNum, endNum, stepNum);
                    Ranges.RangeSpec range = new Ranges.RangeSpec(startNum, endNum, stepNum);
                    assignRegister(dest, range, objRegs, primRegs, types);
                    break;
                }

                case Instruction.Opcode.LSIZE: {
                    Object array = value(inst0, inst1, 0, objRegs, primRegs, types, state);
                    long sz = 0;
                    if (array instanceof Ranges.RangeSpec) {
                        sz = ((Ranges.RangeSpec) array).size();
                    } else if (array instanceof LazyArray) {
                        sz = ((LazyArray) array).size();
                    } else if (array instanceof List) {
                        sz = ((List<?>) array).size();
                    } else if (array instanceof String) {
                        sz = ((String) array).length();
                    }
                    if (dest >= 0) {
                        primRegs[dest] = sz;
                        types[dest] = TypeChecker.MASK_INT;
                    }
                    break;
                }

                case Instruction.Opcode.LSTEP: {
                    Object stepObj = value(inst0, inst1, 0, objRegs, primRegs, types, state);
                    long step = toNumeric(stepObj).longValue();
                    if (step <= 0) {
                        throw new ProgramError("Array step must be positive");
                    }
                    if (dest >= 0) {
                        primRegs[dest] = step;
                        types[dest] = TypeChecker.MASK_INT;
                    }
                    break;
                }

                                case Instruction.Opcode.LGET: {
                    Object array = value(inst0, inst1, 0, objRegs, primRegs, types, state);
                    Object indexObj = value(inst0, inst1, 1, objRegs, primRegs, types, state);
                    Object val = null;

                    if (array instanceof List && !(array instanceof LazyArray)
                            && (indexObj instanceof Numeric || indexObj instanceof Integer || indexObj instanceof Long)) {
                        long at = indexObj instanceof Numeric ? ((Numeric) indexObj).longValue() : ((Number) indexObj).longValue();
                        int size = ((List<?>) array).size();
                        if (at >= size || at < -(long) size) {
                            throw new ProgramError("Index out of bounds: " + at + " for array of size " + size);
                        }
                    }

                    if (array instanceof Map && !(indexObj instanceof Ranges.RangeSpec) && !(indexObj instanceof List)) {
                        // Named return slots are stored by name. Destructuring reads them by position,
                        // which is declaration order (the map is insertion-ordered).
                        Map<?, ?> slots = (Map<?, ?>) array;
                        long pos = toLongIndex(indexObj);
                        if (pos >= 0 && pos < slots.size()) {
                            int i = 0;
                            for (Object slotValue : slots.values()) {
                                if (i++ == pos) { val = slotValue; break; }
                            }
                        }
                    } else if (indexObj instanceof Ranges.RangeSpec) {
                        Ranges.RangeSpec r = (Ranges.RangeSpec) indexObj;
                        if (array instanceof LazyArray) {
                            val = ((LazyArray) array).getRange(r);
                        } else if (array instanceof List) {
                            val = getListRange((List<Object>) array, r);
                        } else if (array instanceof String) {
                            val = getStringRange((String) array, r);
                        } else {
                            throw new ProgramError("Cannot apply range index to " + (array != null ? array.getClass().getSimpleName() : "null"));
                        }
                    } else if (indexObj instanceof List) {
                        List<?> listIdx = (List<?>) indexObj;
                        if (!listIdx.isEmpty() && listIdx.get(0) instanceof Ranges.RangeSpec) {
                            @SuppressWarnings("unchecked")
                            List<Ranges.RangeSpec> ranges = (List<Ranges.RangeSpec>) listIdx;
                            if (array instanceof LazyArray) {
                                val = ((LazyArray) array).getMultiRange(ranges);
                            } else if (array instanceof List) {
                                val = getListMultiRange((List<Object>) array, ranges);
                            } else if (array instanceof String) {
                                StringBuilder joined = new StringBuilder();
                                for (Ranges.RangeSpec range : ranges) {
                                    joined.append(getStringRange((String) array, range));
                                }
                                val = joined.toString();
                            }
                        } else {
                            // Tuple indexing fallback
                            Object current = array;
                            for (Object rawIdx : listIdx) {
                                long idx = toLongIndex(rawIdx);
                                if (current instanceof LazyArray) {
                                    current = ((LazyArray) current).get(idx);
                                } else if (current instanceof List) {
                                    int sz = ((List<?>) current).size();
                                    int at = (int) Ranges.wrapNegativeIndex(idx, sz);
                                    if (at < 0 || at >= sz) {
                                        throw new ProgramError("Index out of bounds: " + at + " for array of size " + sz);
                                    }
                                    current = ((List<?>) current).get(at);
                                } else if (current instanceof Ranges.RangeSpec) {
                                    Ranges.RangeSpec spec = (Ranges.RangeSpec) current;
                                    long at = Ranges.wrapNegativeIndex(idx, spec.size());
                                    if (at < 0 || at >= spec.size()) {
                                        throw new ProgramError("Index out of bounds: " + at + " for range of size " + spec.size());
                                    }
                                    current = RangeEvaluator.evaluate(spec, at, this);
                                } else {
                                    throw new ProgramError("Cannot apply index to " + (current != null ? current.getClass().getSimpleName() : "null"));
                                }
                            }
                            val = current;
                        }
                    } else {
                        long index = toLongIndex(indexObj);
                        if (array instanceof Ranges.RangeSpec) {
                            val = RangeEvaluator.evaluate((Ranges.RangeSpec) array, index, this);
                        } else if (array instanceof LazyArray) {
                            val = ((LazyArray) array).get(index);
                        } else if (array instanceof List) {
                            int sz = ((List<?>) array).size();
                            int idx = (int) Ranges.wrapNegativeIndex(index, sz);
                            val = ((List<?>) array).get(idx);
                        } else if (array instanceof String) {
                            String s = (String) array;
                            int idx = (int) Ranges.wrapNegativeIndex(index, s.length());
                            val = String.valueOf(s.charAt(idx));
                        } else {
                            throw new ProgramError("Cannot apply index to " + (array != null ? array.getClass().getSimpleName() : "null"));
                        }
                    }
                    assignRegister(dest, val, objRegs, primRegs, types);
                    break;
                }

                                case Instruction.Opcode.LSET: {
                    Object array = value(inst0, inst1, 0, objRegs, primRegs, types, state);
                    Object indexObj = value(inst0, inst1, 1, objRegs, primRegs, types, state);
                    Object val = value(inst0, inst1, 2, objRegs, primRegs, types, state);
                    
                    if (indexObj instanceof Ranges.RangeSpec) {
                        Ranges.RangeSpec r = (Ranges.RangeSpec) indexObj;
                        if (array instanceof LazyArray) {
                            ((LazyArray) array).setRange(r, val);
                        } else if (array instanceof List) {
                            @SuppressWarnings("unchecked")
                            List<Object> list = (List<Object>) array;
                            setListRange(list, r, val);
                        } else {
                            throw new ProgramError("Cannot set range index on " + (array != null ? array.getClass().getSimpleName() : "null"));
                        }
                    } else if (indexObj instanceof List) {
                        List<?> listIdx = (List<?>) indexObj;
                        if (!listIdx.isEmpty() && listIdx.get(0) instanceof Ranges.RangeSpec) {
                            @SuppressWarnings("unchecked")
                            List<Ranges.RangeSpec> ranges = (List<Ranges.RangeSpec>) listIdx;
                            if (array instanceof LazyArray) {
                                ((LazyArray) array).setMultiRange(ranges, val);
                            } else if (array instanceof List) {
                                @SuppressWarnings("unchecked")
                                List<Object> list = (List<Object>) array;
                                setListMultiRange(list, ranges, val);
                            }
                        } else {
                            // Tuple indexing assignment
                            Object current = array;
                            for (int i = 0; i < listIdx.size() - 1; i++) {
                                long idx = toLongIndex(listIdx.get(i));
                                if (current instanceof LazyArray) {
                                    current = ((LazyArray) current).get(idx);
                                } else if (current instanceof List) {
                                    int sz = ((List<?>) current).size();
                                    int at = (int) Ranges.wrapNegativeIndex(idx, sz);
                                    if (at < 0 || at >= sz) {
                                        throw new ProgramError("Index out of bounds: " + at + " for array of size " + sz);
                                    }
                                    current = ((List<?>) current).get(at);
                                } else if (current instanceof Ranges.RangeSpec) {
                                    Ranges.RangeSpec spec = (Ranges.RangeSpec) current;
                                    current = RangeEvaluator.evaluate(spec, Ranges.wrapNegativeIndex(idx, spec.size()), this);
                                } else {
                                    throw new ProgramError("Cannot apply index to " + (current != null ? current.getClass().getSimpleName() : "null"));
                                }
                            }
                            long lastIdx = toLongIndex(listIdx.get(listIdx.size() - 1));
                            if (current instanceof LazyArray) {
                                ((LazyArray) current).set(lastIdx, val);
                            } else if (current instanceof Ranges.RangeSpec) {
                                Ranges.RangeSpec spec = (Ranges.RangeSpec) current;
                                long at = Ranges.wrapNegativeIndex(lastIdx, spec.size());
                                if (at < 0 || at >= spec.size()) {
                                    throw new ProgramError("Index out of bounds: " + at + " for range of size " + spec.size());
                                }
                                spec.set(at, val);
                            } else if (current instanceof List) {
                                @SuppressWarnings("unchecked")
                                List<Object> list = (List<Object>) current;
                                setListElement(list, lastIdx, val);
                            }
                        }
                    } else {
                        long index = toLongIndex(indexObj);
                        if (array instanceof LazyArray) {
                            ((LazyArray) array).set(index, val);
                        } else if (array instanceof Ranges.RangeSpec) {
                            // Writes stay lazy: the range keeps its formula and stores only the overwritten index.
                            ((Ranges.RangeSpec) array).set(index, val);
                        } else if (array instanceof List) {
                            @SuppressWarnings("unchecked")
                            List<Object> list = (List<Object>) array;
                            setListElement(list, index, val);
                        } else {
                            throw new ProgramError("Cannot set index on " + (array != null ? array.getClass().getSimpleName() : "null"));
                        }
                    }
                    break;
                }

                case Instruction.Opcode.LCOMMIT: {
                    Object array = value(inst0, inst1, 0, objRegs, primRegs, types, state);
                    if (array instanceof LazyArray) {
                        ((LazyArray) array).commitUpdates();
                    }
                    break;
                }

                case Instruction.Opcode.SGET: {
                    String slotName = (String) value(inst0, inst1, 0, objRegs, primRegs, types, state);
                    Object val = localSlots.get(slotName);
                    assignRegister(dest, val, objRegs, primRegs, types);
                    break;
                }

                case Instruction.Opcode.SSET: {
                    String slotName = (String) value(inst0, inst1, 0, objRegs, primRegs, types, state);
                    Object val = value(inst0, inst1, 1, objRegs, primRegs, types, state);
                    localSlots.put(slotName, val);
                    break;
                }

                case Instruction.Opcode.SRET: {
                    return localSlots;
                }

                case Instruction.Opcode.SNPACK: {
                    break;
                }

                 case Instruction.Opcode.FSEQ: {
                    Object targetArray = value(inst0, inst1, 0, objRegs, primRegs, types, state);
                    Object rangeObj = value(inst0, inst1, 1, objRegs, primRegs, types, state);
                    boolean applied = false;
                    boolean fits = formulaFits(rangeObj, Instruction.flags(inst0))
                            && formulaTargetAccepts(targetArray);
                    if (fits) {
                        targetArray = ensureLazyFormulaTarget(targetArray, inst0, inst1, objRegs, primRegs, types);
                    }
                    int funcId = valueInt(inst0, inst1, 2, objRegs, primRegs, types);
                    
                    String funcName = currentArtifact.registerTable.getName(funcId);
                    Function lambda = null;
                    for (Function f : currentArtifact.functions) {
                        if (funcName.equals(f.name)) {
                            lambda = f;
                            break;
                        }
                    }
                    
                    long start = 0;
                    long end = 0;
                    if (fits && rangeObj instanceof LazyArray) {
                        end = ((LazyArray) rangeObj).size() - 1;
                    } else if (fits) {
                        Ranges.RangeSpec spec = (Ranges.RangeSpec) rangeObj;
                        start = Math.min(spec.start.longValue(), spec.end.longValue());
                        end = Math.max(spec.start.longValue(), spec.end.longValue());
                    }
                    fits = fits && formulaIsSafe(funcName, start, end, objRegs, primRegs, types);
                    
                    if (fits && targetArray instanceof LazyArray && lambda != null) {
                        final Function finalLambda = lambda;
                        // Deep copy registers for absolute closure isolation
                        final Object[] capObj = Arrays.copyOf(objRegs, objRegs.length);
                        final long[] capPrim = Arrays.copyOf(primRegs, primRegs.length);
                        final int[] capTypes = Arrays.copyOf(types, types.length);
                        for (int r = 0; r < capObj.length; r++) {
                            capObj[r] = cod.vm.array.FormulaSources.snapshot(capObj[r]);
                        }
                        
                        ((LazyArray) targetArray).startLayer();
                        ((LazyArray) targetArray).addSequenceFormula(new cod.vm.formula.SequenceFormula(start, end, null, "i") {
                            @Override
                            public Object evaluate(long index, cod.vm.context.Evaluator interpreter, cod.vm.context.ExecutionContext context) {
                                List<Object> callArgs = new ArrayList<Object>();
                                callArgs.add(Numeric.fromLong(index));
                                return executeFunction(finalLambda, callArgs, new RuntimeState(), capObj, capPrim, capTypes);
                            }
                        }.bind(null, null));
                    }
                    if (fits && targetArray instanceof LazyArray && lambda != null) {
                        applied = true;
                        watchFormulaSources(funcName, (LazyArray) targetArray, start, end, objRegs,
                                (Instruction.flags(inst0) & cod.pattern.ArrayLoopGuard.MORE_FOLLOW) != 0);
                    }
                    if (dest >= 0) {
                        primRegs[dest] = applied ? 1L : 0L;
                        types[dest] = TypeChecker.MASK_BOOL;
                    }
                    break;
                }

                case Instruction.Opcode.FCOND: {
                    Object targetArray = value(inst0, inst1, 0, objRegs, primRegs, types, state);
                    Object rangeObj = value(inst0, inst1, 1, objRegs, primRegs, types, state);
                    boolean applied = false;
                    boolean fits = formulaFits(rangeObj, Instruction.flags(inst0))
                            && formulaTargetAccepts(targetArray);
                    if (fits) {
                        targetArray = ensureLazyFormulaTarget(targetArray, inst0, inst1, objRegs, primRegs, types);
                    }
                    int funcId = valueInt(inst0, inst1, 2, objRegs, primRegs, types);
                    
                    String funcName = currentArtifact.registerTable.getName(funcId);
                    Function lambda = null;
                    for (Function f : currentArtifact.functions) {
                        if (funcName.equals(f.name)) {
                            lambda = f;
                            break;
                        }
                    }
                    
                    long start = 0;
                    long end = 0;
                    if (fits && rangeObj instanceof LazyArray) {
                        end = ((LazyArray) rangeObj).size() - 1;
                    } else if (fits) {
                        Ranges.RangeSpec spec = (Ranges.RangeSpec) rangeObj;
                        start = Math.min(spec.start.longValue(), spec.end.longValue());
                        end = Math.max(spec.start.longValue(), spec.end.longValue());
                    }
                    fits = fits && formulaIsSafe(funcName, start, end, objRegs, primRegs, types);
                    
                    if (fits && targetArray instanceof LazyArray && lambda != null) {
                        final Function finalLambda = lambda;
                        // Deep copy registers for absolute closure isolation
                        final Object[] capObj = Arrays.copyOf(objRegs, objRegs.length);
                        final long[] capPrim = Arrays.copyOf(primRegs, primRegs.length);
                        final int[] capTypes = Arrays.copyOf(types, types.length);
                        for (int r = 0; r < capObj.length; r++) {
                            capObj[r] = cod.vm.array.FormulaSources.snapshot(capObj[r]);
                        }
                        
                        ((LazyArray) targetArray).startLayer();
                        ((LazyArray) targetArray).addConditionalFormula(new cod.vm.formula.ConditionalFormula(start, end, "i", null, null, null) {
                            @Override
                            public Object evaluate(long index, cod.vm.context.Evaluator interpreter, cod.vm.context.ExecutionContext context) {
                                List<Object> callArgs = new ArrayList<Object>();
                                callArgs.add(Numeric.fromLong(index));
                                Object result = executeFunction(finalLambda, callArgs, new RuntimeState(), capObj, capPrim, capTypes);
                                return cod.compiler.Compiler.UNMATCHED_LITERAL.equals(result) ? null : result;
                            }
                        }.bind(null, null));
                    }
                    if (fits && targetArray instanceof LazyArray && lambda != null) {
                        applied = true;
                        watchFormulaSources(funcName, (LazyArray) targetArray, start, end, objRegs,
                                (Instruction.flags(inst0) & cod.pattern.ArrayLoopGuard.MORE_FOLLOW) != 0);
                    }
                    if (dest >= 0) {
                        primRegs[dest] = applied ? 1L : 0L;
                        types[dest] = TypeChecker.MASK_BOOL;
                    }
                    break;
                }

                case Instruction.Opcode.FSUM: {
                    // Closed-form `s = s + P(i)`: sample the term lambda at degree+1 points and sum the
                    // progression exactly. dest is set to true when applied; otherwise the compiled
                    // sequential loop that follows runs unchanged.
                    boolean applied = false;
                    String fsumWhy = null;
                    String fsumName = null;
                    try {
                        int degree = Instruction.flags(inst0);
                        int targetRegId = Instruction.value(inst1, 0);
                        Object current = value(inst0, inst1, 0, objRegs, primRegs, types, state);
                        Object rangeObj = value(inst0, inst1, 1, objRegs, primRegs, types, state);
                        int funcId = valueInt(inst0, inst1, 2, objRegs, primRegs, types);
                        fsumName = currentArtifact.registerTable.getName(funcId);

                        if (!(current instanceof Numeric)) {
                            fsumWhy = "the accumulator is not a number at run time";
                        } else if (!(rangeObj instanceof Ranges.RangeSpec)) {
                            fsumWhy = "the loop range is not a plain range at run time";
                        } else {
                            Ranges.RangeSpec spec = (Ranges.RangeSpec) rangeObj;
                            boolean plain = (spec.mutations == null || spec.mutations.isEmpty())
                                    && (spec.formulas == null || spec.formulas.isEmpty());
                            String termName = fsumName;
                            Function termFn = null;
                            for (Function f : currentArtifact.functions) {
                                if (termName != null && termName.equals(f.name)) {
                                    termFn = f;
                                    break;
                                }
                            }
                            if (!plain) {
                                fsumWhy = "the range was written to before the loop (mutated or has formulas)";
                            } else if (termFn == null) {
                                fsumWhy = "the term function was not found in the artifact";
                            } else {
                                final Function termLambda = termFn;
                                final Object[] frameObj = objRegs;
                                final long[] framePrim = primRegs;
                                final int[] frameTypes = types;
                                Numeric total = cod.vm.formula.PolynomialSum.sum(
                                        spec.start, spec.end, spec.step, degree,
                                        new cod.vm.formula.PolynomialSum.Term() {
                                            public Numeric eval(Numeric i) {
                                                List<Object> callArgs = new ArrayList<Object>();
                                                callArgs.add(i);
                                                Object r = executeFunction(termLambda, callArgs, new RuntimeState(),
                                                        frameObj, framePrim, frameTypes);
                                                return r instanceof Numeric ? (Numeric) r : null;
                                            }
                                        });
                                if (total != null) {
                                    assignRegister(targetRegId, ((Numeric) current).add(total),
                                            objRegs, primRegs, types);
                                    applied = true;
                                } else {
                                    fsumWhy = "needs a non-empty ascending range of whole numbers and a whole-number term;"
                                            + " this run had an empty range or a fractional value";
                                }
                            }
                        }
                    } catch (RuntimeException e) {
                        applied = false;
                        fsumWhy = "evaluating the term failed: " + e.getMessage();
                    }
                    if (cod.runtime.LoopReport.isEnabled()) {
                        cod.runtime.LoopReport.recordRuntimeFsum(fsumName, applied, fsumWhy);
                    }
                    if (dest >= 0) {
                        primRegs[dest] = applied ? 1L : 0L;
                        types[dest] = TypeChecker.MASK_BOOL;
                    }
                    break;
                }

                case Instruction.Opcode.FSPLIT: {
                    boolean applied = false;
                    String splitWhy = null;
                    String splitName = null;
                    try {
                        int targetRegId = Instruction.value(inst1, 0);
                        Object current = value(inst0, inst1, 0, objRegs, primRegs, types, state);
                        Object rangeObj = value(inst0, inst1, 1, objRegs, primRegs, types, state);
                        int funcId = valueInt(inst0, inst1, 2, objRegs, primRegs, types);
                        splitName = currentArtifact.registerTable.getName(funcId);
                        Function found = null;
                        for (Function f : currentArtifact.functions) {
                            if (splitName != null && splitName.equals(f.name)) {
                                found = f;
                                break;
                            }
                        }
                        Ranges.RangeSpec spec = rangeObj instanceof Ranges.RangeSpec ? (Ranges.RangeSpec) rangeObj : null;
                        if (!(current instanceof Numeric)) {
                            splitWhy = "an accumulator is not a number at run time";
                        } else if (spec == null || (spec.mutations != null && !spec.mutations.isEmpty())
                                || (spec.formulas != null && !spec.formulas.isEmpty())) {
                            splitWhy = "the loop range is not a plain range at run time";
                        } else if (found == null) {
                            splitWhy = "the term function was not found in the artifact";
                        } else {
                            final Function lambda = found;
                            final Object[] frameObj = objRegs;
                            final long[] framePrim = primRegs;
                            final int[] frameTypes = types;
                            final cod.vm.formula.SplitPlan plan = cod.vm.formula.SplitPlan.decode(splitName);
                            cod.vm.formula.SplitSum.Evaluator evaluator = new cod.vm.formula.SplitSum.Evaluator() {
                                public Numeric term(int k, Numeric i) {
                                    List<Object> callArgs = new ArrayList<Object>();
                                    callArgs.add(i);
                                    callArgs.add(Numeric.fromLong(k));
                                    Object r = executeFunction(lambda, callArgs, new RuntimeState(),
                                            frameObj, framePrim, frameTypes);
                                    if (r instanceof Numeric) return (Numeric) r;
                                    if (r instanceof Long || r instanceof Integer) {
                                        return Numeric.fromLong(((Number) r).longValue());
                                    }
                                    return null;
                                }
                            };
                            int count = 0;
                            for (cod.vm.formula.SplitPlan.Test t : plan.tests) {
                                count = Math.max(count, t.constant + 1);
                            }
                            Numeric[] constants = new Numeric[count];
                            for (int c = 0; c < count; c++) {
                                constants[c] = evaluator.term(plan.leaves.size() + c, Numeric.fromLong(0));
                            }
                            Numeric[] totals = cod.vm.formula.SplitSum.sum(
                                    spec.start, spec.end, spec.step, plan, constants, 1, evaluator);
                            if (totals == null) {
                                splitWhy = "needs a non-empty range of whole numbers and whole-number terms";
                            } else {
                                if (totals[0] != null) {
                                    assignRegister(targetRegId, ((Numeric) current).add(totals[0]),
                                            objRegs, primRegs, types);
                                }
                                applied = true;
                            }
                        }
                    } catch (RuntimeException e) {
                        applied = false;
                        splitWhy = "evaluating the term failed: " + e.getMessage();
                    }
                    if (cod.runtime.LoopReport.isEnabled()) {
                        cod.runtime.LoopReport.recordRuntimeFsum(splitName, applied, splitWhy);
                    }
                    if (dest >= 0) {
                        primRegs[dest] = applied ? 1L : 0L;
                        types[dest] = TypeChecker.MASK_BOOL;
                    }
                    break;
                }

                case Instruction.Opcode.FRECUR:
                case Instruction.Opcode.FFUSE:
                    break;

                default:
                    throw new InternalError("Unsupported opcode: " + opcode);
            }
            pc++;
        }
        return null;
    }


    // ============================================================
    //  Helper methods
    // ============================================================
    private void setListElement(List<Object> list, long index, Object val) {
        int sz = list.size();
        // Non-negative indices address the list directly (writing at size appends); only negative
        // indices wrap from the end.
        int idx = index >= 0 ? (int) index : (int) Ranges.wrapNegativeIndex(index, sz);
        if (idx < 0) {
            throw new ProgramError("Index out of bounds: " + index + " for array of size " + sz);
        }
        if (idx >= list.size()) {
            // Auto-expand the list to accommodate out-of-bounds indices
            while (list.size() < idx) {
                list.add(null);
            }
            list.add(val);
        } else {
            list.set(idx, val);
        }
    }


    private List<Object> getListRange(List<Object> list, Ranges.RangeSpec range) {
        long start = range.start.longValue();
        long end = range.end.longValue();
        long step = range.step.longValue();
        start = Ranges.wrapNegativeIndex(start, list.size());
        end = Ranges.wrapNegativeIndex(end, list.size());
        List<Object> result = new ArrayList<Object>();
        if (step > 0) {
            for (long i = start; i <= end && i < list.size(); i += step) {
                result.add(list.get((int) i));
            }
        } else if (step < 0) {
            for (long i = start; i >= end && i >= 0; i += step) {
                result.add(list.get((int) i));
            }
        } else {
            throw new ProgramError("Step cannot be zero");
        }
        return result;
    }

    private List<Object> getListMultiRange(List<Object> list, List<Ranges.RangeSpec> multiRange) {
        List<Object> result = new ArrayList<Object>();
        for (Ranges.RangeSpec range : multiRange) {
            result.addAll(getListRange(list, range));
        }
        return result;
    }

    private void setListRange(List<Object> list, Ranges.RangeSpec range, Object value) {
        long start = range.start.longValue();
        long end = range.end.longValue();
        long step = range.step.longValue();
        start = Ranges.wrapNegativeIndex(start, list.size());
        end = Ranges.wrapNegativeIndex(end, list.size());
        if (step > 0) {
            for (long i = start; i <= end && i < list.size(); i += step) {
                list.set((int) i, value);
            }
        } else if (step < 0) {
            for (long i = start; i >= end && i >= 0; i += step) {
                list.set((int) i, value);
            }
        } else {
            throw new ProgramError("Step cannot be zero");
        }
    }

    private void setListMultiRange(List<Object> list, List<Ranges.RangeSpec> multiRange, Object value) {
        for (Ranges.RangeSpec range : multiRange) {
            setListRange(list, range, value);
        }
    }

    private String getStringRange(String text, Ranges.RangeSpec range) {
        long start = range.start.longValue();
        long end = range.end.longValue();
        long step = range.step.longValue();
        int length = text.length();
        start = Ranges.wrapNegativeIndex(start, length);
        end = Ranges.wrapNegativeIndex(end, length);
        if (start < 0 || start >= length) throw new ProgramError("Range start out of bounds");
        if (end < 0 || end >= length) throw new ProgramError("Range end out of bounds");
        if (step == 0) throw new ProgramError("Step cannot be zero");
        StringBuilder result = new StringBuilder();
        if (step > 0) {
            for (long i = start; i <= end; i += step) {
                result.append(text.charAt((int) i));
            }
        } else {
            for (long i = start; i >= end; i += step) {
                result.append(text.charAt((int) i));
            }
        }
        return result.toString();
    }


    private Numeric toNumeric(Object value) {
        if (value == null) {
            return Numeric.ZERO;
        }
        if (value instanceof cod.value.NoneValue) {
            throw new ProgramError("Cannot use 'none' in arithmetic");
        }
        if (value instanceof Boolean) {
            return ((Boolean) value).booleanValue() ? Numeric.ONE : Numeric.ZERO;
        }
        if (value instanceof Numeric) {
            return (Numeric) value;
        }
        if (value instanceof Number) {
            if (value instanceof Double || value instanceof Float) {
                return Numeric.fromDouble(((Number) value).doubleValue());
            }
            return Numeric.fromLong(((Number) value).longValue());
        }
        if (value instanceof String) {
            try {
                return Numeric.valueOf((String) value);
            } catch (NumberFormatException e) {
                throw new ProgramError("Cannot convert string to number: " + value);
            }
        }
        if (value instanceof Literal) {
            Literal lit = (Literal) value;
            switch (lit.kind) {
                case INT:
                case FLOAT:
                    return (Numeric) lit.value;
                case BOOL:
                    return ((Boolean) lit.value) ? Numeric.ONE : Numeric.ZERO;
                case TEXT:
                    try {
                        return Numeric.valueOf((String) lit.value);
                    } catch (NumberFormatException e) {
                        throw new ProgramError("Cannot convert text to number: " + lit.value);
                    }
                case NONE:
                    throw new ProgramError("Cannot use 'none' in arithmetic");
                default:
                    throw new InternalError("Unknown literal kind: " + lit.kind);
            }
        }
        throw new ProgramError("Cannot convert to number: " + (value != null ? value.getClass().getSimpleName() : "null"));
    }

    private long toLongIndex(Object value) {
        try {
            return Values.toLongExact(value);
        } catch (IllegalArgumentException e) {
            throw new ProgramError("Cannot convert to array index: " + value);
        }
    }

    private Object evaluateMath(int opcode, Object a, Object b) {
        if (a instanceof Literal) {
            Literal lit = (Literal) a;
            if (lit.kind == Literal.Kind.TEXT) {
                a = lit.getTextValue();
            } else if (lit.kind == Literal.Kind.BOOL) {
                a = lit.getBoolValue();
            } else if (lit.kind == Literal.Kind.NONE) {
                a = null;
            }
        }
        if (b instanceof Literal) {
            Literal lit = (Literal) b;
            if (lit.kind == Literal.Kind.TEXT) {
                b = lit.getTextValue();
            } else if (lit.kind == Literal.Kind.BOOL) {
                b = lit.getBoolValue();
            } else if (lit.kind == Literal.Kind.NONE) {
                b = cod.value.NoneValue.INSTANCE;
            }
        }

        if (a instanceof cod.value.NoneValue || b instanceof cod.value.NoneValue) {
            if (opcode == Instruction.Opcode.ADD && (a instanceof String || b instanceof String)) {
                throw new ProgramError("Cannot concatenate 'none' with text");
            }
            throw new ProgramError("Cannot use 'none' in arithmetic");
        }

        if (opcode == Instruction.Opcode.ADD && (a instanceof String || b instanceof String)) {
            return Values.asString(a) + Values.asString(b);
        }
        if (ArrayMath.isArrayLike(a) || ArrayMath.isArrayLike(b)) {
            if (opcode == Instruction.Opcode.ADD) return ArrayMath.apply('+', a, b);
            if (opcode == Instruction.Opcode.SUB) return ArrayMath.apply('-', a, b);
            if (opcode == Instruction.Opcode.MUL) return ArrayMath.apply('*', a, b);
            if (opcode == Instruction.Opcode.DIV) return ArrayMath.apply('/', a, b);
            throw new ProgramError("Cannot use this operator on arrays");
        }
        Numeric left = toNumeric(a);
        Numeric right = toNumeric(b);
        try {
            if (opcode == Instruction.Opcode.ADD) {
                return left.add(right);
            }
            if (opcode == Instruction.Opcode.SUB) {
                return left.subtract(right);
            }
            if (opcode == Instruction.Opcode.MUL) {
                return left.multiply(right);
            }
            if (opcode == Instruction.Opcode.DIV) {
                if (right.isZero()) {
                    throw new ProgramError("Division by zero");
                }
                return left.divide(right);
            }
            if (opcode == Instruction.Opcode.MOD) {
                if (right.isZero()) {
                    throw new ProgramError("Modulo by zero");
                }
                return left.remainder(right);
            }
            if (opcode == Instruction.Opcode.AND) {
                return left.and(right);
            }
            if (opcode == Instruction.Opcode.SHL) {
                return left.shiftLeft((int) Values.toLongExact(right));
            }
            if (opcode == Instruction.Opcode.SHR) {
                return left.shiftRight((int) Values.toLongExact(right));
            }
            return left;
        } catch (ArithmeticException e) {
            throw new ProgramError("Arithmetic error: " + e.getMessage());
        }
    }

    private Boolean evaluateCompare(int opcode, Object a, Object b) {
        if (a instanceof Literal) {
            Literal lit = (Literal) a;
            switch (lit.kind) {
                case TEXT:
                    a = lit.getTextValue();
                    break;
                case BOOL:
                    a = lit.getBoolValue();
                    break;
                case NONE:
                    a = cod.value.NoneValue.INSTANCE;
                    break;
                default:
                    break;
            }
        }
        if (b instanceof Literal) {
            Literal lit = (Literal) b;
            switch (lit.kind) {
                case TEXT:
                    b = lit.getTextValue();
                    break;
                case BOOL:
                    b = lit.getBoolValue();
                    break;
                case NONE:
                    b = cod.value.NoneValue.INSTANCE;
                    break;
                default:
                    break;
            }
        }

        // none equals only none (docs/none-and-returns.md). Decided before any text or number
        // conversion, so `none == ""` is false and ordering `none` is an error, never output.
        boolean aNone = a instanceof cod.value.NoneValue;
        boolean bNone = b instanceof cod.value.NoneValue;
        if (aNone || bNone) {
            if (opcode == Instruction.Opcode.EQ) return aNone && bNone;
            if (opcode == Instruction.Opcode.NE) return !(aNone && bNone);
            throw new ProgramError("Cannot order 'none' with '<', '<=', '>' or '>='");
        }

        boolean aIsString = (a instanceof String);
        boolean bIsString = (b instanceof String);
        if (aIsString || bIsString) {
            String left = Values.asString(a);
            String right = Values.asString(b);
            int cmp = left.compareTo(right);
            switch (opcode) {
                case Instruction.Opcode.EQ:
                    return cmp == 0;
                case Instruction.Opcode.NE:
                    return cmp != 0;
                case Instruction.Opcode.GT:
                    return cmp > 0;
                case Instruction.Opcode.LT:
                    return cmp < 0;
                case Instruction.Opcode.GTE:
                    return cmp >= 0;
                case Instruction.Opcode.LTE:
                    return cmp <= 0;
                default:
                    return false;
            }
        }
        boolean aIsBool = (a instanceof Boolean);
        boolean bIsBool = (b instanceof Boolean);
        if (aIsBool || bIsBool) {
            boolean left = aIsBool ? ((Boolean) a).booleanValue() : Values.isTruthy(a);
            boolean right = bIsBool ? ((Boolean) b).booleanValue() : Values.isTruthy(b);
            int cmp = left == right ? 0 : (left ? 1 : -1);
            switch (opcode) {
                case Instruction.Opcode.EQ:
                    return cmp == 0;
                case Instruction.Opcode.NE:
                    return cmp != 0;
                case Instruction.Opcode.GT:
                    return cmp > 0;
                case Instruction.Opcode.LT:
                    return cmp < 0;
                case Instruction.Opcode.GTE:
                    return cmp >= 0;
                case Instruction.Opcode.LTE:
                    return cmp <= 0;
                default:
                    return false;
            }
        }
        Numeric left = toNumeric(a);
        Numeric right = toNumeric(b);
        int cmp = left.compareTo(right);
        switch (opcode) {
            case Instruction.Opcode.EQ:
                return cmp == 0;
            case Instruction.Opcode.NE:
                return cmp != 0;
            case Instruction.Opcode.GT:
                return cmp > 0;
            case Instruction.Opcode.LT:
                return cmp < 0;
            case Instruction.Opcode.GTE:
                return cmp >= 0;
            case Instruction.Opcode.LTE:
                return cmp <= 0;
            default:
                return false;
        }
    }
}