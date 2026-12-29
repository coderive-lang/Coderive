package cod.compiler.lexer;

import cod.source.Token;
import cod.source.SourceSpan;
import cod.source.TokenType;

import cod.source.TokenType.Symbol;
import cod.debug.DebugSystem;
import java.util.*;

public class MainLexer implements LexerSource {

    private static final String LOG_TAG = "MAIN_LEXER";

    /**
     * Compile-time switch for lexer trace logging. Trace messages are built with string
     * concatenation, so even a disabled logger pays for them on every token. When this is
     * false the guarded calls are removed by javac. Set to true to restore tracing.
     */
    static final boolean TRACE = false;

    private final CommentLexer commentLexer;
    private final NumberLexer numberLexer;
    private final IdentifierLexer identifierLexer;
    private final StringLexer stringLexer;
    private final SymbolLexer symbolLexer;
    private final WhitespaceLexer whitespaceLexer;

    private char[] input;
    private int position = 0;
    private int line = 1;
    private int column = 1;
    private final boolean isTemporary;
    
    private boolean skipWhitespace = true;
    private boolean skipComments = true;
    private boolean extractComments = false;
    private boolean extractWhitespace = false;
    
    private int tokensCreated = 0;
    private int tokensSkipped = 0;
    
    public MainLexer(String input) {
        this(input, false);
    }

    public MainLexer(String input, boolean isTemporary) {
        this(normalizeNewlines(input), isTemporary, true);
    }

    public MainLexer(char[] input, boolean isTemporary) {
        this(Arrays.copyOf(input, input.length), isTemporary, true);
    }

    /** Takes ownership of {@code owned}; callers must not retain or modify it. */
    private MainLexer(char[] owned, boolean isTemporary, boolean ownsInput) {
        this.isTemporary = isTemporary;
        this.input = owned;
        this.position = 0;
        this.line = 1;
        this.column = 1;

        this.commentLexer = new CommentLexer(this);
        this.numberLexer = new NumberLexer(this);
        this.identifierLexer = new IdentifierLexer(this);
        this.stringLexer = new StringLexer(this);
        this.symbolLexer = new SymbolLexer(this);
        this.whitespaceLexer = new WhitespaceLexer(this);
    }

    /**
     * Single-pass equivalent of replace("\r\n", "\n").replace("\r", "\n").toCharArray():
     * one array allocation, and no rewriting at all when the text has no '\r'.
     */
    private static char[] normalizeNewlines(String s) {
        char[] a = s.toCharArray();
        int n = a.length;
        int i = s.indexOf('\r');
        if (i < 0) return a;
        int w = i;
        for (; i < n; i++) {
            char c = a[i];
            if (c == '\r') {
                a[w++] = '\n';
                if (i + 1 < n && a[i + 1] == '\n') i++;
            } else {
                a[w++] = c;
            }
        }
        return w == n ? a : Arrays.copyOf(a, w);
    }

    public void setSkipWhitespace(boolean skip) { this.skipWhitespace = skip; }
    public void setSkipComments(boolean skip) { this.skipComments = skip; }
    public void setExtractComments(boolean extract) { this.extractComments = extract; }
    public void setExtractWhitespace(boolean extract) { this.extractWhitespace = extract; }
    
    public int getTokensCreated() { return tokensCreated; }
    public int getTokensSkipped() { return tokensSkipped; }
    
    public void resetStats() {
        tokensCreated = 0;
        tokensSkipped = 0;
    }

    public List<Token> tokenize() {
        if (TRACE) DebugSystem.trace(LOG_TAG, "Starting tokenization of " + input.length + " chars");
        List<Token> tokens = new ArrayList<Token>(Math.max(16, (input.length - position) / 5 + 16));
        tokensCreated = 0;
        tokensSkipped = 0;
        
        while (position < input.length) {
            Token token = scanNextToken();
            if (token != null) {
                tokens.add(token);
                tokensCreated++;
            } else {
                tokensSkipped++;
            }
        }
        
        if (!isTemporary) {
            tokens.add(createEOFToken());
            tokensCreated++;
        }
        
        return tokens;
    }
    
    private Token scanNextToken() {
        while (position < input.length) {
            char c = input[position];
            
            if (c < 128 && CharClassifier.IS_WHITESPACE[c]) {
                if (skipWhitespace) {
                    if (c == '\n') { line++; column = 1; }
                    else { column++; }
                    position++;
                    continue;
                } else if (extractWhitespace) {
                    whitespaceLexer.recordWhitespacePosition(position, line, column);
                    if (c == '\n') { line++; column = 1; }
                    else { column++; }
                    position++;
                    continue;
                } else {
                    return whitespaceLexer.scan();
                }
            }
            
            if (c == '/' && position + 1 < input.length) {
                char next = input[position + 1];
                if (next == '/' || next == '*') {
                    if (skipComments) {
                        skipComment();
                        continue;
                    } else if (extractComments) {
                        commentLexer.recordCommentPosition(position, line, column);
                        skipComment();
                        continue;
                    } else {
                        return commentLexer.scan();
                    }
                }
            }
            
            break;
        }
        
        if (position >= input.length) {
            return null;
        }
        
        char c = input[position];
        
        if (c < 128) {
            if (CharClassifier.IS_DIGIT[c]) {
                return numberLexer.scan();
            }
            if (c == '"') {
                return stringLexer.scan();
            }
            if (StringLexer.isMultilineTextStart(input, position)) {
                return stringLexer.scan();
            }
            if (CharClassifier.IS_ID_START[c]) {
                return identifierLexer.scan();
            }
            if (CharClassifier.IS_SYMBOL_START[c]) {
                Token token = symbolLexer.scan();
                if (token != null) {
                    return token;
                }
                return createInvalidToken();
            }
        }
        
        return createInvalidToken();
    }
    
