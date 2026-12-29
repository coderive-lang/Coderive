// Interpreter.java - AST evaluator (formerly InterpreterVisitor)
// NO RUNTIME TYPE CHECKING - The parser/type checker validates types at compile time
package cod.vm;

import cod.source.TokenType.Keyword;
import cod.vm.array.LazyArray;

import cod.runtime.TailCallSignal;

import cod.runtime.LambdaClosure;

import cod.runtime.Values;

import cod.runtime.ObjectInstance;

import cod.runtime.Ranges;

import cod.source.Token;

import cod.compiler.ast.Visitor;
import cod.vm.types.TypeChecker;
import cod.compiler.ast.node.*;
import cod.debug.DebugSystem;
import cod.error.InternalError;
import cod.error.ProgramError;
import cod.value.Numeric;
import cod.vm.registry.*;
import cod.vm.context.*;
import cod.vm.exception.*;
import cod.vm.handler.*;
import java.util.*;
import static cod.source.TokenType.Keyword.*;

public class Interpreter extends Visitor<Object> implements cod.runtime.NodeEvaluator, cod.vm.context.Evaluator {

  @Override
  public Object evaluate(cod.compiler.ast.node.Base node) {
    return visit(node);
  }


  private static final String SELF_CALL_LAMBDA_OWNER = "self-call lambda";
  private static final String FUNCTION_VALUE_OWNER = "function value";
  /** Marks an argument written as `_`, so the callee's default value is used instead. */
  public static final Object SKIPPED_ARGUMENT = new Object();
  private static final double SELF_CALL_LEVEL_FLOAT_EPSILON = 1e-12d;

  private final RuntimeServices vmEntry;
  private final TypeChecker typeChecker;
  private final LiteralRegistry literalRegistry;

  private ExecutionContext[] contextStack = new ExecutionContext[64];
  private int contextPointer = -1;

  // === HANDLERS ===
  private final ExpressionHandler exprHandler;
  private final AssignmentHandler assignmentHandler;
  private final ContextHandler contextHandler;
  private final LambdaHandler lambdaHandler;
  private final ArrayHandler arrayHandler;
  private final PatternHandler patternHandler;
  private final LoopHandler loopHandler;

  private final IdentityHashMap<MethodCall, Method> inlineMethodCache =
      new IdentityHashMap<MethodCall, Method>();

  public Interpreter(RuntimeServices vmEntry, TypeChecker typeChecker, LiteralRegistry literalRegistry) {
    if (vmEntry == null) {
      throw new InternalError("Interpreter constructed with null vmEntry");
    }
    if (typeChecker == null) {
      throw new InternalError("Interpreter constructed with null typeChecker");
    }
    if (literalRegistry == null) {
      throw new InternalError("Interpreter constructed with null literalRegistry");
    }

    this.vmEntry = vmEntry;
    this.typeChecker = typeChecker;
    this.literalRegistry = literalRegistry;

    this.contextHandler = new ContextHandler(vmEntry);
    this.exprHandler = new ExpressionHandler(typeChecker, this);
    this.assignmentHandler = new AssignmentHandler(typeChecker, vmEntry, exprHandler, this);
    this.arrayHandler = new ArrayHandler(this, typeChecker, exprHandler, contextHandler);
    this.patternHandler = new PatternHandler(this, typeChecker, exprHandler, arrayHandler);
    this.loopHandler =
        new LoopHandler(this, typeChecker, exprHandler, arrayHandler, patternHandler);
    this.lambdaHandler = new LambdaHandler(typeChecker, this);
  }

  // ===== CONTEXT MANAGEMENT =====

  public void pushContext(ExecutionContext context) {
    if (context == null) {
      throw new InternalError("pushContext called with null context");
    }
    if (++contextPointer >= contextStack.length) {
      contextStack = Arrays.copyOf(contextStack, contextStack.length * 2);
    }
    contextStack[contextPointer] = context;
    ExecutionContext.setCurrentContext(context);
  }

  public void popContext() {
    if (contextPointer < 0) {
      throw new InternalError("popContext called on empty stack");
    }
    contextStack[contextPointer--] = null;
    if (contextPointer >= 0) {
      ExecutionContext.setCurrentContext(contextStack[contextPointer]);
    } else {
      ExecutionContext.clearCurrentContext();
    }
  }

  public ExecutionContext getCurrentContext() {
    if (contextPointer < 0) {
      throw new InternalError("getCurrentContext called on empty stack");
    }
    return contextStack[contextPointer];
  }

  public boolean isContextStackEmpty() {
    return contextPointer < 0;
  }

  public boolean shouldReturnEarly(Map<String, Object> slotValues, Set<String> slotsInCurrentPath) {
    return vmEntry.shouldReturnEarly(slotValues, slotsInCurrentPath);
  }

  /** Arguments already evaluated by compiled code for the next object method call. */
  private List<Object> pendingObjectCallArgs;

  /** Calls a method on an object from compiled code, with the receiver and evaluated arguments. */
  public Object invokeObjectMethod(ObjectInstance receiver, String name, List<Object> args) {
    MethodCall call = cod.compiler.ast.Factory.createMethodCall(name, name, null);
    pendingObjectCallArgs = args;
    pendingDotReceiver = receiver;
    pushContext(new ExecutionContext(null, new HashMap<String, Object>(), null, null, typeChecker));
    try {
      return visit(call);
    } finally {
      popContext();
    }
  }

  /**
   * obj.field read from compiled code, with the field visibility check. callerClass is the class
   * the compiled code belongs to; it is used when no interpreter context is active.
   */
  public Object readObjectField(ObjectInstance target, String name, Type callerClass) {
    return vmEntry.getConstructorResolver().readField(target, name, compiledCallContext(callerClass));
  }

  /** obj.field = value from compiled code, with visibility and mutability checks. */
  public void writeObjectField(ObjectInstance target, String name, Object value, Type callerClass) {
    vmEntry.getConstructorResolver().writeField(target, name, value, compiledCallContext(callerClass));
  }

  private ExecutionContext compiledCallContext(Type callerClass) {
    try {
      return getCurrentContext();
    } catch (InternalError e) {
      ExecutionContext ctx =
          new ExecutionContext(null, new HashMap<String, Object>(), null, null, typeChecker);
      ctx.currentClass = callerClass;
      return ctx;
    }
  }

  /**
   * Builds an object from compiled code. Arguments are already evaluated; they are bound to
   * synthetic locals so the value-based constructor resolver reads them like any other argument.
   * A null name list means positional arguments; an Identifier "_" marks a skipped argument.
   */
  public Object constructObject(String className, List<Object> args, List<String> argNames) {
    ExecutionContext ctx =
        new ExecutionContext(null, new HashMap<String, Object>(), null, null, typeChecker);
    cod.compiler.ast.node.ConstructorCall call = new cod.compiler.ast.node.ConstructorCall();
    call.className = className;
    call.arguments = new ArrayList<cod.compiler.ast.node.Expr>();
    call.argNames = argNames;
    for (int i = 0; i < args.size(); i++) {
      Object a = args.get(i);
      if (a == SKIPPED_ARGUMENT) {
        call.arguments.add(cod.compiler.ast.Factory.createIdentifier("_", null));
        continue;
      }
      String local = "$ctorArg" + i;
      ctx.setVariable(local, a);
      call.arguments.add(cod.compiler.ast.Factory.createIdentifier(local, null));
    }
    pushContext(ctx);
    try {
      return visit(call);
    } finally {
      popContext();
    }
  }

  public Object invokeLambda(
      Object callback, List<Object> arguments, ExecutionContext ctx, String ownerMethod) {
    if (ctx == null) {
      throw new InternalError("invokeLambda called with null context");
    }
    return lambdaHandler.invokeLambdaCallback(callback, arguments, ctx, ownerMethod);
  }

  // ===== HELPER METHODS =====

  private static String callerUnitOf(ExecutionContext ctx) {
    return ctx != null && ctx.currentClass != null ? ctx.currentClass.unitName : null;
  }

  private Type findTypeByName(String className) {
    Program currentProgram = vmEntry.getCurrentProgram();
    if (currentProgram != null
        && currentProgram.unit != null
        && currentProgram.unit.types != null) {
      for (Type t : currentProgram.unit.types) {
        if (t.name.equals(className)) {
          return t;
        }
      }
    }
    return null;
  }

  // ===== VISITOR METHODS =====

  @Override
  public Object visit(Program n) {
    return null;
  }

  @Override
  public Object visit(Unit n) {
    return null;
  }

  @Override
  public Object visit(Use n) {
    return null;
  }

  @Override
  public Object visit(Type n) {
    return null;
  }

  @Override
  public Object visit(DeclStmt node) {
    if (node == null) {
      throw new InternalError("visit(DeclStmt) called with null node");
    }
    return visit(node.declaration);
  }

  @Override
  public Object visit(Decl node) {
    if (node == null) {
      throw new InternalError("visit(Decl) called with null node");
    }

    switch (node.kind) {
      case VAR:
        return visitVarDecl(node);
      case FIELD:
        return visitFieldDecl(node);
      case PARAM:
        return null;
      case SLOT:
        return null;
      default:
        throw new ProgramError("Unknown declaration kind: " + node.kind);
    }
  }

    private static boolean isIdentifierTypeName(String t) {
    if (t.isEmpty()) return false;
    for (int i = 0; i < t.length(); i++) {
      char c = t.charAt(i);
      if (!(Character.isLetterOrDigit(c) || c == '_')) return false;
    }
    return Character.isLowerCase(t.charAt(0)) && !"int".equals(t) && !"float".equals(t)
        && !"text".equals(t) && !"bool".equals(t) && !"type".equals(t) && !"none".equals(t);
  }

  private static boolean isTypeAliasVariable(ExecutionContext ctx, String name) {
    Decl meta = ctx.getVariableMetadata(name);
    return meta != null && "type".equals(meta.type);
  }

