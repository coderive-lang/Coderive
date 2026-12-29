package cod.umgr.codec;

import cod.compiler.ast.Visitor;
import cod.compiler.ast.node.*;
import java.io.DataOutput;
import java.io.IOException;
import static cod.umgr.codec.AstMarkers.*;

public final class AstSerializer extends Visitor<Void> {
    private final DataOutput out;
    private final int depth;

    public AstSerializer(DataOutput out, int depth) {
        this.out = out;
        this.depth = depth;
    }

    private void writeSpan(Base n) throws IOException {
        if (n != null && n.getSpan() != null) {
            out.writeInt(n.getSpan().line);
            out.writeInt(n.getSpan().column);
        } else {
            out.writeInt(-1);
            out.writeInt(-1);
        }
    }

    @Override public Void visit(Program n) { try { out.writeByte(MARKER_PROGRAM); AstCodec.writeValue(out, n.unit, depth); writeSpan(n); } catch(IOException e){throw new AstCodec.SerializationException(e);} return null; }
    @Override public Void visit(Unit n) { try { out.writeByte(MARKER_UNIT); AstCodec.writeValue(out, n.name, depth); AstCodec.writeValue(out, n.imports, depth); AstCodec.writeValue(out, n.policies, depth); AstCodec.writeValue(out, n.types, depth); AstCodec.writeValue(out, n.resolvedImports, depth); AstCodec.writeValue(out, n.statements, depth); writeSpan(n); } catch(IOException e){throw new AstCodec.SerializationException(e);} return null; }
    @Override public Void visit(Use n) { try { out.writeByte(MARKER_USE); AstCodec.writeValue(out, n.imports, depth); writeSpan(n); } catch(IOException e){throw new AstCodec.SerializationException(e);} return null; }

    @Override
    public Void visit(Type n) {
        try {
            out.writeByte(MARKER_TYPE);
            AstCodec.writeValue(out, n.name, depth);
            AstCodec.writeValue(out, n.visibility, depth);
            AstCodec.writeValue(out, n.extendName, depth);
            AstCodec.writeValue(out, n.fields, depth);
            AstCodec.writeValue(out, n.constructor, depth);
            AstCodec.writeValue(out, n.methods, depth);
            AstCodec.writeValue(out, n.statements, depth);
            AstCodec.writeValue(out, n.constructors, depth);
            AstCodec.writeValue(out, n.implementedPolicies, depth);
            AstCodec.writeValue(out, n.cachedAncestorPolicies, depth);
            AstCodec.writeValue(out, n.viralPoliciesValidated, depth);
            AstCodec.writeValue(out, n.unitName, depth);
            writeSpan(n);
        } catch(IOException e){throw new AstCodec.SerializationException(e);}
        return null;
    }

    @Override
    public Void visit(Decl n) {
        try {
            out.writeByte(MARKER_DECL);
            out.writeByte(n.kind.ordinal());
            AstCodec.writeValue(out, n.name, depth);
            AstCodec.writeValue(out, n.type, depth);
            AstCodec.writeValue(out, n.value, depth);
            AstCodec.writeValue(out, n.mutable, depth);
            AstCodec.writeValue(out, n.immutable, depth);
            AstCodec.writeValue(out, n.typeInferred, depth);
            AstCodec.writeValue(out, n.typeConstraintTypes, depth);
            AstCodec.writeValue(out, n.visibility, depth);
            AstCodec.writeValue(out, n.hasDefaultValue, depth);
            AstCodec.writeValue(out, n.isLambdaParameter, depth);
            AstCodec.writeValue(out, n.isTupleDestructuring, depth);
            AstCodec.writeValue(out, n.tupleElements, depth);
            writeSpan(n);
        } catch(IOException e){throw new AstCodec.SerializationException(e);}
        return null;
    }

