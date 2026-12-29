// Factory.java
package cod.compiler.ast;


import cod.compiler.ast.node.*;
import cod.source.TokenType.Keyword;
import cod.source.Token;
import java.util.*;
import cod.value.Numeric;

public class Factory {

    public static Program createProgram() {
        return new Program();
    }

    public static ChainedComparison createChainedComparison(
            List<Expr> expressions, List<String> operators, Token firstToken) {
        return new ChainedComparison(expressions, operators);
    }

    public static Lambda createLambda(
            List<Decl> parameters, List<Decl> returnSlots, Stmt body, Token lambdaToken) {
        Lambda lambda = new Lambda();
        lambda.parameters = parameters != null ? parameters : new ArrayList<Decl>();
        lambda.returnSlots = returnSlots != null ? returnSlots : new ArrayList<Decl>();
        lambda.body = body;
        lambda.expressionBody = null;
        lambda.inferParameters = false;
        return lambda;
    }

    public static Lambda createLambda(List<Decl> parameters, Token lambdaToken) {
        Lambda lambda = new Lambda();
        lambda.parameters = parameters != null ? parameters : new ArrayList<Decl>();
        lambda.returnSlots = new ArrayList<Decl>();
        lambda.inferParameters = false;
        return lambda;
    }

    public static Unit createUnit(String name, Token unitToken) {
        Unit unit = new Unit();
        unit.name = name;
        unit.imports = new Use();
        unit.types = new ArrayList<Type>();
        unit.policies = new ArrayList<Policy>();
        unit.resolvedImports = new HashMap<String, Program>();
        unit.statements = new ArrayList<Stmt>();
        return unit;
    }

    public static Use createUseNode(List<String> imports, Token useToken) {
        Use useNode = new Use();
        useNode.imports = imports;
        return useNode;
    }

    public static Type createType(
            String name, Keyword visibility, String extendName, Token nameToken) {
        Type type = new Type();
        type.name = name;
        type.visibility = visibility;
        type.extendName = extendName;
        type.fields = new ArrayList<Decl>();
        type.methods = new ArrayList<Method>();
        type.statements = new ArrayList<Stmt>();
        type.constructors = new ArrayList<Constructor>();
        type.implementedPolicies = new ArrayList<String>();
        type.typeConstraintTypes = null;
        return type;
    }

    public static Type createTypeWithTypeConstraint(
            String name, Keyword visibility, List<String> typeConstraintTypes, Token nameToken) {
        Type type = new Type();
        type.name = name;
        type.visibility = visibility;
        type.extendName = null;
        type.fields = new ArrayList<Decl>();
        type.methods = new ArrayList<Method>();
        type.statements = new ArrayList<Stmt>();
        type.constructors = new ArrayList<Constructor>();
        type.implementedPolicies = new ArrayList<String>();
        type.typeConstraintTypes = typeConstraintTypes;
        return type;
    }

    public static Policy createPolicy(String name, Keyword visibility, Token nameToken) {
        Policy node = new Policy();
        node.name = name;
        node.visibility = visibility;
        node.methods = new ArrayList<PolicyMethod>();
        node.composedPolicies = new ArrayList<String>();
        return node;
    }

    public static PolicyMethod createPolicyMethod(String name, String returnType,
                                                  List<Decl> parameters, Token nameToken) {
        PolicyMethod method = new PolicyMethod();
        method.methodName = name;
        method.parameters = parameters != null ? parameters : new ArrayList<Decl>();
        method.returnSlots = new ArrayList<Decl>();
        method.returnTypeConstraint = null;
        if (returnType != null && !returnType.isEmpty()) {
            Decl returnSlot = Decl.slot("return", returnType);
            method.returnSlots.add(returnSlot);
        }
        return method;
    }

    public static PolicyMethod createPolicyMethod(String name, List<Decl> parameters, Token nameToken) {
        return createPolicyMethod(name, null, parameters, nameToken);
    }

    public static PolicyMethod createPolicyMethodWithTypeConstraint(
            String name, List<String> typeConstraintTypes, List<Decl> parameters, Token nameToken) {
        PolicyMethod method = new PolicyMethod();
        method.methodName = name;
        method.parameters = parameters != null ? parameters : new ArrayList<Decl>();
        method.returnSlots = new ArrayList<Decl>();
        method.returnTypeConstraint = typeConstraintTypes;
        Decl returnSlot = Decl.slot("return", "type");
        returnSlot.typeConstraintTypes = typeConstraintTypes;
        method.returnSlots.add(returnSlot);
        return method;
    }