  private Object visitVarDecl(Decl node) {
    if (node == null) {
      throw new InternalError("visitVarDecl called with null node");
    }

    ExecutionContext ctx = getCurrentContext();
    Object val = node.value != null ? visit(node.value) : null;

    // Coerce LazyArray type if an explicit type is declared on the variable
    if (val instanceof LazyArray && node.type != null) {
        ((LazyArray) val).coerceTargetType(node.type);
    }
    if (val != null) {
      val = typeChecker.normalizeForDeclaredType(node.type, val);
    }

    // Type-alias rules: `type` declarations must be constants, and a type name must not be a value.
    if ("type".equals(node.type) && node.mutable) {
      throw new ProgramError("Type alias '" + node.name + "' must be declared with 'fin' (it is a constant).");
    }
    if (node.type != null && isIdentifierTypeName(node.type) && ctx.getVariable(node.type) != null
        && !isTypeAliasVariable(ctx, node.type)) {
      throw new ProgramError("'" + node.type + "' is a value, not a type, so it cannot be used as the type of '" + node.name + "'.");
    }

    ctx.setVariable(node.name, val);
    ctx.setVariableImmutability(node.name, node.immutable);

    Decl meta = new Decl();
    meta.kind = Decl.Kind.VAR;
    meta.name = node.name;
    meta.mutable = node.mutable;
    meta.immutable = node.immutable;
    meta.type = node.type;
    meta.typeInferred = node.typeInferred;
    ctx.setVariableMetadata(node.name, meta);

    if (node.immutable && node.value == null) {
      throw new ProgramError("Immutable variable '" + node.name + "' must have an initial value");
    }

    return val;
  }


  private Object visitFieldDecl(Decl node) {
    if (node == null) {
      throw new InternalError("visitFieldDecl called with null node");
    }

    ExecutionContext ctx = getCurrentContext();
    Object val = node.value != null ? visit(node.value) : null;
    if (val != null) {
      val = typeChecker.normalizeForDeclaredType(node.type, val);
    }

    if (ctx.objectInstance.type != null) {
      Object existingField =
          vmEntry
              .getConstructorResolver()
              .getFieldFromHierarchy(ctx.objectInstance.type, node.name, ctx);
      if (existingField != null) {
        throw new ProgramError("Cannot redeclare field: " + node.name);
      }
    }
    ctx.setObjectField(node.name, val);
    return val;
  }

  @Override
  public Object visit(Method n) {
    return null;
  }

  @Override
  public Object visit(Constructor n) {
    return null;
  }

  @Override
  public Object visit(ConstructorCall node) {
    if (node == null) {
      throw new InternalError("visit(ConstructorCall) called with null node");
    }

    try {
      ExecutionContext ctx = getCurrentContext();
      // Same-file classes are not imports; a miss here is resolved by ConstructorResolver.
      Type targetType;
      try {
        targetType = vmEntry.getImportResolver().findType(node.className);
      } catch (ProgramError notImported) {
        targetType = null;
      }
      if (targetType != null
          && targetType.isUnsafe
          && !isUnsafeExecutionContext(ctx)
          && !ExecutionContext.isUnsafeCommitAllowed()) {
        throw new ProgramError(
            "Unsafe class '"
                + targetType.name
                + "' cannot be constructed in a safe context. Use safe("
                + targetType.name
                + "(...)).");
      }
      return vmEntry.getConstructorResolver().resolveAndCreate(node, getCurrentContext());
    } catch (ProgramError e) {
      throw e;
    } catch (Exception e) {
      throw new InternalError("Constructor resolution failed", e);
    }
  }

  @Override
  public Object visit(Policy n) {
    return null;
  }

  @Override
  public Object visit(PolicyMethod n) {
    return null;
  }

  @Override
  public Object visit(Block node) {
    if (node == null) {
      throw new InternalError("visit(Block) called with null node");
    }

    ExecutionContext ctx = getCurrentContext();
    ctx.pushScope();

    try {
      for (Stmt stmt : node.statements) {
        visit(stmt);
        if (!ctx.slotsInCurrentPath.isEmpty()
            && shouldReturnEarly(ctx.getSlotValues(), ctx.slotsInCurrentPath)) {
          break;
        }
      }
    } catch (TailCallSignal e) {
      throw e;
    } catch (EarlyFinException e) {
      throw e;
    } catch (ProgramError e) {
      throw e;
    } catch (Exception e) {
      throw new InternalError("Block execution failed", e);
    } finally {
      ctx.popScope();
    }

    return null;
  }

  @Override
  public Object visit(Assign node) {
    if (node == null) {
      throw new InternalError("visit(Assign) called with null node");
    }

    try {
      if (node.isMulti()) {
        return visitMultiAssignment(node);
      }
      return assignmentHandler.handleAssignment(node, getCurrentContext());
    } catch (ProgramError e) {
      throw e;
    } catch (Exception e) {
      throw new InternalError("Assignment failed", e);
    }
  }

  private Object visitMultiAssignment(Assign node) {
    if (node == null) {
      throw new InternalError("visitMultiAssignment called with null node");
    }

    ExecutionContext ctx = getCurrentContext();

    try {
      List<Object> rightValues = new ArrayList<Object>();

      if (node.leftExprs.size() > 1 && node.rightExprs.size() == 1) {
        Object value = visit(node.rightExprs.get(0));
        assignmentHandler.ensureNoPatterns(value);
        value = typeChecker.unwrap(value);

        if (value instanceof Map) {
          Map<?, ?> map = (Map<?, ?>) value;
          if (map.size() < node.leftExprs.size()) {
            throw new ProgramError(
                "Not enough values to unpack. Expected "
                    + node.leftExprs.size()
                    + ", got "
                    + map.size());
          }
          rightValues.addAll(map.values());
        } else if (value instanceof List) {
          List<?> list = (List<?>) value;
          if (list.size() < node.leftExprs.size()) {
            throw new ProgramError(
                "Not enough values to unpack. Expected "
                    + node.leftExprs.size()
                    + ", got "
                    + list.size());
          }
          rightValues.addAll(list);
        } else if (value instanceof LazyArray) {
          LazyArray arr = (LazyArray) value;
          if (arr.size() < node.leftExprs.size()) {
            throw new ProgramError(
                "Not enough values to unpack. Expected "
                    + node.leftExprs.size()
                    + ", got "
                    + arr.size());
          }
          for (int i = 0; i < node.leftExprs.size(); i++) {
            rightValues.add(arr.get(i));
          }
        } else {
          throw new ProgramError(
              "Cannot unpack single value of type "
                  + typeChecker.getConcreteType(value)
                  + " into multiple variables");
        }
      } else {
        for (Expr expr : node.rightExprs) {
          Object value = visit(expr);
          assignmentHandler.ensureNoPatterns(value);
          rightValues.add(typeChecker.unwrap(value));
        }
      }

      if (node.isDeclaration) {
        for (int i = 0; i < node.leftExprs.size(); i++) {
          Expr left = node.leftExprs.get(i);
          if (left instanceof Identifier) {
            Identifier id = (Identifier) left;
            if (ctx.getVariable(id.name) != null) {
              throw new ProgramError("Variable '" + id.name + "' already declared");
            }
          }
        }

        for (int i = 0; i < node.leftExprs.size(); i++) {
          Expr left = node.leftExprs.get(i);
          Object value = rightValues.get(i);

          if (left instanceof Identifier) {
            Identifier id = (Identifier) left;
            String varName = id.name;

            // No type checking - parser/type checker already validated this

            ctx.setVariable(varName, value);
            ctx.setVariableType(varName, null);

            boolean mutable = false;
            if (node.mutableFlags != null && i < node.mutableFlags.size()) {
              mutable = node.mutableFlags.get(i);
            }

            boolean immutable = !mutable;
            ctx.setVariableImmutability(varName, immutable);

            Decl meta = new Decl();
            meta.kind = Decl.Kind.VAR;
            meta.name = varName;
            meta.mutable = mutable;
            meta.immutable = immutable;
            meta.type = null;
            meta.typeInferred = true;
            ctx.setVariableMetadata(varName, meta);
          } else {
            throw new ProgramError("Invalid left-hand side in multi-declaration");
          }
        }
      } else {
        List<Identifier> leftIdentifiers = new ArrayList<Identifier>();

        for (int i = 0; i < node.leftExprs.size(); i++) {
          Expr left = node.leftExprs.get(i);
          if (left instanceof Identifier) {
            Identifier id = (Identifier) left;
            String varName = id.name;

            Object currentValue = ctx.getVariable(varName);
            if (currentValue == null) {
              if (ctx.hasSlot(varName)) {
                leftIdentifiers.add(id);
                continue;
              }
              if (ctx.objectInstance != null && ctx.objectInstance.type != null) {
                Object fieldValue =
                    vmEntry
                        .getConstructorResolver()
                        .getFieldFromHierarchy(ctx.objectInstance.type, varName, ctx);
                if (fieldValue != null) {
                  leftIdentifiers.add(id);
                  continue;
                }
              }
              throw new ProgramError("Variable '" + varName + "' not declared");
            }
            if (ctx.isVariableImmutable(varName)) {
              throw new ProgramError("Cannot reassign immutable variable: " + varName);
            }
            leftIdentifiers.add(id);
          } else if (left instanceof PropertyAccess) {
            Object target = visit(((PropertyAccess) left).left);
            if (target instanceof ObjectInstance) {
              String fieldName = ((Identifier) ((PropertyAccess) left).right).name;
              Object fieldValue =
                  vmEntry
                      .getConstructorResolver()
                      .readField((ObjectInstance) target, fieldName, ctx);
              if (fieldValue == null) {
                throw new ProgramError("Field '" + fieldName + "' not found");
              }
              leftIdentifiers.add(null);
            } else {
              throw new ProgramError("Invalid property target in multi-assignment");
            }
          } else {
            throw new ProgramError("Invalid left-hand side in multi-assignment");
          }
        }

        for (int i = 0; i < leftIdentifiers.size(); i++) {
          Identifier id = leftIdentifiers.get(i);
          Object newValue = rightValues.get(i);

          if (id != null) {
            String varName = id.name;

            if (ctx.isVariableImmutable(varName)) {
              throw new ProgramError("Cannot reassign immutable variable: " + varName);
            }

            // No type checking - parser/type checker already validated this

            if (ctx.hasSlot(varName)) {
              ctx.setSlotValue(varName, newValue);
              ctx.markSlotAssigned(varName);
            } else {
              ctx.setVariable(varName, newValue);
            }
          }
        }
      }

      return null;

    } catch (EarlyFinException e) {
      throw e;
    } catch (ProgramError e) {
      throw e;
    } catch (Exception e) {
      throw new InternalError("Multi-assignment execution failed", e);
    }
  }

