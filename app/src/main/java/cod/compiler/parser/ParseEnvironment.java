package cod.compiler.parser;

import cod.compiler.validation.ImportLookup;


/** What the parser needs from the surrounding runtime; implemented by the VM entry point. */
public interface ParseEnvironment {
    String getCurrentFilePath();
    ImportLookup getImportResolver();
    NativeFunctionCatalog getNativeFunctions();
}
