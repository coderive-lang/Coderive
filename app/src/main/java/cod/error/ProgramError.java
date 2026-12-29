package cod.error;

@SuppressWarnings("serial")
public class ProgramError extends RuntimeException {
    
    public ProgramError(String message) {
        super(message);
    }
    
    public ProgramError(String message, Throwable cause) {
        super(message, cause);
    }
    
    public ProgramError(String message, int line, int column) {
        super("ERROR @[line: " + line + ", column: " + column + "] " + message);
    }
    
    public ProgramError(String message, Throwable cause, int line, int column) {
        super("ERROR @[line: " + line + ", column: " + column + "] " + message, cause);
    }
}