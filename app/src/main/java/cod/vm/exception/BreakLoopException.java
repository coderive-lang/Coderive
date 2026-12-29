// BreakLoopException.java
package cod.vm.exception;

@SuppressWarnings("serial")
public class BreakLoopException extends RuntimeException {
    private String targetIterator;
    private boolean breakAll = true;
    
    public BreakLoopException() {
        super("Break loop");
        this.breakAll = true;
        this.targetIterator = null;
    }
    
    public BreakLoopException(String targetIterator) {
        super("Break loop: " + targetIterator);
        this.targetIterator = targetIterator;
        this.breakAll = (targetIterator == null);
    }
    
    public String getTargetIterator() {
        return targetIterator;
    }
    
    /** True when a loop with this iterator is the one the break leaves (no target means the innermost loop). */
    public boolean endsLoop(String iterator) {
        return targetIterator == null || targetIterator.equals(iterator);
    }

    public boolean isBreakAll() {
        return breakAll;
    }
}