  @Override
  public Object visit(ExprStmt node) {
    if (node == null) {
      throw new InternalError("visit(ExprStmt) called with null node");
    }
    return visit(node.expr);
  }

  @Override
  public Object visit(StmtIf node) {
    if (node == null) {
      throw new InternalError("visit(StmtIf) called with null node");
    }

    try {
      Object testObj = visit(node.condition);
      Object unwrapped = typeChecker.unwrap(testObj);

      if (unwrapped instanceof java.util.List || unwrapped instanceof LazyArray) {
        throw new ProgramError(
            "Array in boolean context is invalid. Use any[...] or all[...] instead.");
      }

      boolean test = typeChecker.isTruthy(unwrapped);

      ExecutionContext ctx = getCurrentContext();

      int originalDepth = ctx.getScopeDepth();

      try {
        ctx.pushScope();
        List<Stmt> statements = test ? node.thenBlock.statements : node.elseBlock.statements;
        for (Stmt s : statements) {
          visit(s);
          if (!ctx.slotsInCurrentPath.isEmpty()
              && shouldReturnEarly(ctx.getSlotValues(), ctx.slotsInCurrentPath)) break;
        }
      } finally {
        while (ctx.getScopeDepth() > originalDepth) {
          ctx.popScope();
        }
      }

      return null;
    } catch (SkipIterationException e) {
      throw e;
    } catch (BreakLoopException e) {
      throw e;
    } catch (TailCallSignal e) {
      throw e;
    } catch (EarlyFinException e) {
      throw e;
    } catch (ProgramError e) {
      throw e;
    } catch (Exception e) {
      throw new InternalError("If statement execution failed", e);
    }
  }

  @Override
  public Object visit(ExprIf node) {
    if (node == null) {
      throw new InternalError("visit(ExprIf) called with null node");
    }

    try {
      Object condValue = visit(node.condition);
      Object unwrapped = typeChecker.unwrap(condValue);

      if (unwrapped instanceof java.util.List || unwrapped instanceof LazyArray) {
        throw new ProgramError(
            "Array in boolean context is invalid. Use any[...] or all[...] instead.");
      }

      if (typeChecker.isTruthy(unwrapped)) {
        return visit(node.thenExpr);
      }
      return visit(node.elseExpr);
    } catch (EarlyFinException e) {
      return null;
    } catch (ProgramError e) {
      throw e;
    } catch (Exception e) {
      throw new InternalError("If expression execution failed", e);
    }
  }

  @Override
  public Object visit(For node) {
    if (node == null) {
      throw new InternalError("visit(For) called with null node");
    }

    if (node.step != null) {
      return loopHandler.executeForLoopWithStep(node);
    }

    return loopHandler.executeForLoop(node);
  }

  @Override
  public Object visit(Skip node) {
    throw new SkipIterationException();
  }

  @Override
  public Object visit(Break node) {
    throw new BreakLoopException(node.target);
  }

  @Override
  public Object visit(Tuple node) {
    if (node == null) {
      throw new InternalError("visit(Tuple) called with null node");
    }

    try {
      List<Object> tuple = new ArrayList<Object>();
      for (Expr elem : node.elements) {
        tuple.add(visit(elem));
      }
      return Collections.unmodifiableList(tuple);
    } catch (ProgramError e) {
      throw e;
    } catch (Exception e) {
      throw new InternalError("Tuple creation failed", e);
    }
  }

  @SuppressWarnings("unchecked")
  @Override
  public Object visit(SlotAccess node) {
    if (node == null) {
      throw new InternalError("visit(SlotAccess) called with null node");
    }

    ExecutionContext ctx = getCurrentContext();

    Map<String, Object> allLocals = new HashMap<String, Object>();
    for (int i = 0; i < ctx.getScopeDepth(); i++) {
      Map<String, Object> scope = ctx.getLocalsStack().get(i);
      if (scope != null) {
        allLocals.putAll(scope);
      }
    }

    try {
      if (node.lambda != null) {
        return evaluateLambdaAssignment(node, ctx, allLocals);
      }

      Object res = vmEntry.evalMethodCall(node.methodCall, ctx.objectInstance, allLocals, null);

      if (res instanceof Map) {
        Map<String, Object> map = (Map<String, Object>) res;
        Method method = null;
        if (ctx.objectInstance != null && ctx.objectInstance.type != null) {
          method =
              vmEntry
                  .getConstructorResolver()
                  .findMethodInHierarchy(ctx.objectInstance.type, node.methodCall.name, ctx);
        }

        for (int i = 0; i < node.variables.size(); i++) {
          String slot = node.methodCall.slotNames.get(i);
          String requestedSlot = slot;

          if (!map.containsKey(requestedSlot) && method != null && method.returnSlots != null) {
            try {
              int index = Integer.parseInt(requestedSlot);
              if (index >= 0 && index < method.returnSlots.size()) {
                requestedSlot = method.returnSlots.get(i).name;
              }
            } catch (NumberFormatException e) {
            }
          }

          if (map.containsKey(requestedSlot)) {
            Object value = map.get(requestedSlot);

            if (value instanceof LazyArray) {
              LazyArray arr = (LazyArray) value;
              if (arr.hasPendingUpdates()) {
                arr.commitUpdates();
              }
            }

            String varName = node.variables.get(i).name;
            ctx.setVariable(varName, value);
            ctx.setVariableImmutability(varName, false);
          } else {
            throw new ProgramError("Missing slot: " + slot + " (tried as: " + requestedSlot + ")");
          }
        }
      } else {
        if (node.variables.size() == 1) {
          String varName = node.variables.get(0).name;
          ctx.setVariable(varName, res);
          ctx.setVariableImmutability(varName, false);
        } else {
          throw new ProgramError("Method did not return slot values");
        }
      }
      return res;
    } catch (EarlyFinException e) {
      return null;
    } catch (ProgramError e) {
      throw e;
    } catch (Exception e) {
      throw new InternalError("Return slot assignment failed", e);
    }
  }

  private Object evaluateLambdaAssignment(
      SlotAccess node, ExecutionContext parentCtx, Map<String, Object> allLocals) {
    Lambda lambda = node.lambda;
    if (lambda == null) {
      throw new ProgramError("Lambda assignment missing lambda expression");
    }

    List<Decl> params = lambda.parameters != null ? lambda.parameters : new ArrayList<Decl>();
    if (lambda.inferParameters && params.isEmpty()) {
      params = inferLambdaParamsFromPlaceholders(lambda);
      if (params.isEmpty()) {
        throw new ProgramError(
            "Inferred lambda parameters require named placeholders like $item or $left in the body");
      }
    }

    List<Decl> lambdaSlots =
        lambda.returnSlots != null ? lambda.returnSlots : new ArrayList<Decl>();
    if (lambdaSlots.isEmpty()) {
      throw new ProgramError(
          "Lambda assignment requires a return contract (::) to map values to variables");
    }

    if (lambdaSlots.size() != node.variables.size()) {
      throw new ProgramError(
          "Number of assigned variables ("
              + node.variables.size()
              + ") does not match lambda return slots ("
              + lambdaSlots.size()
              + ")");
    }

    Map<String, Object> initialLambdaLocals = new HashMap<String, Object>(allLocals);
    List<Object> activeParamValues = new ArrayList<Object>();
    for (Decl param : params) {
      if (param == null || param.name == null) continue;

      Object boundValue = null;
      boolean found = false;

      if (initialLambdaLocals.containsKey(param.name)) {
        boundValue = initialLambdaLocals.get(param.name);
        found = true;
      } else if (param.hasDefaultValue && param.value != null) {
        ExecutionContext defaultCtx =
            new ExecutionContext(
                parentCtx.objectInstance, initialLambdaLocals, null, null, typeChecker);
        pushContext(defaultCtx);
        try {
          boundValue = visit((Base) param.value);
          found = true;
        } finally {
          popContext();
        }
      }

      if (!found) {
        throw new ProgramError(
            "Missing value for lambda parameter '"
                + param.name
                + "'. "
                + "Declare a local variable with that name or provide a default value.");
      }

      initialLambdaLocals.put(param.name, boundValue);
      activeParamValues.add(boundValue);
    }

    while (true) {
      Map<String, Object> slotValues = new LinkedHashMap<String, Object>();
      Map<String, String> slotTypes = new LinkedHashMap<String, String>();
      for (Decl slot : lambdaSlots) {
        slotValues.put(slot.name, null);
        slotTypes.put(slot.name, slot.type);
      }

      Map<String, Object> lambdaLocals = new HashMap<String, Object>(allLocals);
      for (int i = 0; i < params.size(); i++) {
        Decl param = params.get(i);
        if (param == null || param.name == null) continue;
        Object paramValue = i < activeParamValues.size() ? activeParamValues.get(i) : null;
        lambdaLocals.put(param.name, paramValue);
      }

      LambdaClosure lambdaClosure =
          new LambdaClosure(
              lambda,
              lambdaLocals,
              parentCtx.objectInstance,
              parentCtx.currentClass,
              parentCtx.currentLambdaClosure,
              Collections.<Object>emptyList());

      ExecutionContext lambdaCtx =
          new ExecutionContext(
              parentCtx.objectInstance, lambdaLocals, slotValues, slotTypes, typeChecker);
      lambdaCtx.currentClass = parentCtx.currentClass;
      lambdaCtx.currentMethodName = parentCtx.currentMethodName;
      lambdaCtx.currentLambdaClosure = lambdaClosure;

      List<Object> nextTailArgs = null;

      pushContext(lambdaCtx);
      try {
        if (lambda.body != null) {
          visit((Base) lambda.body);
        }
      } catch (TailCallSignal tailCallSignal) {
        if (tailCallSignal.lambdaClosure != null && tailCallSignal.lambdaClosure == lambdaClosure) {
          nextTailArgs = tailCallSignal.arguments;
        } else {
          throw tailCallSignal;
        }
      } catch (EarlyFinException e) {
      } finally {
        popContext();
      }

      if (nextTailArgs != null) {
        activeParamValues = new ArrayList<Object>(nextTailArgs);
        continue;
      }

      Object result = slotValues;
      for (int i = 0; i < node.variables.size(); i++) {
        String varName = node.variables.get(i).name;
        if ("_".equals(varName)) continue;

        String slotName = lambdaSlots.get(i).name;
        if (!slotValues.containsKey(slotName)) {
          throw new ProgramError("Missing slot: " + slotName);
        }
        parentCtx.setVariable(varName, slotValues.get(slotName));
        parentCtx.setVariableImmutability(varName, false);
      }

      return result;
    }
  }

