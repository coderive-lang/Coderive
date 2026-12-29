// VMEntry.java - Central coordinator for both AST and Bytecode execution
package cod.vm;

import cod.runtime.ObjectInstance;


import cod.bytecode.Artifact;

import cod.compiler.ast.node.*;
import cod.vm.types.TypeChecker;
import cod.debug.DebugSystem;
import cod.error.InternalError;
import cod.error.ProgramError;
import cod.vm.context.*;
import cod.vm.exception.*;
import cod.vm.registry.*;
import cod.vm.handler.*;
import cod.compiler.parser.MainParser;
import cod.build.ImportResolver;
import cod.vm.ConstructorResolver;
import static cod.source.TokenType.Keyword.*;

import java.util.*;

/**
 * VMEntry - Central coordinator for the Coderive VM.
 * Manages both AST interpretation and bytecode execution.
 * All runtime state (registries, handlers, etc.) lives here.
 * 
 * This is the SINGLE entry point for all execution.
 * 
 * Execution modes:
 *   - AST: Use AST interpreter only
 *   - COMPILED: Use bytecode executor only (requires compiled artifact)
 */
public class VMEntry implements cod.compiler.parser.ParseEnvironment, cod.vm.context.RuntimeServices {

    // ===== EXECUTION MODES =====
    public static final int AST = 0;
    public static final int COMPILED = 1;

    // ===== RUNTIME DEPENDENCIES =====
    private IOHandler ioHandler;
    private ImportResolver importResolver;
    private TypeChecker typeChecker;
    private Interpreter interpreter;  // AST interpreter
    private ConstructorResolver constructorResolver;
    private Program currentProgram;
    private NativeRegistry nativeRegistry;
    private GlobalRegistry globalRegistry;
    private LiteralRegistry literalRegistry;
    private String currentFilePath;
    private int executionMode;

    // ===== CONSTRUCTOR =====
    public VMEntry() {
        this(COMPILED);
    }

    public VMEntry(int executionMode) {
        this.ioHandler = new IOHandler();
        this.typeChecker = new TypeChecker();
        this.nativeRegistry = new NativeRegistry();
        this.importResolver = new ImportResolver();

        this.globalRegistry = new GlobalRegistry(ioHandler, nativeRegistry);
        this.literalRegistry = new LiteralRegistry(null);
        this.interpreter = new Interpreter(this, typeChecker, literalRegistry);
        this.literalRegistry.setInterpreter(this.interpreter);
        
        // ConstructorResolver now takes VMEntry
        this.constructorResolver = new ConstructorResolver(typeChecker, this);
        this.currentProgram = null;
        this.executionMode = executionMode;
    }

    // ===== GETTERS =====
    public Interpreter getInterpreter() {
        return interpreter;
    }

    public IOHandler getIOHandler() {
        return ioHandler;
    }

    public NativeRegistry getNativeRegistry() {
        return nativeRegistry;
    }

    @Override
    public cod.compiler.parser.NativeFunctionCatalog getNativeFunctions() {
        return getGlobalRegistry();
    }

    public GlobalRegistry getGlobalRegistry() {
        return globalRegistry;
    }

    public LiteralRegistry getLiteralRegistry() {
        return literalRegistry;
    }

    public TypeChecker getTypeChecker() {
        return typeChecker;
    }

    public ImportResolver getImportResolver() {
        return importResolver;
    }

    public ConstructorResolver getConstructorResolver() {
        return constructorResolver;
    }

    public int getExecutionMode() {
        return executionMode;
    }

    public void setExecutionMode(int mode) {
        if (mode != AST && mode != COMPILED) {
            throw new InternalError("Invalid execution mode: " + mode);
        }
        this.executionMode = mode;
    }

    public boolean isASTMode() {
        return executionMode == AST;
    }

    public boolean isCompiledMode() {
        return executionMode == COMPILED;
    }

    // ===== FILE MANAGEMENT =====
    public void setFilePath(String filePath) {
        if (filePath == null || filePath.isEmpty()) {
            throw new InternalError("setFilePath called with null/empty path");
        }
        this.currentFilePath = filePath;

        if (importResolver != null) {
            importResolver.setCurrentFileDirectory(filePath);
        }

        DebugSystem.debug("VMENTRY", "Set file path: " + filePath);
    }

