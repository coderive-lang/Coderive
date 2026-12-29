package cod.error;

import cod.source.Token;
import cod.source.SourceSpan;
import cod.debug.DebugSystem;

/**
 * Parser error that encapsulates both the error message and exact location.
 * 
 * DESIGN PHILOSOPHY:
 * - ParseError should be thrown DIRECTLY at the point where parsing fails
 * - The message should include all necessary context for debugging
 * - The location is included in the message via ErrorLogger
 * - DO NOT catch and re-throw ParseError just to add context
 * - Instead, add context directly to the error message before throwing
 * 
 * This ensures clean error flow without duplication of location information.
 * 
 * Format: ERROR<CODE> @[line: X, column: Y] message
 */

@SuppressWarnings("serial")
public class ParseError extends RuntimeException {

    private final int line;
    private final int column;
    private final Token token;
    
    public ParseError(String message, int line, int column) {
        super("ERROR" + message);
        this.line = line;
        this.column = column;
        this.token = null;
    }
    
    public ParseError(String message, Token token) {
        super("ERROR" + message);
        SourceSpan span = (token != null) ? token.span : null;
        this.line = (span != null) ? span.line : 1;
        this.column = (span != null) ? span.column : 1;
        this.token = token;
    }
    
    @Override
    public void printStackTrace() {
        if (DebugSystem.getLevel() != DebugSystem.Level.OFF && 
            DebugSystem.getLevel().getLevel() < DebugSystem.Level.INFO.getLevel()) {
            super.printStackTrace();
        } else {
            System.err.println(getMessage());
        }
    }
    
    public int getLine() { return line; }
    public int getColumn() { return column; }
    public Token getToken() { return token; }    
}