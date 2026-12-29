package cod.compiler.ast.node;

public class TypeCast extends Expr {
    public String targetType;
    public Expr expression;
}