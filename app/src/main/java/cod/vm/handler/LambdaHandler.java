// LambdaHandler.java - Full file without HandlerBase
package cod.vm.handler;

import cod.compiler.ast.node.*;
import cod.vm.types.TypeChecker;
import cod.error.InternalError;
import cod.error.ProgramError;
import cod.vm.context.Evaluator;
import cod.runtime.TailCallSignal;
import cod.vm.context.ExecutionContext;
import cod.runtime.LambdaClosure;

import java.util.*;

public class LambdaHandler {

    /** Set by the bytecode executor so AST-side callbacks can run compiled lambdas. */
    public static cod.runtime.FunctionInvoker bytecodeInvoker;

    
    private final Evaluator interpreter;
    private final TypeChecker typeChecker;
    
    public LambdaHandler(TypeChecker typeChecker, Evaluator interpreter) {
        if (typeChecker == null) {
            throw new InternalError("LambdaHandler constructed with null typeChecker");
        }
        if (interpreter == null) {
            throw new InternalError("LambdaHandler constructed with null interpreter");
        }
        this.typeChecker = typeChecker;
        this.interpreter = interpreter;
    }

    public LambdaClosure createLambdaClosure(Lambda node, ExecutionContext ctx) {
        if (node == null) {
            throw new InternalError("createLambdaClosure called with null node");
        }
        if (ctx == null) {
            throw new InternalError("createLambdaClosure called with null context");
        }

        Map<String, Object> captured = new HashMap<String, Object>();
        for (int i = 0; i < ctx.getScopeDepth(); i++) {
            Map<String, Object> scope = ctx.getScope(i);
            if (scope != null) {
                captured.putAll(scope);
            }
        }

        return new LambdaClosure(
            node,
            captured,
            ctx.objectInstance,
            ctx.currentClass,
            ctx.currentLambdaClosure,
            Collections.<Object>emptyList());
    }

    public Object invokeLambdaCallback(
        Object callbackObj,
        List<Object> args,
        ExecutionContext parentCtx,
        String ownerMethod) {

        Object callback = typeChecker.unwrap(callbackObj);
        LambdaClosure closure;
        if (callback instanceof cod.bytecode.Closure && bytecodeInvoker != null) {
            // A lambda compiled to bytecode (compiled mode), run with the frame it captured.
            // Extra arguments go to the returned lambda, as in the AST path (auto-currying).
            cod.bytecode.Closure c = (cod.bytecode.Closure) callback;
            List<Object> all = args != null ? args : Collections.<Object>emptyList();
            int bindCount = Math.min(c.fn.parameters.length, all.size());
            List<Object> bound = new ArrayList<Object>(all.subList(0, bindCount));
            List<Object> leftover = new ArrayList<Object>(all.subList(bindCount, all.size()));
            Object result = bytecodeInvoker.invokeClosure(c, bound);
            if (!leftover.isEmpty() && (result instanceof cod.bytecode.Closure
                    || result instanceof LambdaClosure || result instanceof Lambda)) {
                return invokeLambdaCallback(result, leftover, parentCtx, ownerMethod);
            }
            return result;
        }
        if (callback instanceof LambdaClosure) {
            closure = (LambdaClosure) callback;
        } else if (callback instanceof Lambda) {
            closure =
                new LambdaClosure(
                    (Lambda) callback,
                    parentCtx.locals(),
                    parentCtx.objectInstance,
                    parentCtx.currentClass,
                    parentCtx.currentLambdaClosure,
                    Collections.<Object>emptyList());
        } else {
            String actualType = callback == null ? "null" : callback.getClass().getSimpleName();
            throw new ProgramError(ownerMethod + " expects a lambda callback, got: " + actualType);
        }

        LambdaClosure activeClosure = closure;
        List<Object> activeIncomingValues = args != null ? args : Collections.<Object>emptyList();

        boolean userCall = "function value".equals(ownerMethod) || "self-call lambda".equals(ownerMethod);

        while (true) {
            Lambda lambda = activeClosure.lambda;
            List<Decl> params = resolveLambdaParameters(lambda);
            List<Object> combinedValues =
                mergeBoundAndIncomingLambdaArgs(activeClosure.boundArguments, activeIncomingValues);

            if (userCall && shouldAutoCurry(params, combinedValues)) {
                int required = 0;
                for (Decl param : params) {
                    if (param != null && !param.hasDefaultValue) required++;
                }
                throw new ProgramError(
                    "Too few arguments for lambda: expected " + required + ", got " + combinedValues.size());
            }
            if (shouldAutoCurry(params, combinedValues)) {
                return createCurriedLambdaClosure(activeClosure, combinedValues);
            }

            int parameterBindCount = Math.min(params.size(), combinedValues.size());
            List<Object> values = new ArrayList<Object>(combinedValues.subList(0, parameterBindCount));
            List<Object> leftoverValues =
                new ArrayList<Object>(combinedValues.subList(parameterBindCount, combinedValues.size()));

            Map<String, Object> lambdaLocals =
                bindLambdaArguments(params, values, activeClosure, ownerMethod);
            if (lambda.inferParameters && params.isEmpty()) {
                bindPositionalInferredPlaceholderAliases(lambdaLocals, values);
            }

            Object result;
            try {
                if (lambda.expressionBody != null) {
                    result = evaluateLambdaExpressionBody(lambda, activeClosure, lambdaLocals);
                } else {
                    result = evaluateLambdaBlockBody(lambda, activeClosure, lambdaLocals);
                }
            } catch (TailCallSignal tailCallSignal) {
                if (tailCallSignal.lambdaClosure != null
                    && tailCallSignal.lambdaClosure == activeClosure) {
                    activeClosure = tailCallSignal.lambdaClosure;
                    activeIncomingValues = tailCallSignal.arguments;
                    continue;
                }
                throw tailCallSignal;
            }

            if (!leftoverValues.isEmpty() && (result instanceof LambdaClosure || result instanceof Lambda)) {
                return invokeLambdaCallback(result, leftoverValues, parentCtx, ownerMethod);
            }
            if (userCall && !leftoverValues.isEmpty() && !(lambda.inferParameters && params.isEmpty())) {
                throw new ProgramError("Too many arguments for lambda: expected " + params.size()
                    + ", got " + combinedValues.size());
            }
            return result;
        }
    }

