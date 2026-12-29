// ExprStmt.java
package cod.compiler.ast.node;

public class ExprStmt extends Stmt {
    public Expr expr;
    
    public ExprStmt(Expr expr) {
        this.expr = expr;
    }
}