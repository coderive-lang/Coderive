// Compiler.java - Complete implementation with Decl and Assign support
package cod.compiler;

import cod.source.Token;

import cod.bytecode.Instruction;
import cod.bytecode.Function;
import cod.bytecode.Artifact;

import cod.value.Numeric;

import cod.compiler.ast.Visitor;
import cod.compiler.ast.node.*;
import cod.compiler.pattern.PatternDetector;
import cod.pattern.SequencePattern;
import cod.pattern.ArrayLoopGuard;
import cod.pattern.ConditionalPattern;
import cod.pattern.AccumulationPattern;
import cod.pattern.SplitSumPattern;
import cod.vm.formula.SplitPlan;
import cod.pattern.PolynomialSumPattern;
import cod.runtime.LoopReport;
import cod.vm.*;
import cod.error.ProgramError;

import java.util.*;

public final class Compiler extends Visitor<Void> {

    private Function fn;
    private Artifact artifact;
    private Type currentType;
    private List<Type> knownTypes = new ArrayList<Type>();

    /** The classes of the program being compiled, so safe() can check calls into them. */
    public void setKnownTypes(List<Type> types) {
        knownTypes = types != null ? types : new ArrayList<Type>();
    }
    /** Names declared in the current frame (parameters, slots, let/fin). Undeclared names may be class constants. */
    private final java.util.Set<String> frameNames = new java.util.HashSet<String>();
    /** Every name declared anywhere in the type being compiled (params, locals, loop and lambda params, fields). */
    private final java.util.Set<String> declaredNames = new java.util.HashSet<String>();
    /** Bare identifier reads in the type being compiled. Those with no declaration are unresolved. */
    private final java.util.Set<String> identifierUses = new java.util.HashSet<String>();
    /** Set while visiting the right side of `is`, where a bare name is a type, not a value. */
    private boolean suppressIdentifierUse = false;
    private boolean keepSlotMap = false;
    private List<Decl> returnSlots;

    private int tempCounter = 0;
    private int patternCounter = 0;
    private int lambdaCounter = 0;
    private int labelCounter = 0;

    private boolean extractingFormula = false;
    private String activeFormulaTarget = null;
    private String activeFormulaIterator = null;
    private Set<String> activeSkippedMutations = new HashSet<String>();

    /**
     * Innermost-last stack of the loops being emitted, each {skipLabel, breakLabel}. `skip` branches to the
     * first (the loop's increment), `break` to the second (its exit). `skip` and a bare `break` act on the
     * innermost loop, `break name` on the loop whose variable is `name`. Empty outside a loop and inside a
     * lambda or method body compiled within a loop.
     */
    private ArrayList<int[]> loopControl = new ArrayList<int[]>();
    /** Iterator name of each entry of loopControl, same order, for `break name`. */
    private ArrayList<String> loopControlNames = new ArrayList<String>();

    /**
     * Names that are variables at the point being emitted: fields, parameters, return slots and declarations
     * seen so far. Together with the iterators of the loops being emitted, this is "declared earlier" for the
     * loop-variable name used inside a range (`by i + 10`). Loop variables of finished loops do not count.
     */
    private final java.util.Set<String> visibleVars = new java.util.HashSet<String>();
    private final java.util.Set<String> fieldVars = new java.util.HashSet<String>();
    private ArrayList<String> activeLoopIters = new ArrayList<String>();
    /** Every loop-iterator name in the method being compiled (filled by the pre-pass). */
    private final java.util.Set<String> iterNames = new java.util.HashSet<String>();
    /** Names that were declared inside an if or loop block that has ended. */
    private final java.util.Set<String> blockNames = new java.util.HashSet<String>();

    private int lastExprReg = 0;
    private Packer packer = null;

    private Map<String, Integer> literalCache = new HashMap<String, Integer>();

    public Compiler() {
        this(false);
    }

    public Compiler(boolean releaseMode) {
        if (releaseMode) {
            this.packer = new Packer();
        }
    }

    public Artifact compile(String unitName, Type type) {
        this.artifact = new Artifact();
        this.artifact.unitName = unitName;
        this.currentType = type;
        this.artifact.className = type != null ? type.name : null;
        this.literalCache.clear();
        this.declaredNames.clear();
        this.identifierUses.clear();
        this.artifact.unresolvedNames.clear();

        if (type != null && type.fields != null) {
            for (Decl field : type.fields) { declaredNames.add(field.name); fieldVars.add(field.name); }
        }

        if (type == null || type.methods == null) {
            return postProcess(this.artifact);
        }

        for (Method method : type.methods) {
            compileMethod(method);
        }

        for (Function fn : this.artifact.functions) {
            if ("main".equals(fn.name)) {
                this.artifact.entryFunction = fn.name;
                break;
            }
        }

        if (this.artifact.entryFunction == null && !this.artifact.functions.isEmpty()) {
            this.artifact.entryFunction = this.artifact.functions.get(0).name;
        }

        return postProcess(this.artifact);
    }


    /**
     * Records the names bound by declarations in a statement list, recursing into loop and
     * conditional bodies. Some loop lowerings (pattern optimizations) compile a body from the
     * tree without visiting its declarations, so this walks the tree directly.
     */
    private void collectDeclaredNames(List<Stmt> statements) {
        if (statements == null) return;
        for (Stmt stmt : statements) {
            if (stmt instanceof DeclStmt && ((DeclStmt) stmt).declaration != null) {
                Decl decl = ((DeclStmt) stmt).declaration;
                if (decl.name != null) declaredNames.add(decl.name);
                if (decl.tupleElements != null) declaredNames.addAll(decl.tupleElements);
            } else if (stmt instanceof Assign && ((Assign) stmt).isMulti
                    && ((Assign) stmt).leftExprs != null) {
                for (Expr target : ((Assign) stmt).leftExprs) {
                    if (target instanceof Identifier) declaredNames.add(((Identifier) target).name);
                }
            } else if (stmt instanceof For && ((For) stmt).body != null) {
                For loop = (For) stmt;
                if (loop.iterator != null) { declaredNames.add(loop.iterator); iterNames.add(loop.iterator); }
                collectDeclaredNames(loop.body.statements);
            } else if (stmt instanceof StmtIf) {
                StmtIf branch = (StmtIf) stmt;
                collectDeclaredNames(branch.thenBlock.statements);
                collectDeclaredNames(branch.elseBlock.statements);
            } else if (stmt instanceof Block) {
                collectDeclaredNames(((Block) stmt).statements);
            }
        }
    }

    private Artifact postProcess(Artifact artifact) {
        for (String use : identifierUses) {
            if (!declaredNames.contains(use)) artifact.unresolvedNames.add(use);
        }
        if (packer != null) {
            packer.optimize(artifact);
        }
        return artifact;
    }

    private void compileMethod(Method method) {
        String funcName = method != null ? method.methodName : "anonymous";
        this.fn = new Function(funcName);
        this.returnSlots = method != null ? method.returnSlots : null;
        this.frameNames.clear();
        this.visibleVars.clear();
        this.iterNames.clear();
        this.blockNames.clear();
        this.visibleVars.addAll(fieldVars);
        this.activeLoopIters.clear();
        if (method != null && method.parameters != null) {
            for (Decl p : method.parameters) { frameNames.add(p.name); declaredNames.add(p.name); visibleVars.add(p.name); }
        }
        if (method != null && method.returnSlots != null) {
            for (Decl r : method.returnSlots) { frameNames.add(r.name); declaredNames.add(r.name); visibleVars.add(r.name); }
        }
        if (method != null) collectDeclaredNames(method.body);

        if (method != null && method.parameters != null) {
            this.fn.parameters = new int[method.parameters.size()];
            for (int i = 0; i < method.parameters.size(); i++) {
                this.fn.parameters[i] = artifact.registerTable.intern(method.parameters.get(i).name);
            }
        }

        if (method == null || method.body == null) {
            emitDefaultReturn();
            this.artifact.functions.add(this.fn);
            return;
        }

        for (Stmt stmt : method.body) {
            visit(stmt);
        }

        if (this.fn.instructionCount == 0
                || (this.fn.op(this.fn.instructionCount - 1) != Instruction.Opcode.RETURN
                    && this.fn.op(this.fn.instructionCount - 1) != Instruction.Opcode.SRET)) {
            emitDefaultReturn();
        }
        this.artifact.functions.add(this.fn);
    }

    private void emitDefaultReturn() {
        if (returnSlots != null && !returnSlots.isEmpty()) {
            fn.i0(Instruction.Opcode.SRET, -1, 0);
        } else {
            fn.i1(Instruction.Opcode.RETURN, -1, 0, Instruction.Kinds.IMM, 0);
        }
    }

    private int nextTempId() {
        return artifact.registerTable.intern("%" + (tempCounter++));
    }

    private int nextPatternId() {
        return artifact.registerTable.intern("$" + (patternCounter++));
    }

    private String nextLambdaName(String prefix) {
        return "@" + prefix + (lambdaCounter++);
    }

    private int reserveLabel() {
        return artifact.registerTable.intern("*" + (labelCounter++));
    }

    private void placeLabel(int labelId) {
        fn.i0(Instruction.Opcode.NOP, labelId, 0);
    }

    private int getOrAddLiteral(String literal) {
        Integer idx = literalCache.get(literal);
        if (idx == null) {
            artifact.addLiteral(literal);
            idx = artifact.getLiteralCount() - 1;
            literalCache.put(literal, idx);
        }
        return idx;
    }

    /** Literal-table entry for the none value; the executor turns it into NoneValue. */
    public static final String NONE_LITERAL = "#NONE#";

    /** What a conditional formula returns for an element its loop does not assign. */
    public static final String UNMATCHED_LITERAL = "#UNMATCHED#";

    private int createLiteralRegister(String literal) {
        int reg = nextTempId();
        int literalIdx = getOrAddLiteral(literal);
        fn.i1(Instruction.Opcode.ASSIGN, reg, 0, Instruction.Kinds.LITERAL, literalIdx);
        return reg;
    }

    private int createNumericLiteralRegister(Numeric value) {
        try {
            long val = value.longValue();
            if (Instruction.fitsImmediate(val)) {
                if (value.compareTo(Numeric.fromLong(val)) == 0) {
                    int reg = nextTempId();
                    fn.i1(Instruction.Opcode.ASSIGN, reg, 0, Instruction.Kinds.IMM, (int) val);
                    return reg;
                }
            }
        } catch (ArithmeticException e) {
        }

        String strVal = "#NUM#" + value.toString();
        return createLiteralRegister(strVal);
    }

    private int createFloatLiteralRegister(Numeric value) {
        String strVal = "#FLT#" + value.toString();
        return createLiteralRegister(strVal);
    }

    /** Writes a bool-typed value into dest (see createBoolLiteralRegister). */
    private void assignBoolValue(int dest, boolean value) {
        fn.i2(Instruction.Opcode.EQ, dest, 0, Instruction.Kinds.IMM, 1, Instruction.Kinds.IMM, value ? 1 : 0);
    }

    private int createBoolLiteralRegister(boolean value) {
        // A plain ASSIGN of an immediate would give an int. Comparing two immediates gives a
        // bool-typed register: 1 == 1 is true, 1 == 0 is false.
        int reg = nextTempId();
        fn.i2(Instruction.Opcode.EQ, reg, 0, Instruction.Kinds.IMM, 1, Instruction.Kinds.IMM, value ? 1 : 0);
        return reg;
    }

    private int createIntConstantRegister(int value) {
        if (!Instruction.fitsImmediate(value)) {
            return createLiteralRegister("#NUM#" + value);
        }
        int reg = nextTempId();
        fn.i1(Instruction.Opcode.ASSIGN, reg, 0, Instruction.Kinds.IMM, value);
        return reg;
    }

    private int createCopyRegister(int sourceReg) {
        int destReg = nextTempId();
        fn.i1(Instruction.Opcode.ASSIGN, destReg, 0, Instruction.Kinds.REG, sourceReg);
        return destReg;
    }

