// Assign.java
package cod.compiler.ast.node;

import cod.source.Token;
import java.util.ArrayList;
import java.util.List;

public class Assign extends Stmt {
    public Expr left;
    public Expr right;
    
    public List<Expr> leftExprs;
    public List<Expr> rightExprs;
    
    public boolean isDeclaration;
    public boolean isMulti;
    
    public List<String> explicitTypes;
    public List<Boolean> mutableFlags;
    
    public transient Token assignToken;
    public transient List<Token> leftTokens;
    
    public Assign(Expr left, Expr right, boolean isDeclaration) {
        this.left = left;
        this.right = right;
        this.isDeclaration = isDeclaration;
        this.isMulti = false;
        this.leftExprs = new ArrayList<Expr>();
        this.rightExprs = new ArrayList<Expr>();
        this.explicitTypes = new ArrayList<String>();
        this.mutableFlags = new ArrayList<Boolean>();
        this.leftTokens = new ArrayList<Token>();
    }
    
    // Added back the 3-argument constructor
    public Assign(List<Expr> leftExprs, List<Expr> rightExprs, boolean isDeclaration) {
        this.leftExprs = leftExprs != null ? leftExprs : new ArrayList<Expr>();
        this.rightExprs = rightExprs != null ? rightExprs : new ArrayList<Expr>();
        this.isDeclaration = isDeclaration;
        this.isMulti = true;
        this.assignToken = null;
        this.explicitTypes = new ArrayList<String>();
        this.mutableFlags = new ArrayList<Boolean>();
        this.leftTokens = new ArrayList<Token>();
    }
    
    public Assign(List<Expr> leftExprs, List<Expr> rightExprs, boolean isDeclaration, Token assignToken) {
        this.leftExprs = leftExprs != null ? leftExprs : new ArrayList<Expr>();
        this.rightExprs = rightExprs != null ? rightExprs : new ArrayList<Expr>();
        this.isDeclaration = isDeclaration;
        this.isMulti = true;
        this.assignToken = assignToken;
        this.explicitTypes = new ArrayList<String>();
        this.mutableFlags = new ArrayList<Boolean>();
        this.leftTokens = new ArrayList<Token>();
    }
    
    public boolean isSingle() { 
        return !isMulti; 
    }
    
    public boolean isMulti() {
        return isMulti;
    }
    
    public boolean hasMatchingCounts() { 
        return leftExprs.size() == rightExprs.size(); 
    }
}