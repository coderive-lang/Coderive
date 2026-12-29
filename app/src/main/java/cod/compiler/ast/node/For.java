package cod.compiler.ast.node;

import cod.source.Token;
import java.util.ArrayList;
import java.util.List;

public class For extends Stmt {
    public String iterator;
    public Token iteratorToken;
    public RangeLiteral range;
    public Expr arraySource;
    public Expr step;
    public Token stepToken;
    public Block body = new Block();
    public boolean iteratorMutable = false;
    public boolean isMultiIterator = false;
    public List<For> nestedLoops = new ArrayList<For>();

    public For() {}

    public For(String iterator, RangeLiteral range) {
        this.iterator = iterator;
        this.range = range;
    }
    
    public For(String iterator, Expr arraySource) {
        this.iterator = iterator;
        this.arraySource = arraySource;
    }
}