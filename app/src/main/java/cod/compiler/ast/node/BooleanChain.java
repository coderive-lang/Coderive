package cod.compiler.ast.node;

import java.util.*;

public class BooleanChain extends Expr {
    public boolean isAll;
    public List<Expr> expressions;

    public BooleanChain() {
        this.expressions = new ArrayList<Expr>();
    }

}