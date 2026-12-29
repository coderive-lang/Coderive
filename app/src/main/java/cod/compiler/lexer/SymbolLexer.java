package cod.compiler.lexer;

import cod.source.Token;
import cod.source.SourceSpan;

import cod.debug.DebugSystem;
import cod.source.TokenType.Symbol;
import java.util.*;

public class SymbolLexer {

    private static final String LOG_TAG = "SYMBOL";
    private final LexerSource source;
    
    private static final int _START = 0;
    private static final int MAX_STATE = 64;
    
    private static final int[][] TRANSITION = new int[MAX_STATE][128];
    private static final Symbol[] ACCEPT = new Symbol[MAX_STATE];
    private static final Symbol[] SINGLE_CHAR_SYMBOLS = new Symbol[128];
    
    static {
        for (int i = 0; i < MAX_STATE; i++) {
            Arrays.fill(TRANSITION[i], -1);
        }
        
        int nextState = 1;
        
        for (Symbol sym : Symbol.values()) {
            String text = sym.getText();
            int state = _START;
            
            for (int i = 0; i < text.length(); i++) {
                char c = text.charAt(i);
                if (c >= 128) continue;
                
                int next = TRANSITION[state][c];
                if (next == -1) {
                    next = nextState++;
                    if (next >= MAX_STATE) {
                        throw new IllegalStateException("Too many DFA states: " + next);
                    }
                    TRANSITION[state][c] = next;
                }
                state = next;
            }
            
            ACCEPT[state] = sym;
        }
        
        for (Symbol sym : Symbol.values()) {
            if (sym.isMultiChar()) continue;
            char c = sym.firstChar();
            if (c < 128) {
                SINGLE_CHAR_SYMBOLS[c] = sym;
            }
        }
    }

    public SymbolLexer(LexerSource source) { 
        this.source = source; 
    }

    public Token scan() {
        char[] input = source.getInputArray();
        int pos = source.getPosition();
        if (pos >= input.length) return null;
        
        char first = input[pos];
        if (first >= 128 || !CharClassifier.IS_SYMBOL_START[first]) return null;
        
        int startLine = source.getLine();
        int startCol = source.getColumn();
        int startPos = pos;
        int state = _START;
        int lastAcceptPos = -1;
        Symbol lastAcceptSymbol = null;
        
        if (LexerTrace.ENABLED) DebugSystem.trace(LOG_TAG, "Scanning symbol at pos " + pos + ": '" + first + "'");
        
        while (pos < input.length) {
            char c = input[pos];
            if (c >= 128) break;
            int nextState = TRANSITION[state][c];
            if (nextState == -1) break;
            state = nextState;
            pos++;
            if (ACCEPT[state] != null) { 
                lastAcceptPos = pos; 
                lastAcceptSymbol = ACCEPT[state]; 
            }
        }
        
        if (lastAcceptPos != -1) {
            int length = lastAcceptPos - startPos;
            if (LexerTrace.ENABLED) {
                DebugSystem.trace(LOG_TAG, "Read symbol: '" + new String(input, startPos, length)
                        + "' (" + lastAcceptSymbol + ") at line " + startLine + ", col " + startCol);
            }
            source.setPosition(lastAcceptPos);
            source.setColumn(startCol + length);
            SourceSpan span = new SourceSpan(startLine, startCol, startPos);
            return Token.createSymbol(input, startPos, length, span, lastAcceptSymbol);
        }
        
        if (first < 128 && SINGLE_CHAR_SYMBOLS[first] != null) {
            if (LexerTrace.ENABLED) DebugSystem.trace(LOG_TAG, "Read single char symbol: '" + first + "' (" + SINGLE_CHAR_SYMBOLS[first] + ")");
            source.setPosition(startPos + 1);
            source.setColumn(startCol + 1);
            SourceSpan span = new SourceSpan(startLine, startCol, startPos);
            return Token.createSymbol(input, startPos, 1, span, SINGLE_CHAR_SYMBOLS[first]);
        }
        
        if (LexerTrace.ENABLED) DebugSystem.trace(LOG_TAG, "Unknown symbol at pos " + startPos + ": '" + first + "'");
        return null;
    }
    
    public static Symbol getSymbolFromChar(char c) {
        if (c < 128) {
            return SINGLE_CHAR_SYMBOLS[c];
        }
        return null;
    }
    
    public boolean isAtTildeArrow() {
        char[] input = source.getInputArray();
        int pos = source.getPosition();
        return pos + 1 < input.length && 
               input[pos] == '~' && 
               input[pos + 1] == '>';
    }
    
    public boolean isAtStandaloneTilde() {
        char[] input = source.getInputArray();
        int pos = source.getPosition();
        if (pos >= input.length || input[pos] != '~') return false;
        if (pos + 1 < input.length && input[pos + 1] == '>') return false;
        return true;
    }
    
    public boolean isAtCaretTilde() {
        char[] input = source.getInputArray();
        int pos = source.getPosition();
        return pos + 1 < input.length && 
               input[pos] == '^' && 
               input[pos + 1] == '~';
    }
}