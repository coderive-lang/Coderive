package cod.umgr.codec;

import cod.compiler.ast.node.*;
import cod.source.TokenType;
import cod.source.SourceSpan;
import cod.value.Numeric;
import java.io.DataInput;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import static cod.umgr.codec.AstMarkers.*;

public final class AstDeserializer {
    private final DataInput in;
    private final int depth;

    public AstDeserializer(DataInput in, int depth) {
        this.in = in;
        this.depth = depth;
    }

    private void readSpan(Base n) throws IOException {
        int line = in.readInt();
        int col = in.readInt();
        if (line != -1) {
            n.setSpan(new SourceSpan(line, col, -1)); // position is unknown after deserialization
        }
    }

    public Base readNode() throws IOException {
        byte marker = in.readByte();
        switch (marker) {
            case MARKER_PROGRAM: return readProgram();
            case MARKER_UNIT: return readUnit();
            case MARKER_USE: return readUse();
            case MARKER_TYPE: return readType();
            case MARKER_DECL: return readDecl();
            case MARKER_DECL_STMT: return readDeclStmt();
            case MARKER_METHOD: return readMethod();
            case MARKER_CONSTRUCTOR: return readConstructor();
            case MARKER_CONSTRUCTOR_CALL: return readConstructorCall();
            case MARKER_POLICY: return readPolicy();
            case MARKER_POLICY_METHOD: return readPolicyMethod();
            case MARKER_BLOCK: return readBlock();
            case MARKER_EXPR_STMT: return readExprStmt();
            case MARKER_ASSIGN: return readAssign();
            case MARKER_STMT_IF: return readStmtIf();
            case MARKER_EXPR_IF: return readExprIf();
            case MARKER_FOR: return readFor();
            case MARKER_SKIP: return readSkip();
            case MARKER_BREAK: return readBreak();
            case MARKER_TUPLE: return readTuple();
            case MARKER_BINARY_OP: return readBinaryOp();
            case MARKER_UNARY: return readUnary();
            case MARKER_TYPE_CAST: return readTypeCast();
            case MARKER_METHOD_CALL: return readMethodCall();
            case MARKER_ARRAY: return readArray();
            case MARKER_INDEX_ACCESS: return readIndexAccess();
            case MARKER_RANGE_INDEX: return readRangeIndex();
            case MARKER_BOOLEAN_CHAIN: return readBooleanChain();
            case MARKER_CHAINED_COMPARISON: return readChainedComparison();
            case MARKER_PROPERTY_ACCESS: return readPropertyAccess();
            case MARKER_LITERAL: return readLiteral();
            case MARKER_IDENTIFIER: return readIdentifier();
            case MARKER_RANGE_LITERAL: return readRangeLiteral();
            case MARKER_TYPE_CONSTRAINT: return readTypeConstraint();
            case MARKER_SLOT_ACCESS: return readSlotAccess();
            case MARKER_SLOT_DECLARATION: return readSlotDeclaration();
            case MARKER_SLOT_ASSIGNMENT: return readSlotAssignment();
            case MARKER_LAMBDA: return readLambda();
            case MARKER_THIS: return readThis();
            case MARKER_SUPER: return readSuper();
            default:
                throw new IOException("Unknown AST marker: " + (marker & 0xFF));
        }
    }

    private Program readProgram() throws IOException { Program n = new Program(); n.unit = (Unit) AstCodec.readValue(in, depth); readSpan(n); return n; }
    private Unit readUnit() throws IOException { Unit n = new Unit(); n.name = (String) AstCodec.readValue(in, depth); n.imports = (Use) AstCodec.readValue(in, depth); n.policies = (List<Policy>) AstCodec.readValue(in, depth); n.types = (List<Type>) AstCodec.readValue(in, depth); n.resolvedImports = (Map<String, Program>) AstCodec.readValue(in, depth); n.statements = (List<Stmt>) AstCodec.readValue(in, depth); readSpan(n); return n; }
    private Use readUse() throws IOException { Use n = new Use(); n.imports = (List<String>) AstCodec.readValue(in, depth); readSpan(n); return n; }

    private Type readType() throws IOException {
        Type n = new Type();
        n.name = (String) AstCodec.readValue(in, depth);
        n.visibility = (TokenType.Keyword) AstCodec.readValue(in, depth);
        n.extendName = (String) AstCodec.readValue(in, depth);
        n.fields = (List<Decl>) AstCodec.readValue(in, depth);
        n.constructor = (Constructor) AstCodec.readValue(in, depth);
        n.methods = (List<Method>) AstCodec.readValue(in, depth);
        for (Method m : n.methods) m.ownerType = n;   // re-link: owner is not serialized
        n.statements = (List<Stmt>) AstCodec.readValue(in, depth);
        n.constructors = (List<Constructor>) AstCodec.readValue(in, depth);
        n.implementedPolicies = (List<String>) AstCodec.readValue(in, depth);
        n.cachedAncestorPolicies = (List<String>) AstCodec.readValue(in, depth);
        n.viralPoliciesValidated = (Boolean) AstCodec.readValue(in, depth);
        n.unitName = (String) AstCodec.readValue(in, depth);
        readSpan(n);
        return n;
    }

