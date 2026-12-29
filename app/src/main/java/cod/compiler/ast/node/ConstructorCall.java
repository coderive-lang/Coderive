package cod.compiler.ast.node;

import java.util.List;

public class ConstructorCall extends Expr {
    public String className;
    public List<Expr> arguments;
    public List<String> argNames;
}