    public String getCurrentFilePath() {
        return currentFilePath;
    }

    private void registerForPurity(Program program) {
        // Imports must be known now, so compile-time checks resolve calls such as Math.abs.
        if (program != null && program.unit != null) initializeImportResolver(program.unit);
        cod.compiler.pattern.Purity.use(program, importResolver);
    }

    public Program getCurrentProgram() {
        return currentProgram;
    }

    public void setCurrentProgram(Program program) {
        this.currentProgram = program;
        registerForPurity(program);
    }

    // ===== EXECUTION METHODS =====

    /**
     * Reports an unknown name in any class before the program runs. Both modes use the
     * compiler's name analysis, so they agree. Field names of other classes are let through
     * here (they may be inherited); a wrong one is still reported when it is reached.
     */
    private void checkNames(Program program) {
        if (program == null || program.unit == null || program.unit.types == null) return;
        java.util.Set<String> fields = new java.util.HashSet<String>();
        for (Type type : program.unit.types) {
            if (type.fields == null) continue;
            for (cod.compiler.ast.node.Decl field : type.fields) fields.add(field.name);
        }
        for (Type type : program.unit.types) {
            Artifact checked;
            try {
                cod.compiler.Compiler compiler = new cod.compiler.Compiler(false);
                compiler.setKnownTypes(program.unit.types);
                checked = compiler.compile(program.unit.name, type);
            } catch (RuntimeException unsupported) {
                continue; // whatever is wrong is reported by the normal path
            }
            if (checked == null) continue;
            for (String name : checked.unresolvedNames) {
                if (!fields.contains(name)
                        && (importResolver == null || importResolver.findField(name) == null)) {
                    throw new ProgramError("Undefined variable: " + name);
                }
            }
        }
    }

    /**
     * Execute a program using the AST interpreter.
     */
    private void runAST(Program program) {
        if (program == null) {
            throw new InternalError("runAST called with null program");
        }

        DebugSystem.startTimer("program_execution");
        DebugSystem.info("VMENTRY", "Starting AST interpretation from: " +
                (currentFilePath != null ? currentFilePath : "unknown location"));

        this.currentProgram = program;
        registerForPurity(program);

        try {
            checkNames(program);
            runStaticModule(program);
        } catch (ProgramError e) {
            throw e;
        } catch (InternalError e) {
            throw e;
        } catch (Exception e) {
            throw new InternalError("AST interpretation failed", e);
        } finally {
            ioHandler.close();
            DebugSystem.stopTimer("program_execution");
            DebugSystem.info("VMENTRY", "AST interpretation completed");
        }
    }

    /**
     * Execute a compiled artifact using the bytecode executor.
     */
    private void runCompiled(Artifact artifact) {
        if (artifact == null) {
            throw new InternalError("runCompiled called with null artifact");
        }

        // A bare name that no declaration binds, and that the import resolver cannot find, is an
        // error. Check before running, with the same lookup AST mode uses for undefined names,
        // so compiled mode does not silently read 0.
        checkNames(currentProgram);
        for (String name : artifact.unresolvedNames) {
            if (importResolver == null || importResolver.findField(name) == null) {
                throw new ProgramError("Undefined variable: " + name);
            }
        }

        DebugSystem.startTimer("bytecode_execution");
        DebugSystem.info("VMENTRY", "Starting compiled bytecode execution");

        try {
            Executor executor = new Executor(
                this.globalRegistry,
                this.literalRegistry,
                this.ioHandler,
                this.nativeRegistry
            );
            executor.setAstBridge(this.interpreter);
            executor.execute(artifact);
        } finally {
            cod.vm.context.ExecutionContext.resetUnsafeCommitAllowance();
            DebugSystem.stopTimer("bytecode_execution");
            DebugSystem.info("VMENTRY", "Compiled execution completed");
        }
    }

