// PolicyMethod.java
package cod.compiler.ast.node;

import java.util.ArrayList;
import java.util.List;

public class PolicyMethod extends Node {
    public String methodName;
    public List<Decl> parameters = new ArrayList<Decl>();
    public List<Decl> returnSlots = new ArrayList<Decl>();
    public boolean isViral = false;
    public List<String> returnTypeConstraint = null;
}