    private void skipComment() {
        char[] arr = input;
        int pos = position;
        
        if (arr[pos] == '/' && pos + 1 < arr.length) {
            if (arr[pos + 1] == '/') {
                pos += 2;
                column += 2;
                while (pos < arr.length && arr[pos] != '\n') {
                    pos++;
                    column++;
                }
                position = pos;
            } else if (arr[pos + 1] == '*') {
                pos += 2;
                int depth = 1;
                int currentLine = line;
                int currentCol = column + 2;
                
                while (pos < arr.length - 1 && depth > 0) {
                    if (arr[pos] == '/' && arr[pos + 1] == '*') {
                        depth++;
                        pos += 2;
                        currentCol += 2;
                    } else if (arr[pos] == '*' && arr[pos + 1] == '/') {
                        depth--;
                        pos += 2;
                        currentCol += 2;
                    } else {
                        if (arr[pos] == '\n') {
                            currentLine++;
                            currentCol = 1;
                        } else {
                            currentCol++;
                        }
                        pos++;
                    }
                }
                
                if (depth == 0) {
                    position = pos;
                    line = currentLine;
                    column = currentCol;
                } else {
                    position = arr.length;
                }
            }
        }
    }
    
    public int peekNextTokenType() {
        int savedPos = position;
        int savedLine = line;
        int savedCol = column;
        
        try {
            while (position < input.length) {
                char c = input[position];
                if (c < 128 && CharClassifier.IS_WHITESPACE[c]) {
                    position++;
                    if (c == '\n') { line++; column = 1; }
                    else column++;
                    continue;
                }
                if (c == '/' && position + 1 < input.length) {
                    char next = input[position + 1];
                    if (next == '/' || next == '*') {
                        skipComment();
                        continue;
                    }
                }
                if (CharClassifier.IS_DIGIT[c]) return TokenType.INT_LIT.ordinal();
                if (CharClassifier.IS_ID_START[c]) return TokenType.ID.ordinal();
                if (c == '"' || c == '|') return TokenType.TEXT_LIT.ordinal();
                if (CharClassifier.IS_SYMBOL_START[c]) {
                    Symbol sym = SymbolLexer.getSymbolFromChar(c);
                    if (sym != null) {
                        return TokenType.SYMBOL.ordinal();
                    }
                    return TokenType.INVALID.ordinal();
                }
                return TokenType.INVALID.ordinal();
            }
            return TokenType.EOF.ordinal();
        } finally {
            position = savedPos;
            line = savedLine;
            column = savedCol;
        }
    }
    
    public boolean nextMatches(TokenType type) {
        return peekNextTokenType() == type.ordinal();
    }
    
    public void tokenizeInto(List<Token> reuseList) {
        reuseList.clear();
        boolean savedSkipWhitespace = skipWhitespace;
        boolean savedSkipComments = skipComments;
        
        skipWhitespace = false;
        skipComments = false;
        
        try {
            while (position < input.length) {
                Token token = scanNextToken();
                if (token != null) {
                    reuseList.add(token);
                }
            }
            if (!isTemporary) {
                reuseList.add(createEOFToken());
            }
        } finally {
            skipWhitespace = savedSkipWhitespace;
            skipComments = savedSkipComments;
        }
    }
    
    public void processTokens(TokenProcessor processor) {
        boolean savedSkipWhitespace = skipWhitespace;
        boolean savedSkipComments = skipComments;
        
        skipWhitespace = false;
        skipComments = false;
        
        try {
            while (position < input.length) {
                Token token = scanNextToken();
                if (token != null) {
                    processor.process(token);
                }
            }
            if (!isTemporary) {
                processor.process(createEOFToken());
            }
        } finally {
            skipWhitespace = savedSkipWhitespace;
            skipComments = savedSkipComments;
        }
    }
    
    public List<Token> getSignificantTokens() {
        boolean savedSkipWhitespace = skipWhitespace;
        boolean savedSkipComments = skipComments;
        
        skipWhitespace = true;
        skipComments = true;
        
        try {
            return tokenize();
        } finally {
            skipWhitespace = savedSkipWhitespace;
            skipComments = savedSkipComments;
        }
    }
    
    public interface TokenProcessor {
        void process(Token token);
    }

    private Token createEOFToken() {
        return Token.createEOF(new SourceSpan(line, column, position));
    }

    private Token createInvalidToken() {
        SourceSpan span = new SourceSpan(line, column, position);
        position++;
        column++;
        return new Token(TokenType.INVALID, input, position - 1, 1, span, null, null, null, null);
    }

    @Override public char[] getInputArray() { return input; }
    @Override public char[] getInput() { return input; }
    @Override public int getPosition() { return position; }
    @Override public void setPosition(int pos) { this.position = pos; }
    @Override public int getLine() { return line; }
    @Override public void setLine(int l) { this.line = l; }
    @Override public int getColumn() { return column; }
    @Override public void setColumn(int c) { this.column = c; }
    @Override public char peek() { return peek(0); }
    @Override public char peek(int offset) { return (position + offset >= input.length) ? '\0' : input[position + offset]; }
    @Override public char consume() {
        char c = input[position++];
        if (c == '\n') { line++; column = 1; }
        else { column++; }
        return c;
    }
    
    public void reset() {
        position = 0;
        line = 1;
        column = 1;
        tokensCreated = 0;
        tokensSkipped = 0;
    }
    
    public String getCurrentLine() {
        int start = position;
        while (start > 0 && input[start - 1] != '\n') start--;
        int end = position;
        while (end < input.length && input[end] != '\n') end++;
        return new String(input, start, end - start);
    }
    
    public SourceSpan getCurrentSpan() {
        return new SourceSpan(line, column, position);
    }
}