    @Override public Void visit(DeclStmt n) { try { out.writeByte(MARKER_DECL_STMT); AstCodec.writeValue(out, n.declaration, depth); writeSpan(n); } catch(IOException e){throw new AstCodec.SerializationException(e);} return null; }
    @Override public Void visit(Method n) { try { out.writeByte(MARKER_METHOD); AstCodec.writeValue(out, n.methodName, depth); AstCodec.writeValue(out, n.associatedClass, depth); AstCodec.writeValue(out, n.visibility, depth); AstCodec.writeValue(out, n.returnSlots, depth); AstCodec.writeValue(out, n.parameters, depth); AstCodec.writeValue(out, n.body, depth); AstCodec.writeValue(out, n.isNative, depth); AstCodec.writeValue(out, n.isPolicyMethod, depth); AstCodec.writeValue(out, n.isUnsafe, depth); AstCodec.writeValue(out, n.returnType, depth); AstCodec.writeValue(out, n.returnTypeConstraint, depth); writeSpan(n); } catch(IOException e){throw new AstCodec.SerializationException(e);} return null; }
    @Override public Void visit(Constructor n) { try { out.writeByte(MARKER_CONSTRUCTOR); AstCodec.writeValue(out, n.parameters, depth); AstCodec.writeValue(out, n.body, depth); writeSpan(n); } catch(IOException e){throw new AstCodec.SerializationException(e);} return null; }
    @Override public Void visit(ConstructorCall n) { try { out.writeByte(MARKER_CONSTRUCTOR_CALL); AstCodec.writeValue(out, n.className, depth); AstCodec.writeValue(out, n.arguments, depth); AstCodec.writeValue(out, n.argNames, depth); writeSpan(n); } catch(IOException e){throw new AstCodec.SerializationException(e);} return null; }
    @Override public Void visit(Policy n) { try { out.writeByte(MARKER_POLICY); AstCodec.writeValue(out, n.name, depth); AstCodec.writeValue(out, n.visibility, depth); AstCodec.writeValue(out, n.methods, depth); AstCodec.writeValue(out, n.sourceUnit, depth); AstCodec.writeValue(out, n.composedPolicies, depth); writeSpan(n); } catch(IOException e){throw new AstCodec.SerializationException(e);} return null; }
    @Override public Void visit(PolicyMethod n) { try { out.writeByte(MARKER_POLICY_METHOD); AstCodec.writeValue(out, n.methodName, depth); AstCodec.writeValue(out, n.parameters, depth); AstCodec.writeValue(out, n.returnSlots, depth); AstCodec.writeValue(out, n.isViral, depth); AstCodec.writeValue(out, n.returnTypeConstraint, depth); writeSpan(n); } catch(IOException e){throw new AstCodec.SerializationException(e);} return null; }
    @Override public Void visit(Block n) { try { out.writeByte(MARKER_BLOCK); AstCodec.writeValue(out, n.statements, depth); writeSpan(n); } catch(IOException e){throw new AstCodec.SerializationException(e);} return null; }
    @Override public Void visit(ExprStmt n) { try { out.writeByte(MARKER_EXPR_STMT); AstCodec.writeValue(out, n.expr, depth); writeSpan(n); } catch(IOException e){throw new AstCodec.SerializationException(e);} return null; }

    @Override
    public Void visit(Assign n) {
        try {
            out.writeByte(MARKER_ASSIGN);
            out.writeBoolean(n.isMulti);
            AstCodec.writeValue(out, n.isDeclaration, depth);
            if (n.isMulti) {
                AstCodec.writeValue(out, n.leftExprs, depth);
                AstCodec.writeValue(out, n.rightExprs, depth);
                AstCodec.writeValue(out, n.explicitTypes, depth);
                AstCodec.writeValue(out, n.mutableFlags, depth);
            } else {
                AstCodec.writeValue(out, n.left, depth);
                AstCodec.writeValue(out, n.right, depth);
            }
            writeSpan(n);
        } catch(IOException e){throw new AstCodec.SerializationException(e);}
        return null;
    }