    private Decl readDecl() throws IOException {
        int kindOrdinal = in.readByte();
        Decl.Kind kind = Decl.Kind.values()[kindOrdinal];
        Decl n = new Decl();
        n.kind = kind;
        n.name = (String) AstCodec.readValue(in, depth);
        n.type = (String) AstCodec.readValue(in, depth);
        n.value = (Expr) AstCodec.readValue(in, depth);
        n.mutable = (Boolean) AstCodec.readValue(in, depth);
        n.immutable = (Boolean) AstCodec.readValue(in, depth);
        n.typeInferred = (Boolean) AstCodec.readValue(in, depth);
        n.typeConstraintTypes = (List<String>) AstCodec.readValue(in, depth);
        n.visibility = (TokenType.Keyword) AstCodec.readValue(in, depth);
        n.hasDefaultValue = (Boolean) AstCodec.readValue(in, depth);
        n.isLambdaParameter = (Boolean) AstCodec.readValue(in, depth);
        n.isTupleDestructuring = (Boolean) AstCodec.readValue(in, depth);
        n.tupleElements = (List<String>) AstCodec.readValue(in, depth);
        readSpan(n);
        return n;
    }

    private DeclStmt readDeclStmt() throws IOException { Decl declaration = (Decl) AstCodec.readValue(in, depth); DeclStmt n = new DeclStmt(declaration); readSpan(n); return n; }
    private Method readMethod() throws IOException { Method n = new Method(); n.methodName = (String) AstCodec.readValue(in, depth); n.associatedClass = (String) AstCodec.readValue(in, depth); n.visibility = (TokenType.Keyword) AstCodec.readValue(in, depth); n.returnSlots = (List<Decl>) AstCodec.readValue(in, depth); n.parameters = (List<Decl>) AstCodec.readValue(in, depth); n.body = (List<Stmt>) AstCodec.readValue(in, depth); n.isNative = (Boolean) AstCodec.readValue(in, depth); n.isPolicyMethod = (Boolean) AstCodec.readValue(in, depth); n.isUnsafe = (Boolean) AstCodec.readValue(in, depth); n.returnType = (String) AstCodec.readValue(in, depth); n.returnTypeConstraint = (List<String>) AstCodec.readValue(in, depth); readSpan(n); return n; }
    private Constructor readConstructor() throws IOException { Constructor n = new Constructor(); n.parameters = (List<Decl>) AstCodec.readValue(in, depth); n.body = (List<Stmt>) AstCodec.readValue(in, depth); readSpan(n); return n; }
    private ConstructorCall readConstructorCall() throws IOException { ConstructorCall n = new ConstructorCall(); n.className = (String) AstCodec.readValue(in, depth); n.arguments = (List<Expr>) AstCodec.readValue(in, depth); n.argNames = (List<String>) AstCodec.readValue(in, depth); readSpan(n); return n; }
    private Policy readPolicy() throws IOException { Policy n = new Policy(); n.name = (String) AstCodec.readValue(in, depth); n.visibility = (TokenType.Keyword) AstCodec.readValue(in, depth); n.methods = (List<PolicyMethod>) AstCodec.readValue(in, depth); n.sourceUnit = (String) AstCodec.readValue(in, depth); n.composedPolicies = (List<String>) AstCodec.readValue(in, depth); readSpan(n); return n; }
    private PolicyMethod readPolicyMethod() throws IOException { PolicyMethod n = new PolicyMethod(); n.methodName = (String) AstCodec.readValue(in, depth); n.parameters = (List<Decl>) AstCodec.readValue(in, depth); n.returnSlots = (List<Decl>) AstCodec.readValue(in, depth); n.isViral = (Boolean) AstCodec.readValue(in, depth); n.returnTypeConstraint = (List<String>) AstCodec.readValue(in, depth); readSpan(n); return n; }
    private Block readBlock() throws IOException { Block n = new Block(); n.statements = (List<Stmt>) AstCodec.readValue(in, depth); readSpan(n); return n; }
    private ExprStmt readExprStmt() throws IOException { Expr expr = (Expr) AstCodec.readValue(in, depth); ExprStmt n = new ExprStmt(expr); readSpan(n); return n; }