    private List<Decl> resolveLambdaParameters(Lambda lambda) {
        if (lambda == null) {
            return new ArrayList<Decl>();
        }
        List<Decl> params =
            lambda.parameters != null ? lambda.parameters : new ArrayList<Decl>();
        if (!params.isEmpty()) {
            return params;
        }
        if (!lambda.inferParameters) {
            return params;
        }

        List<Decl> inferred = inferLambdaParamsFromPlaceholders(lambda);
        return inferred;
    }

    private List<Object> mergeBoundAndIncomingLambdaArgs(List<Object> boundArgs, List<Object> incomingArgs) {
        if ((boundArgs == null || boundArgs.isEmpty()) && (incomingArgs == null || incomingArgs.isEmpty())) {
            return Collections.<Object>emptyList();
        }
        List<Object> combined = new ArrayList<Object>();
        if (boundArgs != null && !boundArgs.isEmpty()) {
            combined.addAll(boundArgs);
        }
        if (incomingArgs != null && !incomingArgs.isEmpty()) {
            combined.addAll(incomingArgs);
        }
        return combined;
    }

    private boolean shouldAutoCurry(List<Decl> params, List<Object> values) {
        if (params == null || params.isEmpty()) return false;
        int requiredCount = 0;
        for (Decl param : params) {
            if (param == null) continue;
            if (!param.hasDefaultValue) {
                requiredCount++;
            }
        }
        return values.size() < requiredCount;
    }

    private LambdaClosure createCurriedLambdaClosure(
        LambdaClosure closure,
        List<Object> boundArgs) {

        return new LambdaClosure(
            closure.lambda,
            closure.capturedLocals,
            closure.objectInstance,
            closure.currentClass,
            closure.parentClosure,
            boundArgs);
    }

    private Map<String, Object> bindLambdaArguments(
        List<Decl> params,
        List<Object> values,
        LambdaClosure closure,
        String ownerMethod) {

        Map<String, Object> lambdaLocals = new HashMap<String, Object>(closure.capturedLocals);
        for (int i = 0; i < params.size(); i++) {
            Decl param = params.get(i);
            if (param == null || param.name == null) continue;

            Object boundValue = resolveLambdaArgumentValue(i, param, values, closure, lambdaLocals, ownerMethod);
            validateLambdaArgumentType(param, boundValue);
            lambdaLocals.put(param.name, boundValue);
        }
        return lambdaLocals;
    }

    private Object resolveLambdaArgumentValue(
        int index,
        Decl param,
        List<Object> values,
        LambdaClosure closure,
        Map<String, Object> lambdaLocals,
        String ownerMethod) {

        if (index < values.size()) {
            return values.get(index);
        }
        if (param.hasDefaultValue && param.value != null) {
            return evaluateLambdaDefaultValue(param, closure, lambdaLocals);
        }
        throw new ProgramError(
            "Missing value for lambda parameter '" + param.name + "' in " + ownerMethod + " callback");
    }