    private int emitRange(Expr start, Expr end, Expr step, int destReg, String context) {
        validateNumericExpr(start, context + "start");
        validateNumericExpr(end, context + "end");
        if (step != null) validateNumericExpr(step, context + "step");

        visit(start);
        int startReg = lastExprReg;
        visit(end);
        int endReg = lastExprReg;

        int rangeOpcode = step != null ? Instruction.Opcode.RANGE_S : Instruction.Opcode.RANGE;

        if (step != null) {
            visit(step);
            int stepReg = lastExprReg;
            fn.i3(
                    rangeOpcode,
                    destReg,
                    Instruction.Flags.LAZY,
                    Instruction.Kinds.REG,
                    startReg,
                    Instruction.Kinds.REG,
                    endReg,
                    Instruction.Kinds.REG,
                    stepReg);
        } else {
            fn.i2(
                    rangeOpcode,
                    destReg,
                    Instruction.Flags.LAZY,
                    Instruction.Kinds.REG,
                    startReg,
                    Instruction.Kinds.REG,
                    endReg);
        }
        return destReg;
    }

    private int createEmptyRange() {
        int destReg = nextTempId();
        fn.i1(Instruction.Opcode.RANGE, destReg, Instruction.Flags.LAZY, Instruction.Kinds.IMM, 0);
        return destReg;
    }

    private void setArrayElement(int arrayReg, int index, int valueReg) {
        int idxReg = createIntConstantRegister(index);
        fn.i3(
                Instruction.Opcode.LSET,
                -1,
                0,
                Instruction.Kinds.REG,
                arrayReg,
                Instruction.Kinds.REG,
                idxReg,
                Instruction.Kinds.REG,
                valueReg);
    }

    private int processExpressionList(List<Expr> elements) {
        int destReg = createEmptyRange();
        if (elements != null) {
            for (int i = 0; i < elements.size(); i++) {
                visit(elements.get(i));
                setArrayElement(destReg, i, lastExprReg);
            }
        }
        return destReg;
    }

    private void validateNumericExpr(Expr expr, String context) {
        if (expr == null) return;
        if (expr instanceof Literal) {
            Literal lit = (Literal) expr;
            if (lit.kind != Literal.Kind.INT && lit.kind != Literal.Kind.FLOAT) {
                throw new ProgramError(context + " must be numeric. Found: " + lit.kind);
            }
            return;
        }
        if (expr instanceof Identifier) return;
        if (expr instanceof BinaryOp) {
            BinaryOp bin = (BinaryOp) expr;
            validateNumericExpr(bin.left, context);
            validateNumericExpr(bin.right, context);
            return;
        }
        if (expr instanceof Unary) {
            Unary unary = (Unary) expr;
            if ("-".equals(unary.op) || "+".equals(unary.op)) {
                validateNumericExpr(unary.operand, context);
                return;
            }
        }
        if (expr instanceof TypeCast) {
            TypeCast cast = (TypeCast) expr;
            validateNumericExpr(cast.expression, context);
            return;
        }
        if (expr instanceof PropertyAccess) {
            PropertyAccess prop = (PropertyAccess) expr;
            validateNumericExpr(prop.left, context);
            return;
        }
        if (expr instanceof Literal) {
            Literal lit = (Literal) expr;
            if (lit.kind == Literal.Kind.TEXT) {
                throw new ProgramError(context + " cannot be a text literal.");
            }
            if (lit.kind == Literal.Kind.BOOL) {
                throw new ProgramError(context + " cannot be a boolean literal.");
            }
            if (lit.kind == Literal.Kind.NONE) {
                throw new ProgramError(context + " cannot be 'none'.");
            }
        }
        if (expr instanceof Array) {
            throw new ProgramError(context + " cannot be an array literal.");
        }
        if (expr instanceof MethodCall) {
            throw new ProgramError(context + " cannot be a method call.");
        }
        if (expr instanceof ConstructorCall) {
            throw new ProgramError(context + " cannot be a constructor call.");
        }
        if (expr instanceof Lambda) {
            throw new ProgramError(context + " cannot be a lambda.");
        }
        if (expr instanceof Tuple) {
            throw new ProgramError(context + " cannot be a tuple.");
        }
        if (expr instanceof RangeLiteral) {
            throw new ProgramError(context + " cannot be a range.");
        }
        if (expr instanceof RangeIndex) {
            throw new ProgramError(context + " cannot be a range index.");
        }
        if (expr instanceof This) {
            throw new ProgramError(context + " cannot be 'this'.");
        }
        if (expr instanceof Super) {
            throw new ProgramError(context + " cannot be 'super'.");
        }
        if (expr instanceof ExprIf) {
            throw new ProgramError(context + " cannot be a conditional expression.");
        }

        throw new ProgramError(context + " must be numeric. Found: " + expr.getClass().getSimpleName());
    }

    private static final class FunctionContext {
        Function savedFn;
        Artifact savedArtifact;
        List<Decl> savedReturnSlots;
        boolean savedExtractingFormula;
        String savedActiveFormulaTarget;
        String savedActiveFormulaIterator;
        Set<String> savedActiveSkippedMutations;
        ArrayList<int[]> savedLoopControl;
        ArrayList<String> savedLoopControlNames;
        ArrayList<String> savedActiveLoopIters;
    }

    private FunctionContext saveFunctionContext(Function newFn, List<Decl> newReturnSlots) {
        FunctionContext ctx = new FunctionContext();
        ctx.savedFn = this.fn;
        ctx.savedArtifact = this.artifact;
        ctx.savedReturnSlots = this.returnSlots;
        ctx.savedExtractingFormula = this.extractingFormula;
        ctx.savedActiveFormulaTarget = this.activeFormulaTarget;
        ctx.savedActiveFormulaIterator = this.activeFormulaIterator;
        ctx.savedActiveSkippedMutations = this.activeSkippedMutations;
        ctx.savedLoopControl = this.loopControl;
        ctx.savedLoopControlNames = this.loopControlNames;
        // A lambda or term function inside a loop still sees that loop's variable, so the list is inherited.
        ctx.savedActiveLoopIters = this.activeLoopIters;

        this.fn = newFn;
        this.loopControl = new ArrayList<int[]>();
        this.loopControlNames = new ArrayList<String>();
        this.returnSlots = newReturnSlots;
        return ctx;
    }

    private void restoreFunctionContext(FunctionContext ctx) {
        this.fn = ctx.savedFn;
        this.artifact = ctx.savedArtifact;
        this.returnSlots = ctx.savedReturnSlots;
        this.extractingFormula = ctx.savedExtractingFormula;
        this.activeFormulaTarget = ctx.savedActiveFormulaTarget;
        this.activeFormulaIterator = ctx.savedActiveFormulaIterator;
        this.loopControl = ctx.savedLoopControl;
        this.loopControlNames = ctx.savedLoopControlNames;
        this.activeLoopIters = ctx.savedActiveLoopIters;
        this.activeSkippedMutations = ctx.savedActiveSkippedMutations;
    }

    private Function createLambda(String namePrefix, List<Decl> parameters, List<Decl> returnSlots) {
        String lambdaName = nextLambdaName(namePrefix);
        Function lambda = new Function(lambdaName);

        if (parameters != null) {
            lambda.parameters = new int[parameters.size()];
            for (int i = 0; i < parameters.size(); i++) {
                lambda.parameters[i] = artifact.registerTable.intern(parameters.get(i).name);
            }
        } else {
            lambda.parameters = new int[0];
        }

        return lambda;
    }

    private int[] processArguments(List<Expr> arguments) {
        int argCount = arguments != null ? arguments.size() : 0;
        int[] argRegs = new int[argCount];
        for (int i = 0; i < argCount; i++) {
            visit(arguments.get(i));
            argRegs[i] = lastExprReg;
        }
        return argRegs;
    }

    private int packageArgumentsIntoArray(List<Expr> arguments) {
        List<Expr> argList = new ArrayList<Expr>();
        for (Expr arg : arguments) {
            argList.add(arg);
        }
        Array arrayNode = new Array();
        arrayNode.elements = argList;
        visit(arrayNode);
        return lastExprReg;
    }

    private void generateGlobalCall(int destReg, int funcId, List<Expr> arguments) {
        int argCount = arguments != null ? arguments.size() : 0;
        int[] argRegs = processArguments(arguments);

        if (argCount == 0) {
            fn.nCall(destReg, funcId);
        } else if (argCount == 1) {
            fn.nCall1(destReg, funcId, Instruction.Kinds.REG, argRegs[0]);
        } else if (argCount == 2) {
            fn.nCall2(
                    destReg, funcId, Instruction.Kinds.REG, argRegs[0], Instruction.Kinds.REG, argRegs[1]);
        } else {
            int listReg = packageArgumentsIntoArray(arguments);
            fn.nCall1(destReg, funcId, Instruction.Kinds.REG, listReg);
        }
    }

    private void generateFunctionCall(int destReg, int funcId, List<Expr> arguments, int[] argRegs) {
        int argCount = arguments != null ? arguments.size() : 0;

        if (argCount == 0) {
            fn.i1(Instruction.Opcode.CALL, destReg, 0, Instruction.Kinds.FUNC, funcId);
        } else if (argCount == 1) {
            fn.i2(
                    Instruction.Opcode.CALL,
                    destReg,
                    0,
                    Instruction.Kinds.FUNC,
                    funcId,
                    Instruction.Kinds.REG,
                    argRegs[0]);
        } else if (argCount == 2) {
            fn.i3(
                    Instruction.Opcode.CALL,
                    destReg,
                    0,
                    Instruction.Kinds.FUNC,
                    funcId,
                    Instruction.Kinds.REG,
                    argRegs[0],
                    Instruction.Kinds.REG,
                    argRegs[1]);
        } else {
            int listReg = packageArgumentsIntoArray(arguments);
            fn.i2(
                    Instruction.Opcode.CALL,
                    destReg,
                    0,
                    Instruction.Kinds.FUNC,
                    funcId,
                    Instruction.Kinds.REG,
                    listReg);
        }
    }
    
        private void generateTargetedCall(int destReg, int targetReg, int funcId, List<Expr> arguments) {
        int argCount = arguments != null ? arguments.size() : 0;
        if (argCount == 0) {
            fn.i2(Instruction.Opcode.TCALL, destReg, 0, Instruction.Kinds.FUNC, funcId, Instruction.Kinds.REG, targetReg);
        } else {
            int listReg = packageArgumentsIntoArray(arguments);
            fn.i3(Instruction.Opcode.TCALL, destReg, 0, Instruction.Kinds.FUNC, funcId, Instruction.Kinds.REG, targetReg, Instruction.Kinds.REG, listReg);
        }
    }

    private static final class BranchLabels {
        final int branchLabel;
        final int endLabel;

        BranchLabels(int branchLabel, int endLabel) {
            this.branchLabel = branchLabel;
            this.endLabel = endLabel;
        }
    }

    private BranchLabels createBranchLabels() {
        return new BranchLabels(reserveLabel(), reserveLabel());
    }

    private void emitBranchIfTrue(int condReg, int labelId) {
        fn.i2(
                Instruction.Opcode.BRANCH_IF,
                -1,
                0,
                Instruction.Kinds.REG,
                condReg,
                Instruction.Kinds.LABEL,
                labelId);
    }

    private void emitBranch(int labelId) {
        fn.i1(Instruction.Opcode.BRANCH, -1, 0, Instruction.Kinds.LABEL, labelId);
    }

    private int compareToZero(int reg, int opcode) {
        int zeroReg = createIntConstantRegister(0);
        int destReg = nextTempId();
        fn.i2(opcode, destReg, 0, Instruction.Kinds.REG, reg, Instruction.Kinds.REG, zeroReg);
        return destReg;
    }

    private int createNotOperation(int operandReg) {
        return compareToZero(operandReg, Instruction.Opcode.EQ);
    }

    private int createNegationOperation(int operandReg) {
        int zeroReg = createIntConstantRegister(0);
        int destReg = nextTempId();
        fn.i2(
                Instruction.Opcode.SUB,
                destReg,
                0,
                Instruction.Kinds.REG,
                zeroReg,
                Instruction.Kinds.REG,
                operandReg);
        return destReg;
    }

    private static final class LoopStructure {
        int iteratorReg;
        int sizeReg;
        int iterVar;
        int loopLabel;
        int exitLabel;
    }