    /**
     * Execute based on the current execution mode.
     * 
     * @param program The AST program (can be null if executing cached artifact in COMPILED mode)
     * @param artifact The compiled artifact (required for COMPILED mode)
     */
    public void run(Program program, Artifact artifact) {
        if (executionMode == AST && program == null) {
            throw new InternalError("run called with null program in AST mode");
        }

        switch (executionMode) {
            case AST:
                runAST(program);
                break;

            case COMPILED:
                if (artifact == null) {
                    throw new ProgramError(
                        "Compiled execution mode requires a compiled artifact.\n" +
                        "Make sure the program is compiled first or switch to AST mode."
                    );
                }
                // Static calls from compiled code go through the AST bridge, which needs this
                // program's imports (the same setup runStaticModule does for AST mode).
                if (program != null && program.unit != null) {
                    initializeImportResolver(program.unit);
                }
                runCompiled(artifact);
                break;

            default:
                throw new InternalError("Invalid execution mode: " + executionMode);
        }
    }


    /**
     * Run with AST mode only.
     */
    public void run(Program program) {
        if (executionMode == COMPILED) {
            throw new ProgramError(
                "Cannot run with AST when in compiled mode.\n" +
                "Switch to AST mode or provide an artifact."
            );
        }
        runAST(program);
    }

    /**
     * Run a Type directly (AST interpreter only).
     */
    public void runType(Type typeNode) {
        if (typeNode == null) {
            throw new InternalError("runType called with null typeNode");
        }

        if (executionMode == COMPILED) {
            throw new ProgramError(
                "runType is only available in AST mode.\n" +
                "Switch to AST mode or compile the type first."
            );
        }

        DebugSystem.startTimer("program_execution");
        DebugSystem.info("VMENTRY", "Starting type execution for: " + typeNode.name);

        Method mainMethod = null;
        for (Method method : typeNode.methods) {
            if ("main".equals(method.methodName) && method.parameters.isEmpty()) {
                mainMethod = method;
                break;
            }
        }

        if (mainMethod == null) {
            throw new ProgramError("No main() method found in " + typeNode.name);
        }

        ObjectInstance obj = new ObjectInstance(typeNode);
        Map<String, Object> locals = new HashMap<String, Object>();
        ExecutionContext ctx = new ExecutionContext(obj, locals, null, null, typeChecker);

        interpreter.pushContext(ctx);

        try {
            for (Stmt stmt : mainMethod.body) {
                interpreter.visit(stmt);
            }
        } catch (ProgramError e) {
            throw e;
        } catch (Exception e) {
            throw new InternalError("Type execution failed: " + typeNode.name, e);
        } finally {
            interpreter.popContext();
            ioHandler.close();
            DebugSystem.stopTimer("program_execution");
            DebugSystem.info("VMENTRY", "Type execution completed");
        }
    }

    // ===== INTERNAL METHODS =====

    public boolean shouldReturnEarly(Map<String, Object> slotValues, Set<String> slotsInCurrentPath) {
        if (slotValues == null || slotsInCurrentPath == null) {
            throw new InternalError("shouldReturnEarly called with null maps");
        }
        if (slotsInCurrentPath.isEmpty()) return false;
        for (String slotName : slotsInCurrentPath) {
            if (slotValues.get(slotName) == null) return false;
        }
        return true;
    }

