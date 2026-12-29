package cod.compiler.parser;

import java.util.Set;

/** Read-only view of the native/global function names known to the runtime. */
public interface NativeFunctionCatalog {
    Set<String> getGlobalFunctionNames();
}
