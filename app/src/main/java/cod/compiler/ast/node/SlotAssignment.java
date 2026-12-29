package cod.compiler.ast.node;

import cod.source.Token;
import java.util.ArrayList;
import java.util.List;

public class SlotAssignment extends Stmt {
    public List<Decl> slots;      
    public List<Expr> values;
    public transient Token token;
    
    public SlotAssignment(Token token) {
        this.token = token;
        this.slots = new ArrayList<Decl>();
        this.values = new ArrayList<Expr>();
    }
    
    public void add(String slotName, Expr value) {
        Decl d = Decl.slot(slotName, null);
        this.slots.add(d);
        this.values.add(value);
    }
    
    public void add(Expr value) {
        this.slots.add(null);
        this.values.add(value);
    }
    
    public boolean isMultiple() {
        return values.size() > 1;
    }
}