    private Object evaluateLambdaDefaultValue(
        Decl param,
        LambdaClosure closure,
        Map<String, Object> lambdaLocals) {

        ExecutionContext defaultCtx =
            new ExecutionContext(closure.objectInstance, lambdaLocals, null, null, typeChecker);
        defaultCtx.currentClass = closure.currentClass;
        defaultCtx.currentLambdaClosure = closure;
        interpreter.pushContext(defaultCtx);
        try {
            return interpreter.visit(param.value);
        } finally {
            interpreter.popContext();
        }
    }

    private void validateLambdaArgumentType(Decl param, Object boundValue) {
        if (param.type != null && !typeChecker.validateType(param.type, boundValue)) {
            throw new ProgramError(
                "Lambda parameter type mismatch for '" + param.name + "'. Expected "
                    + param.type + ", got: " + typeChecker.getConcreteType(boundValue));
        }
    }

    private Object evaluateLambdaExpressionBody(
        Lambda lambda,
        LambdaClosure closure,
        Map<String, Object> lambdaLocals) {

        ExecutionContext exprCtx =
            new ExecutionContext(closure.objectInstance, lambdaLocals, null, null, typeChecker);
        exprCtx.currentClass = closure.currentClass;
        exprCtx.currentLambdaClosure = closure;
        interpreter.pushContext(exprCtx);
        try {
            return interpreter.visit(lambda.expressionBody);
        } finally {
            interpreter.popContext();
        }
    }

    private void bindPositionalInferredPlaceholderAliases(
        Map<String, Object> lambdaLocals,
        List<Object> values) {

        if (values == null || values.isEmpty()) return;
        Object first = values.get(0);
        putIfAbsent(lambdaLocals, "$item", first);
        putIfAbsent(lambdaLocals, "$left", first);
        putIfAbsent(lambdaLocals, "$acc", first);
        putIfAbsent(lambdaLocals, "$value", first);

        if (values.size() > 1) {
            Object second = values.get(1);
            putIfAbsent(lambdaLocals, "$index", second);
            putIfAbsent(lambdaLocals, "$right", second);
            putIfAbsent(lambdaLocals, "$next", second);
        }

        if (values.size() > 2) {
            Object third = values.get(2);
            putIfAbsent(lambdaLocals, "$index", third);
            putIfAbsent(lambdaLocals, "$position", third);
        }
    }

    private void putIfAbsent(Map<String, Object> lambdaLocals, String name, Object value) {
        if (!lambdaLocals.containsKey(name)) {
            lambdaLocals.put(name, value);
        }
    }

    private Object evaluateLambdaBlockBody(
        Lambda lambda,
        LambdaClosure closure,
        Map<String, Object> lambdaLocals) {

        List<Decl> lambdaSlots =
            lambda.returnSlots != null ? lambda.returnSlots : new ArrayList<Decl>();
        if (lambdaSlots.isEmpty()) {
            throw new ProgramError(
                "Lambda with explicit body requires a return contract (::). "
                    + "Use expression body syntax for implicit return values.");
        }

        Map<String, Object> slotValues = new LinkedHashMap<String, Object>();
        Map<String, String> slotTypes = new LinkedHashMap<String, String>();
        for (Decl slot : lambdaSlots) {
            slotValues.put(slot.name, null);
            slotTypes.put(slot.name, slot.type);
        }

        ExecutionContext lambdaCtx =
            new ExecutionContext(closure.objectInstance, lambdaLocals, slotValues, slotTypes, typeChecker);
        lambdaCtx.currentClass = closure.currentClass;
        lambdaCtx.currentLambdaClosure = closure;
        interpreter.pushContext(lambdaCtx);
        try {
            if (lambda.body != null) {
                interpreter.visit(lambda.body);
            }
        } catch (cod.vm.exception.EarlyFinException e) {
        } finally {
            interpreter.popContext();
        }

        if (lambdaSlots.size() == 1) {
            return slotValues.get(lambdaSlots.get(0).name);
        }
        return slotValues;
    }

    public static List<Decl> inferLambdaParamsFromPlaceholders(Lambda lambda) {
        if (lambda == null) {
            return new ArrayList<Decl>();
        }
        LinkedHashSet<String> names = new LinkedHashSet<String>();

        if (lambda.expressionBody != null) {
            collectPlaceholderNames(lambda.expressionBody, names);
        } else if (lambda.body != null) {
            collectPlaceholderNames(lambda.body, names);
        }

        List<Decl> params = new ArrayList<Decl>();
        for (String name : names) {
            Decl param = Decl.param(name, null, null, false);
            param.typeInferred = true;
            param.isLambdaParameter = true;
            params.add(param);
        }
        return params;
    }