    @Override public Void visit(StmtIf n) { try { out.writeByte(MARKER_STMT_IF); AstCodec.writeValue(out, n.condition, depth); AstCodec.writeValue(out, n.thenBlock, depth); AstCodec.writeValue(out, n.elseBlock, depth); writeSpan(n); } catch(IOException e){throw new AstCodec.SerializationException(e);} return null; }
    @Override public Void visit(ExprIf n) { try { out.writeByte(MARKER_EXPR_IF); AstCodec.writeValue(out, n.condition, depth); AstCodec.writeValue(out, n.thenExpr, depth); AstCodec.writeValue(out, n.elseExpr, depth); writeSpan(n); } catch(IOException e){throw new AstCodec.SerializationException(e);} return null; }
    @Override public Void visit(For n) { try { out.writeByte(MARKER_FOR); AstCodec.writeValue(out, n.iterator, depth); AstCodec.writeValue(out, n.range, depth); AstCodec.writeValue(out, n.arraySource, depth); AstCodec.writeValue(out, n.body, depth); AstCodec.writeValue(out, n.step, depth); AstCodec.writeValue(out, n.iteratorMutable, depth); AstCodec.writeValue(out, n.isMultiIterator, depth); writeSpan(n); } catch(IOException e){throw new AstCodec.SerializationException(e);} return null; }
    @Override public Void visit(Skip n) { try { out.writeByte(MARKER_SKIP); writeSpan(n); } catch(IOException e){throw new AstCodec.SerializationException(e);} return null; }
    @Override public Void visit(Break n) { try { out.writeByte(MARKER_BREAK); AstCodec.writeValue(out, n.target, depth); writeSpan(n); } catch(IOException e){throw new AstCodec.SerializationException(e);} return null; }
    @Override public Void visit(Tuple n) { try { out.writeByte(MARKER_TUPLE); AstCodec.writeValue(out, n.elements, depth); writeSpan(n); } catch(IOException e){throw new AstCodec.SerializationException(e);} return null; }

    @Override
    public Void visit(BinaryOp n) {
        try {
            out.writeByte(MARKER_BINARY_OP);
            AstCodec.writeValue(out, n.left, depth);
            AstCodec.writeValue(out, n.op, depth);
            AstCodec.writeValue(out, n.right, depth);
            writeSpan(n);
        } catch(IOException e){throw new AstCodec.SerializationException(e);}
        return null;
    }

    @Override public Void visit(Unary n) { try { out.writeByte(MARKER_UNARY); AstCodec.writeValue(out, n.op, depth); AstCodec.writeValue(out, n.operand, depth); writeSpan(n); } catch(IOException e){throw new AstCodec.SerializationException(e);} return null; }
    @Override public Void visit(TypeCast n) { try { out.writeByte(MARKER_TYPE_CAST); AstCodec.writeValue(out, n.targetType, depth); AstCodec.writeValue(out, n.expression, depth); writeSpan(n); } catch(IOException e){throw new AstCodec.SerializationException(e);} return null; }

    @Override
    public Void visit(MethodCall n) {
        try {
            out.writeByte(MARKER_METHOD_CALL);
            AstCodec.writeValue(out, n.name, depth);
            AstCodec.writeValue(out, n.qualifiedName, depth);
            AstCodec.writeValue(out, n.exprArgs, depth);
            AstCodec.writeValue(out, n.runtimeArgs, depth);
            AstCodec.writeValue(out, n.slotNames, depth);
            AstCodec.writeValue(out, n.argNames, depth);
            AstCodec.writeValue(out, n.isSuperCall, depth);
            AstCodec.writeValue(out, n.isGlobal, depth);
            AstCodec.writeValue(out, n.target, depth);
            AstCodec.writeValue(out, n.isSingleSlotCall, depth);
            AstCodec.writeValue(out, n.isSelfCall, depth);
            AstCodec.writeValue(out, n.selfCallLevel, depth);
            AstCodec.writeValue(out, n.selfCallLevelConstantName, depth);
            writeSpan(n);
        } catch(IOException e){throw new AstCodec.SerializationException(e);}
        return null;
    }

    @Override public Void visit(Array n) { try { out.writeByte(MARKER_ARRAY); AstCodec.writeValue(out, n.elements, depth); AstCodec.writeValue(out, n.elementType, depth); writeSpan(n); } catch(IOException e){throw new AstCodec.SerializationException(e);} return null; }
    @Override public Void visit(IndexAccess n) { try { out.writeByte(MARKER_INDEX_ACCESS); AstCodec.writeValue(out, n.array, depth); AstCodec.writeValue(out, n.indices, depth); writeSpan(n); } catch(IOException e){throw new AstCodec.SerializationException(e);} return null; }
    @Override public Void visit(RangeIndex n) { try { out.writeByte(MARKER_RANGE_INDEX); AstCodec.writeValue(out, n.step, depth); AstCodec.writeValue(out, n.start, depth); AstCodec.writeValue(out, n.end, depth); writeSpan(n); } catch(IOException e){throw new AstCodec.SerializationException(e);} return null; }
    @Override public Void visit(BooleanChain n) { try { out.writeByte(MARKER_BOOLEAN_CHAIN); AstCodec.writeValue(out, n.isAll, depth); AstCodec.writeValue(out, n.expressions, depth); writeSpan(n); } catch(IOException e){throw new AstCodec.SerializationException(e);} return null; }
    @Override public Void visit(ChainedComparison n) { try { out.writeByte(MARKER_CHAINED_COMPARISON); AstCodec.writeValue(out, n.expressions, depth); AstCodec.writeValue(out, n.operators, depth); writeSpan(n); } catch(IOException e){throw new AstCodec.SerializationException(e);} return null; }
    @Override public Void visit(PropertyAccess n) { try { out.writeByte(MARKER_PROPERTY_ACCESS); AstCodec.writeValue(out, n.left, depth); AstCodec.writeValue(out, n.right, depth); writeSpan(n); } catch(IOException e){throw new AstCodec.SerializationException(e);} return null; }