    private LoopStructure createLoopStructure(int rangeReg, String iteratorName) {
        LoopStructure loop = new LoopStructure();
        loop.iteratorReg = artifact.registerTable.intern(iteratorName != null ? iteratorName : "i");
        loop.sizeReg = nextTempId();
        loop.iterVar = nextTempId();
        loop.loopLabel = reserveLabel();
        loop.exitLabel = reserveLabel();

        fn.i1(Instruction.Opcode.LSIZE, loop.sizeReg, 0, Instruction.Kinds.REG, rangeReg);
        fn.i1(Instruction.Opcode.ASSIGN, loop.iterVar, 0, Instruction.Kinds.IMM, 0);

        return loop;
    }

    private int emitLoopCondition(LoopStructure loop) {
        placeLabel(loop.loopLabel);
        int condReg = nextTempId();
        fn.i2(
                Instruction.Opcode.GTE,
                condReg,
                0,
                Instruction.Kinds.REG,
                loop.iterVar,
                Instruction.Kinds.REG,
                loop.sizeReg);
        return condReg;
    }

    private void emitLoopExit(int condReg, int exitLabel) {
        fn.i2(
                Instruction.Opcode.BRANCH_IF,
                -1,
                0,
                Instruction.Kinds.REG,
                condReg,
                Instruction.Kinds.LABEL,
                exitLabel);
    }

    private void emitLoopIncrement(int iterVar) {
        int oneReg = createIntConstantRegister(1);
        fn.i2(
                Instruction.Opcode.ADD,
                iterVar,
                0,
                Instruction.Kinds.REG,
                iterVar,
                Instruction.Kinds.REG,
                oneReg);
    }

    private void emitLoopBack(int loopLabel) {
        fn.i1(Instruction.Opcode.BRANCH, -1, 0, Instruction.Kinds.LABEL, loopLabel);
    }

    private String resolveSlotName(String slotName, int index) {
        if (slotName == null || slotName.isEmpty()) {
            if (returnSlots != null && index < returnSlots.size()) {
                return returnSlots.get(index).name;
            }
            return String.valueOf(index);
        }

        try {
            int idx = Integer.parseInt(slotName);
            if (returnSlots != null && idx >= 0 && idx < returnSlots.size()) {
                return returnSlots.get(idx).name;
            }
        } catch (NumberFormatException e) {
        }

        return slotName;
    }

    private void emitSlotSet(String slotName, int valueReg) {
        int slotId = artifact.registerTable.intern(slotName);
        fn.i2(
                Instruction.Opcode.SSET,
                -1,
                0,
                Instruction.Kinds.ID,
                slotId,
                Instruction.Kinds.REG,
                valueReg);
    }

    private int getSlotValue(int sourceReg, int index) {
        int destReg = nextTempId();
        int idxReg = createIntConstantRegister(index);
        fn.i2(
                Instruction.Opcode.LGET,
                destReg,
                0,
                Instruction.Kinds.REG,
                sourceReg,
                Instruction.Kinds.REG,
                idxReg);
        return destReg;
    }

    /** "!description" for the runtime check, or nothing when the body can never be proven safe. */
    private String safetySuffix(For node) {
        String description = cod.pattern.FormulaSafety.describe(node.body.statements, node.iterator, currentType);
        return description == null ? "" : "!" + description;
    }

    private void generateSequenceFormulaBytecode(
            For node, SequencePattern.Pattern pattern, int rangeReg, int guard, int loopLabel) {
        String iteratorName = node.iterator;
        String targetArrayName = ((Identifier) pattern.targetArray).name;
        int targetReg = artifact.registerTable.intern(targetArrayName);

        Function lambda = createLambda("seq", null, null);
        // The name carries what the formula reads, so the runtime can watch those arrays.
        lambda.name = lambda.name + "#" + ArrayLoopGuard.readsOf(formulaStatements(pattern), iteratorName)
                + safetySuffix(node);
        int iterReg = artifact.registerTable.intern(iteratorName);
        lambda.parameters = new int[] {iterReg};

        FunctionContext ctx = saveFunctionContext(lambda, null);
        this.extractingFormula = true;
        this.activeFormulaTarget = targetArrayName;
        this.activeFormulaIterator = iteratorName;

        List<SequencePattern.Step> steps = pattern.steps;
        for (int i = 0; i < steps.size() - 1; i++) {
            SequencePattern.Step step = steps.get(i);
            String tempVar = step.tempVar;
            visit(step.expression);
            int tempReg = artifact.registerTable.intern(tempVar);
            lambda.i1(Instruction.Opcode.ASSIGN, tempReg, 0, Instruction.Kinds.REG, lastExprReg);
        }

        SequencePattern.Step lastStep = steps.get(steps.size() - 1);
        visit(lastStep.expression);
        lambda.i1(Instruction.Opcode.RETURN, -1, 0, Instruction.Kinds.REG, lastExprReg);

        restoreFunctionContext(ctx);
        this.artifact.functions.add(lambda);
        int lambdaId = artifact.registerTable.intern(lambda.name);

        int appliedReg = nextTempId();
        fn.i3(
                Instruction.Opcode.FSEQ,
                appliedReg,
                guard,
                Instruction.Kinds.REG,
                targetReg,
                Instruction.Kinds.REG,
                rangeReg,
                Instruction.Kinds.FUNC,
                lambdaId);
        emitFallbackUnless(appliedReg, loopLabel);
    }

    private void generateConditionalFormulaBytecode(
            For node, ConditionalPattern pattern, int rangeReg, int guard, int loopLabel) {
        String targetArrayName = ((Identifier) pattern.array).name;
        int targetReg = artifact.registerTable.intern(targetArrayName);
        String iteratorName = node.iterator;

        Function lambda = createLambda("cond", null, null);
        // The name carries what the formula reads, so the runtime can watch those arrays.
        lambda.name = lambda.name + "#" + ArrayLoopGuard.readsOf(node.body.statements, iteratorName)
                + safetySuffix(node);
        int iterReg = artifact.registerTable.intern(iteratorName);
        lambda.parameters = new int[] {iterReg};

        FunctionContext ctx = saveFunctionContext(lambda, null);
        this.extractingFormula = true;
        this.activeFormulaTarget = targetArrayName;
        this.activeFormulaIterator = iteratorName;

        for (ConditionalPattern.Branch branch : pattern.branches) {
            int thenLabel = reserveLabel();
            int nextLabel = reserveLabel();

            visit(branch.condition);
            emitBranchIfTrue(lastExprReg, thenLabel);
            emitBranch(nextLabel);
            placeLabel(thenLabel);

            if (branch.statements != null) {
                for (Stmt stmt : branch.statements) {
                    visit(stmt);
                }
            }

            if (lambda.instructionCount == 0
                    || lambda.op(lambda.instructionCount - 1) != Instruction.Opcode.RETURN) {
                lambda.i1(Instruction.Opcode.RETURN, -1, 0, Instruction.Kinds.LITERAL,
                        getOrAddLiteral(UNMATCHED_LITERAL));
            }
            placeLabel(nextLabel);
        }

        if (pattern.elseStatements != null) {
            for (Stmt stmt : pattern.elseStatements) {
                visit(stmt);
            }
        }

        if (lambda.instructionCount == 0
                || lambda.op(lambda.instructionCount - 1) != Instruction.Opcode.RETURN) {
            lambda.i1(Instruction.Opcode.RETURN, -1, 0, Instruction.Kinds.LITERAL,
                        getOrAddLiteral(UNMATCHED_LITERAL));
        }

        restoreFunctionContext(ctx);
        this.artifact.functions.add(lambda);
        int lambdaId = artifact.registerTable.intern(lambda.name);

        int appliedReg = nextTempId();
        fn.i3(
                Instruction.Opcode.FCOND,
                appliedReg,
                guard,
                Instruction.Kinds.REG,
                targetReg,
                Instruction.Kinds.REG,
                rangeReg,
                Instruction.Kinds.FUNC,
                lambdaId);
        emitFallbackUnless(appliedReg, loopLabel);
    }

    private void generateAccumulationFormulaBytecode(
            For node, AccumulationPattern pattern, int rangeReg) {
        generateSequentialLoop(node, rangeReg, node.body.statements);
    }

    private static List<Stmt> formulaStatements(SequencePattern.Pattern pattern) {
        List<Stmt> out = new ArrayList<Stmt>();
        for (SequencePattern.Step step : pattern.steps) {
            out.add(new Assign(new Identifier("%formula"), step.expression, false));
        }
        return out;
    }

    private void emitFallbackUnless(int appliedReg, int loopLabel) {
        int next = reserveLabel();
        emitBranchIfTrue(appliedReg, next);
        emitBranch(loopLabel);
        placeLabel(next);
    }

    /** The ordinary loop, reached only when a formula declined at run time. */
    private void finishFormula(For node, int rangeReg, List<Stmt> body, int loopLabel, int doneLabel) {
        settleLoopVariable(node, rangeReg);
        emitBranch(doneLabel);
        placeLabel(loopLabel);
        generateSequentialLoop(node, rangeReg, body);
        placeLabel(doneLabel);
    }

    /** `a[i] = ...` then `b[i] = ...`: one sequence formula per array, or null. */
    private List<SequencePattern.Pattern> multiArrayPatterns(For node, List<Stmt> body) {
        if (body.size() < 2) return null;
        List<SequencePattern.Pattern> patterns = new ArrayList<SequencePattern.Pattern>();
        Set<String> targets = new HashSet<String>();
        for (Stmt stmt : body) {
            if (!(stmt instanceof Assign) || !(((Assign) stmt).left instanceof IndexAccess)) return null;
            SequencePattern.Pattern p = PatternDetector.detectSequencePattern(
                    Collections.singletonList(stmt), node.iterator);
            if (p == null || !PatternDetector.isSequencePatternOptimizable(p)
                    || !targets.add(((Identifier) p.targetArray).name)) {
                return null;
            }
            patterns.add(p);
        }
        return patterns;
    }

    /**
     * Several independent sums. Each FSUM works on a copy of its accumulator; the copies are written
     * back only when every one applied, otherwise the ordinary loop runs on untouched variables.
     */
    private void generateMultiSumBytecode(
            For node, List<PolynomialSumPattern> sums, int rangeReg, List<Stmt> body) {
        int loopLabel = reserveLabel();
        int doneLabel = reserveLabel();
        List<String> copies = new ArrayList<String>();
        for (PolynomialSumPattern p : sums) {
            String copy = "%psum" + (tempCounter++);
            declaredNames.add(copy);
            visibleVars.add(copy);
            copies.add(copy);
            visit(new Assign(new Identifier(copy), new Identifier(p.target), false));

            Function lambda = createLambda("psum", null, null);
            lambda.parameters = new int[] {artifact.registerTable.intern(p.iterator)};
            FunctionContext ctx = saveFunctionContext(lambda, null);
            visit(p.term);
            lambda.i1(Instruction.Opcode.RETURN, -1, 0, Instruction.Kinds.REG, lastExprReg);
            restoreFunctionContext(ctx);
            this.artifact.functions.add(lambda);
            LoopReport.registerCompiledSite(lambda.name, node);

            int appliedReg = nextTempId();
            fn.i3(
                    Instruction.Opcode.FSUM,
                    appliedReg,
                    p.degree,
                    Instruction.Kinds.REG,
                    artifact.registerTable.intern(copy),
                    Instruction.Kinds.REG,
                    rangeReg,
                    Instruction.Kinds.FUNC,
                    artifact.registerTable.intern(lambda.name));
            emitFallbackUnless(appliedReg, loopLabel);
        }
        for (int k = 0; k < sums.size(); k++) {
            visit(new Assign(new Identifier(sums.get(k).target), new Identifier(copies.get(k)), false));
        }
        finishFormula(node, rangeReg, body, loopLabel, doneLabel);
    }

