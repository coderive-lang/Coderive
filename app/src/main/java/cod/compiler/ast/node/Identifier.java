package cod.compiler.ast.node;

public class Identifier extends Expr {
    public final String name;
    
    public Identifier(String name) {
        this.name = name;
    }
}