    public static TypeConstraint createTypeConstraint(List<String> allowedTypes) {
        return new TypeConstraint(allowedTypes);
    }

    public static TypeConstraint createTypeConstraint(String singleType) {
        List<String> types = new ArrayList<String>();
        types.add(singleType);
        return new TypeConstraint(types);
    }

    // ========== DECL FACTORY METHODS ==========
    
    public static DeclStmt createDeclStmt(Decl declaration) {
        return new DeclStmt(declaration);
    }

    public static Decl createField(String name, String type, Expr value, Token nameToken) {
        Decl d = Decl.field(name, type, value);
        d.visibility = Keyword.SHARE;
        return d;
    }

    public static Decl createField(String name, String type, Token nameToken) {
        return createField(name, type, null, nameToken);
    }

    public static Decl createFieldWithTypeConstraint(String name, List<String> allowedTypes,
                                                      Expr value, Token nameToken) {
        Decl d = Decl.field(name, "type", value);
        d.typeConstraintTypes = allowedTypes;
        return d;
    }

    public static Decl createFieldWithTypeConstraint(String name, List<String> allowedTypes, Token nameToken) {
        return createFieldWithTypeConstraint(name, allowedTypes, null, nameToken);
    }

    public static Decl createVar(String name, Expr value, Token nameToken) {
        return Decl.var(name, value);
    }

    public static Decl createVarWithTypeConstraint(String name, List<String> allowedTypes,
                                                    Expr value, Token nameToken) {
        Decl d = Decl.var(name, "type", value);
        d.typeConstraintTypes = allowedTypes;
        return d;
    }

    public static Decl createPin(String name, Expr value, Token nameToken) {
        Decl d = Decl.var(name, value);
        d.immutable = true;
        d.mutable = false;
        d.typeInferred = (value != null);
        return d;
    }

    public static Decl createParam(String name, String type, Expr defaultValue, boolean typeInferred, Token nameToken) {
        Decl d = Decl.param(name, type, defaultValue, defaultValue != null);
        d.typeInferred = typeInferred;
        return d;
    }

    public static Decl createParamWithTypeConstraint(String name, List<String> allowedTypes,
                                                      Expr defaultValue, boolean typeInferred, Token nameToken) {
        Decl d = Decl.param(name, "type", defaultValue, defaultValue != null);
        d.typeConstraintTypes = allowedTypes;
        d.typeInferred = typeInferred;
        return d;
    }

    public static Decl createSlot(String name, String type, Token nameToken) {
        return Decl.slot(name, type);
    }

    public static Decl createSlotWithTypeConstraint(String name, List<String> allowedTypes, Token nameToken) {
        Decl d = Decl.slot(name, "type");
        d.typeConstraintTypes = allowedTypes;
        return d;
    }

    // ========== END DECL FACTORY METHODS ==========

    // ========== ASSIGNMENT FACTORY METHODS ==========
    
    public static Assign createAssignment(Expr target, Expr value, boolean isDeclaration, Token assignToken) {
        return new Assign(target, value, isDeclaration);
    }
    
    public static Assign createMultiAssignment(List<Expr> leftExprs, List<Expr> rightExprs, 
                                                boolean isDeclaration, Token assignToken) {
        return new Assign(leftExprs, rightExprs, isDeclaration);
    }

    // ========== END ASSIGNMENT FACTORY METHODS ==========

    public static ConstructorCall createConstructorCall(
            String className, List<Expr> arguments, Token nameToken) {
        ConstructorCall call = new ConstructorCall();
        call.className = className;
        call.arguments = arguments != null ? arguments : new ArrayList<Expr>();
        call.argNames = new ArrayList<String>();
        if (arguments != null) {
            for (int i = 0; i < arguments.size(); i++) {
                call.argNames.add(null);
            }
        }
        return call;
    }

    public static Constructor createConstructor(
            List<Decl> parameters, List<Stmt> body, Token thisToken) {
        Constructor cons = new Constructor();
        cons.parameters = parameters != null ? parameters : new ArrayList<Decl>();
        cons.body = body != null ? body : new ArrayList<Stmt>();
        return cons;
    }