    private Assign readAssign() throws IOException {
        boolean isMulti = in.readBoolean();
        boolean isDeclaration = (Boolean) AstCodec.readValue(in, depth);
        Assign n;
        if (isMulti) {
            List<Expr> leftExprs = (List<Expr>) AstCodec.readValue(in, depth);
            List<Expr> rightExprs = (List<Expr>) AstCodec.readValue(in, depth);
            List<String> explicitTypes = (List<String>) AstCodec.readValue(in, depth);
            List<Boolean> mutableFlags = (List<Boolean>) AstCodec.readValue(in, depth);
            n = new Assign(leftExprs, rightExprs, isDeclaration);
            n.explicitTypes = explicitTypes;
            n.mutableFlags = mutableFlags;
        } else {
            Expr left = (Expr) AstCodec.readValue(in, depth);
            Expr right = (Expr) AstCodec.readValue(in, depth);
            n = new Assign(left, right, isDeclaration);
        }
        readSpan(n);
        return n;
    }

    private StmtIf readStmtIf() throws IOException { StmtIf n = new StmtIf(); n.condition = (Expr) AstCodec.readValue(in, depth); n.thenBlock = (Block) AstCodec.readValue(in, depth); n.elseBlock = (Block) AstCodec.readValue(in, depth); readSpan(n); return n; }
    private ExprIf readExprIf() throws IOException { ExprIf n = new ExprIf(); n.condition = (Expr) AstCodec.readValue(in, depth); n.thenExpr = (Expr) AstCodec.readValue(in, depth); n.elseExpr = (Expr) AstCodec.readValue(in, depth); readSpan(n); return n; }
    private For readFor() throws IOException { For n = new For(); n.iterator = (String) AstCodec.readValue(in, depth); n.range = (RangeLiteral) AstCodec.readValue(in, depth); n.arraySource = (Expr) AstCodec.readValue(in, depth); n.body = (Block) AstCodec.readValue(in, depth); n.step = (Expr) AstCodec.readValue(in, depth); n.iteratorMutable = (Boolean) AstCodec.readValue(in, depth); n.isMultiIterator = (Boolean) AstCodec.readValue(in, depth); readSpan(n); return n; }
    private Skip readSkip() throws IOException { Skip n = new Skip(); readSpan(n); return n; }
    private Break readBreak() throws IOException { Break n = new Break(); n.target = (String) AstCodec.readValue(in, depth); readSpan(n); return n; }
    private Tuple readTuple() throws IOException { Tuple n = new Tuple(); n.elements = (List<Expr>) AstCodec.readValue(in, depth); readSpan(n); return n; }

    private BinaryOp readBinaryOp() throws IOException {
        BinaryOp n = new BinaryOp();
        n.left = (Expr) AstCodec.readValue(in, depth);
        n.op = (String) AstCodec.readValue(in, depth);
        n.right = (Expr) AstCodec.readValue(in, depth);
        readSpan(n);
        return n;
    }

    private Unary readUnary() throws IOException { Unary n = new Unary(); n.op = (String) AstCodec.readValue(in, depth); n.operand = (Expr) AstCodec.readValue(in, depth); readSpan(n); return n; }
    private TypeCast readTypeCast() throws IOException { TypeCast n = new TypeCast(); n.targetType = (String) AstCodec.readValue(in, depth); n.expression = (Expr) AstCodec.readValue(in, depth); readSpan(n); return n; }

    private MethodCall readMethodCall() throws IOException {
        MethodCall n = new MethodCall();
        n.name = (String) AstCodec.readValue(in, depth);
        n.qualifiedName = (String) AstCodec.readValue(in, depth);
        n.exprArgs = (List<Expr>) AstCodec.readValue(in, depth);
        n.runtimeArgs = (List<Object>) AstCodec.readValue(in, depth);
        n.slotNames = (List<String>) AstCodec.readValue(in, depth);
        n.argNames = (List<String>) AstCodec.readValue(in, depth);
        n.isSuperCall = (Boolean) AstCodec.readValue(in, depth);
        n.isGlobal = (Boolean) AstCodec.readValue(in, depth);
        n.target = (Expr) AstCodec.readValue(in, depth);
        n.isSingleSlotCall = (Boolean) AstCodec.readValue(in, depth);
        n.isSelfCall = (Boolean) AstCodec.readValue(in, depth);
        n.selfCallLevel = (Integer) AstCodec.readValue(in, depth);
        n.selfCallLevelConstantName = (String) AstCodec.readValue(in, depth);
        readSpan(n);
        return n;
    }

