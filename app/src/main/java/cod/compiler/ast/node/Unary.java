package cod.compiler.ast.node;

public class Unary extends Expr {
    public String op;  // "+" or "-"
    public Expr operand;
    
    public Unary() {}
    
    public Unary(String op, Expr operand) {
        this.op = op;
        this.operand = operand;
    }
}