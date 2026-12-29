package cod.compiler.ast.node;

import cod.source.SourceSpan;

public abstract class Node implements Base {
    public SourceSpan span = null;

    @Override
    public SourceSpan getSpan() { return span; }

    @Override
    public void setSpan(SourceSpan span) { this.span = span; }
}