    private Array readArray() throws IOException { Array n = new Array(); n.elements = (List<Expr>) AstCodec.readValue(in, depth); n.elementType = (String) AstCodec.readValue(in, depth); readSpan(n); return n; }
    private IndexAccess readIndexAccess() throws IOException { IndexAccess n = new IndexAccess(); n.array = (Expr) AstCodec.readValue(in, depth); n.indices = (List<Expr>) AstCodec.readValue(in, depth); readSpan(n); return n; }
    private RangeIndex readRangeIndex() throws IOException { Expr step = (Expr) AstCodec.readValue(in, depth); Expr start = (Expr) AstCodec.readValue(in, depth); Expr end = (Expr) AstCodec.readValue(in, depth); RangeIndex n = new RangeIndex(step, start, end); readSpan(n); return n; }
    private BooleanChain readBooleanChain() throws IOException { BooleanChain n = new BooleanChain(); n.isAll = (Boolean) AstCodec.readValue(in, depth); n.expressions = (List<Expr>) AstCodec.readValue(in, depth); readSpan(n); return n; }
    private ChainedComparison readChainedComparison() throws IOException { List<Expr> expressions = (List<Expr>) AstCodec.readValue(in, depth); List<String> operators = (List<String>) AstCodec.readValue(in, depth); ChainedComparison n = new ChainedComparison(expressions, operators); readSpan(n); return n; }
    private PropertyAccess readPropertyAccess() throws IOException { PropertyAccess n = new PropertyAccess(); n.left = (Expr) AstCodec.readValue(in, depth); n.right = (Expr) AstCodec.readValue(in, depth); readSpan(n); return n; }

    private Literal readLiteral() throws IOException {
        int kindOrdinal = in.readByte();
        boolean isInterpolated = in.readBoolean();
        Literal.Kind kind = Literal.Kind.values()[kindOrdinal];
        Literal n;
        switch (kind) {
            case INT: n = new Literal((Numeric) AstCodec.readValue(in, depth)); break;
            case FLOAT: n = new Literal((Numeric) AstCodec.readValue(in, depth)); break;
            case BOOL: n = new Literal(in.readBoolean()); break;
            case TEXT: n = new Literal(StringCodec.readString(in), isInterpolated); break;
            case NONE: n = Literal.none(); break;
            default: throw new IOException("Unknown literal kind");
        }
        readSpan(n);
        return n;
    }

    private Identifier readIdentifier() throws IOException { String name = (String) AstCodec.readValue(in, depth); Identifier n = new Identifier(name); readSpan(n); return n; }
    private RangeLiteral readRangeLiteral() throws IOException { RangeLiteral n = new RangeLiteral(); n.step = (Expr) AstCodec.readValue(in, depth); n.start = (Expr) AstCodec.readValue(in, depth); n.end = (Expr) AstCodec.readValue(in, depth); readSpan(n); return n; }
    private TypeConstraint readTypeConstraint() throws IOException { List<String> allowedTypes = (List<String>) AstCodec.readValue(in, depth); TypeConstraint n = new TypeConstraint(allowedTypes); readSpan(n); return n; }
    private SlotAccess readSlotAccess() throws IOException { SlotAccess n = new SlotAccess(); n.variables = (List<Decl>) AstCodec.readValue(in, depth); n.methodCall = (MethodCall) AstCodec.readValue(in, depth); n.lambda = (Lambda) AstCodec.readValue(in, depth); readSpan(n); return n; }
    private SlotDeclaration readSlotDeclaration() throws IOException { SlotDeclaration n = new SlotDeclaration(); n.slots = (List<Decl>) AstCodec.readValue(in, depth); readSpan(n); return n; }
    private SlotAssignment readSlotAssignment() throws IOException { SlotAssignment n = new SlotAssignment(null); n.slots = (List<Decl>) AstCodec.readValue(in, depth); n.values = (List<Expr>) AstCodec.readValue(in, depth); readSpan(n); return n; }
    private Lambda readLambda() throws IOException { Lambda n = new Lambda(); n.parameters = (List<Decl>) AstCodec.readValue(in, depth); n.returnSlots = (List<Decl>) AstCodec.readValue(in, depth); n.body = (Stmt) AstCodec.readValue(in, depth); n.expressionBody = (Expr) AstCodec.readValue(in, depth); n.inferParameters = (Boolean) AstCodec.readValue(in, depth); readSpan(n); return n; }
    private This readThis() throws IOException { String className = (String) AstCodec.readValue(in, depth); This n = (className != null && !className.isEmpty()) ? new This(className) : new This(); readSpan(n); return n; }
    private Super readSuper() throws IOException { Super n = new Super(); readSpan(n); return n; }
}