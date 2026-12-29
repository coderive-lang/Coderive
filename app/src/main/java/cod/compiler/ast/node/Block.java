package cod.compiler.ast.node;

import java.util.ArrayList;
import java.util.List;

public class Block extends Stmt {
    public List<Stmt> statements = new ArrayList<>();

    public Block() {}

    public Block(List<Stmt> statements) {
        this.statements = statements;
    }
    
}