    /**
     * `s = s + P(i)` loops: emit FSUM (closed form) followed by the ordinary loop. FSUM sets a flag
     * when it applied, and the loop is skipped; otherwise (non-integer values, a descending or mutated
     * range) the loop runs exactly as before, so behavior never depends on the optimization.
     */
    private void generatePolynomialSumBytecode(
            For node, PolynomialSumPattern pattern, int rangeReg, List<Stmt> body) {
        int targetReg = artifact.registerTable.intern(pattern.target);

        Function lambda = createLambda("psum", null, null);
        int iterReg = artifact.registerTable.intern(pattern.iterator);
        lambda.parameters = new int[] {iterReg};

        FunctionContext ctx = saveFunctionContext(lambda, null);
        if (pattern.levels.size() == 1) {
            visit(pattern.term);
            lambda.i1(Instruction.Opcode.RETURN, -1, 0, Instruction.Kinds.REG, lastExprReg);
        } else {
            // Nested rectangular sum: the term of the outer level is the sum of the inner nest,
            // started from zero. The inner loops are compiled as ordinary accumulation loops, so each
            // one gets its own FSUM (and fallback) recursively.
            String accName = "%pacc" + (tempCounter++);
            int accReg = artifact.registerTable.intern(accName);
            declaredNames.add(accName);
            visibleVars.add(accName);
            lambda.i1(Instruction.Opcode.ASSIGN, accReg, 0, Instruction.Kinds.IMM, 0);
            visit(buildInnerAccumulation(pattern, 1, accName));
            lambda.i1(Instruction.Opcode.RETURN, -1, 0, Instruction.Kinds.REG, accReg);
        }
        restoreFunctionContext(ctx);
        this.artifact.functions.add(lambda);
        int lambdaId = artifact.registerTable.intern(lambda.name);
        // --explain: the runtime FSUM reports applied/declined against this loop.
        LoopReport.registerCompiledSite(lambda.name, node);

        int doneLabel = reserveLabel();
        int loopLabel = reserveLabel();
        for (Expr guard : pattern.guards) {
            visit(guard);
            emitFallbackUnless(lastExprReg, loopLabel);
        }
        int appliedReg = nextTempId();
        fn.i3(
                Instruction.Opcode.FSUM,
                appliedReg,
                pattern.degree,
                Instruction.Kinds.REG,
                targetReg,
                Instruction.Kinds.REG,
                rangeReg,
                Instruction.Kinds.FUNC,
                lambdaId);
        emitFallbackUnless(appliedReg, loopLabel);
        settleLoopVariable(node, rangeReg);
        for (int k = 1; k < pattern.levels.size(); k++) {
            For level = pattern.levels.get(k);
            if (visibleVars.contains(level.iterator)) {
                visit(PolynomialSumPattern.rangeOf(level));
                settleLoopVariable(level, lastExprReg);
            }
        }
        emitBranch(doneLabel);
        placeLabel(loopLabel);
        generateSequentialLoop(node, rangeReg, body);
        placeLabel(doneLabel);
    }

    /**
     * Guarded sums: one FSPLIT per accumulator, each on a copy. The copies are written back only when
     * every one applied, otherwise the ordinary loop runs on untouched variables.
     */
    private void generateSplitSumBytecode(
            For node, SplitSumPattern pattern, int rangeReg, List<Stmt> body) {
        int loopLabel = reserveLabel();
        int doneLabel = reserveLabel();
        List<String> copies = new ArrayList<String>();
        for (int t = 0; t < pattern.targets.size(); t++) {
            String copy = "%psum" + (tempCounter++);
            declaredNames.add(copy);
            visibleVars.add(copy);
            copies.add(copy);
            visit(new Assign(new Identifier(copy), new Identifier(pattern.targets.get(t)), false));

            // The lambda is (i, k): k below the leaf count yields that term, above it a fixed value.
            SplitPlan plan = new SplitPlan();
            plan.tests.addAll(pattern.plan.tests);
            List<Expr> cases = new ArrayList<Expr>();
            for (int l = 0; l < pattern.terms.size(); l++) {
                SplitPlan.Leaf leaf = pattern.plan.leaves.get(l);
                if (leaf.target != t) continue;
                plan.leaves.add(new SplitPlan.Leaf(0, leaf.degree, leaf.path));
                cases.add(pattern.terms.get(l));
            }
            cases.addAll(pattern.constants);

            Function lambda = createLambda("split", null, null);
            lambda.name = lambda.name + plan.encode();
            int iterReg = artifact.registerTable.intern(pattern.iterator);
            int caseReg = artifact.registerTable.intern("%case" + (tempCounter++));
            lambda.parameters = new int[] {iterReg, caseReg};
            FunctionContext ctx = saveFunctionContext(lambda, null);
            for (int k = 0; k < cases.size(); k++) {
                int next = reserveLabel();
                int isCase = nextTempId();
                int wanted = createIntConstantRegister(k);
                fn.i2(Instruction.Opcode.EQ, isCase, 0, Instruction.Kinds.REG, caseReg,
                        Instruction.Kinds.REG, wanted);
                if (k < cases.size() - 1) emitFallbackUnless(isCase, next);
                visit(cases.get(k));
                lambda.i1(Instruction.Opcode.RETURN, -1, 0, Instruction.Kinds.REG, lastExprReg);
                if (k < cases.size() - 1) placeLabel(next);
            }
            restoreFunctionContext(ctx);
            this.artifact.functions.add(lambda);
            LoopReport.registerCompiledSite(lambda.name, node);

            int appliedReg = nextTempId();
            fn.i3(
                    Instruction.Opcode.FSPLIT,
                    appliedReg,
                    0,
                    Instruction.Kinds.REG,
                    artifact.registerTable.intern(copy),
                    Instruction.Kinds.REG,
                    rangeReg,
                    Instruction.Kinds.FUNC,
                    artifact.registerTable.intern(lambda.name));
            emitFallbackUnless(appliedReg, loopLabel);
        }
        for (int t = 0; t < copies.size(); t++) {
            visit(new Assign(new Identifier(pattern.targets.get(t)), new Identifier(copies.get(t)), false));
        }
        finishFormula(node, rangeReg, body, loopLabel, doneLabel);
    }

    /** After a reduced loop: a loop variable declared earlier takes the range's last value. */
    private void settleLoopVariable(For node, int rangeReg) {
        if (node.iterator == null || !visibleVars.contains(node.iterator)) return;
        int sizeReg = nextTempId();
        fn.i1(Instruction.Opcode.LSIZE, sizeReg, 0, Instruction.Kinds.REG, rangeReg);
        int emptyLabel = reserveLabel();
        emitBranchIfTrue(compareToZero(sizeReg, Instruction.Opcode.EQ), emptyLabel);
        int lastReg = nextTempId();
        int oneReg = createIntConstantRegister(1);
        fn.i2(Instruction.Opcode.SUB, lastReg, 0, Instruction.Kinds.REG, sizeReg, Instruction.Kinds.REG, oneReg);
        fn.i2(Instruction.Opcode.LGET, artifact.registerTable.intern(node.iterator), 0,
                Instruction.Kinds.REG, rangeReg, Instruction.Kinds.REG, lastReg);
        placeLabel(emptyLabel);
    }

    /** True when a loop nested in this body reuses a variable declared earlier. */
    private boolean declaresInnerIterator(List<Stmt> body) {
        if (body == null) return false;
        for (Stmt s : body) {
            if (s instanceof For) {
                For inner = (For) s;
                if (visibleVars.contains(inner.iterator)
                        || (inner.body != null && declaresInnerIterator(inner.body.statements))) return true;
            } else if (s instanceof StmtIf) {
                StmtIf ifs = (StmtIf) s;
                if ((ifs.thenBlock != null && declaresInnerIterator(ifs.thenBlock.statements))
                        || (ifs.elseBlock != null && declaresInnerIterator(ifs.elseBlock.statements))) return true;
            }
        }
        return false;
    }

    /** Loops levels[idx..] of the nest, rewritten to accumulate the term into accName. */
    private For buildInnerAccumulation(PolynomialSumPattern pattern, int idx, String accName) {
        For source = pattern.levels.get(idx);
        For copy = new For();
        copy.iterator = source.iterator;
        copy.range = source.range;
        copy.arraySource = source.arraySource;
        copy.iteratorMutable = source.iteratorMutable;
        copy.body = new Block();
        if (idx == pattern.levels.size() - 1) {
            copy.body.statements.add(new Assign(
                    new Identifier(accName),
                    new BinaryOp(new Identifier(accName), "+", pattern.term),
                    false));
        } else {
            copy.body.statements.add(buildInnerAccumulation(pattern, idx + 1, accName));
        }
        return copy;
    }

    private void generateSequentialLoop(For node, int rangeReg, List<Stmt> body) {
        LoopStructure loop = createLoopStructure(rangeReg, node.iterator);
        int condReg = emitLoopCondition(loop);
        emitLoopExit(condReg, loop.exitLabel);

        fn.i2(
                Instruction.Opcode.LGET,
                loop.iteratorReg,
                0,
                Instruction.Kinds.REG,
                rangeReg,
                Instruction.Kinds.REG,
                loop.iterVar);

        int skipLabel = reserveLabel();
        loopControl.add(new int[] { skipLabel, loop.exitLabel });
        loopControlNames.add(node.iterator);
        activeLoopIters.add(node.iterator);
        try {
            for (Stmt stmt : body) {
                visit(stmt);
            }
        } finally {
            loopControl.remove(loopControl.size() - 1);
            loopControlNames.remove(loopControlNames.size() - 1);
            activeLoopIters.remove(activeLoopIters.size() - 1);
        }

        placeLabel(skipLabel);
        emitLoopIncrement(loop.iterVar);
        emitLoopBack(loop.loopLabel);
        placeLabel(loop.exitLabel);
    }

    private void emitLoad(int destReg, int objReg, int fieldId) {
        fn.i2(
                Instruction.Opcode.LOAD,
                destReg,
                0,
                Instruction.Kinds.REG,
                objReg,
                Instruction.Kinds.ID,
                fieldId);
    }

    private void emitLoadDynamic(int destReg, int objReg, int fieldReg) {
        fn.i2(
                Instruction.Opcode.LOAD,
                destReg,
                0,
                Instruction.Kinds.REG,
                objReg,
                Instruction.Kinds.REG,
                fieldReg);
    }

    private void emitStore(int objReg, int fieldId, int valueReg) {
        fn.i2(
                Instruction.Opcode.STORE,
                -1,
                0,
                Instruction.Kinds.REG,
                objReg,
                Instruction.Kinds.ID,
                fieldId);
        fn.i2(
                Instruction.Opcode.STORE,
                -1,
                0,
                Instruction.Kinds.REG,
                objReg,
                Instruction.Kinds.REG,
                valueReg);
    }

    /** A level-0 self call that is the whole value of a single-slot return: a true tail call. */
    private MethodCall tailSelfCall = null;

    private void lowerSelfCall(MethodCall node, int destReg) {
        int[] argRegs = processArguments(node.exprArgs);
        int selfFlags = node == tailSelfCall ? Instruction.Flags.TAIL : 0;

        int levelValue = 0;
        int levelKind = Instruction.Kinds.IMM;
        if (node.selfCallLevel != null) {
            levelValue = node.selfCallLevel.intValue();
        } else if (node.selfCallLevelConstantName != null) {
            levelValue = artifact.registerTable.intern(node.selfCallLevelConstantName);
            levelKind = Instruction.Kinds.REG;
        }

        if (argRegs.length == 0) {
            fn.i1(Instruction.Opcode.SELF, destReg, selfFlags, levelKind, levelValue);
        } else if (argRegs.length == 1) {
            fn.i2(
                    Instruction.Opcode.SELF,
                    destReg,
                    selfFlags,
                    levelKind,
                    levelValue,
                    Instruction.Kinds.REG,
                    argRegs[0]);
        } else {
            fn.i3(
                    Instruction.Opcode.SELF,
                    destReg,
                    selfFlags,
                    levelKind,
                    levelValue,
                    Instruction.Kinds.REG,
                    argRegs[0],
                    Instruction.Kinds.REG,
                    argRegs[1]);
        }

        lastExprReg = destReg;
        // Same single-named-return unwrap as ordinary calls (see visit(MethodCall)).
        if (!keepSlotMap && returnSlots != null && returnSlots.size() == 1) {
            int valueReg = nextTempId();
            int zeroReg = createIntConstantRegister(0);
            fn.i2(Instruction.Opcode.LGET, valueReg, 0,
                  Instruction.Kinds.REG, destReg, Instruction.Kinds.REG, zeroReg);
            lastExprReg = valueReg;
        }
    }