  @Override
  public Object visit(SlotAssignment node) {
    if (node == null) {
      throw new InternalError("visit(SlotAssignment) called with null node");
    }

    ExecutionContext ctx = getCurrentContext();

    if (node.values.isEmpty()) {
      throw new EarlyFinException();
    }

    TailCallSignal tailCallSignal = buildTailCallSignalForSlotAssignment(node, ctx);
    if (tailCallSignal != null) {
      throw tailCallSignal;
    }

    try {
      return assignmentHandler.handleSlotAssignment(node, ctx);
    } catch (EarlyFinException e) {
      throw e;
    } catch (ProgramError e) {
      throw e;
    } catch (Exception e) {
      throw new InternalError("Slot assignment failed", e);
    }
  }

  @Override
  public Object visit(SlotDeclaration n) {
    return null;
  }

  private TailCallSignal buildTailCallSignalForSlotAssignment(
      SlotAssignment node, ExecutionContext ctx) {
    if (node == null || ctx == null || node.values.size() != 1) return null;
    Expr valueExpr = node.values.get(0);
    if (!(valueExpr instanceof MethodCall)) return null;
    MethodCall methodCall = (MethodCall) valueExpr;
    if (!methodCall.isSelfCall) return null;

    List<Object> evaluatedArgs = evaluateMethodCallArguments(methodCall);
    Integer resolvedLevel = resolveSelfCallLevelValue(methodCall, ctx);

    if (ctx.currentLambdaClosure != null) {
      if (resolvedLevel != null && resolvedLevel.intValue() != 0) {
        return null;
      }
      return TailCallSignal.forLambda(ctx.currentLambdaClosure, evaluatedArgs);
    }

    if (resolvedLevel != null) {
      return null;
    }
    if (ctx.currentMethodName == null || ctx.currentMethodName.isEmpty()) {
      return null;
    }
    return TailCallSignal.forMethod(ctx.currentMethodName, evaluatedArgs);
  }

  private List<Object> evaluateMethodCallArgumentsAllowingSkips(MethodCall methodCall) {
    List<Object> evaluatedArgs = new ArrayList<Object>();
    if (methodCall == null) {
      return evaluatedArgs;
    }
    if (pendingObjectCallArgs != null) {
      evaluatedArgs.addAll(pendingObjectCallArgs);
      pendingObjectCallArgs = null;
      return evaluatedArgs;
    }
    if (methodCall.exprArgs != null) {
      for (Expr arg : methodCall.exprArgs) {
        if (arg instanceof Identifier && "_".equals(((Identifier) arg).name)) {
          evaluatedArgs.add(SKIPPED_ARGUMENT);
        } else {
          evaluatedArgs.add(typeChecker.unwrap(visit(arg)));
        }
      }
    }
    if (methodCall.runtimeArgs != null) {
      for (Object arg : methodCall.runtimeArgs) {
        evaluatedArgs.add(typeChecker.unwrap(arg));
      }
    }
    return evaluatedArgs;
  }

  /**
   * Replaces skipped (`_`) and omitted trailing arguments with the callee's declared default values.
   */
  private List<Object> fillSkippedArguments(Method method, List<Object> args, ExecutionContext ctx) {
    if (method == null || method.parameters == null) return args;
    boolean anySkip = args.contains(SKIPPED_ARGUMENT);
    if (!anySkip && args.size() >= method.parameters.size()) return args;

    List<Object> filled = new ArrayList<Object>();
    for (int i = 0; i < method.parameters.size(); i++) {
      Decl param = method.parameters.get(i);
      boolean supplied = i < args.size() && args.get(i) != SKIPPED_ARGUMENT;
      if (supplied) {
        filled.add(args.get(i));
      } else if (param.value != null) {
        filled.add(typeChecker.unwrap(visit(param.value)));
      } else {
        throw new ProgramError("Argument '" + param.name + "' has no default value and was skipped");
      }
    }
    for (int i = method.parameters.size(); i < args.size(); i++) {
      filled.add(args.get(i));
    }
    return filled;
  }

  private List<Object> evaluateMethodCallArguments(MethodCall methodCall) {
    List<Object> evaluatedArgs = new ArrayList<Object>();
    if (methodCall == null) {
      return evaluatedArgs;
    }
    if (pendingObjectCallArgs != null) {
      evaluatedArgs.addAll(pendingObjectCallArgs);
      pendingObjectCallArgs = null;
      return evaluatedArgs;
    }

    if (methodCall.exprArgs != null) {
      for (Expr arg : methodCall.exprArgs) {
        Object argValue = visit(arg);
        evaluatedArgs.add(typeChecker.unwrap(argValue));
      }
    }

    if (methodCall.runtimeArgs != null) {
      for (Object arg : methodCall.runtimeArgs) {
        evaluatedArgs.add(typeChecker.unwrap(arg));
      }
    }

    return evaluatedArgs;
  }

  private boolean isUnsafeExecutionContext(ExecutionContext ctx) {
    if (ctx == null) return false;
    if (ctx.currentClass != null && ctx.currentClass.isUnsafe) {
      return true;
    }
    Method currentMethod = resolveCurrentContextMethod(ctx);
    return currentMethod != null && currentMethod.isUnsafe;
  }

  private Method resolveCurrentContextMethod(ExecutionContext ctx) {
    if (ctx == null || ctx.currentMethodName == null || ctx.currentMethodName.isEmpty()) {
      return null;
    }
    Type searchType = ctx.currentClass;
    if (searchType == null && ctx.objectInstance != null) {
      searchType = ctx.objectInstance.type;
    }
    if (searchType == null) {
      return null;
    }
    return vmEntry
        .getConstructorResolver()
        .findMethodInHierarchy(searchType, ctx.currentMethodName, ctx);
  }

  private Method resolveMethodForCall(MethodCall node, ExecutionContext ctx) {
    Method cachedMethod = inlineMethodCache.get(node);
    if (cachedMethod != null) {
      return cachedMethod;
    }

    Method method = null;
    String callName = node.name;
    String callQualifiedName = node.qualifiedName;

    // A plain ^~(...) self-call targets the enclosing method, not the placeholder name.
    if (node.isSelfCall && ctx != null && ctx.currentLambdaClosure == null
        && resolveSelfCallLevelValue(node, ctx) == null
        && ctx.currentMethodName != null && !ctx.currentMethodName.isEmpty()) {
      callName = ctx.currentMethodName;
      callQualifiedName = ctx.currentMethodName;
    }

    if (callQualifiedName != null && callQualifiedName.contains(".")) {
      String[] parts = callQualifiedName.split("\\.");
      if (parts.length == 2) {
        String className = parts[0];
        String methodName = parts[1];

        Program currentProgram = vmEntry.getCurrentProgram();
        if (currentProgram != null
            && currentProgram.unit != null
            && currentProgram.unit.types != null) {
          for (Type type : currentProgram.unit.types) {
            if (type.name.equals(className)) {
              for (Method m : type.methods) {
                if (m.methodName.equals(methodName)) {
                  method = m;
                  inlineMethodCache.put(node, method);
                  return method;
                }
              }
            }
          }
        }

        Method importedMethod = vmEntry.getImportResolver().findMethod(callQualifiedName, callerUnitOf(ctx));
        if (importedMethod != null) {
          inlineMethodCache.put(node, importedMethod);
          return importedMethod;
        }
      }
    }

    Program currentProgram = vmEntry.getCurrentProgram();
    if (currentProgram != null
        && currentProgram.unit != null
        && currentProgram.unit.types != null) {
      for (Type type : currentProgram.unit.types) {
        for (Method m : type.methods) {
          if (m.methodName.equals(callName)) {
            if (m.visibility == SHARE || m.visibility == LOCAL) {
              method = m;
              inlineMethodCache.put(node, method);
              return method;
            }
          }
        }
      }
    }

    if (ctx.currentClass != null) {
      method =
          vmEntry.getConstructorResolver().findMethodInHierarchy(ctx.currentClass, callName, ctx);
      if (method != null) {
        inlineMethodCache.put(node, method);
        return method;
      }
    }

    if (ctx.objectInstance != null && ctx.objectInstance.type != null) {
      method =
          vmEntry
              .getConstructorResolver()
              .findMethodInHierarchy(ctx.objectInstance.type, callName, ctx);
      if (method != null) {
        inlineMethodCache.put(node, method);
        return method;
      }
    }

    String qName = callQualifiedName != null ? callQualifiedName : callName;
    method = vmEntry.getImportResolver().findMethod(qName, callerUnitOf(ctx));
    if (method != null) {
      inlineMethodCache.put(node, method);
      return method;
    }

    return null;
  }

