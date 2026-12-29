package cod.compiler.ast.node;

import cod.source.Token;

public class RangeLiteral extends Expr {
    public Expr step;
    public Expr start;
    public Expr end;
    public transient Token stepToken;
    public transient Token toToken;
    public transient Token rangeToken;

    public RangeLiteral() {}

    public RangeLiteral(Expr step, Expr start, Expr end) {
        this.step = step;
        this.start = start;
        this.end = end;
    }
}