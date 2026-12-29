package cod.compiler.ast.node;


public class Program extends Node {
    public Unit unit;

    // Lazy parsing state
    private boolean lazyMode = false;
    private transient LazyClassResolver lazyParser = null;

    public boolean isLazyMode() {
        return lazyMode;
    }

    public void setLazyMode(boolean lazyMode) {
        this.lazyMode = lazyMode;
    }

    public LazyClassResolver getLazyParser() {
        return lazyParser;
    }

    public void setLazyParser(LazyClassResolver lazyParser) {
        this.lazyParser = lazyParser;
    }
}