  /** The object a qualified call `local.method` names, or null if `local` is not an object. */
  private ObjectInstance receiverObjectOf(String callQualifiedName, ExecutionContext ctx) {
    if (ctx == null || callQualifiedName == null || !callQualifiedName.contains(".")) {
      return null;
    }
    String[] receiverParts = callQualifiedName.split("\\.");
    if (receiverParts.length != 2) {
      return null;
    }
    Object receiverValue = typeChecker.unwrap(ctx.getVariable(receiverParts[0]));
    if (receiverValue instanceof ObjectInstance && ((ObjectInstance) receiverValue).type != null) {
      return (ObjectInstance) receiverValue;
    }
    return null;
  }

  /**
   * The method a call would run, found the same way visit(MethodCall) finds it: an object
   * receiver's method first, then a static or imported method.
   */
  private Method resolveInvokedMethod(MethodCall node, ExecutionContext ctx) {
    ObjectInstance receiver = receiverObjectOf(node.qualifiedName, ctx);
    if (receiver != null) {
      Method method = vmEntry.getConstructorResolver()
          .findMethodInHierarchy(receiver.type, node.qualifiedName.split("\\.")[1], ctx);
      if (method != null) {
        return method;
      }
    }
    return resolveMethodForCall(node, ctx);
  }

  private Object executeSafeCommit(MethodCall node, ExecutionContext ctx) {
    if (isUnsafeExecutionContext(ctx)) {
      throw new ProgramError(
          "safe() is not allowed inside unsafe classes or methods; these contexts already have permission to execute unsafe code");
    }
    if (node.exprArgs == null || node.exprArgs.size() != 1) {
      throw new ProgramError("safe() expects exactly one argument");
    }

    Expr argument = node.exprArgs.get(0);
    boolean unsafeTarget = false;

    if (argument instanceof MethodCall) {
      Method targetMethod = resolveInvokedMethod((MethodCall) argument, ctx);
      unsafeTarget = targetMethod != null && targetMethod.isUnsafe;
    } else if (argument instanceof ConstructorCall) {
      String className = ((ConstructorCall) argument).className;
      Type targetType = findTypeByName(className);
      if (targetType == null) {
        targetType = vmEntry.getImportResolver().findType(className);
      }
      unsafeTarget = targetType != null && targetType.isUnsafe;
    }

    if (!unsafeTarget) {
      throw new ProgramError(
          "safe() requires an unsafe method call or unsafe class constructor as its argument, but the provided expression is not marked unsafe");
    }

    ExecutionContext.enterUnsafeCommitAllowance();
    try {
      return visit(argument);
    } finally {
      ExecutionContext.exitUnsafeCommitAllowance();
    }
  }

  /** Current values of this file's top-level variables, filled on first use. */
  private final Map<Decl, Object> topLevelValues = new java.util.IdentityHashMap<Decl, Object>();

  /** The top-level variable of this file that code running in ctx may see, or null. */
  private Decl findTopLevel(String name, ExecutionContext ctx) {
    Program program = vmEntry.getCurrentProgram();
    if (program == null || program.unit == null || program.unit.types == null) return null;
    Type owner = ctx.currentClass;
    if (owner == null && ctx.objectInstance != null) owner = ctx.objectInstance.type;
    // Classes from other files do not see this file's variables.
    if (owner != null && !program.unit.types.contains(owner)) return null;
    boolean topLevelCode = owner == null || "__StaticModule__".equals(owner.name);
    for (Type type : program.unit.types) {
      if (!"__StaticModule__".equals(type.name)) continue;
      for (Decl field : type.fields) {
        if (name.equals(field.name) && (topLevelCode || field.visibility != Keyword.LOCAL)) {
          return field;
        }
      }
    }
    return null;
  }

  private Object topLevelValue(Decl field) {
    if (!topLevelValues.containsKey(field)) {
      topLevelValues.put(field, field.value == null ? null : visit(field.value));
    }
    return topLevelValues.get(field);
  }

  /** Assigns a top-level variable; false if there is none with this name. */
  public boolean assignTopLevel(String name, Object value, ExecutionContext ctx) {
    Decl field = findTopLevel(name, ctx);
    if (field == null) return false;
    if (!field.mutable) {
      throw new ProgramError("Cannot reassign immutable top-level variable '" + name + "'.");
    }
    topLevelValues.put(field, value);
    return true;
  }

  @Override
  public Object visit(Identifier node) {
    if (node == null) {
      throw new InternalError("visit(Identifier) called with null node");
    }

    ExecutionContext ctx = getCurrentContext();
    String name = node.name;

    Object val = ctx.getVariable(name);
    if (val != null) {
      return val;
    }

    if (ctx.getSlotValues() != null && ctx.getSlotValues().containsKey(name)) {
      return ctx.getSlotValues().get(name);
    }

    // Script-level declarations live in the script instance's field map (it has no type).
    if (ctx.objectInstance != null && ctx.objectInstance.fields != null
        && ctx.objectInstance.fields.containsKey(name)) {
      return ctx.objectInstance.fields.get(name);
    }

    if (ctx.objectInstance != null && ctx.objectInstance.type != null) {
      Object fieldValue =
          vmEntry
              .getConstructorResolver()
              .getFieldFromHierarchy(ctx.objectInstance.type, name, ctx);
      if (fieldValue != null) {
        return fieldValue;
      }
    }

    // Class-level immutable fields are class constants: visible to every method of the class.
    if (ctx.currentClass != null && ctx.currentClass.fields != null) {
      for (Decl classField : ctx.currentClass.fields) {
        if (name.equals(classField.name) && !classField.mutable && classField.value != null) {
          return visit(classField.value);
        }
      }
    }

    Decl topLevel = findTopLevel(name, ctx);
    if (topLevel != null) {
      return topLevelValue(topLevel);
    }

    Decl importedField = vmEntry.getImportResolver().findField(name);
    if (importedField != null) {
      if (importedField.value != null) {
        return visit(importedField.value);
      }
      return null;
    }

    throw new ProgramError("Undefined variable: " + name);
  }

  @Override
  public Object visit(TypeConstraint node) {
    if (node == null) {
      throw new InternalError("visit(TypeConstraint) called with null node");
    }

    try {
      Set<String> typeSet = new HashSet<String>();
      for (String typeName : node.allowedTypes) {
        if (!typeChecker.isValidTypeName(typeName)) {
          throw new ProgramError(
              "Invalid type in type constraint: '" + typeName + "' is not a known type");
        }
        typeSet.add(typeName);
      }

      return new TypeChecker.TypeConstraintValue(typeSet);
    } catch (ProgramError e) {
      throw e;
    } catch (Exception e) {
      throw new InternalError("Type constraint evaluation failed", e);
    }
  }

  @Override
  public Object visit(Literal node) {
    switch (node.kind) {
      case INT:
        return ((Numeric) node.value).longValue();

      case FLOAT:
        return node.value;

      case BOOL:
        return node.value;

      case TEXT:
        if (node.isInterpolated) {
          return evaluateInterpolatedString((String) node.value);
        }
        return node.value;

      case NONE:
        return cod.value.NoneValue.INSTANCE;

      default:
        throw new ProgramError("Unknown literal kind: " + node.kind);
    }
  }

  private Object evaluateInterpolatedString(String value) {
    List<Object> parts = parseInterpolatedStringParts(value);

    if (parts.isEmpty()) {
      return "";
    }

    if (parts.size() == 1) {
      Object part = parts.get(0);
      if (part instanceof String) {
        return (String) part;
      } else if (part instanceof Expr) {
        return visit((Expr) part);
      }
    }

    StringBuilder result = new StringBuilder();
    for (Object part : parts) {
      if (part instanceof String) {
        result.append((String) part);
      } else if (part instanceof Expr) {
        Object evalResult = visit((Expr) part);
        result.append(Values.asString(evalResult));
      }
    }

    return result.toString();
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
          case 'n':
            currentText.append('\n');
            break;
          case 't':
            currentText.append('\t');
            break;
          case 'r':
            currentText.append('\r');
            break;
          case 'b':
            currentText.append('\b');
            break;
          case 'f':
            currentText.append('\f');
            break;
          case '\\':
            currentText.append('\\');
            break;
          case '"':
            currentText.append('"');
            break;
          case '{':
            currentText.append('{');
            break;
          default:
            currentText.append('\\').append(c);
            break;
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
    cod.compiler.lexer.MainLexer tempLexer = new cod.compiler.lexer.MainLexer(exprText, true);
    List<cod.source.Token> tokens = tempLexer.tokenize();

    cod.compiler.parser.context.ParserContext subCtx =
        new cod.compiler.parser.context.ParserContext(tokens);

    cod.compiler.parser.ExpressionParser subParser =
        new cod.compiler.parser.ExpressionParser(subCtx, vmEntry.getGlobalRegistry(), null);

    return subParser.parseExpr();
  }

  @Override
  public Object visit(RangeLiteral n) {
    if (n == null) {
      throw new InternalError("visit(RangeLiteral) called with null node");
    }
    Object startObj = visit(n.start);
    Object endObj = visit(n.end);
    Object stepObj = n.step != null ? visit(n.step) : null;

    Numeric start = Values.toNumeric(startObj);
    Numeric end = Values.toNumeric(endObj);
    Numeric step = (stepObj != null) ? Values.toNumeric(stepObj) : null;
    step = Ranges.resolveStep(start, end, step);

    return new Ranges.RangeSpec(start, end, step);
  }