    @Override
    public Void visit(Literal n) {
        try {
            out.writeByte(MARKER_LITERAL);
            out.writeByte(n.kind.ordinal());
            out.writeBoolean(n.isInterpolated);
            switch (n.kind) {
                case INT:
                case FLOAT:
                    AstCodec.writeValue(out, n.value, depth);
                    break;
                case BOOL:
                    out.writeBoolean((Boolean) n.value);
                    break;
                case TEXT:
                    StringCodec.writeString(out, (String) n.value);
                    break;
                case NONE:
                    break;
            }
            writeSpan(n);
        } catch(IOException e){throw new AstCodec.SerializationException(e);}
        return null;
    }

    @Override
    public Void visit(Identifier n) {
        try {
            out.writeByte(MARKER_IDENTIFIER);
            AstCodec.writeValue(out, n.name, depth);
            writeSpan(n);
        } catch(IOException e){throw new AstCodec.SerializationException(e);}
        return null;
    }

    @Override public Void visit(RangeLiteral n) { try { out.writeByte(MARKER_RANGE_LITERAL); AstCodec.writeValue(out, n.step, depth); AstCodec.writeValue(out, n.start, depth); AstCodec.writeValue(out, n.end, depth); writeSpan(n); } catch(IOException e){throw new AstCodec.SerializationException(e);} return null; }
    @Override public Void visit(TypeConstraint n) { try { out.writeByte(MARKER_TYPE_CONSTRAINT); AstCodec.writeValue(out, n.allowedTypes, depth); writeSpan(n); } catch(IOException e){throw new AstCodec.SerializationException(e);} return null; }
    @Override public Void visit(SlotAccess n) { try { out.writeByte(MARKER_SLOT_ACCESS); AstCodec.writeValue(out, n.variables, depth); AstCodec.writeValue(out, n.methodCall, depth); AstCodec.writeValue(out, n.lambda, depth); writeSpan(n); } catch(IOException e){throw new AstCodec.SerializationException(e);} return null; }
    @Override public Void visit(SlotDeclaration n) { try { out.writeByte(MARKER_SLOT_DECLARATION); AstCodec.writeValue(out, n.slots, depth); writeSpan(n); } catch(IOException e){throw new AstCodec.SerializationException(e);} return null; }
    @Override public Void visit(SlotAssignment n) { try { out.writeByte(MARKER_SLOT_ASSIGNMENT); AstCodec.writeValue(out, n.slots, depth); AstCodec.writeValue(out, n.values, depth); writeSpan(n); } catch(IOException e){throw new AstCodec.SerializationException(e);} return null; }
    @Override public Void visit(Lambda n) { try { out.writeByte(MARKER_LAMBDA); AstCodec.writeValue(out, n.parameters, depth); AstCodec.writeValue(out, n.returnSlots, depth); AstCodec.writeValue(out, n.body, depth); AstCodec.writeValue(out, n.expressionBody, depth); AstCodec.writeValue(out, n.inferParameters, depth); writeSpan(n); } catch(IOException e){throw new AstCodec.SerializationException(e);} return null; }
    @Override public Void visit(This n) { try { out.writeByte(MARKER_THIS); AstCodec.writeValue(out, n.className, depth); writeSpan(n); } catch(IOException e){throw new AstCodec.SerializationException(e);} return null; }
    @Override public Void visit(Super n) { try { out.writeByte(MARKER_SUPER); writeSpan(n); } catch(IOException e){throw new AstCodec.SerializationException(e);} return null; }
}