    private void runStaticModule(Program program) {
        if (program == null || program.unit == null) {
            throw new InternalError("runStaticModule called with null program or unit");
        }

        Unit unit = program.unit;
        initializeImportResolver(unit);

        // A script (no 'unit' declaration) runs every top-level statement in order, sharing one
        // context so that variables declared at top level stay visible to later statements.
        if (unit.isScript && unit.statements != null) {
            ObjectInstance scriptObj = new ObjectInstance(null);
            Map<String, Object> scriptLocals = new HashMap<String, Object>();
            ExecutionContext scriptCtx = new ExecutionContext(scriptObj, scriptLocals, null, null, typeChecker);
            interpreter.pushContext(scriptCtx);
            try {
                for (Stmt stmt : unit.statements) {
                    interpreter.visit((Base) stmt);
                }
            } catch (ProgramError e) {
                throw e;
            } catch (Exception e) {
                throw new InternalError("Script execution failed", e);
            } finally {
                interpreter.popContext();
            }
            return;
        }

        List<Stmt> topLevelCalls = new ArrayList<Stmt>();
        if (unit.statements != null) {
            for (Stmt stmt : unit.statements) {
                collectMethodCalls(stmt, topLevelCalls);
            }
        }

        if (!topLevelCalls.isEmpty()) {
            ObjectInstance obj = new ObjectInstance(null);
            Map<String, Object> locals = new HashMap<String, Object>();
            ExecutionContext ctx = new ExecutionContext(obj, locals, null, null, typeChecker);
            interpreter.pushContext(ctx);

            try {
                for (Stmt stmt : topLevelCalls) {
                    interpreter.visit((Base) stmt);
                }
            } catch (ProgramError e) {
                throw e;
            } catch (Exception e) {
                throw new InternalError("Module execution failed", e);
            } finally {
                interpreter.popContext();
            }

            DebugSystem.info("VMENTRY", "Module '" + unit.name + "' executed successfully");
            return;
        }

        Method mainMethod = null;
        Type containerType = null;

        if (unit.types != null) {
            for (Type type : unit.types) {
                Method candidate = findNoArgMainMethod(type);
                if (candidate != null) {
                    mainMethod = candidate;
                    containerType = type;
                    break;
                }
            }
        }

        if (mainMethod == null && program.isLazyMode() && program.getLazyParser() != null) {
            MainParser lazyParser = (MainParser) program.getLazyParser();
            for (String className : lazyParser.getClassNames()) {
                Type type = lazyParser.resolveClass(className, importResolver);
                if (type != null) {
                    Method candidate = findNoArgMainMethod(type);
                    if (candidate != null) {
                        mainMethod = candidate;
                        containerType = type;
                        break;
                    }
                }
            }
        }

        if (mainMethod == null) {
            throw new ProgramError(
                "Module '" + unit.name + "' has no executable entry point.\n\n" +
                "Modules define types and policies but do not execute code automatically.\n" +
                "To execute code, add a top-level method call at the end of the file, like:\n\n" +
                "  MyClass.main()\n\n" +
                "Or use a script (no 'unit' declaration) for direct execution."
            );
        }

        executeMainMethod(containerType, mainMethod, "main", "Static module execution failed");
    }

    private void collectMethodCalls(Stmt stmt, List<Stmt> collector) {
        if (stmt == null) return;

        if (stmt instanceof ExprStmt) {
            ExprStmt exprStmt = (ExprStmt) stmt;
            if (exprStmt.expr instanceof MethodCall) {
                collector.add(stmt);
            }
            return;
        }

        if (stmt instanceof Block) {
            Block block = (Block) stmt;
            for (Stmt inner : block.statements) {
                collectMethodCalls(inner, collector);
            }
            return;
        }

        if (stmt instanceof StmtIf) {
            StmtIf ifStmt = (StmtIf) stmt;
            for (Stmt s : ifStmt.thenBlock.statements) {
                collectMethodCalls(s, collector);
            }
            if (ifStmt.elseBlock != null) {
                for (Stmt s : ifStmt.elseBlock.statements) {
                    collectMethodCalls(s, collector);
                }
            }
            return;
        }

        if (stmt instanceof For) {
            For forStmt = (For) stmt;
            for (Stmt s : forStmt.body.statements) {
                collectMethodCalls(s, collector);
            }
            return;
        }
    }

    private Method findNoArgMainMethod(Type type) {
        if (type == null || type.methods == null) {
            return null;
        }
        for (Method method : type.methods) {
            if ("main".equals(method.methodName) && (method.parameters == null || method.parameters.isEmpty())) {
                return method;
            }
        }
        return null;
    }

    private void executeMainMethod(Type ownerType, Method mainMethod, String entryTag, String failureMessage) {
        DebugSystem.methodEntry(entryTag, Collections.<String, Object>emptyMap());
        ObjectInstance obj = new ObjectInstance(ownerType);
        Map<String, Object> locals = new HashMap<String, Object>();
        ExecutionContext ctx = new ExecutionContext(obj, locals, null, null, typeChecker);
        interpreter.pushContext(ctx);
        try {
            if (mainMethod.body != null) {
                for (Stmt stmt : mainMethod.body) {
                    interpreter.visit((Base) stmt);
                }
            }
            DebugSystem.methodExit("main", null);
        } catch (EarlyFinException e) {
            DebugSystem.methodExit("main", null);
        } catch (ProgramError e) {
            throw e;
        } catch (Exception e) {
            for (Throwable cause = e; cause != null; cause = cause.getCause()) {
                if (cause instanceof ArithmeticException) {
                    throw new ProgramError(cause.getMessage());
                }
            }
            throw new InternalError(failureMessage, e);
        } finally {
            interpreter.popContext();
        }
    }

