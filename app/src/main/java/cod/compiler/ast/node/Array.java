package cod.compiler.ast.node;

import java.util.ArrayList;
import java.util.List;

public class Array extends Expr {
    public List<Expr> elements = new ArrayList<>();
    public String elementType; // int: [], text: [], etc.
}