package cod.compiler.ast.node;

import java.util.List;
import java.util.ArrayList;

public class Constructor extends Node {
    public List<Decl> parameters = new ArrayList<Decl>();
    public List<Stmt> body = new ArrayList<Stmt>();
}