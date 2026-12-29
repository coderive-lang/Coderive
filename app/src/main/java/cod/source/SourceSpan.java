package cod.source;

/**
 * Immutable location data. Replaces raw integers on Tokens and AST nodes.
 */
public final class SourceSpan {
    public final int line;
    public final int column;
    public final int position;

    public SourceSpan(int line, int column, int position) {
        this.line = line;
        this.column = column;
        this.position = position;
    }

    @Override
    public String toString() {
        return "line " + line + ", column " + column;
    }
}