    private static void collectPlaceholderNames(Base node, LinkedHashSet<String> names) {
        if (node == null) return;

        if (node instanceof Identifier) {
            String name = ((Identifier) node).name;
            if (name != null && name.startsWith("$") && name.length() > 1) {
                names.add(name);
            }
            return;
        }

        if (node instanceof BinaryOp) {
            BinaryOp n = (BinaryOp) node;
            collectPlaceholderNames(n.left, names);
            collectPlaceholderNames(n.right, names);
            return;
        }
        if (node instanceof Unary) {
            collectPlaceholderNames(((Unary) node).operand, names);
            return;
        }
        if (node instanceof TypeCast) {
            collectPlaceholderNames(((TypeCast) node).expression, names);
            return;
        }
        if (node instanceof MethodCall) {
            MethodCall n = (MethodCall) node;
            if (n.exprArgs != null) {
                for (Expr arg : n.exprArgs) {
                    collectPlaceholderNames(arg, names);
                }
            }
            if (n.target != null) {
                collectPlaceholderNames(n.target, names);
            }
            return;
        }
        if (node instanceof PropertyAccess) {
            PropertyAccess n = (PropertyAccess) node;
            collectPlaceholderNames(n.left, names);
            collectPlaceholderNames(n.right, names);
            return;
        }
        if (node instanceof IndexAccess) {
            IndexAccess n = (IndexAccess) node;
            collectPlaceholderNames(n.array, names);
            for (Expr index : n.indices) collectPlaceholderNames(index, names);
            return;
        }
        if (node instanceof Array) {
            Array n = (Array) node;
            if (n.elements != null) {
                for (Expr elem : n.elements) {
                    collectPlaceholderNames(elem, names);
                }
            }
            return;
        }
        if (node instanceof Tuple) {
            Tuple n = (Tuple) node;
            if (n.elements != null) {
                for (Expr elem : n.elements) {
                    collectPlaceholderNames(elem, names);
                }
            }
            return;
        }
        if (node instanceof ExprIf) {
            ExprIf n = (ExprIf) node;
            collectPlaceholderNames(n.condition, names);
            collectPlaceholderNames(n.thenExpr, names);
            collectPlaceholderNames(n.elseExpr, names);
            return;
        }
        if (node instanceof BooleanChain) {
            BooleanChain n = (BooleanChain) node;
            if (n.expressions != null) {
                for (Expr expr : n.expressions) {
                    collectPlaceholderNames(expr, names);
                }
            }
            return;
        }
        if (node instanceof ChainedComparison) {
            ChainedComparison n = (ChainedComparison) node;
            if (n.expressions != null) {
                for (Expr expr : n.expressions) {
                    collectPlaceholderNames(expr, names);
                }
            }
            return;
        }
        if (node instanceof Lambda) {
            return;
        }

        if (node instanceof Block) {
            Block n = (Block) node;
            if (n.statements != null) {
                for (Stmt stmt : n.statements) {
                    collectPlaceholderNames(stmt, names);
                }
            }
            return;
        }
        if (node instanceof SlotAssignment) {
            SlotAssignment n = (SlotAssignment) node;
            for (Expr val : n.values) {
                collectPlaceholderNames(val, names);
            }
            return;
        }
        if (node instanceof Assign) {
            Assign n = (Assign) node;
            if (n.isSingle()) {
                collectPlaceholderNames(n.left, names);
                collectPlaceholderNames(n.right, names);
            } else {
                for (Expr expr : n.leftExprs) {
                    collectPlaceholderNames(expr, names);
                }
                for (Expr expr : n.rightExprs) {
                    collectPlaceholderNames(expr, names);
                }
            }
            return;
        }
        if (node instanceof Decl) {
            Decl d = (Decl) node;
            if (d.kind == Decl.Kind.VAR) {
                collectPlaceholderNames(d.value, names);
            }
            return;
        }
        if (node instanceof DeclStmt) {
            DeclStmt ds = (DeclStmt) node;
            collectPlaceholderNames(ds.declaration, names);
            return;
        }
        if (node instanceof SlotAccess) {
            SlotAccess n = (SlotAccess) node;
            collectPlaceholderNames(n.methodCall, names);
            collectPlaceholderNames(n.lambda, names);
            return;
        }
    }
}