    private void initializeImportResolver(Unit unit) {
        if (unit == null) {
            throw new InternalError("initializeImportResolver called with null unit");
        }

        if (unit.resolvedImports != null && !unit.resolvedImports.isEmpty()) {
            for (Map.Entry<String, Program> entry : unit.resolvedImports.entrySet()) {
                importResolver.preloadImport(entry.getKey(), entry.getValue());
            }
        }
        if (unit.imports != null && !unit.imports.imports.isEmpty()) {
            for (String importName : unit.imports.imports) {
                importResolver.registerImport(importName);
            }
        }
    }

    private Type findTypeByName(String className) {
        if (className == null || className.isEmpty()) {
            throw new InternalError("findTypeByName called with null/empty className");
        }

        Program currentProgram = getCurrentProgram();
        if (currentProgram != null && currentProgram.unit != null && currentProgram.unit.types != null) {
            for (Type t : currentProgram.unit.types) {
                if (t.name.equals(className)) {
                    return t;
                }
            }
        }

        if (currentProgram != null && currentProgram.isLazyMode() && currentProgram.getLazyParser() != null) {
            Type lazyType = currentProgram.getLazyParser().resolveClass(className, importResolver);
            if (lazyType != null) {
                return lazyType;
            }
        }

        try {
            Type type = importResolver.findType(className);
            return type;
        } catch (ProgramError e) {
            DebugSystem.debug("VMENTRY", "Type not found in imports (may be local): " + className);
            return null;
        }
    }

    // ===== REPL EVALUATION =====

    public Object evalReplStatement(
            Stmt stmt,
            ObjectInstance obj,
            Map<String, Object> locals,
            Map<String, Object> slotValues) {

        if (stmt == null) {
            throw new InternalError("evalReplStatement called with null stmt");
        }
        if (locals == null) {
            throw new InternalError("evalReplStatement called with null locals");
        }

        Map<String, String> slotTypes = new HashMap<String, String>();
        ExecutionContext ctx = new ExecutionContext(obj, locals, slotValues, slotTypes, typeChecker);
        interpreter.pushContext(ctx);

        try {
            Object result = interpreter.visit((Base) stmt);
            locals.clear();
            locals.putAll(ctx.getLocalsMap());
            return result;
        } catch (ProgramError e) {
            throw e;
        } catch (Exception e) {
            throw new InternalError("Unexpected error in REPL evaluation", e);
        } finally {
            interpreter.popContext();
        }
    }

    public Object evalMethod(Method node, ObjectInstance obj, Map<String, Object> locals) {
        if (node == null) {
            throw new InternalError("evalMethod called with null node");
        }
        if (locals == null) {
            throw new InternalError("evalMethod called with null locals");
        }

        DebugSystem.methodEntry(node.methodName, locals);
        Map<String, Object> slotValues = new LinkedHashMap<String, Object>();
        Map<String, String> slotTypes = new LinkedHashMap<String, String>();
        if (node.returnSlots != null) {
            for (Decl s : node.returnSlots) {
                slotValues.put(s.name, null);
                slotTypes.put(s.name, s.type);
            }
        }

        ExecutionContext ctx = new ExecutionContext(obj, locals, slotValues, slotTypes, typeChecker);
        ctx.objectInstance = obj;

        if (obj != null && obj.type != null) {
            Type currentClass = findTypeByName(obj.type.name);
            if (currentClass != null) {
                ctx.currentClass = currentClass;
            }
        }

        if (node.ownerType != null) {
            ctx.currentClass = node.ownerType;
        } else if (node.associatedClass != null && ctx.currentClass == null) {
            Type associatedClass = findTypeByName(node.associatedClass);
            if (associatedClass != null) {
                ctx.currentClass = associatedClass;
            }
        }
        boolean unsafeContext = node.isUnsafe || (ctx.currentClass != null && ctx.currentClass.isUnsafe);
        ctx.setUnsafeExecutionContext(unsafeContext);

        interpreter.pushContext(ctx);
        Object result = null;
        boolean hasSlots = node.returnSlots != null && !node.returnSlots.isEmpty();

        try {
            if (node.body != null) {
                for (Stmt stmt : node.body) {
                    result = interpreter.visit((Base) stmt);
                    if (hasSlots && shouldReturnEarly(slotValues, ctx.slotsInCurrentPath)) {
                        break;
                    }
                }
            }
        } catch (EarlyFinException e) {
        } catch (ProgramError e) {
            throw e;
        } catch (Exception e) {
            throw new InternalError("Method execution failed: " + node.methodName, e);
        } finally {
            interpreter.popContext();
        }

        DebugSystem.methodExit(node.methodName, slotValues);
        return hasSlots ? slotValues : result;
    }

