package cod.compiler;

import cod.compiler.ast.node.*;
import cod.error.ProgramError;

/** Rejects expressions that cannot be numeric, for range bounds and steps. */
final class NumericExprValidator {
    private NumericExprValidator() {}

    static void validate(Expr expr, String context) {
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
            validate(bin.left, context);
            validate(bin.right, context);
            return;
        }
        if (expr instanceof Unary) {
            Unary unary = (Unary) expr;
            if ("-".equals(unary.op) || "+".equals(unary.op)) {
                validate(unary.operand, context);
                return;
            }
        }
        if (expr instanceof TypeCast) {
            TypeCast cast = (TypeCast) expr;
            validate(cast.expression, context);
            return;
        }
        if (expr instanceof PropertyAccess) {
            PropertyAccess prop = (PropertyAccess) expr;
            validate(prop.left, context);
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
}
