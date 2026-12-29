package cod.compiler.ast.node;

import java.util.List;

public class ChainedComparison extends Expr {
    public List<Expr> expressions;
    public List<String> operators;  // Will have size = expressions.size() - 1
    
    public ChainedComparison(List<Expr> expressions, List<String> operators) {
        this.expressions = expressions;
        this.operators = operators;
    }
}