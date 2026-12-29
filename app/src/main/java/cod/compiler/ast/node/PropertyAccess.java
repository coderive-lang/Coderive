package cod.compiler.ast.node;

import cod.source.Token;

public class PropertyAccess extends Expr {
    public Expr left;
    public Expr right;
    public transient Token dotToken;
    
    public PropertyAccess() {}
    
    public PropertyAccess(Expr left, Expr right, Token dotToken) {
        this.left = left;
        this.right = right;
        this.dotToken = dotToken;
    }
}