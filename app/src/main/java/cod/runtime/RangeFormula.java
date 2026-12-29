package cod.runtime;

/**
 * Interface for range formulas evaluated lazily by the Executor.
 * This decouples Ranges from Executor internals.
 * Java 7 compatible.
 */
public interface RangeFormula {
    Object evaluate(long index, FunctionInvoker exec);
}