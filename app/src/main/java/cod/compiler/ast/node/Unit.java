package cod.compiler.ast.node;

import java.util.List;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;

public class Unit extends Node {
    public String name;
    /** True for a script: a file with no unit declaration, whose top-level statements run in order. */
    public boolean isScript = false;
    public Use imports;
    public List<Policy> policies = new ArrayList<Policy>();
    public List<Type> types = new ArrayList<Type>();
    public Map<String, Program> resolvedImports = new HashMap<String, Program>();
    public List<Stmt> statements = new ArrayList<Stmt>();
}