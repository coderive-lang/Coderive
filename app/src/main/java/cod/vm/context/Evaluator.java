package cod.vm.context;

import cod.compiler.ast.node.Base;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * What handlers, registries and formulas need from the interpreter.
 * Implemented by Interpreter; lets them avoid depending on the interpreter class itself.
 */
public interface Evaluator {
    Object visit(Base node);
    void pushContext(ExecutionContext context);
    void popContext();
    ExecutionContext getCurrentContext();
    boolean shouldReturnEarly(Map<String, Object> slotValues, Set<String> slotsInCurrentPath);
    Object invokeLambda(Object callback, List<Object> arguments, ExecutionContext ctx, String ownerMethod);
}
