package cod.runtime;

import cod.error.ProgramError;

/**
 * Exception thrown for range-related errors.
 * Extends ProgramError for consistency with the rest of the VM.
 */
public class RangeException extends ProgramError {
    
    private static final long serialVersionUID = 1L;
    
    public RangeException(String message) {
        super(message);
    }
    
    public RangeException(String message, Throwable cause) {
        super(message, cause);
    }
    
    public RangeException(String message, int line, int column) {
        super(message, line, column);
    }
}