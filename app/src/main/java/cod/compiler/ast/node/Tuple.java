package cod.compiler.ast.node;

import java.util.List;

public class Tuple extends Expr {
    public List<Expr> elements;
    /** True for a bare comma list of ranges, `1 to 2, 1 to 3`, as opposed to a parenthesised tuple. */
    public boolean bareRanges;
}