package cod.compiler.ast.node;

import java.util.List;
import java.util.ArrayList;

public class MethodCall extends Expr {
    public String name;
    public String qualifiedName;
    public List<Expr> exprArgs;      
    public List<Object> runtimeArgs; 
    public List<String> slotNames;
    public List<String> argNames;
    public boolean isSuperCall;
    public boolean isGlobal;
    public Expr target;
    public boolean isSingleSlotCall;
    public boolean isSelfCall;
    public Integer selfCallLevel;
    public String selfCallLevelConstantName;

    public MethodCall() {
        this.exprArgs = new ArrayList<Expr>();
        this.runtimeArgs = new ArrayList<Object>();
        this.slotNames = new ArrayList<String>();
        this.argNames = new ArrayList<String>();
        this.isSuperCall = false;
        this.isGlobal = false;
        this.isSingleSlotCall = false;
        this.isSelfCall = false;
        this.selfCallLevel = null;
        this.selfCallLevelConstantName = null;
    }
}