    public static Method createMethod(
            String name, Keyword visibility, List<Decl> returnSlots, Token nameToken) {
        Method node = new Method();
        node.methodName = name;
        node.visibility = visibility;
        node.returnSlots = returnSlots != null ? returnSlots : new ArrayList<Decl>();
        node.parameters = new ArrayList<Decl>();
        node.body = new ArrayList<Stmt>();
        node.isNative = false;
        node.returnTypeConstraint = null;
        node.returnType = null;
        return node;
    }

    public static Method createMethodWithTypeConstraint(
            String name, Keyword visibility, List<String> typeConstraintTypes,
            List<Decl> returnSlots, Token nameToken) {
        Method node = new Method();
        node.methodName = name;
        node.visibility = visibility;
        node.returnSlots = returnSlots != null ? returnSlots : new ArrayList<Decl>();
        node.parameters = new ArrayList<Decl>();
        node.body = new ArrayList<Stmt>();
        node.isNative = false;
        node.returnTypeConstraint = typeConstraintTypes;
        node.returnType = "type";
        return node;
    }

    public static PropertyAccess createPropertyAccess(Expr left, Expr right, Token dotToken) {
        PropertyAccess node = new PropertyAccess();
        node.left = left;
        node.right = right;
        node.dotToken = dotToken;
        return node;
    }

    public static Expr createIdentifier(String name, Token token) {
        return new Identifier(name);
    }

    public static Expr createLiteral(int value, Token token) {
        return new Literal(value);
    }

    public static Expr createLiteral(long value, Token token) {
        return new Literal(value);
    }

    public static Expr createLiteral(Numeric value, Token token) {
        return new Literal(value);
    }

    public static Expr createLiteral(boolean value, Token token) {
        return new Literal(value);
    }

    public static Expr createLiteral(String value, Token token) {
        return new Literal(value);
    }

    public static Expr createLiteral(String value, boolean isInterpolated, Token token) {
        return new Literal(value, isInterpolated);
    }

    public static Expr createNoneLiteral(Token token) {
        return Literal.none();
    }

    public static Expr createThisExpr(String className, Token thisToken) {
        return (className != null) ? new This(className) : new This();
    }

    public static Expr createSuperExpr(Token superToken) {
        return new Super();
    }

    public static BinaryOp createBinaryOp(Expr left, String op, Expr right, Token opToken) {
        BinaryOp node = new BinaryOp();
        node.left = left;
        node.op = op;
        node.right = right;
        return node;
    }

    public static BooleanChain createBooleanChain(
            boolean isAll, List<Expr> expressions, Token keywordToken) {
        BooleanChain node = new BooleanChain();
        node.isAll = isAll;
        node.expressions = expressions != null ? expressions : new ArrayList<Expr>();
        return node;
    }

    public static Unary createUnaryOp(String op, Expr operand, Token opToken) {
        Unary node = new Unary();
        node.op = op;
        node.operand = operand;
        return node;
    }

    public static TypeCast createTypeCast(String targetType, Expr expression, Token lparenToken) {
        TypeCast node = new TypeCast();
        node.targetType = targetType;
        node.expression = expression;
        return node;
    }

    public static SlotAssignment createImplicitReturn(Expr returnExpr, Token returnToken) {
        SlotAssignment returnStmt = new SlotAssignment(returnToken);
        returnStmt.add(returnExpr);
        return returnStmt;
    }

    public static MethodCall createMethodCall(String name, String qualifiedName, Token nameToken) {
        MethodCall call = new MethodCall();
        call.name = name;
        call.qualifiedName = qualifiedName;
        call.exprArgs = new ArrayList<Expr>();
        call.runtimeArgs = new ArrayList<Object>();
        call.slotNames = new ArrayList<String>();
        call.argNames = new ArrayList<String>();
        call.isSuperCall = false;
        call.isGlobal = false;
        return call;
    }

    public static Array createArray(List<Expr> elements, Token lbracketToken) {
        Array array = new Array();
        array.elements = elements != null ? elements : new ArrayList<Expr>();
        return array;
    }

    public static Tuple createTuple(List<Expr> elements, Token lparenToken) {
        Tuple node = new Tuple();
        node.elements = elements != null ? elements : new ArrayList<Expr>();
        return node;
    }

