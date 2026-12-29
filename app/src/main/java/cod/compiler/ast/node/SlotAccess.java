package cod.compiler.ast.node;

import java.util.ArrayList;
import java.util.List;

public class SlotAccess extends Stmt {
    public List<Decl> variables = new ArrayList<Decl>();  // Changed from List<String> variableNames
    public MethodCall methodCall;
    public Lambda lambda;
}