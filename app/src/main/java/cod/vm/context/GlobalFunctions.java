package cod.vm.context;

import cod.compiler.parser.NativeFunctionCatalog;
import java.util.List;

/** Global (native) function lookup used by the interpreter; implemented by the registry. */
public interface GlobalFunctions extends NativeFunctionCatalog {
    boolean isGlobal(String name);
    Object executeGlobal(String name, List<Object> args);
}