    @SuppressWarnings("unchecked")
    public Object evalMethodCall(
            MethodCall call, ObjectInstance obj, Map<String, Object> locals, Method methodParam) {

        if (call == null) {
            throw new InternalError("evalMethodCall called with null call");
        }
        if (locals == null) {
            throw new InternalError("evalMethodCall called with null locals");
        }

        if (obj == null && globalRegistry.isGlobal(call.name)) {
            List<Object> args = new ArrayList<Object>();
            if (call.exprArgs != null) {
                for (Expr arg : call.exprArgs) {
                    args.add(interpreter.visit(arg));
                }
            }
            if (call.runtimeArgs != null) {
                args.addAll(call.runtimeArgs);
            }
            return globalRegistry.executeGlobal(call.name, args);
        }

        Method method = methodParam;

        if (method == null) {
            if (obj != null && obj.type != null) {
                ExecutionContext searchCtx = new ExecutionContext(obj, locals, null, null, typeChecker);
                method = constructorResolver.findMethodInHierarchy(obj.type, call.name, searchCtx);
            }

            if (method == null) {
                Program currentProgram = getCurrentProgram();
                if (currentProgram != null && currentProgram.isLazyMode() && currentProgram.getLazyParser() != null) {
                    String className = call.qualifiedName != null ? call.qualifiedName : call.name;
                    int dotIndex = className.lastIndexOf('.');
                    if (dotIndex > 0 && dotIndex < className.length() - 1) {
                        String typeName = className.substring(0, dotIndex);
                        Type lazyType = currentProgram.getLazyParser().resolveClass(typeName, importResolver);
                        if (lazyType != null) {
                            ExecutionContext searchCtx = new ExecutionContext(obj, locals, null, null, typeChecker);
                            method = constructorResolver.findMethodInHierarchy(lazyType, call.name, searchCtx);
                        }
                    }
                }

                if (method == null) {
                    String qName = call.qualifiedName != null ? call.qualifiedName : call.name;
                    method = resolveImportedMethod(qName);
                }
            }
        }

        if (method == null) {
            if (globalRegistry.isGlobal(call.name)) {
                List<Object> args = new ArrayList<Object>();
                if (call.exprArgs != null) {
                    for (Expr arg : call.exprArgs) {
                        args.add(interpreter.visit(arg));
                    }
                }
                if (call.runtimeArgs != null) {
                    args.addAll(call.runtimeArgs);
                }
                return globalRegistry.executeGlobal(call.name, args);
            }
            throw new ProgramError("Method not found: " + call.name);
        }

        ExecutionContext callerCtx = interpreter.getCurrentContext();
        if (method.isUnsafe && !isUnsafeExecutionContext(callerCtx) && !ExecutionContext.isUnsafeCommitAllowed()) {
            throw new ProgramError(
                "Unsafe method '" + method.methodName + "' cannot be called in a safe context. Use safe("
                    + call.name
                    + "(...)).");
        }

        boolean hasSingleSlot = method.returnSlots != null && method.returnSlots.size() == 1;
        if (call.slotNames.isEmpty() && hasSingleSlot && !call.isSingleSlotCall) {
            call.isSingleSlotCall = true;
            call.slotNames.add(method.returnSlots.get(0).name);
        }

        if (method.isNative) {
            return handleNativeMethod(method, call);
        }

        Map<String, Object> methodLocals = new HashMap<String, Object>();
        Map<String, String> methodLocalTypes = new HashMap<String, String>();

        List<Object> allArgs = new ArrayList<Object>();
        if (call.exprArgs != null) {
            for (Expr arg : call.exprArgs) {
                allArgs.add(interpreter.visit(arg));
            }
        }
        if (call.runtimeArgs != null) {
            allArgs.addAll(call.runtimeArgs);
        }

        int argCount = allArgs.size();
        int paramCount = method.parameters != null ? method.parameters.size() : 0;

        for (int i = 0; i < paramCount; i++) {
            Decl param = method.parameters.get(i);
            Object argValue = null;

            if (i < argCount) {
                argValue = allArgs.get(i);

                if (argValue instanceof Identifier && "_".equals(((Identifier) argValue).name)) {
                    if (param.hasDefaultValue) {
                        ExecutionContext defaultCtx = new ExecutionContext(obj, locals, null, null, typeChecker);
                        interpreter.pushContext(defaultCtx);
                        try {
                            argValue = interpreter.visit((Base) param.value);
                        } finally {
                            interpreter.popContext();
                        }
                    } else {
                        throw new ProgramError(
                            "Parameter '" + param.name + "' has no default value and cannot be skipped with '_'");
                    }
                }
            } else {
                if (param.hasDefaultValue) {
                    ExecutionContext defaultCtx = new ExecutionContext(obj, locals, null, null, typeChecker);
                    interpreter.pushContext(defaultCtx);
                    try {
                        argValue = interpreter.visit((Base) param.value);
                    } finally {
                        interpreter.popContext();
                    }

                    if (!typeChecker.validateType(param.type, argValue)) {
                        throw new ProgramError(
                            "Default value for parameter '" + param.name +
                            "' returns wrong type. Expected " + param.type +
                            ", got: " + typeChecker.getConcreteType(argValue));
                    }
                } else {
                    throw new ProgramError(
                        "Missing argument for parameter '" + param.name +
                        "'. Expected " + paramCount + " arguments, got " + argCount);
                }
            }

            String paramType = param.type;

            if (!typeChecker.validateType(paramType, argValue)) {
                if (paramType.equals(TEXT.toString())) {
                    argValue = typeChecker.convertType(argValue, paramType);
                } else {
                    throw new ProgramError(
                        "Argument type mismatch for parameter " + param.name +
                        ". Expected " + paramType + ", got: " + typeChecker.getConcreteType(argValue));
                }
            }

            argValue = typeChecker.normalizeForDeclaredType(paramType, argValue);

            if (paramType != null && paramType.indexOf('|') >= 0) {
                int activeMask = typeChecker.getConcreteMask(typeChecker.unwrap(argValue));
                int declaredMask = TypeChecker.parseTypeMask(paramType);
                argValue = new TypeChecker.Value(argValue, activeMask, declaredMask);
            }

            methodLocals.put(param.name, argValue);
            methodLocalTypes.put(param.name, paramType);
        }

        if (argCount > paramCount) {
            throw new ProgramError(
                "Too many arguments: expected " + paramCount + ", got " + argCount);
        }

        Map<String, Object> slotValues = new LinkedHashMap<String, Object>();
        Map<String, String> slotTypes = new LinkedHashMap<String, String>();
        if (method.returnSlots != null) {
            for (Decl s : method.returnSlots) {
                slotValues.put(s.name, null);
                slotTypes.put(s.name, s.type);
            }
        }

        ExecutionContext ctx = new ExecutionContext(obj, methodLocals, slotValues, slotTypes, typeChecker);
        ctx.currentMethodName = call.name;

        for (Map.Entry<String, String> entry : methodLocalTypes.entrySet()) {
            ctx.setVariableType(entry.getKey(), entry.getValue());
        }

        ctx.objectInstance = obj;

        if (method.ownerType != null) {
            ctx.currentClass = method.ownerType;
        } else if (method.associatedClass != null) {
            Type classType = findTypeByName(method.associatedClass);
            if (classType != null) {
                ctx.currentClass = classType;
            }
        }

        if (obj != null && obj.type != null && ctx.currentClass == null) {
            Type classType = findTypeByName(obj.type.name);
            if (classType != null) {
                ctx.currentClass = classType;
            }
        }
        boolean unsafeContext = method.isUnsafe || (ctx.currentClass != null && ctx.currentClass.isUnsafe);
        ctx.setUnsafeExecutionContext(unsafeContext);

        interpreter.pushContext(ctx);
        boolean calledMethodHasSlots = method.returnSlots != null && !method.returnSlots.isEmpty();
        Object methodResult = null;

        try {
            if (method.body != null) {
                for (Stmt stmt : method.body) {
                    interpreter.visit((Base) stmt);

                    if (calledMethodHasSlots && shouldReturnEarly(slotValues, ctx.slotsInCurrentPath)) {
                        break;
                    }
                }
            }
        } catch (EarlyFinException e) {
        } catch (ProgramError e) {
            throw e;
        } catch (Exception e) {
            throw new InternalError("Method call execution failed: " + call.name, e);
        } finally {
            interpreter.popContext();
        }

        Object result = calledMethodHasSlots ? slotValues : methodResult;

        if (call.slotNames != null && !call.slotNames.isEmpty() && call.isSingleSlotCall) {
            if (result instanceof Map) {
                Map<String, Object> map = (Map<String, Object>) result;
                String slotName = call.slotNames.get(0);
                return map.get(slotName);
            }
        }

        return result;
    }

