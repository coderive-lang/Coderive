package cod.umgr;

/**
 * Build state - single source of truth for container and extension names.
 */
public enum BuildState {
    COMPILED_ONLY,
    AST_ONLY,
    FULL;
    
    public static final String CONTAINER_COMPILED = "project.codc";
    public static final String CONTAINER_AST = "project-ast.codc";
    public static final String EXT_COMPILED = ".codb";
    public static final String EXT_AST = ".ast";
    public static final String HOOK_ENTRY = "HOOK.toml";
    
    public boolean includeCompiled() {
        return this == COMPILED_ONLY || this == FULL;
    }
    
    public boolean includeAst() {
        return this == AST_ONLY || this == FULL;
    }
    
    /**
     * Resolve flags. Returns null if both are set (contradictory).
     * Kept for CLI callers that print a friendly message and return —
     * for programmatic callers prefer {@link #fromFlagsOrThrow}.
     */
    public static BuildState fromFlags(boolean full, boolean astOnly) {
        if (full && astOnly) return null;
        if (full) return FULL;
        if (astOnly) return AST_ONLY;
        return COMPILED_ONLY;
    }
    
    /**
     * Resolve flags. Throws on contradiction instead of returning null.
     */
    public static BuildState fromFlagsOrThrow(boolean full, boolean astOnly) {
        if (full && astOnly) {
            throw new IllegalArgumentException(
                "-f and -ast cannot be used together (full vs. AST-only are mutually exclusive)");
        }
        if (full) return FULL;
        if (astOnly) return AST_ONLY;
        return COMPILED_ONLY;
    }
}