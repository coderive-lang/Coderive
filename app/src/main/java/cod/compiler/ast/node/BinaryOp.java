package cod.compiler.ast.node;

public class BinaryOp extends Expr {
    public Expr left;
    public String op;
    public Expr right;
    
    public BinaryOp() {}
    
    public BinaryOp(Expr left, String op, Expr right) {
        this.left = left;
        this.op = op;
        this.right = right;
    }
}