    /**
     * Fills skipped (`_`) and omitted trailing arguments of a call to a method of the current class
     * with that method's declared default values, matching the AST interpreter.
     */
    private List<Expr> applyCallDefaults(MethodCall node, List<Expr> args) {
        if (currentType == null || currentType.methods == null || node.target != null) return args;
        String callName = resolveCallName(node);
        Method callee = null;
        for (Method m : currentType.methods) {
            if (callName.equals(m.methodName)) { callee = m; break; }
        }
        if (callee == null || callee.parameters == null) return args;

        boolean hasSkip = false;
        for (Expr a : args) {
            if (a instanceof Identifier && "_".equals(((Identifier) a).name)) { hasSkip = true; break; }
        }
        if (!hasSkip && args.size() >= callee.parameters.size()) return args;

        List<Expr> filled = new ArrayList<Expr>();
        for (int i = 0; i < callee.parameters.size(); i++) {
            Decl param = callee.parameters.get(i);
            boolean supplied = i < args.size() && !(args.get(i) instanceof Identifier
                    && "_".equals(((Identifier) args.get(i)).name));
            if (supplied) filled.add(args.get(i));
            else if (param.value != null) filled.add(param.value);
            else if (i < args.size()) filled.add(args.get(i));
            else break;
        }
        for (int i = filled.size(); i < args.size(); i++) filled.add(args.get(i));
        return filled;
    }

    private String resolveCallName(MethodCall node) {
        if (node.name != null && !node.name.isEmpty()) return node.name;
        if (node.qualifiedName != null && !node.qualifiedName.isEmpty()) {
            int lastDot = node.qualifiedName.lastIndexOf('.');
            if (lastDot >= 0 && lastDot < node.qualifiedName.length() - 1) {
                return node.qualifiedName.substring(lastDot + 1);
            }
            return node.qualifiedName;
        }
        return "";
    }

    private int mapBinaryOp(String op) {
        if ("+".equals(op)) return Instruction.Opcode.ADD;
        if ("-".equals(op)) return Instruction.Opcode.SUB;
        if ("*".equals(op)) return Instruction.Opcode.MUL;
        if ("/".equals(op)) return Instruction.Opcode.DIV;
        if ("%".equals(op)) return Instruction.Opcode.MOD;
        if ("==".equals(op)) return Instruction.Opcode.EQ;
        if ("!=".equals(op)) return Instruction.Opcode.NE;
        if (">".equals(op)) return Instruction.Opcode.GT;
        if ("<".equals(op)) return Instruction.Opcode.LT;
        if (">=".equals(op)) return Instruction.Opcode.GTE;
        if ("<=".equals(op)) return Instruction.Opcode.LTE;
        return Instruction.Opcode.NOP;
    }

    public void pushFunctionContext(Function newFn) {
        this.fn = newFn;
    }

    public void popFunctionContext(Function oldFn) {
        this.fn = oldFn;
    }

    public int getLastExprReg() {
        return lastExprReg;
    }

    public Function getFn() {
        return fn;
    }

    public Artifact getArtifact() {
        return artifact;
    }

    @Override
    public Void visit(Decl node) {
        if (node == null) {
            throw new InternalError("visit(Decl) called with null node");
        }
        // Every name a declaration binds counts as declared, including each target of a
        // tuple destructuring (`let a, b = f()`), where the node itself has no single name.
        if (node.name != null) { declaredNames.add(node.name); visibleVars.add(node.name); }
        if (node.tupleElements != null) { declaredNames.addAll(node.tupleElements); visibleVars.addAll(node.tupleElements); }
        
        switch (node.kind) {
            case VAR:
            case FIELD: {
                frameNames.add(node.name);
                declaredNames.add(node.name);
                int destId = artifact.registerTable.intern(node.name);
                if (node.value != null) {
                    visit(node.value);
                    int valReg = lastExprReg;
                    
                    if (node.type != null) {
                        int typeReg = createLiteralRegister(node.type);
                        int coerceFuncId = artifact.registerTable.intern("coerceTargetType");
                        int coercedReg = nextTempId();
                        fn.i3(Instruction.Opcode.TCALL, coercedReg, 0,
                              Instruction.Kinds.FUNC, coerceFuncId,
                              Instruction.Kinds.REG, valReg,
                              Instruction.Kinds.REG, typeReg);
                        valReg = coercedReg;
                    }
                    
                    fn.i1(Instruction.Opcode.ASSIGN, destId, 0, Instruction.Kinds.REG, valReg);
                }
                break;
            }
            case PARAM: {
                // Parameters are handled by function setup
                break;
            }
            case SLOT: {
                // Slots are handled by SRET/SGET instructions
                break;
            }
            default:
                throw new ProgramError("Unknown declaration kind: " + node.kind);
        }
        return null;
    }

    @Override
    public Void visit(ExprStmt node) {
        if (node != null && node.expr != null) {
            visit(node.expr);
        }
        return null;
    }

    @Override
    public Void visit(DeclStmt node) {
        if (node != null && node.declaration != null) {
            visit(node.declaration);
        }
        return null;
    }

    @Override
    public Void visit(Literal node) {
        switch (node.kind) {
            case INT:
                lastExprReg = createNumericLiteralRegister((Numeric) node.value);
                break;

            case FLOAT:
                lastExprReg = createFloatLiteralRegister((Numeric) node.value);
                break;

            case BOOL:
                lastExprReg = createBoolLiteralRegister((Boolean) node.value);
                break;

            case TEXT:
                if (node.isInterpolated) {
                    lastExprReg = compileInterpolatedString((String) node.value);
                } else {
                    lastExprReg = createLiteralRegister((String) node.value);
                }
                break;

            case NONE:
                lastExprReg = createLiteralRegister(NONE_LITERAL);
                break;

            default:
                throw new ProgramError("Unknown literal kind: " + node.kind);
        }
        return null;
    }

    private int compileInterpolatedString(String value) {
        List<Object> parts = parseInterpolatedStringParts(value);
        
        if (parts.isEmpty()) {
            return createLiteralRegister("");
        }
        
        if (parts.size() == 1) {
            Object part = parts.get(0);
            if (part instanceof String) {
                return createLiteralRegister((String) part);
            } else if (part instanceof Expr) {
                visit((Expr) part);
                return lastExprReg;
            }
        }
        
        int resultReg = -1;
        for (Object part : parts) {
            int partReg;
            if (part instanceof String) {
                partReg = createLiteralRegister((String) part);
            } else if (part instanceof Expr) {
                visit((Expr) part);
                partReg = lastExprReg;
            } else {
                continue;
            }
            
            if (resultReg == -1) {
                resultReg = partReg;
            } else {
                int newResultReg = nextTempId();
                fn.i2(
                        Instruction.Opcode.ADD,
                        newResultReg,
                        0,
                        Instruction.Kinds.REG,
                        resultReg,
                        Instruction.Kinds.REG,
                        partReg);
                resultReg = newResultReg;
            }
        }
        
        if (resultReg == -1) {
            return createLiteralRegister("");
        }
        
        return resultReg;
    }

    private List<Object> parseInterpolatedStringParts(String value) {
        List<Object> parts = new ArrayList<Object>();
        StringBuilder currentText = new StringBuilder();
        int pos = 0;
        boolean inEscape = false;
        
        while (pos < value.length()) {
            char c = value.charAt(pos);
            
            if (inEscape) {
                switch (c) {
                    case 'n': currentText.append('\n'); break;
                    case 't': currentText.append('\t'); break;
                    case 'r': currentText.append('\r'); break;
                    case 'b': currentText.append('\b'); break;
                    case 'f': currentText.append('\f'); break;
                    case '\\': currentText.append('\\'); break;
                    case '"': currentText.append('"'); break;
                    case '{': currentText.append('{'); break;
                    default: currentText.append('\\').append(c); break;
                }
                inEscape = false;
                pos++;
                continue;
            }
            
            if (c == '\\') {
                inEscape = true;
                pos++;
                continue;
            }
            
            if (c == '{') {
                int endPos = findMatchingBrace(value, pos);
                if (endPos == -1) {
                    currentText.append('{');
                    pos++;
                    continue;
                }
                
                if (currentText.length() > 0) {
                    parts.add(currentText.toString());
                    currentText.setLength(0);
                }
                
                String exprText = value.substring(pos + 1, endPos);
                Expr expr = parseInterpolationExpression(exprText);
                parts.add(expr);
                
                pos = endPos + 1;
                continue;
            }
            
            currentText.append(c);
            pos++;
        }
        
        if (currentText.length() > 0) {
            parts.add(currentText.toString());
        }
        
        return parts;
    }

    private int findMatchingBrace(String str, int startPos) {
        int depth = 0;
        for (int i = startPos + 1; i < str.length(); i++) {
            char c = str.charAt(i);
            if (c == '{') {
                depth++;
            } else if (c == '}') {
                if (depth == 0) {
                    return i;
                }
                depth--;
            } else if (c == '\\') {
                i++;
            }
        }
        return -1;
    }

    private Expr parseInterpolationExpression(String exprText) {
        cod.compiler.lexer.MainLexer tempLexer = 
            new cod.compiler.lexer.MainLexer(exprText, true);
        List<cod.source.Token> tokens = tempLexer.tokenize();
        
        cod.compiler.parser.context.ParserContext subCtx = 
            new cod.compiler.parser.context.ParserContext(tokens);
        
        cod.compiler.parser.ExpressionParser subParser = 
            new cod.compiler.parser.ExpressionParser(subCtx, null, null);
        
        return subParser.parseExpr();
    }

    @Override
    public Void visit(Identifier node) {
        if (!suppressIdentifierUse && !Character.isUpperCase(node.name.charAt(0))) {
            identifierUses.add(node.name);
            // A loop variable lives only inside its loop, unless the name was declared as a variable
            // before the loop (then the loop reuses that variable and it stays).
            if ((iterNames.contains(node.name) || blockNames.contains(node.name))
                    && !activeLoopIters.contains(node.name)
                    && !visibleVars.contains(node.name)) {
                artifact.unresolvedNames.add(node.name);
            }
        }
        if (!frameNames.contains(node.name)) {
            Decl constant = findClassConstant(node.name);
            if (constant != null) {
                // A class-level immutable field is a constant: compile its initializer in place.
                visit(constant.value);
                return null;
            }
        }
        lastExprReg = artifact.registerTable.intern(node.name);
        return null;
    }

    /** The immutable class-level field with this name in the enclosing class, or null. */
    private Decl findClassConstant(String name) {
        if (currentType == null || currentType.fields == null) return null;
        for (Decl f : currentType.fields) {
            if (name.equals(f.name) && !f.mutable && f.value != null) return f;
        }
        return null;
    }

    @Override
    public Void visit(BinaryOp node) {
        visit(node.left);
        int leftReg = lastExprReg;
        if ("is".equals(node.op)) {
            // `x is T` has no opcode: the right side is a type name or `none`, tested at run time.
            Expr right = node.right;
            int typeReg;
            if (right instanceof Literal && ((Literal) right).kind == Literal.Kind.NONE) {
                typeReg = createLiteralRegister(NONE_LITERAL);
            } else {
                suppressIdentifierUse = true;
                try {
                    visit(right);
                } finally {
                    suppressIdentifierUse = false;
                }
                typeReg = lastExprReg;
            }
            int isDest = nextTempId();
            fn.nCall2(isDest, artifact.registerTable.intern("__is"),
                    Instruction.Kinds.REG, leftReg, Instruction.Kinds.REG, typeReg);
            lastExprReg = isDest;
            return null;
        }
        visit(node.right);
        int rightReg = lastExprReg;
        int destReg = nextTempId();
        fn.i2(
                mapBinaryOp(node.op),
                destReg,
                0,
                Instruction.Kinds.REG,
                leftReg,
                Instruction.Kinds.REG,
                rightReg);
        lastExprReg = destReg;
        return null;
    }

    @Override
    public Void visit(Unary node) {
        visit(node.operand);
        int operandReg = lastExprReg;

        if ("-".equals(node.op)) {
            lastExprReg = createNegationOperation(operandReg);
        } else if ("!".equals(node.op)) {
            lastExprReg = createNotOperation(operandReg);
        } else {
            lastExprReg = createCopyRegister(operandReg);
        }
        return null;
    }

    @Override
    public Void visit(TypeCast node) {
        visit(node.expression);
        lastExprReg = createCopyRegister(lastExprReg);
        return null;
    }

    @Override
    public Void visit(Array node) {
        // Brackets always build a list (same rule as Interpreter.visit(Array)): [a to b] is a list
        // holding one range, never the range itself.
        lastExprReg = processExpressionList(node.elements);
        return null;
    }

