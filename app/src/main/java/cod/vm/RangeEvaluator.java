package cod.vm;

import cod.runtime.Values;

import cod.vm.context.Evaluator;

import cod.runtime.Ranges;
import cod.runtime.Ranges.RangeSpec;
import cod.runtime.RangeFormula;
import cod.runtime.FunctionInvoker;
import cod.compiler.ast.node.RangeLiteral;
import cod.vm.context.ExecutionContext;
import cod.value.Numeric;
import java.util.*;

/** Range evaluation that needs the interpreter/executor; kept out of the lower-level Ranges model. */
public final class RangeEvaluator {
    private RangeEvaluator() {}

    
    public static Object evaluate(RangeSpec spec, long index, FunctionInvoker exec) {
        if (spec == null) throw new NullPointerException("spec cannot be null");
        if (exec == null) throw new NullPointerException("exec cannot be null");

        if (spec.mutations != null && spec.mutations.containsKey(Long.valueOf(index))) {
            return spec.mutations.get(Long.valueOf(index));
        }

        if (spec.formulas != null) {
            for (int i = spec.formulas.size() - 1; i >= 0; i--) {
                RangeFormula formula = spec.formulas.get(i);
                Object result = formula.evaluate(index, exec);
                if (result != null) {
                    return result;
                }
            }
        }

        return spec.get(index);
    }

    
    /**
     * Create a RangeSpec from AST RangeLiteral using Evaluator directly.
     */
    public static RangeSpec fromRangeLiteral(RangeLiteral literal,
                                            Evaluator interpreter,
                                            ExecutionContext ctx) {
        if (literal == null) throw new NullPointerException("literal cannot be null");
        if (interpreter == null) throw new NullPointerException("interpreter cannot be null");
        if (ctx == null) throw new NullPointerException("ctx cannot be null");
        
        Numeric start = Values.toNumeric(interpreter.visit(literal.start));
        Numeric end = Values.toNumeric(interpreter.visit(literal.end));
        Numeric step = literal.step != null ? 
            Values.toNumeric(interpreter.visit(literal.step)) : null;
        step = Ranges.resolveStep(start, end, step);
        
        return new RangeSpec(start, end, step);
    }
}
