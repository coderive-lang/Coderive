// DeclStmt.java
package cod.compiler.ast.node;

/**
 * Wrapper node that turns a Decl into a Stmt.
 * Used when a declaration appears in a statement context.
 * Only VAR and FIELD declarations can be used as statements.
 */
public class DeclStmt extends Stmt {
    public final Decl declaration;
    
    public DeclStmt(Decl declaration) {
        if (declaration == null) {
            throw new IllegalArgumentException("Declaration cannot be null");
        }
        if (declaration.kind != Decl.Kind.VAR && declaration.kind != Decl.Kind.FIELD) {
            throw new IllegalArgumentException(
                "Cannot use " + declaration.kind + " as a statement. " +
                "Only VAR and FIELD declarations can be statements."
            );
        }
        this.declaration = declaration;
    }
}