  @Override
  public Object visit(This node) {
    if (node == null) {
      throw new InternalError("visit(This) called with null node");
    }

    ExecutionContext ctx = getCurrentContext();

    if (ctx.objectInstance == null) {
      throw new ProgramError("Cannot use 'this' outside of an object context");
    }

    if (node.className != null) {
      if (ctx.objectInstance.type == null || !node.className.equals(ctx.objectInstance.type.name)) {
        throw new ProgramError(
            "Cannot access '"
                + node.className
                + ".this' in current context. "
                + "Current object is of type: "
                + (ctx.objectInstance.type != null ? ctx.objectInstance.type.name : "null"));
      }
    }

    return ctx.objectInstance;
  }

  @Override
  public Object visit(Super node) {
    if (node == null) {
      throw new InternalError("visit(Super) called with null node");
    }

    ExecutionContext ctx = getCurrentContext();

    if (ctx.objectInstance == null) {
      throw new ProgramError("Cannot use 'super' outside of an object context");
    }

    if (ctx.objectInstance.type == null || ctx.objectInstance.type.extendName == null) {
      throw new ProgramError("Cannot use 'super' - no parent class");
    }

    return ctx.objectInstance;
  }

  @Override
  public Object visit(PropertyAccess node) {
    if (node == null) {
      throw new InternalError("visit(PropertyAccess) called with null node");
    }

    ExecutionContext ctx = getCurrentContext();

    try {
      Object currentTarget = null;
      Expr currentProp = node.right;
      boolean resolvedTarget = false;

      if (node.left instanceof Identifier) {
        String leftName = ((Identifier) node.left).name;
        Expr firstProp = currentProp;
        if (firstProp instanceof PropertyAccess) {
          firstProp = ((PropertyAccess) firstProp).left;
        }
        if (firstProp instanceof Identifier) {
          String rightName = ((Identifier) firstProp).name;
          Decl importedField = vmEntry.getImportResolver().findField(leftName + "." + rightName);
          if (importedField != null) {
            if (importedField.value != null) {
              currentTarget = typeChecker.unwrap(visit(importedField.value));
              if (currentProp instanceof PropertyAccess) {
                currentProp = ((PropertyAccess) currentProp).right;
              } else {
                return currentTarget;
              }
              resolvedTarget = true;
            } else {
              return null;
            }
          }
        }
      }

      if (!resolvedTarget && node.left instanceof Super) {
        Expr firstProp = currentProp;
        if (firstProp instanceof PropertyAccess) {
          firstProp = ((PropertyAccess) firstProp).left;
          currentProp = ((PropertyAccess) currentProp).right;
          currentTarget =
              typeChecker.unwrap(evaluateSuperProperty((Super) node.left, firstProp, ctx));
          resolvedTarget = true;
        } else {
          return evaluateSuperProperty((Super) node.left, firstProp, ctx);
        }
      }

      if (!resolvedTarget) {
        currentTarget = typeChecker.unwrap(visit(node.left));
      }

      while (currentProp instanceof PropertyAccess) {
        PropertyAccess pa = (PropertyAccess) currentProp;
        currentTarget = evaluateSingleProperty(currentTarget, pa.left, ctx);
        currentTarget = typeChecker.unwrap(currentTarget);
        currentProp = pa.right;
      }

      return evaluateSingleProperty(currentTarget, currentProp, ctx);

    } catch (ProgramError e) {
      throw e;
    } catch (Exception e) {
      throw new InternalError("Property access failed", e);
    }
  }

  private Object evaluateSuperProperty(Super leftNode, Expr rightNode, ExecutionContext ctx) {
    if (ctx.objectInstance == null || ctx.objectInstance.type == null) {
      throw new ProgramError("Cannot access 'super' outside of object context");
    }
    if (ctx.objectInstance.type.extendName == null) {
      throw new ProgramError("Cannot access 'super' - no parent class");
    }
    Type parentType = vmEntry.getConstructorResolver().findParentType(ctx.objectInstance.type, ctx);
    if (parentType == null) {
      throw new ProgramError("Parent class not found");
    }

    if (rightNode instanceof Identifier) {
      String fieldName = ((Identifier) rightNode).name;
      Object fieldValue =
          vmEntry.getConstructorResolver().getFieldFromHierarchy(parentType, fieldName, ctx);
      if (fieldValue == null) {
        throw new ProgramError("Undefined field in parent: " + fieldName);
      }
      return fieldValue;
    }
    throw new ProgramError("Invalid super property access");
  }

    private Object evaluateSingleProperty(Object leftObj, Expr rightNode, ExecutionContext ctx) {
    if (rightNode instanceof Identifier) {
      String propName = ((Identifier) rightNode).name;

      if (LiteralRegistry._SIZE.equals(propName) || LiteralRegistry._LENGTH.equals(propName)) {
        if (leftObj instanceof LazyArray) {
          LazyArray natural = (LazyArray) leftObj;
          if (natural.hasPendingUpdates()) natural.commitUpdates();
          long sz = natural.size();
          return sz <= Integer.MAX_VALUE ? (int) sz : sz;
        }
        if (leftObj instanceof java.util.Collection) {
          return ((java.util.Collection<?>) leftObj).size();
        }
        if (leftObj instanceof java.util.Map) {
          return ((java.util.Map<?, ?>) leftObj).size();
        }
        if (leftObj instanceof String) {
          return ((String) leftObj).length();
        }
        if (leftObj != null && leftObj.getClass().isArray()) {
          return java.lang.reflect.Array.getLength(leftObj);
        }
      }

      if (literalRegistry.hasProperty(leftObj, propName)) {
        return literalRegistry.handleProperty(leftObj, propName, ctx);
      }

      if (leftObj instanceof LazyArray) {
        LazyArray natural = (LazyArray) leftObj;
        if (natural.hasPendingUpdates()) {
          natural.commitUpdates();
        }
      }

      if (leftObj instanceof ObjectInstance) {
        ObjectInstance instance = (ObjectInstance) leftObj;
        if (instance.type != null) {
          Object fieldValue =
              vmEntry.getConstructorResolver().readField(instance, propName, ctx);

          if (fieldValue != null) {
            return fieldValue;
          }
        }
      }

      String targetType = leftObj == null ? "null" : leftObj.getClass().getSimpleName();
      throw new ProgramError(
          "Undefined property: '" + propName + "' on target of type " + targetType);
    }

    if (rightNode instanceof MethodCall) {
      MethodCall literalMethod = (MethodCall) rightNode;
      String methodName = literalMethod.name;

      if (leftObj instanceof ObjectInstance && ((ObjectInstance) leftObj).type != null
          && vmEntry.getConstructorResolver().findMethodInHierarchy(
              ((ObjectInstance) leftObj).type, methodName, ctx) != null) {
        pendingDotReceiver = (ObjectInstance) leftObj;
        return visit(rightNode);
      }

      if (literalRegistry.hasMethod(leftObj, methodName)) {
        List<Object> evaluatedArgs = new ArrayList<Object>();
        if (literalMethod.exprArgs != null) {
          for (Expr arg : literalMethod.exprArgs) {
            Object argValue = visit(arg);
            evaluatedArgs.add(typeChecker.unwrap(argValue));
          }
        }
        if (literalMethod.runtimeArgs != null) {
          for (Object arg : literalMethod.runtimeArgs) {
            evaluatedArgs.add(typeChecker.unwrap(arg));
          }
        }
        return literalRegistry.handleMethod(leftObj, methodName, evaluatedArgs, ctx);
      }

      String targetType = leftObj == null ? "null" : leftObj.getClass().getSimpleName();
      throw new ProgramError(
          "Undefined method: '" + methodName + "()' on target of type " + targetType);
    }

    if (rightNode instanceof IndexAccess && leftObj instanceof ObjectInstance
        && ((IndexAccess) rightNode).array instanceof Identifier) {
      // obj.field[index]: index into a field of the object.
      IndexAccess access = (IndexAccess) rightNode;
      ObjectInstance instance = (ObjectInstance) leftObj;
      String fieldName = ((Identifier) access.array).name;
      Object container = typeChecker.unwrap(
          vmEntry.getConstructorResolver().readField(instance, fieldName, ctx));
      Object indexValue = typeChecker.unwrap(ArrayHandler.evaluateIndex(this, access));
      if (indexValue instanceof Ranges.RangeSpec) {
        // obj.field[a to b]: slice a text or list field.
        Ranges.RangeSpec slice = (Ranges.RangeSpec) indexValue;
        long size = slice.size();
        if (container instanceof String) {
          String text = (String) container;
          StringBuilder out = new StringBuilder();
          for (long k = 0; k < size; k++) {
            long at = Values.toLongExact(slice.get(k));
            at = Ranges.wrapNegativeIndex(at, text.length());
            if (at < 0 || at >= text.length()) {
              throw new ProgramError("Index out of bounds: " + at + " for text of length " + text.length());
            }
            out.append(text.charAt((int) at));
          }
          return out.toString();
        }
        if (container instanceof List) {
          List<?> list = (List<?>) container;
          List<Object> picked = new ArrayList<Object>();
          for (long k = 0; k < size; k++) {
            long at = Values.toLongExact(slice.get(k));
            at = Ranges.wrapNegativeIndex(at, list.size());
            if (at < 0 || at >= list.size()) {
              throw new ProgramError("Index out of bounds: " + at + " for array of size " + list.size());
            }
            picked.add(list.get((int) at));
          }
          return picked;
        }
      }
      int index = exprHandler.toIntIndex(indexValue);
      if (container instanceof String) {
        String text = (String) container;
        index = (int) Ranges.wrapNegativeIndex(index, text.length());
        if (index < 0 || index >= text.length()) {
          throw new ProgramError("Index out of bounds: " + index + " for text of length " + text.length());
        }
        return String.valueOf(text.charAt(index));
      }
      if (container instanceof List) {
        List<?> list = (List<?>) container;
        index = (int) Ranges.wrapNegativeIndex(index, list.size());
        if (index < 0 || index >= list.size()) {
          throw new ProgramError("Index out of bounds: " + index + " for array of size " + list.size());
        }
        return list.get(index);
      }
      return arrayHandler.visitIndexAccess(access);
    }

    String accessorType = rightNode == null ? "null" : rightNode.getClass().getSimpleName();
    String targetType = leftObj == null ? "null" : leftObj.getClass().getSimpleName();
    throw new ProgramError(
        "Invalid property accessor type: " + accessorType + " on target of type " + targetType);
  }

