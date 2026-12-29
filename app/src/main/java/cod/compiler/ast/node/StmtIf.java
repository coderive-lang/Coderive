package cod.compiler.ast.node;

public class StmtIf extends Stmt {
    public Expr condition;
    public Block thenBlock = new Block();
    public Block elseBlock = new Block();

    public StmtIf() {}
    
    public StmtIf(Expr condition) {
        this.condition = condition;
    }
}