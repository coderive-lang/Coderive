package cod.compiler.ast.node;

public class ExprIf extends Expr {
    public Expr condition;
    public Expr thenExpr;
    public Expr elseExpr;

    public ExprIf() {}
    
    public ExprIf(Expr condition, Expr thenExpr, Expr elseExpr) {
        this.condition = condition;
        this.thenExpr = thenExpr;
        this.elseExpr = elseExpr;
    }
}