    @Override
    public Void visit(RangeIndex node) {
        int destReg = nextPatternId();
        lastExprReg = emitRange(node.start, node.end, node.step, destReg, "RangeLiteral");
        return null;
    }

    /** Leaves the index value in lastExprReg: the value itself, or a list when there are several. */
    private void emitIndex(IndexAccess access) {
        Expr single = access.singleIndex();
        if (single != null) visit(single);
        else lastExprReg = processExpressionList(access.indices);
    }

    @Override
    public Void visit(Tuple node) {
        if (!node.elements.isEmpty()) {
            // A tuple value is a list of its elements, matching the AST interpreter and array literals.
            lastExprReg = processExpressionList(node.elements);
        } else {
            lastExprReg = createIntConstantRegister(0);
        }
        return null;
    }

    @Override
    public Void visit(Lambda node) {
        List<Decl> lambdaParams = node.parameters;
        if ((lambdaParams == null || lambdaParams.isEmpty()) && node.inferParameters) {
            // Implicit parameters named by placeholders ($item, $acc, ...), as the AST interpreter does.
            lambdaParams = cod.vm.handler.LambdaHandler.inferLambdaParamsFromPlaceholders(node);
        }
        if (lambdaParams != null) {
            for (Decl lp : lambdaParams) { declaredNames.add(lp.name); visibleVars.add(lp.name); }
        }
        Function lambda = createLambda("inline", lambdaParams, node.returnSlots);
        FunctionContext ctx = saveFunctionContext(lambda, node.returnSlots);

        if (node.expressionBody != null) {
            visit(node.expressionBody);
            lambda.i1(Instruction.Opcode.RETURN, -1, 0, Instruction.Kinds.REG, lastExprReg);
        } else if (node.body != null) {
            visit(node.body);
        }

        if (lambda.instructionCount == 0
                || lambda.op(lambda.instructionCount - 1) != Instruction.Opcode.RETURN) {
            lambda.i1(Instruction.Opcode.RETURN, -1, 0, Instruction.Kinds.IMM, 0);
        }

        restoreFunctionContext(ctx);
        this.artifact.functions.add(lambda);

        int destReg = nextTempId();
        fn.i1(
                Instruction.Opcode.CLOSURE,
                destReg,
                0,
                Instruction.Kinds.FUNC,
                artifact.registerTable.intern(lambda.name));
        lastExprReg = destReg;
        return null;
    }

    @Override
    public Void visit(This node) {
        lastExprReg = createCopyRegister(artifact.registerTable.intern("this"));
        return null;
    }

    @Override
    public Void visit(Super node) {
        lastExprReg = createCopyRegister(artifact.registerTable.intern("this"));
        return null;
    }

    @Override
    public Void visit(ConstructorCall node) {
        int destReg = nextTempId();
        List<Expr> mapped = new ArrayList<Expr>();
        List<Expr> args = node.arguments != null ? node.arguments : new ArrayList<Expr>();
        for (Expr arg : args) {
            if (arg instanceof Identifier && "_".equals(((Identifier) arg).name)) {
                mapped.add(cod.compiler.ast.Factory.createLiteral(SKIPPED_ARGUMENT_MARKER, null));
            } else {
                mapped.add(arg);
            }
        }
        int listReg = packageArgumentsIntoArray(mapped);
        int classId = artifact.registerTable.intern(node.className);
        String joinedNames = null;
        if (node.argNames != null && !node.argNames.isEmpty() && node.argNames.get(0) != null) {
            StringBuilder names = new StringBuilder();
            for (int i = 0; i < node.argNames.size(); i++) {
                if (i > 0) names.append(',');
                String n = node.argNames.get(i);
                names.append(n != null ? n : "");
            }
            joinedNames = names.toString();
        }
        if (joinedNames == null) {
            fn.i2(Instruction.Opcode.NEW, destReg, 0,
                  Instruction.Kinds.FUNC, classId, Instruction.Kinds.REG, listReg);
        } else {
            fn.i3(Instruction.Opcode.NEW, destReg, 0,
                  Instruction.Kinds.FUNC, classId, Instruction.Kinds.REG, listReg,
                  Instruction.Kinds.FUNC, artifact.registerTable.intern(joinedNames));
        }
        lastExprReg = destReg;
        return null;
    }

    @Override
    public Void visit(ExprIf node) {
        visit(node.condition);
        int condReg = lastExprReg;
        visit(node.thenExpr);
        int thenReg = lastExprReg;
        visit(node.elseExpr);
        int elseReg = lastExprReg;
        int destReg = nextTempId();

        BranchLabels labels = createBranchLabels();

        emitBranchIfTrue(condReg, labels.branchLabel);
        fn.i1(Instruction.Opcode.ASSIGN, destReg, 0, Instruction.Kinds.REG, elseReg);
        emitBranch(labels.endLabel);

        placeLabel(labels.branchLabel);
        fn.i1(Instruction.Opcode.ASSIGN, destReg, 0, Instruction.Kinds.REG, thenReg);

        placeLabel(labels.endLabel);
        lastExprReg = destReg;
        return null;
    }

    @Override
    public Void visit(MethodCall node) {
        int destReg = nextTempId();

        if (node.isSelfCall) {
            lowerSelfCall(node, destReg);
            return null;
        }

        if (node.target == null && isStaticClassCall(node)) {
            lowerStaticClassCall(node, destReg);
            lastExprReg = destReg;
            return null;
        }

        if (node.target == null
                && "safe".equals(node.name)
                && (node.qualifiedName == null || "safe".equals(node.qualifiedName))) {
            lowerSafeCommit(node);
            return null;
        }

        String callName = resolveCallName(node);
        int funcId = artifact.registerTable.intern(callName);
        boolean unwrapSingleSlot = !keepSlotMap && node.target == null
                // A call on a receiver (p.name()) already returns the value itself.
                && (node.qualifiedName == null || !node.qualifiedName.contains(".")
                        || node.qualifiedName.equals("this." + node.name))
                && (node.slotNames == null || node.slotNames.isEmpty())
                && isSingleSlotLocalCallee(node);

        // Each branch compiles the arguments exactly once (they are evaluated once at run time).
        List<Expr> exprArgs = applyCallDefaults(node, node.exprArgs != null ? node.exprArgs : new ArrayList<Expr>());

        if (node.target != null) {
            visit(node.target);
            generateTargetedCall(destReg, lastExprReg, funcId, exprArgs);
        } else if (node.qualifiedName != null && node.qualifiedName.contains(".")
                && !node.qualifiedName.equals("this." + node.name)) {
            String receiverName = node.qualifiedName.substring(0, node.qualifiedName.lastIndexOf('.'));
            int receiverReg = artifact.registerTable.intern(receiverName);
            generateTargetedCall(destReg, receiverReg, funcId, exprArgs);
        } else if (node.isGlobal) {
            generateGlobalCall(destReg, funcId, exprArgs);
        } else {
            int[] argRegs = processArguments(exprArgs);
            generateFunctionCall(destReg, funcId, exprArgs, argRegs);
        }

        lastExprReg = destReg;
        if (unwrapSingleSlot) {
            // A single named return is used as its value, like the AST interpreter does.
            int valueReg = nextTempId();
            int zeroReg = createIntConstantRegister(0);
            fn.i2(Instruction.Opcode.LGET, valueReg, 0,
                  Instruction.Kinds.REG, destReg, Instruction.Kinds.REG, zeroReg);
            lastExprReg = valueReg;
        }
        return null;
    }

    /**
     * safe(call) runs the call with unsafe code allowed. The allowance is opened before the
     * argument is evaluated and closed after it, like the AST interpreter's executeSafeCommit.
     */
    private void lowerSafeCommit(MethodCall node) {
        if (node.exprArgs == null || node.exprArgs.size() != 1) {
            throw new ProgramError("safe() expects exactly one argument");
        }
        Expr argument = node.exprArgs.get(0);
        if (!(argument instanceof MethodCall) && !(argument instanceof ConstructorCall)) {
            throw new ProgramError(
                "safe() requires an unsafe method call or unsafe class constructor as its argument, "
                + "but the provided expression is not marked unsafe");
        }
        if ((argument instanceof MethodCall && isKnownSafeMethod((MethodCall) argument))
                || (argument instanceof ConstructorCall
                        && isKnownSafeClass(((ConstructorCall) argument).className))) {
            throw new ProgramError(
                "safe() requires an unsafe method call or unsafe class constructor as its argument, "
                + "but the provided expression is not marked unsafe");
        }
        fn.i1(Instruction.Opcode.UNSAFE, 0, 0, Instruction.Kinds.IMM, 1);
        visit(argument);
        int resultReg = lastExprReg;
        fn.i1(Instruction.Opcode.UNSAFE, 0, 0, Instruction.Kinds.IMM, 0);
        lastExprReg = resultReg;
    }

    /** True when the call, or PascalCase constructor call, targets something that is not unsafe. */
    private boolean isKnownSafeMethod(MethodCall call) {
        if (call.target != null || call.name == null) return false;
        Type owner = currentType;
        String name = call.qualifiedName;
        if (name != null && name.contains(".")) {
            owner = findKnownType(name.substring(0, name.lastIndexOf('.')));
        } else if (Character.isUpperCase(call.name.charAt(0))) {
            return isKnownSafeClass(call.name);
        }
        if (owner == null || owner.methods == null) return false;
        for (Method m : owner.methods) {
            if (m.methodName.equals(call.name)) return !m.isUnsafe;
        }
        return false;
    }

    private boolean isKnownSafeClass(String name) {
        Type type = findKnownType(name);
        return type != null && !type.isUnsafe;
    }

    private Type findKnownType(String name) {
        for (Type type : knownTypes) {
            if (type.name.equals(name)) return type;
        }
        return null;
    }

    private void closeBlock(java.util.Set<String> outer) {
        for (String name : new ArrayList<String>(visibleVars)) {
            if (!outer.contains(name)) {
                visibleVars.remove(name);
                blockNames.add(name);
            }
        }
    }

    /** Class names are PascalCase and variables cannot be, so a PascalCase receiver is a class. */
    private boolean isStaticClassCall(MethodCall node) {
        if (node.qualifiedName == null) return false;
        int dot = node.qualifiedName.lastIndexOf('.');
        if (dot <= 0) return false;
        return Character.isUpperCase(node.qualifiedName.charAt(0));
    }

    /** Marker for a skipped (`_`) argument. The executor turns it into the interpreter's skip marker. */
    public static final String SKIPPED_ARGUMENT_MARKER = "\u0000skipped-argument";

    private void lowerStaticClassCall(MethodCall node, int destReg) {
        List<Expr> mapped = new ArrayList<Expr>();
        List<Expr> args = node.exprArgs != null ? node.exprArgs : new ArrayList<Expr>();
        for (Expr arg : args) {
            if (arg instanceof Identifier && "_".equals(((Identifier) arg).name)) {
                mapped.add(cod.compiler.ast.Factory.createLiteral(SKIPPED_ARGUMENT_MARKER, null));
            } else {
                mapped.add(arg);
            }
        }
        int listReg = packageArgumentsIntoArray(mapped);
        int qualifiedId = artifact.registerTable.intern(node.qualifiedName);
        fn.i2(Instruction.Opcode.CALLSTATIC, destReg, 0,
              Instruction.Kinds.FUNC, qualifiedId, Instruction.Kinds.REG, listReg);
    }

    private boolean isSingleSlotLocalCallee(MethodCall node) {
        if (currentType == null || currentType.methods == null) return false;
        String callName = resolveCallName(node);
        for (Method m : currentType.methods) {
            if (callName.equals(m.methodName)) {
                return m.returnSlots != null && m.returnSlots.size() == 1;
            }
        }
        return false;
    }

