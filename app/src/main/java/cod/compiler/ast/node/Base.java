package cod.compiler.ast.node;

import cod.source.SourceSpan;

public interface Base {
    SourceSpan getSpan();
    void setSpan(SourceSpan span);
}