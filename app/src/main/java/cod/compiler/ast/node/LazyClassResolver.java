package cod.compiler.ast.node;

/** Resolves a class lazily from source; implemented by the parser. The resolver is passed as Object to keep the AST free of semantic-package imports. */
public interface LazyClassResolver {
    Type resolveClass(String className, Object importResolver);
}
