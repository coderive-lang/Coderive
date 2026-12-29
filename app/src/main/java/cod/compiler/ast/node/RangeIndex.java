package cod.compiler.ast.node;

public class RangeIndex extends Expr {
    public Expr step;
    public Expr start;
    public Expr end;
    
    public RangeIndex(Expr step, Expr start, Expr end) {
        this.step = step;
        this.start = start;
        this.end = end;
    }
}