  @Override
  public Object visit(BinaryOp node) {
    if (node == null) {
      throw new InternalError("visit(BinaryOp) called with null node");
    }

    try {
      return exprHandler.handleBinaryOp(node, getCurrentContext());
    } catch (EarlyFinException e) {
      throw e;
    } catch (ProgramError e) {
      throw e;
    } catch (Exception e) {
      throw new InternalError("Binary operation failed: " + node.op, e);
    }
  }

  @Override
  public Object visit(Unary node) {
    if (node == null) {
      throw new InternalError("visit(Unary) called with null node");
    }

    try {
      return exprHandler.handleUnaryOp(node, getCurrentContext());
    } catch (EarlyFinException e) {
      throw e;
    } catch (ProgramError e) {
      throw e;
    } catch (Exception e) {
      throw new InternalError("Unary operation failed: " + node.op, e);
    }
  }

  @Override
  public Object visit(TypeCast node) {
    if (node == null) {
      throw new InternalError("visit(TypeCast) called with null node");
    }

    try {
      return exprHandler.handleTypeCast(node, getCurrentContext());
    } catch (EarlyFinException e) {
      throw e;
    } catch (ProgramError e) {
      throw e;
    } catch (Exception e) {
      throw new InternalError("Type cast failed to " + node.targetType, e);
    }
  }

  @SuppressWarnings("unchecked")
  /** Receiver handed from the dot operator (obj.method()) to the method-call visitor. */
  private ObjectInstance pendingDotReceiver;