    public static IndexAccess createIndexAccess(Expr array, List<Expr> indices, Token lbracketToken) {
        IndexAccess node = new IndexAccess();
        node.array = array;
        node.indices = indices;
        return node;
    }

    public static RangeIndex createRangeIndex(
            Expr step, Expr start, Expr end, Token byToken, Token toToken) {
        return new RangeIndex(step, start, end);
    }


    public static ExprIf createIfExpr(
            Expr condition, Expr thenExpr, Expr elseExpr, Token ifToken, Token elseToken) {
        ExprIf node = new ExprIf();
        node.condition = condition;
        node.thenExpr = thenExpr;
        node.elseExpr = elseExpr;
        return node;
    }

    public static StmtIf createIfStmt(Expr condition, Token ifToken) {
        StmtIf stmtIfNode = new StmtIf();
        stmtIfNode.condition = condition;
        stmtIfNode.thenBlock = new Block();
        stmtIfNode.elseBlock = new Block();
        return stmtIfNode;
    }

    public static For createFor(
            String iterator, RangeLiteral range, Token forToken, Token iteratorToken) {
        For forNode = new For();
        forNode.iterator = iterator;
        forNode.range = range;
        forNode.arraySource = null;
        forNode.body = new Block();
        forNode.iteratorMutable = false;
        forNode.iteratorToken = iteratorToken;
        if (range != null && range.step != null) {
            forNode.step = range.step;
            forNode.stepToken = range.stepToken;
        }
        return forNode;
    }

    public static For createFor(
            String iterator, Expr arraySource, Token forToken, Token iteratorToken) {
        For forNode = new For();
        forNode.iterator = iterator;
        forNode.range = null;
        forNode.arraySource = arraySource;
        forNode.body = new Block();
        forNode.iteratorMutable = false;
        forNode.iteratorToken = iteratorToken;
        return forNode;
    }

    public static RangeLiteral createRange(Expr step, Expr start, Expr end, Token byToken, Token toToken) {
        RangeLiteral range = new RangeLiteral(step, start, end);
        range.stepToken = byToken;
        range.toToken = toToken;
        return range;
    }

    public static Block createBlock(Token lbraceToken) {
        return new Block();
    }

    public static Block createBlock(List<Stmt> statements, Token lbraceToken, Token rbraceToken) {
        return new Block(statements);
    }

    public static Skip createSkipStmt(Token skipToken) {
        return new Skip();
    }

    public static Break createBreakStmt(Token breakToken) {
        return new Break();
    }

    public static SlotAccess createSlotAccess(
            List<Decl> variables, Lambda lambda, Token assignToken) {
        SlotAccess access = new SlotAccess();
        access.variables = variables != null ? variables : new ArrayList<Decl>();
        access.lambda = lambda;
        return access;
    }

    public static SlotAccess createSlotAccess(
            List<Decl> variables, MethodCall methodCall, Token assignToken) {
        SlotAccess access = new SlotAccess();
        access.variables = variables != null ? variables : new ArrayList<Decl>();
        access.methodCall = methodCall;
        return access;
    }

    public static SlotDeclaration createSlotDeclaration(List<Decl> slots, Token lbracketToken) {
        SlotDeclaration node = new SlotDeclaration();
        node.slots = slots != null ? slots : new ArrayList<Decl>();
        return node;
    }

    public static SlotAssignment createSlotAssignment(Token tildeArrowToken) {
        return new SlotAssignment(tildeArrowToken);
    }

    public static ExprStmt createExprStmt(Expr expr) {
        return new ExprStmt(expr);
    }

    public static Stmt toStmt(Expr expr) {
        if (expr == null) {
            return null;
        }
        return new ExprStmt(expr);
    }

    public static String getConstructorSignature(Constructor constructor) {
        if (constructor == null || constructor.parameters == null) {
            return "()";
        }
        StringBuilder sb = new StringBuilder("(");
        for (int i = 0; i < constructor.parameters.size(); i++) {
            if (i > 0) sb.append(", ");
            Decl p = constructor.parameters.get(i);
            sb.append(p.name).append(":").append(p.type);
            if (p.hasDefaultValue) {
                sb.append(" = default");
            }
        }
        sb.append(")");
        return sb.toString();
    }
}