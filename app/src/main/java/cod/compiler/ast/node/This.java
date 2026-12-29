package cod.compiler.ast.node;

public class This extends Expr {
    public final String className;
    
    public This() {
        this.className = null;
    }
    
    public This(String className) {
        this.className = className;
    }
}