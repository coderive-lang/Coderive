package cod.compiler.ast.node;

import java.util.ArrayList;
import java.util.List;

public class IndexAccess extends Expr {
    public Expr array;
    /** Comma-separated entries between the brackets; size 1 is an ordinary single index. */
    public List<Expr> indices = new ArrayList<Expr>();

    /** The only index, or null when there are several. */
    public Expr singleIndex() {
        return indices.size() == 1 ? indices.get(0) : null;
    }
}