    @Override
    public Void visit(PropertyAccess node) {
        visit(node.left);
        int currentTargetReg = lastExprReg;

        Expr currentProp = node.right;

        while (currentProp instanceof PropertyAccess) {
            PropertyAccess pa = (PropertyAccess) currentProp;
            int destReg = nextTempId();

            if (pa.left instanceof Identifier) {
                Identifier rightId = (Identifier) pa.left;
                int fieldId = artifact.registerTable.intern(rightId.name);
                emitLoad(destReg, currentTargetReg, fieldId);
            } else if (pa.left instanceof MethodCall) {
                MethodCall call = (MethodCall) pa.left;
                String callName = resolveCallName(call);
                int funcId = artifact.registerTable.intern(callName);
                List<Expr> exprArgs = call.exprArgs != null ? call.exprArgs : new ArrayList<Expr>();
                generateTargetedCall(destReg, currentTargetReg, funcId, exprArgs);
            } else {
                visit(pa.left);
                emitLoadDynamic(destReg, currentTargetReg, lastExprReg);
            }
            currentTargetReg = destReg;
            currentProp = pa.right;
        }

        int destReg = nextTempId();
        if (currentProp instanceof Identifier) {
            Identifier rightId = (Identifier) currentProp;
            int fieldId = artifact.registerTable.intern(rightId.name);
            emitLoad(destReg, currentTargetReg, fieldId);
        } else if (currentProp instanceof MethodCall) {
            MethodCall call = (MethodCall) currentProp;
            String callName = resolveCallName(call);
            int funcId = artifact.registerTable.intern(callName);
            List<Expr> exprArgs = call.exprArgs != null ? call.exprArgs : new ArrayList<Expr>();
            generateTargetedCall(destReg, currentTargetReg, funcId, exprArgs);
        } else {
            visit(currentProp);
            emitLoadDynamic(destReg, currentTargetReg, lastExprReg);
        }

        lastExprReg = destReg;
        return null;
    }


    @Override
    public Void visit(IndexAccess node) {
        visit(node.array);
        int arrReg = lastExprReg;
        emitIndex(node);
        int idxReg = lastExprReg;
        int destReg = nextTempId();
        fn.i2(
                Instruction.Opcode.LGET,
                destReg,
                0,
                Instruction.Kinds.REG,
                arrReg,
                Instruction.Kinds.REG,
                idxReg);
        lastExprReg = destReg;
        return null;
    }

    @Override
    public Void visit(BooleanChain node) {
        int destReg = nextTempId();
        BranchLabels labels = createBranchLabels();

        if (node.isAll) {
            int falseLabel = reserveLabel();

            for (Expr e : node.expressions) {
                visit(e);
                int isFalseReg = compareToZero(lastExprReg, Instruction.Opcode.EQ);
                emitBranchIfTrue(isFalseReg, falseLabel);
            }
            assignBoolValue(destReg, true);
            emitBranch(labels.endLabel);
            placeLabel(falseLabel);
            assignBoolValue(destReg, false);
        } else {
            int trueLabel = reserveLabel();

            for (Expr e : node.expressions) {
                visit(e);
                emitBranchIfTrue(lastExprReg, trueLabel);
            }
            assignBoolValue(destReg, false);
            emitBranch(labels.endLabel);
            placeLabel(trueLabel);
            assignBoolValue(destReg, true);
        }

        placeLabel(labels.endLabel);
        lastExprReg = destReg;
        return null;
    }

    @Override
    public Void visit(ChainedComparison node) {
        if (node.expressions == null || node.expressions.isEmpty()) {
            lastExprReg = createIntConstantRegister(0);
            return null;
        }
        // Like the interpreter: every operand is evaluated once, then each adjacent pair must hold.
        int[] regs = new int[node.expressions.size()];
        for (int i = 0; i < regs.length; i++) {
            visit(node.expressions.get(i));
            regs[i] = lastExprReg;
        }
        int destReg = nextTempId();
        int falseLabel = reserveLabel();
        int endLabel = reserveLabel();
        for (int i = 0; i < node.operators.size(); i++) {
            int pairReg = nextTempId();
            fn.i2(mapBinaryOp(node.operators.get(i)), pairReg, 0,
                    Instruction.Kinds.REG, regs[i], Instruction.Kinds.REG, regs[i + 1]);
            emitBranchIfTrue(compareToZero(pairReg, Instruction.Opcode.EQ), falseLabel);
        }
        assignBoolValue(destReg, true);
        emitBranch(endLabel);
        placeLabel(falseLabel);
        assignBoolValue(destReg, false);
        placeLabel(endLabel);
        lastExprReg = destReg;
        return null;
    }

    @Override
    public Void visit(Block node) {
        if (node.statements != null) {
            for (Stmt stmt : node.statements) {
                visit(stmt);
            }
        }
        return null;
    }

    @Override
    public Void visit(Assign node) {
        if (node == null) {
            throw new InternalError("visit(Assign) called with null node");
        }
        // `let a, b = f()` and `fin (a, b) = ...` are parsed as multi-assignments whose targets
        // are declarations, so their names count as declared.
        if (node.isMulti && node.leftExprs != null) {
            for (Expr target : node.leftExprs) {
                if (target instanceof Identifier) {
                    declaredNames.add(((Identifier) target).name);
                    visibleVars.add(((Identifier) target).name);
                }
            }
        }

        // Handle multi-assignment
        if (node.isMulti()) {
            return visitMultiAssignment(node);
        }

        // Handle single assignment
        if (extractingFormula && node.left instanceof IndexAccess) {
            IndexAccess ia = (IndexAccess) node.left;
            if (ia.array instanceof Identifier && ia.singleIndex() instanceof Identifier) {
                Identifier indexIdent = (Identifier) ia.singleIndex();
                if (indexIdent.name.equals(activeFormulaIterator)) {
                    Identifier arrayIdent = (Identifier) ia.array;
                    if (arrayIdent.name.equals(activeFormulaTarget)) {
                        visit(node.right);
                        fn.i1(Instruction.Opcode.RETURN, -1, 0, Instruction.Kinds.REG, lastExprReg);
                        return null;
                    } else {
                        visit(node.right);
                        return null;
                    }
                }
            }
        }

        if (node.left instanceof IndexAccess) {
            IndexAccess ia = (IndexAccess) node.left;
            if (ia.array instanceof Identifier) {
                Identifier arrayIdent = (Identifier) ia.array;
                String arrName = arrayIdent.name;
                if (activeSkippedMutations.contains(arrName)) {
                    visit(node.right);
                    return null;
                }
            }
        }

        visit(node.right);
        int rhsReg = lastExprReg;

        if (node.left instanceof Identifier) {
            Identifier leftId = (Identifier) node.left;
            int destId = artifact.registerTable.intern(leftId.name);
            fn.i1(Instruction.Opcode.ASSIGN, destId, 0, Instruction.Kinds.REG, rhsReg);
        } else if (node.left instanceof IndexAccess) {
            IndexAccess access = (IndexAccess) node.left;
            visit(access.array);
            int arrReg = lastExprReg;
            emitIndex(access);
            int idxReg = lastExprReg;
            fn.i3(
                    Instruction.Opcode.LSET,
                    -1,
                    0,
                    Instruction.Kinds.REG,
                    arrReg,
                    Instruction.Kinds.REG,
                    idxReg,
                    Instruction.Kinds.REG,
                    rhsReg);
        } else if (node.left instanceof PropertyAccess) {
            // obj.field = value (including this.field); super.field is not compiled.
            PropertyAccess prop = (PropertyAccess) node.left;
            if (!(prop.left instanceof Super) && prop.right instanceof Identifier) {
                visit(prop.left);
                int objReg = lastExprReg;
                int fieldId = artifact.registerTable.intern(((Identifier) prop.right).name);
                emitStore(objReg, fieldId, rhsReg);
            }
        }
        return null;
    }

private Void visitMultiAssignment(Assign node) {
        if (node == null) return null;

        boolean isUnpacking = node.leftExprs.size() > 1 && node.rightExprs.size() == 1;
        int[] rightRegs = new int[node.rightExprs.size()];
        boolean savedKeep = keepSlotMap;
        keepSlotMap = node.leftExprs.size() > 1;
        for (int i = 0; i < node.rightExprs.size(); i++) {
            visit(node.rightExprs.get(i));
            rightRegs[i] = lastExprReg;
        }
        keepSlotMap = savedKeep;

        if (node.isDeclaration) {
            for (int i = 0; i < node.leftExprs.size(); i++) {
                Expr left = node.leftExprs.get(i);
                if (left instanceof Identifier) {
                    Identifier id = (Identifier) left;
                    int destId = artifact.registerTable.intern(id.name);

                    int valueReg;
                    if (isUnpacking) {
                        valueReg = getSlotValue(rightRegs[0], i);
                    } else {
                        valueReg = rightRegs[i];
                    }

                    if (node.explicitTypes != null && i < node.explicitTypes.size() && node.explicitTypes.get(i) != null) {
                        int typeReg = createLiteralRegister(node.explicitTypes.get(i));
                        int coerceFuncId = artifact.registerTable.intern("coerceTargetType");
                        int coercedReg = nextTempId();
                        fn.i3(Instruction.Opcode.TCALL, coercedReg, 0,
                              Instruction.Kinds.FUNC, coerceFuncId,
                              Instruction.Kinds.REG, valueReg,
                              Instruction.Kinds.REG, typeReg);
                        valueReg = coercedReg;
                    }

                    fn.i1(Instruction.Opcode.ASSIGN, destId, 0, Instruction.Kinds.REG, valueReg);
                }
            }
        } else {
            for (int i = 0; i < node.leftExprs.size(); i++) {
                Expr left = node.leftExprs.get(i);
                int valueReg;

                if (isUnpacking) {
                    valueReg = getSlotValue(rightRegs[0], i);
                } else {
                    valueReg = rightRegs[i];
                }

                if (left instanceof Identifier) {
                    Identifier id = (Identifier) left;
                    int destId = artifact.registerTable.intern(id.name);
                    fn.i1(Instruction.Opcode.ASSIGN, destId, 0, Instruction.Kinds.REG, valueReg);
                } else if (left instanceof IndexAccess) {
                    IndexAccess access = (IndexAccess) left;
                    visit(access.array);
                    int arrReg = lastExprReg;
                    emitIndex(access);
                    int idxReg = lastExprReg;
                    fn.i3(
                            Instruction.Opcode.LSET,
                            -1,
                            0,
                            Instruction.Kinds.REG,
                            arrReg,
                            Instruction.Kinds.REG,
                            idxReg,
                            Instruction.Kinds.REG,
                            valueReg);
                } else if (left instanceof PropertyAccess) {
                    PropertyAccess prop = (PropertyAccess) left;
                    visit(prop.left);
                    int objReg = lastExprReg;
                    if (prop.right instanceof Identifier) {
                        Identifier rightId = (Identifier) prop.right;
                        int fieldId = artifact.registerTable.intern(rightId.name);
                        emitStore(objReg, fieldId, valueReg);
                    }
                }
            }
        }

        if (returnSlots != null && !returnSlots.isEmpty()) {
            for (int i = 0; i < node.leftExprs.size() && i < returnSlots.size(); i++) {
                Expr left = node.leftExprs.get(i);
                if (left instanceof Identifier) {
                    Identifier id = (Identifier) left;
                    String varName = id.name;

                    Decl matchingSlot = null;
                    for (Decl slot : returnSlots) {
                        if (slot.name.equals(varName)) {
                            matchingSlot = slot;
                            break;
                        }
                    }

                    if (matchingSlot != null) {
                        int valueReg;
                        if (isUnpacking) {
                            valueReg = getSlotValue(rightRegs[0], i);
                        } else {
                            valueReg = rightRegs[i];
                        }
                        emitSlotSet(matchingSlot.name, valueReg);
                    }
                }
            }
        }
        return null;
    }

    @Override
    public Void visit(SlotAssignment node) {
        if (node.values.isEmpty()) {
            fn.i0(Instruction.Opcode.SRET, -1, 0);
            return null;
        }

        tailSelfCall = null;
        if (node.values.size() == 1 && node.values.get(0) instanceof MethodCall
                && !keepSlotMap && returnSlots != null && returnSlots.size() == 1) {
            MethodCall only = (MethodCall) node.values.get(0);
            boolean levelZero = only.selfCallLevelConstantName == null
                    && (only.selfCallLevel == null || only.selfCallLevel.intValue() == 0);
            if (only.isSelfCall && levelZero) {
                tailSelfCall = only;
            }
        }
        for (int i = 0; i < node.values.size(); i++) {
            String rawName = (node.slots != null && i < node.slots.size() && node.slots.get(i) != null)
                    ? node.slots.get(i).name : null;
            String slotName = resolveSlotName(rawName, i);
            visit(node.values.get(i));
            emitSlotSet(slotName, lastExprReg);
        }
        fn.i0(Instruction.Opcode.SRET, -1, 0);
        return null;
    }

