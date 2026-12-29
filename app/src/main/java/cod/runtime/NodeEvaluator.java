package cod.runtime;

import cod.compiler.ast.node.Base;

/** Evaluates an AST node to a runtime value; implemented by the interpreter. */
public interface NodeEvaluator {
    Object evaluate(Base node);
}
