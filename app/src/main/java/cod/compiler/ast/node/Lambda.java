package cod.compiler.ast.node;

import java.util.List;
import java.util.ArrayList;

public class Lambda extends Expr {
    public List<Decl> parameters;
    public List<Decl> returnSlots;
    public Stmt body;
    public Expr expressionBody;
    public boolean inferParameters;
    
    public Lambda() {
        this.parameters = new ArrayList<Decl>();
        this.returnSlots = new ArrayList<Decl>();
        this.inferParameters = false;
    }
    
    public Lambda(List<Decl> parameters, List<Decl> returnSlots, Stmt body) {
        this.parameters = parameters != null ? parameters : new ArrayList<Decl>();
        this.returnSlots = returnSlots != null ? returnSlots : new ArrayList<Decl>();
        this.body = body;
        this.expressionBody = null;
        this.inferParameters = false;
    }
}