    @Override
    public Void visit(SlotAccess node) {
        int resultReg = -1;
        List<String> slotNames = null;

        if (node.methodCall != null) {
            boolean savedKeep = keepSlotMap;
            keepSlotMap = true;
            visit(node.methodCall);
            keepSlotMap = savedKeep;
            resultReg = lastExprReg;
            slotNames = node.methodCall.slotNames;
        } else if (node.lambda != null) {
            visit(node.lambda);
            resultReg = lastExprReg;
            slotNames = new ArrayList<String>();
            if (node.lambda.returnSlots != null) {
                for (Decl s : node.lambda.returnSlots) {
                    slotNames.add(s.name);
                }
            }
        }

        if (resultReg != -1 && slotNames != null) {
            for (int i = 0; i < node.variables.size(); i++) {
                String varName = node.variables.get(i).name;
                String slotName = null;
                if (i < slotNames.size()) {
                    slotName = slotNames.get(i);
                }

                if (slotName != null) {
                    int destReg = artifact.registerTable.intern(varName);
                    int slotId = artifact.registerTable.intern(slotName);
                    emitLoad(destReg, resultReg, slotId);
                }
            }
        }
        return null;
    }

    @Override
    public Void visit(StmtIf node) {
        BranchLabels labels = createBranchLabels();

        visit(node.condition);
        emitBranchIfTrue(lastExprReg, labels.branchLabel);

        if (node.elseBlock != null && node.elseBlock.statements != null) {
            java.util.Set<String> outer = new java.util.HashSet<String>(visibleVars);
            for (Stmt elseStmt : node.elseBlock.statements) {
                visit(elseStmt);
            }
            closeBlock(outer);
        }

        emitBranch(labels.endLabel);
        placeLabel(labels.branchLabel);

        if (node.thenBlock != null && node.thenBlock.statements != null) {
            java.util.Set<String> outer = new java.util.HashSet<String>(visibleVars);
            for (Stmt thenStmt : node.thenBlock.statements) {
                visit(thenStmt);
            }
            closeBlock(outer);
        }

        placeLabel(labels.endLabel);
        return null;
    }

    @Override
    public Void visit(For node) {
        if (node == null) return null;
        if (node.iterator != null) declaredNames.add(node.iterator);

        if (node.range != null && node.iterator != null
                && !visibleVars.contains(node.iterator) && !activeLoopIters.contains(node.iterator)) {
            // The loop variable does not exist while the range is built. A name equal to it inside the
            // range (`by i + 10`) means a variable declared earlier, or 0 when there is none. The register
            // may still hold the value of an earlier loop's variable, so reset it.
            fn.i1(Instruction.Opcode.ASSIGN, artifact.registerTable.intern(node.iterator), 0,
                    Instruction.Kinds.IMM, 0);
        }

        // The iterator is in scope for the range and the body (including reduced forms of the loop).
        activeLoopIters.add(node.iterator);
        java.util.Set<String> outer = new java.util.HashSet<String>(visibleVars);
        try {
            return visitForLoop(node);
        } finally {
            closeBlock(outer);
            activeLoopIters.remove(activeLoopIters.size() - 1);
        }
    }

    private Void visitForLoop(For node) {
        int rangeReg;

        if (node.range != null) {
            int destReg = nextPatternId();
            rangeReg =
                    emitRange(node.range.start, node.range.end, node.range.step, destReg, "RangeLiteral");
        } else if (node.arraySource != null) {
            visit(node.arraySource);
            rangeReg = lastExprReg;
        } else {
            return null;
        }

        List<Stmt> body = node.body != null ? node.body.statements : null;
        if (body == null || body.isEmpty()) return null;

        if (containsLoopControl(body)) {
            // A reduction replaces the whole loop, so it cannot honour an early exit or a skipped iteration.
            LoopReport.recordCompiled(node, LoopReport.Outcome.LOOP, null,
                    "the body has break or skip, so no reduction applies");
            generateSequentialLoop(node, rangeReg, body);
            return null;
        }

        PolynomialSumPattern nest = declaresInnerIterator(body) ? PolynomialSumPattern.extract(node) : null;
        if (declaresInnerIterator(body) && (nest == null || !nest.innerValuesKnown())) {
            LoopReport.recordCompiled(node, LoopReport.Outcome.LOOP, null,
                    "a nested loop reuses a variable declared earlier, which must keep its last value");
            generateSequentialLoop(node, rangeReg, body);
            return null;
        }

        boolean hasSideEffects = PatternDetector.hasSideEffects(node.body);

        if (cod.compiler.pattern.Purity.hasImpureCall(node.body, currentType)) {
            LoopReport.recordCompiled(node, LoopReport.Outcome.LOOP, null,
                    "the body makes a call not proven pure, so it runs in program order");
            generateSequentialLoop(node, rangeReg, body);
            return null;
        }

        // Checked before the side-effect gate: the pattern only matches pure arithmetic, and a nested
        // loop (which the gate treats as a side effect) is exactly what it reduces.
        PolynomialSumPattern polySum = PatternDetector.detectPolynomialSum(node);
        if (polySum != null) {
            generatePolynomialSumBytecode(node, polySum, rangeReg, body);
            return null;
        }
        List<PolynomialSumPattern> sums = PolynomialSumPattern.extractAll(node);
        if (sums != null) {
            generateMultiSumBytecode(node, sums, rangeReg, body);
            return null;
        }

        SplitSumPattern splitSum = SplitSumPattern.extract(node);
        if (splitSum != null) {
            generateSplitSumBytecode(node, splitSum, rangeReg, body);
            return null;
        }

        int guard = ArrayLoopGuard.check(node);
        if (!hasSideEffects && guard != ArrayLoopGuard.REJECT) {
            List<SequencePattern.Pattern> several = multiArrayPatterns(node, body);
            if (several != null) {
                LoopReport.recordCompiled(node, LoopReport.Outcome.CANDIDATE, "multi-array sequence formula",
                        "emitted at compile time");
                int loopLabel = reserveLabel();
                int doneLabel = reserveLabel();
                for (int k = 0; k < several.size(); k++) {
                    int more = k < several.size() - 1 ? ArrayLoopGuard.MORE_FOLLOW : 0;
                    generateSequenceFormulaBytecode(node, several.get(k), rangeReg, guard | more, loopLabel);
                }
                finishFormula(node, rangeReg, body, loopLabel, doneLabel);
                return null;
            }

            SequencePattern.Pattern seqPattern =
                    PatternDetector.detectSequencePattern(body, node.iterator);
            if (seqPattern != null && PatternDetector.isSequencePatternOptimizable(seqPattern)) {
                LoopReport.recordCompiled(node, LoopReport.Outcome.CANDIDATE, "sequence formula (lazy array)",
                        "emitted at compile time");
                int loopLabel = reserveLabel();
                int doneLabel = reserveLabel();
                generateSequenceFormulaBytecode(node, seqPattern, rangeReg, guard, loopLabel);
                finishFormula(node, rangeReg, body, loopLabel, doneLabel);
                return null;
            }

            for (Stmt stmt : body) {
                if (stmt instanceof StmtIf) {
                    List<ConditionalPattern> condPatterns =
                            PatternDetector.detectConditionalPatterns((StmtIf) stmt, node.iterator);
                    boolean optimizedAny = false;
                    int loopLabel = reserveLabel();
                    int doneLabel = reserveLabel();
                    if (condPatterns != null) {
                        ConditionalPattern last = null;
                        for (ConditionalPattern pattern : condPatterns) {
                            if (pattern != null && PatternDetector.isConditionalPatternOptimizable(pattern)) {
                                last = pattern;
                            }
                        }
                        for (ConditionalPattern pattern : condPatterns) {
                            if (pattern != null && PatternDetector.isConditionalPatternOptimizable(pattern)) {
                                generateConditionalFormulaBytecode(node, pattern, rangeReg,
                                        pattern == last ? guard : guard | ArrayLoopGuard.MORE_FOLLOW, loopLabel);
                                optimizedAny = true;
                            }
                        }
                    }
                    if (optimizedAny) {
                        LoopReport.recordCompiled(node, LoopReport.Outcome.CANDIDATE, "conditional formula (lazy array)",
                                "emitted at compile time");
                        finishFormula(node, rangeReg, body, loopLabel, doneLabel);
                        return null;
                    }
                }
            }

            AccumulationPattern accPattern = PatternDetector.detectAccumulationPattern(node);
            if (accPattern != null && PatternDetector.isAccumulationPatternOptimizable(accPattern)) {
                LoopReport.recordCompiled(node, LoopReport.Outcome.LOOP, null,
                        "an accumulation pattern matched, but compiled mode emits an ordinary loop for it (not reduced)");
                generateAccumulationFormulaBytecode(node, accPattern, rangeReg);
                return null;
            }
        }

        if (LoopReport.isEnabled()) {
            String[] why = new String[1];
            PolynomialSumPattern.extract(node, why);
            String reason = "not a closed-form sum: " + (why[0] == null ? "unknown" : why[0]);
            if (body.size() == 1 && body.get(0) instanceof StmtIf) {
                String[] cwhy = new String[1];
                SplitSumPattern.extract(node, cwhy);
                reason = "not a closed-form conditional sum: " + (cwhy[0] == null ? "unknown" : cwhy[0]);
            }
            if (hasSideEffects) {
                reason += "; array-formula patterns are skipped when the body has side effects";
            } else {
                reason += "; no array-formula pattern matched either";
            }
            LoopReport.recordCompiled(node, LoopReport.Outcome.LOOP, null, reason);
        }
        generateSequentialLoop(node, rangeReg, body);
        return null;
    }

    @Override
    public Void visit(Skip node) {
        if (loopControl.isEmpty()) {
            fn.i0(Instruction.Opcode.NOP, -1, 0);
        } else {
            emitBranch(loopControl.get(loopControl.size() - 1)[0]);
        }
        return null;
    }

    @Override
    public Void visit(Break node) {
        if (loopControl.isEmpty()) {
            fn.i0(Instruction.Opcode.NOP, -1, 0);
        } else if (node.target != null) {
            // `break name` leaves the innermost enclosing loop whose variable is `name`.
            int at = loopControlNames.lastIndexOf(node.target);
            if (at < 0) {
                throw new ProgramError("'break " + node.target + "' does not name an enclosing loop");
            }
            emitBranch(loopControl.get(at)[1]);
        } else {
            emitBranch(loopControl.get(loopControl.size() - 1)[1]);
        }
        return null;
    }

    /** True when the statements hold a `break` or `skip` anywhere (nested ifs, blocks and loops included). */
    private static boolean containsLoopControl(List<Stmt> stmts) {
        if (stmts == null) return false;
        for (Stmt st : stmts) {
            if (st instanceof Break || st instanceof Skip) return true;
            if (st instanceof StmtIf) {
                StmtIf f = (StmtIf) st;
                if (f.thenBlock != null && containsLoopControl(f.thenBlock.statements)) return true;
                if (f.elseBlock != null && containsLoopControl(f.elseBlock.statements)) return true;
            } else if (st instanceof Block) {
                if (containsLoopControl(((Block) st).statements)) return true;
            } else if (st instanceof For) {
                For inner = (For) st;
                if (inner.body != null && containsLoopControl(inner.body.statements)) return true;
            }
        }
        return false;
    }

    @Override
    public Void visit(Program node) {
        return null;
    }

    @Override
    public Void visit(Unit node) {
        return null;
    }

    @Override
    public Void visit(Use node) {
        return null;
    }

    @Override
    public Void visit(Type node) {
        return null;
    }

    @Override
    public Void visit(Method node) {
        return null;
    }

    @Override
    public Void visit(Constructor node) {
        return null;
    }

    @Override
    public Void visit(Policy node) {
        return null;
    }

    @Override
    public Void visit(PolicyMethod node) {
        return null;
    }

    @Override
    public Void visit(RangeLiteral node) {
        int destReg = nextPatternId();
        lastExprReg = emitRange(node.start, node.end, node.step, destReg, "RangeLiteral");
        return null;
    }
}