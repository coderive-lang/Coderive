package cod.runtime;

import cod.bytecode.Function;
import java.util.List;

/** Lets range formulas call back into the VM without depending on its executor class. */
public interface FunctionInvoker {
    Object invokeFunction(Function fn, List<Object> args, Object[] objRegs, long[] primRegs, int[] types);

    /** Calls a compiled lambda value with the frame it captured. */
    Object invokeClosure(cod.bytecode.Closure closure, List<Object> args);
}