  @Override
  public Object visit(MethodCall node) {
    if (node == null) {
      throw new InternalError("visit(MethodCall) called with null node");
    }

    try {
      if (node.isSuperCall) {
        return handleSuperMethodCall(node);
      }

      ExecutionContext ctx = getCurrentContext();
      ObjectInstance dotReceiver = pendingDotReceiver;
      pendingDotReceiver = null;
      String callName = node.name;
      String callQualifiedName = node.qualifiedName;

      if (node.target != null && "__invoke".equals(callName)) {
        Object callee = typeChecker.unwrap(visit(node.target));
        List<Object> invokeArgs = evaluateMethodCallArguments(node);
        return invokeLambda(callee, invokeArgs, ctx, FUNCTION_VALUE_OWNER);
      }

      if (node.isSelfCall) {
        Integer requestedLevel = resolveSelfCallLevelValue(node, ctx);
        if (requestedLevel != null) {
          LambdaClosure targetClosure = resolveSelfCallClosure(ctx, requestedLevel.intValue());
          List<Object> evaluatedArgs = evaluateMethodCallArguments(node);
          return invokeLambda(targetClosure, evaluatedArgs, ctx, SELF_CALL_LAMBDA_OWNER);
        }
        if (ctx.currentLambdaClosure != null) {
          List<Object> evaluatedArgs = evaluateMethodCallArguments(node);
          return invokeLambda(ctx.currentLambdaClosure, evaluatedArgs, ctx, SELF_CALL_LAMBDA_OWNER);
        }
        if (ctx.currentMethodName != null && !ctx.currentMethodName.isEmpty()) {
          callName = ctx.currentMethodName;
          callQualifiedName = ctx.currentMethodName;
        } else {
          throw new ProgramError("'^~(...)' can only be used inside a method or lambda body.");
        }
      }

      if (ctx != null && callQualifiedName != null && callQualifiedName.contains(".")) {
        String[] parts = callQualifiedName.split("\\.");
        if (parts.length == 2) {
          String receiverName = parts[0];
          String methodName = parts[1];
          Object receiverValue = ctx.getVariable(receiverName);
          receiverValue = typeChecker.unwrap(receiverValue);
          if (literalRegistry.hasMethod(receiverValue, methodName)) {
            List<Object> evaluatedArgs = evaluateMethodCallArguments(node);
            return literalRegistry.handleMethod(receiverValue, methodName, evaluatedArgs, ctx);
          }
        }
      }

      if ("safe".equals(callName)
          && (callQualifiedName == null || "safe".equals(callQualifiedName))) {
        return executeSafeCommit(node, ctx);
      }

      List<Object> evaluatedArgs = evaluateMethodCallArgumentsAllowingSkips(node);

      GlobalFunctions globalRegistry = vmEntry.getGlobalRegistry();
      if (globalRegistry != null && globalRegistry.isGlobal(callName)) {
        DebugSystem.debug(
            "GLOBAL", "Executing global function: " + callName + " with args: " + evaluatedArgs);
        return globalRegistry.executeGlobal(callName, evaluatedArgs);
      }

      // obj.method(...): look the method up on the receiver object's type and run it with obj as `this`.
      ObjectInstance receiverInstance = null;
      Method method = null;
      if (dotReceiver != null && dotReceiver.type != null) {
        receiverInstance = dotReceiver;
        method = vmEntry.getConstructorResolver().findMethodInHierarchy(dotReceiver.type, callName, ctx);
      } else {
        receiverInstance = receiverObjectOf(callQualifiedName, ctx);
        if (receiverInstance != null) {
          String[] receiverParts = callQualifiedName.split("\\.");
          method = vmEntry.getConstructorResolver()
              .findMethodInHierarchy(receiverInstance.type, receiverParts[1], ctx);
        }
      }
      if (method == null) {
        method = resolveMethodForCall(node, ctx);
      }

      if (method == null && callQualifiedName != null && !callQualifiedName.contains(".")) {
        // name(...) where name is a local holding a lambda value: call the value.
        Object localValue = typeChecker.unwrap(ctx.getVariable(callName));
        if (localValue instanceof LambdaClosure) {
          return invokeLambda(localValue, evaluatedArgs, ctx, FUNCTION_VALUE_OWNER);
        }
      }
      if (method == null) {
        throw new ProgramError("Method not found: " + callName);
      }
      evaluatedArgs = fillSkippedArguments(method, evaluatedArgs, ctx);

      if (method.isUnsafe
          && !isUnsafeExecutionContext(ctx)
          && !ExecutionContext.isUnsafeCommitAllowed()) {
        throw new ProgramError(
            "Unsafe method '"
                + method.methodName
                + "' cannot be called in a safe context. Use safe("
                + callName
                + "(...)).");
      }

      boolean hasSingleSlot = method.returnSlots != null && method.returnSlots.size() == 1;
      if (node.slotNames.isEmpty() && hasSingleSlot) {
        node.isSingleSlotCall = true;
        node.slotNames.add(method.returnSlots.get(0).name);
      }

      if (method.isNative) {
        MethodCall evaluatedCall = new MethodCall();
        evaluatedCall.name = callName;
        evaluatedCall.runtimeArgs = new ArrayList<Object>();
        for (Object val : evaluatedArgs) {
          evaluatedCall.runtimeArgs.add(val);
        }
        evaluatedCall.slotNames = node.slotNames;
        evaluatedCall.qualifiedName = callQualifiedName;
        evaluatedCall.target = node.target;
        evaluatedCall.isSuperCall = node.isSuperCall;
        evaluatedCall.isSingleSlotCall = node.isSingleSlotCall;
        evaluatedCall.isSelfCall = node.isSelfCall;
        evaluatedCall.selfCallLevel = node.selfCallLevel;
        evaluatedCall.selfCallLevelConstantName = node.selfCallLevelConstantName;

        return vmEntry.handleNativeMethod(method, evaluatedCall);
      }

      boolean calledMethodHasSlots = method.returnSlots != null && !method.returnSlots.isEmpty();
      List<Object> activeMethodArgs = new ArrayList<Object>(evaluatedArgs);

      while (true) {
        Map<String, Object> methodLocals = new HashMap<String, Object>();
        Map<String, String> methodLocalTypes = new HashMap<String, String>();

        int argCount = activeMethodArgs.size();
        int paramCount = method.parameters != null ? method.parameters.size() : 0;

        for (int i = 0; i < paramCount; i++) {
          Decl param = method.parameters.get(i);
          Object argValue = null;

          if (i < argCount) {
            argValue = activeMethodArgs.get(i);
          } else {
            if (param.hasDefaultValue) {
              ExecutionContext defaultCtx =
                  new ExecutionContext(
                      ctx.objectInstance, new HashMap<String, Object>(), null, null, typeChecker);
              defaultCtx.currentMethodName = callName;
              pushContext(defaultCtx);
              try {
                argValue = visit(param.value);
              } finally {
                popContext();
              }
            } else {
              throw new ProgramError(
                  "Missing argument for parameter '"
                      + param.name
                      + "'. Expected "
                      + paramCount
                      + " arguments, got "
                      + argCount);
            }
          }

          // No type checking - parser/type checker already validated this

          argValue = argValue == null ? null : typeChecker.normalizeForDeclaredType(param.type, argValue);
          methodLocals.put(param.name, argValue);
          methodLocalTypes.put(param.name, param.type);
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

        ExecutionContext methodCtx =
            new ExecutionContext(
                ctx.objectInstance, methodLocals, slotValues, slotTypes, typeChecker);

        for (Map.Entry<String, String> entry : methodLocalTypes.entrySet()) {
          methodCtx.setVariableType(entry.getKey(), entry.getValue());
        }

        methodCtx.objectInstance = receiverInstance != null ? receiverInstance : ctx.objectInstance;

        if (method.ownerType != null) {
          methodCtx.currentClass = method.ownerType;
        } else if (method.associatedClass != null) {
          Type classType = findTypeByName(method.associatedClass);
          if (classType != null) {
            methodCtx.currentClass = classType;
          }
        }

        if (ctx.objectInstance != null
            && ctx.objectInstance.type != null
            && methodCtx.currentClass == null) {
          Type classType = findTypeByName(ctx.objectInstance.type.name);
          if (classType != null) {
            methodCtx.currentClass = classType;
          }
        }
        methodCtx.currentMethodName = callName;
        methodCtx.currentLambdaClosure = null;

        pushContext(methodCtx);
        Object methodResult = null;
        List<Object> nextTailArgs = null;

        try {
          if (method.body != null) {
            for (Stmt stmt : method.body) {
              visit(stmt);

              if (calledMethodHasSlots
                  && shouldReturnEarly(slotValues, methodCtx.slotsInCurrentPath)) {
                break;
              }
            }
          }
        } catch (TailCallSignal tailCallSignal) {
          if (tailCallSignal.methodName != null && tailCallSignal.methodName.equals(callName)) {
            nextTailArgs = tailCallSignal.arguments;
          } else {
            throw tailCallSignal;
          }
        } catch (EarlyFinException e) {
        } catch (ProgramError e) {
          throw e;
        } catch (Exception e) {
          throw new InternalError("Method call execution failed: " + callName, e);
        } finally {
          popContext();
        }

        if (nextTailArgs != null) {
          activeMethodArgs = nextTailArgs;
          continue;
        }

        if (node.slotNames != null && !node.slotNames.isEmpty()) {
          if (!(methodResult instanceof Map) && calledMethodHasSlots) {
            methodResult = slotValues;
          }

          if (methodResult instanceof Map) {
            Map<String, Object> map = (Map<String, Object>) methodResult;
            String requestedSlot = node.slotNames.get(0);

            if (!map.containsKey(requestedSlot) && method != null && method.returnSlots != null) {
              try {
                int index = Integer.parseInt(requestedSlot);
                if (index >= 0 && index < method.returnSlots.size()) {
                  requestedSlot = method.returnSlots.get(index).name;
                }
              } catch (NumberFormatException e) {
              }
            }

            if (map.containsKey(requestedSlot)) {
              return map.get(requestedSlot);
            }
            throw new ProgramError("Undefined method slot: " + requestedSlot);
          } else if (calledMethodHasSlots) {
            return slotValues;
          }
        }

        return methodResult != null ? methodResult : slotValues;
      }

    } catch (EarlyFinException e) {
      return null;
    } catch (ProgramError e) {
      throw e;
    } catch (Exception e) {
      throw new InternalError("Method call failed: " + node.name, e);
    }
  }

  private LambdaClosure resolveSelfCallClosure(ExecutionContext ctx, int level) {
    if (level < 0) {
      throw new ProgramError("Self-call level cannot be negative: " + level);
    }
    if (ctx.currentLambdaClosure == null) {
      throw new ProgramError("'^~" + level + "(...)' is only valid inside lambda bodies.");
    }

    LambdaClosure closure = ctx.currentLambdaClosure;
    for (int i = 0; i < level; i++) {
      closure = closure.parentClosure;
      if (closure == null) {
        throw new ProgramError(
            "Lambda self-call level '^~" + level + "(...)' is out of range for current nesting.");
      }
    }
    return closure;
  }

  private Integer resolveSelfCallLevelValue(MethodCall node, ExecutionContext ctx) {
    if (node == null) return null;
    if (node.selfCallLevel != null) return node.selfCallLevel;
    if (node.selfCallLevelConstantName == null) return null;

    String constantName = node.selfCallLevelConstantName;
    Object levelValue = ctx != null ? ctx.getVariable(constantName) : null;

    if (levelValue == null
        && ctx != null
        && ctx.getSlotValues() != null
        && ctx.getSlotValues().containsKey(constantName)) {
      levelValue = ctx.getSlotValues().get(constantName);
    }

    if (levelValue == null
        && ctx != null
        && ctx.objectInstance != null
        && ctx.objectInstance.type != null) {
      levelValue =
          vmEntry
              .getConstructorResolver()
              .getFieldFromHierarchy(ctx.objectInstance.type, constantName, ctx);
    }

    if (levelValue == null) {
      throw new ProgramError("Undefined self-call level constant: " + constantName);
    }

    Object unwrapped = typeChecker.unwrap(levelValue);
    long levelLong;
    try {
      if (unwrapped instanceof Numeric) {
        levelLong = ((Numeric) unwrapped).longValue();
      } else if (unwrapped instanceof Number) {
        if (unwrapped instanceof Double || unwrapped instanceof Float) {
          double numeric = ((Number) unwrapped).doubleValue();
          double fractional = Math.abs(numeric % 1.0d);
          if (fractional > SELF_CALL_LEVEL_FLOAT_EPSILON
              && Math.abs(fractional - 1.0d) > SELF_CALL_LEVEL_FLOAT_EPSILON) {
            throw new ProgramError(
                "Self-call level constant '" + constantName + "' must be an integer value");
          }
        }
        levelLong = ((Number) unwrapped).longValue();
      } else {
        throw new ProgramError(
            "Self-call level constant '"
                + constantName
                + "' must be int, got: "
                + typeChecker.getConcreteType(unwrapped));
      }
    } catch (ArithmeticException e) {
      throw new ProgramError(
          "Self-call level constant '" + constantName + "' must be an integer value");
    }

    if (levelLong < 0) {
      throw new ProgramError(
          "Self-call level constant '" + constantName + "' cannot be negative: " + levelLong);
    }

    if (levelLong > Integer.MAX_VALUE) {
      throw new ProgramError(
          "Self-call level constant '"
              + constantName
              + "' is out of supported range: "
              + levelLong);
    }

    return Integer.valueOf((int) levelLong);
  }

  @Override
  public Object visit(Array node) {
    if (node == null) {
      throw new InternalError("visit(Array) called with null node");
    }

    // Brackets always build a list and every element is one entry, so [a to b] is a list holding
    // one range (a one-row array). Use (a to b).collect() for the flat, lazy array.
    List<Object> result = new ArrayList<Object>();
    for (Expr element : node.elements) {
      Object evaluated = visit(element);
      result.add(evaluated);
    }
    return result;
  }

  @Override
  public Object visit(IndexAccess node) {
    return arrayHandler.visitIndexAccess(node);
  }

  @Override
  public Object visit(RangeIndex node) {
    return arrayHandler.visitRangeIndex(node);
  }

  @Override
  public Object visit(ChainedComparison node) {
    if (node == null) {
      throw new InternalError("visit(ChainedComparison) called with null node");
    }

    try {
      return exprHandler.handleChainedComparison(node, getCurrentContext());
    } catch (EarlyFinException e) {
      throw e;
    } catch (ProgramError e) {
      throw e;
    } catch (Exception e) {
      throw new InternalError("Chained comparison execution failed", e);
    }
  }

  @Override
  public Object visit(BooleanChain node) {
    if (node == null) {
      throw new InternalError("visit(BooleanChain) called with null node");
    }

    try {
      return exprHandler.handleBooleanChain(node, getCurrentContext());
    } catch (EarlyFinException e) {
      throw e;
    } catch (ProgramError e) {
      throw e;
    } catch (Exception e) {
      throw new InternalError("Boolean chain evaluation failed", e);
    }
  }

  @Override
  public Object visit(Lambda node) {
    return lambdaHandler.createLambdaClosure(node, getCurrentContext());
  }

  private List<Decl> inferLambdaParamsFromPlaceholders(Lambda lambda) {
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

  private void collectPlaceholderNames(Base node, LinkedHashSet<String> names) {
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

  @SuppressWarnings("unchecked")
  private Object handleSuperMethodCall(MethodCall node) {
    ExecutionContext ctx = getCurrentContext();

    if (ctx.objectInstance == null || ctx.objectInstance.type == null) {
      throw new ProgramError("Cannot call 'super." + node.name + "' outside of object context");
    }

    if (ctx.objectInstance.type.extendName == null) {
      throw new ProgramError("Cannot call 'super." + node.name + "' - no parent class");
    }

    try {
      ConstructorAccess resolver = vmEntry.getConstructorResolver();
      Type parentType = resolver.findParentType(ctx.objectInstance.type, ctx);

      if (parentType == null) {
        throw new ProgramError("Parent class not found for 'super." + node.name + "'");
      }

      Method method = resolver.findMethodInHierarchy(parentType, node.name, ctx);

      if (method == null) {
        throw new ProgramError("Method '" + node.name + "' not found in parent class");
      }

      if (method.isNative) {
        return vmEntry.handleNativeMethod(method, node);
      }

      Object result = vmEntry.evalMethodCall(node, ctx.objectInstance, ctx.locals(), method);

      if (node.slotNames != null && !node.slotNames.isEmpty()) {
        if (!(result instanceof Map)) {
          throw new ProgramError("Method did not return slots.");
        }

        Map<String, Object> map = (Map<String, Object>) result;
        String requestedSlot = node.slotNames.get(0);

        if (!map.containsKey(requestedSlot) && method != null && method.returnSlots != null) {
          try {
            int index = Integer.parseInt(requestedSlot);
            if (index >= 0 && index < method.returnSlots.size()) {
              requestedSlot = method.returnSlots.get(index).name;
            }
          } catch (NumberFormatException e) {
          }
        }

        if (map.containsKey(requestedSlot)) {
          return map.get(requestedSlot);
        }
        throw new ProgramError("Undefined method slot: " + requestedSlot);
      }

      return result;
    } catch (EarlyFinException e) {
      return null;
    } catch (ProgramError e) {
      throw e;
    } catch (Exception e) {
      throw new InternalError("Super method call failed: " + node.name, e);
    }
  }
}