    public Object handleNativeMethod(Method node, MethodCall call) {
        if (node == null) {
            throw new InternalError("handleNativeMethod called with null node");
        }
        if (call == null) {
            throw new InternalError("handleNativeMethod called with null call");
        }
        List<Object> args = new ArrayList<Object>();
        if (call.runtimeArgs != null) {
            args.addAll(call.runtimeArgs);
        }
        return nativeRegistry.executeNative(node.methodName, args);
    }

    private Method resolveImportedMethod(String qualifiedMethodName) {
        if (qualifiedMethodName == null || qualifiedMethodName.isEmpty()) {
            throw new InternalError("resolveImportedMethod called with null/empty name");
        }

        try {
            Method node = importResolver.findMethod(qualifiedMethodName);

            if (node != null) {
                return node;
            }

            if (qualifiedMethodName.contains(".")) {
                String[] parts = qualifiedMethodName.split("\\.");
                if (parts.length >= 2) {
                    String className = parts[0];
                    String methodName = parts[1];

                    Type type = importResolver.findType(className);
                    if (type != null) {
                        ExecutionContext searchCtx = new ExecutionContext(null, new HashMap<String, Object>(), null, null, typeChecker);
                        return constructorResolver.findMethodInHierarchy(type, methodName, searchCtx);
                    }
                }
            }

            return null;
        } catch (ProgramError e) {
            DebugSystem.debug("VMENTRY", "Method not found in imports: " + qualifiedMethodName);
            return null;
        } catch (Exception e) {
            throw new InternalError("Failed to resolve imported method: " + qualifiedMethodName, e);
        }
    }

    private boolean isUnsafeExecutionContext(ExecutionContext ctx) {
        if (ctx == null) return false;
        if (ctx.currentClass != null && ctx.currentClass.isUnsafe) {
            return true;
        }
        if (ctx.currentMethodName == null || ctx.currentMethodName.isEmpty()) {
            return false;
        }
        Type searchType = ctx.currentClass;
        if (searchType == null && ctx.objectInstance != null) {
            searchType = ctx.objectInstance.type;
        }
        if (searchType == null) return false;
        Method currentMethod = constructorResolver.findMethodInHierarchy(searchType, ctx.currentMethodName, ctx);
        return currentMethod != null && currentMethod.isUnsafe;
    }

    // ===== CLEANUP =====

    public void clearAllCaches() {
        importResolver.clearCache();
        constructorResolver.clearCaches();
        DebugSystem.info("VMENTRY", "All caches cleared");
    }

    public void close() {
        ioHandler.close();
    }
}