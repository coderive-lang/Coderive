package cod.compiler.ast.node;

import java.util.ArrayList;
import java.util.List;

public class SlotDeclaration extends Stmt {
    public List<Decl> slots = new ArrayList<Decl>();
}