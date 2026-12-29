package cod.compiler.lexer;

import cod.source.Token;
import cod.source.SourceSpan;
import cod.source.TokenType;

import cod.error.LexError;
import cod.error.ErrorLogger;
import java.util.*;

public class StringLexer {

    private final LexerSource source;
    private final List<String> extractedStrings;
    private boolean extractionMode = false;
    
    private static final class UnicodeEscapeResult {
        private final String text;
        private final int consumedChars;
        private UnicodeEscapeResult(String text, int consumedChars) {
            this.text = text;
            this.consumedChars = consumedChars;
        }
    }

    public StringLexer(LexerSource source) {
        this.source = source;
        this.extractedStrings = new ArrayList<String>();
    }
    
    private boolean isHexDigit(char c) { return c < 128 && CharClassifier.IS_HEX[c]; }
    
    private int hexValue(char c) {
        if (c >= '0' && c <= '9') return c - '0';
        if (c >= 'a' && c <= 'f') return c - 'a' + 10;
        if (c >= 'A' && c <= 'F') return c - 'A' + 10;
        return -1;
    }
    
    private int readUnicodeUnit() {
        if (source.getPosition() + 4 > source.getInputArray().length) {
            throw new LexError("Syntax Error: Incomplete Unicode escape at line " + source.getLine());
        }
        int value = 0;
        for (int i = 0; i < 4; i++) {
            char digit = source.peek();
            if (!isHexDigit(digit)) {
                throw new LexError("Syntax Error: Invalid Unicode escape at line " + source.getLine());
            }
            source.consume();
            value = (value << 4) + hexValue(digit);
        }
        return value;
    }
    
    private UnicodeEscapeResult decodeUnicodeEscape() {
        int consumed = 4;
        int firstUnit = readUnicodeUnit();
        if (Character.isLowSurrogate((char)firstUnit)) {
            throw new LexError("Syntax Error: Unexpected low surrogate in Unicode escape at line " + source.getLine());
        }
        if (Character.isHighSurrogate((char)firstUnit)) {
            if (source.getPosition() + 5 >= source.getInputArray().length) {
                throw new LexError("Syntax Error: Missing low surrogate in Unicode escape at line " + source.getLine());
            }
            if (source.peek() != '\\' || source.peek(1) != 'u') {
                throw new LexError("Syntax Error: Expected low surrogate escape at line " + source.getLine());
            }
            source.consume();
            source.consume();
            consumed += 2;
            int secondUnit = readUnicodeUnit();
            consumed += 4;
            if (!Character.isLowSurrogate((char)secondUnit)) {
                throw new LexError("Syntax Error: Invalid low surrogate in Unicode escape at line " + source.getLine());
            }
            return new UnicodeEscapeResult(new String(new char[] {(char)firstUnit, (char)secondUnit}), consumed);
        }
        return new UnicodeEscapeResult(String.valueOf((char)firstUnit), consumed);
    }

    public Token scan() {
        char[] in = source.getInputArray();
        int p = source.getPosition();
        if (p < in.length) {
            char c = in[p];
            if (c == '"') {
                Token simple = scanSimpleText(in, p);
                return simple != null ? simple : readText();
            }
            if (isMultilineTextStart(in, p)) {
                return readMultilineText();
            }
        }
        return null;
    }

    /**
     * Fast path for the common case: a terminated "..." literal containing no escape and no
     * '{' interpolation. Produces exactly the token readText() would (same text, same span,
     * same line/column bookkeeping) without per-character interface calls, part tokens, or
     * StringBuilder work. Returns null, with the source untouched, for anything else
     * (escape, '{', unterminated), so the general path handles it.
     */
    private Token scanSimpleText(char[] in, int p) {
        int line = source.getLine();
        int col = source.getColumn() + 1; // opening quote
        int q = p + 1;
        int n = in.length;
        while (q < n) {
            char c = in[q];
            if (c == '"') {
                q++;
                int length = q - p;
                SourceSpan span = new SourceSpan(source.getLine(), source.getColumn(), p);
                source.setPosition(q);
                source.setLine(line);
                source.setColumn(col + 1); // closing quote
                char[] full = new char[length];
                System.arraycopy(in, p, full, 0, length);
                if (extractionMode) extractedStrings.add(new String(full));
                return Token.createTextLiteral(full, 0, length, span);
            }
            if (c == '\\' || c == '{') return null;
            if (c == '\n') { line++; col = 1; } else { col++; }
            q++;
        }
        return null;
    }

    private Token readText() {
        int startLine = source.getLine();
        int startCol = source.getColumn();
        int startPos = source.getPosition();
        int length = 0;
        List<Token> parts = new ArrayList<Token>();
        boolean isMultiline = source.peek() == '|' && source.peek(1) == '"';

        if (isMultiline) {
            source.consume(); source.consume(); length += 2;
        } else {
            source.consume(); length++;
        }
        
        int textStart = source.getPosition();
        int textLength = 0;
        
        while (source.getPosition() < source.getInputArray().length) {
            char c = source.peek();
            
            if (!isMultiline && c == '"') {
                source.consume(); length++; break;
            } else if (isMultiline && c == '"' && source.peek(1) == '|') {
                source.consume(); source.consume(); length += 2; break;
            }
            
            if (c == '\\') {
                if (textLength > 0) {
                    SourceSpan sp = new SourceSpan(startLine, startCol, startPos);
                    parts.add(Token.createTextLiteral(source.getInputArray(), textStart, textLength, sp));
                    textStart = source.getPosition(); textLength = 0;
                }
                source.consume(); length++;
                if (source.getPosition() >= source.getInputArray().length) {
                    throw new LexError("Syntax Error: Unterminated escape at line " + source.getLine());
                }
                char escaped = source.consume(); length++;
                String escapedStr;
                if (escaped == 'u') {
                    UnicodeEscapeResult res = decodeUnicodeEscape();
                    escapedStr = res.text; length += res.consumedChars;
                } else {
                    char actual;
                    switch (escaped) {
                        case 'n': actual = '\n'; break;
                        case 't': actual = '\t'; break;
                        case 'r': actual = '\r'; break;
                        case 'b': actual = '\b'; break;
                        case 'f': actual = '\f'; break;
                        case '\\': actual = '\\'; break;
                        case '"': actual = '"'; break;
                        case '{': actual = '{'; break;
                        case '}': actual = '}'; break;
                        default: throw ErrorLogger.unknownEscape(source.getLine(), source.getColumn() - 1, escaped);
                    }
                    escapedStr = String.valueOf(actual);
                }
                SourceSpan sp = new SourceSpan(source.getLine(), source.getColumn() - 1, startPos);
                char[] escChars = escapedStr.toCharArray();
                parts.add(Token.createTextLiteral(escChars, 0, escChars.length, sp));
                textStart = source.getPosition(); textLength = 0;
                continue;
            }
            
            if (c == '{' && !isMultiline) {
                if (textLength > 0) {
                    SourceSpan sp = new SourceSpan(startLine, startCol, startPos);
                    parts.add(Token.createTextLiteral(source.getInputArray(), textStart, textLength, sp));
                }
                int braceLine = source.getLine();
                int braceCol = source.getColumn();
                source.consume(); length++;
                int exprStart = source.getPosition();
                int exprLen = 0;
                int depth = 1;
                
                while (source.getPosition() < source.getInputArray().length && depth > 0) {
                    char ch = source.peek();
                    if (ch == '{') depth++; else if (ch == '}') depth--;
                    source.consume(); exprLen++;
                }
                
                SourceSpan sp = new SourceSpan(braceLine, braceCol, exprStart);
                parts.add(Token.createInterpolation(source.getInputArray(), exprStart, exprLen - 1, sp, null));
                textStart = source.getPosition(); textLength = 0;
                continue;
            }
            
            source.consume(); textLength++; length++;
        }
        
        if (textLength > 0) {
            SourceSpan sp = new SourceSpan(startLine, startCol, startPos);
            parts.add(Token.createTextLiteral(source.getInputArray(), textStart, textLength, sp));
        }
        
        StringBuilder fullText = new StringBuilder(isMultiline ? "|\"" : "\"");
        for (Token p : parts) fullText.append(p.getText());
        fullText.append(isMultiline ? "\"|" : "\"");
        if (extractionMode) extractedStrings.add(fullText.toString());
        
        boolean hasInterp = false;
        for (Token p : parts) if (p.type == TokenType.INTERPOL) { hasInterp = true; break; }
        
        SourceSpan fileSpan = new SourceSpan(startLine, startCol, startPos);
        if (!hasInterp) {
            char[] fullChars = fullText.toString().toCharArray();
            return Token.createTextLiteral(fullChars, 0, fullChars.length, fileSpan);
        }
        
        return new Token(TokenType.INTERPOL, source.getInputArray(), startPos, length, fileSpan, null, null, parts, null);
    }

    /**
     * True when `|"` at pos opens multiline text. A `|` glued to a value before it (as in
     * `"a"|"b"`, or `x|"`) is the alternatives operator instead.
     */
    public static boolean isMultilineTextStart(char[] in, int pos) {
        if (pos < 0 || pos + 1 >= in.length) return false;
        if (in[pos] != '|' || in[pos + 1] != '"') return false;
        if (pos == 0) return true;
        char prev = in[pos - 1];
        boolean valueEnd = prev == '"' || prev == ')' || prev == ']' || prev == '}'
            || prev == '_' || Character.isLetterOrDigit(prev);
        return !valueEnd;
    }

    private Token readMultilineText() {
        int startLine = source.getLine();
        int startCol = source.getColumn();
        int startPos = source.getPosition();
        int baseline = startCol;
        int length = 0;
        source.consume(); source.consume(); length += 2;
        
        while (source.getPosition() < source.getInputArray().length) {
            char after = source.peek();
            if (after == '\n') break;
            else if (after >= 128 || !CharClassifier.IS_WHITESPACE[after]) {
                throw new LexError("Syntax Error: Illegal multiline content start at " + startLine);
            }
            source.consume(); length++;
        }
        if (source.getPosition() < source.getInputArray().length && source.peek() == '\n') {
            source.consume(); 
            length++;
            // source.setLine() and source.setColumn() are handled by consume()
        }
        
        List<Token> interps = new ArrayList<Token>();
        StringBuilder currentLine = new StringBuilder();
        
        while (source.getPosition() < source.getInputArray().length) {
            char c = source.peek();
            
            if (c == '"' && source.peek(1) == '|') {
                if (currentLine.length() > 0) {
                    int skip = 0;
                    while (skip < currentLine.length() && skip < baseline - 1) {
                        char ch = currentLine.charAt(skip);
                        if (ch == ' ' || ch == '\t') skip++; else break;
                    }
                    if (skip < currentLine.length()) {
                        SourceSpan sp = new SourceSpan(startLine, startCol, startPos);
                        char[] chars = currentLine.substring(skip).toCharArray();
                        interps.add(Token.createTextLiteral(chars, 0, chars.length, sp));
                    }
                }
                source.consume(); source.consume(); length += 2;
                
                StringBuilder finalText = new StringBuilder("|\"");
                for (Token p : interps) finalText.append(p.getText());
                finalText.append("\"|");
                if (extractionMode) extractedStrings.add(finalText.toString());
                
                boolean hasInterp = false;
                for (Token p : interps) if (p.type == TokenType.INTERPOL) { hasInterp = true; break; }
                
                SourceSpan sp = new SourceSpan(startLine, startCol, startPos);
                if (!hasInterp && interps.size() == 1 && interps.get(0).type == TokenType.TEXT_LIT) {
                    return Token.createTextLiteral(source.getInputArray(), startPos, length, sp);
                }
                return new Token(TokenType.INTERPOL, source.getInputArray(), startPos, length, sp, null, null, interps, null);
            }
            
            if (c == '\n') {
                if (currentLine.length() > 0) {
                    int skip = 0;
                    while (skip < currentLine.length() && skip < baseline - 1) {
                        char ch = currentLine.charAt(skip);
                        if (ch == ' ' || ch == '\t') skip++; else break;
                    }
                    if (skip < currentLine.length()) {
                        SourceSpan sp = new SourceSpan(startLine, startCol, startPos);
                        char[] chars = currentLine.substring(skip).toCharArray();
                        interps.add(Token.createTextLiteral(chars, 0, chars.length, sp));
                    }
                }
                SourceSpan sp = new SourceSpan(source.getLine(), source.getColumn(), startPos);
                char[] nlChars = "\n".toCharArray();
                interps.add(Token.createTextLiteral(nlChars, 0, 1, sp));
                source.consume(); 
                length++; 
                // source.setLine() and source.setColumn() are handled by consume()
                currentLine.setLength(0);
                continue;
            }
            
            int currentCol = source.getColumn();
            if (currentCol < baseline && (c >= 128 || !CharClassifier.IS_WHITESPACE[c]) && c != '\\' && c != '{') {
                throw new LexError("Multiline violation at line " + source.getLine());
            }
            
            if (c == '\\') {
                source.consume(); length++;
                if (source.getPosition() >= source.getInputArray().length) throw new LexError("Unterminated escape");
                char esc = source.consume(); length++;
                if (esc == 'u') {
                    UnicodeEscapeResult res = decodeUnicodeEscape();
                    currentLine.append(res.text);
                    length += res.consumedChars;
                } else {
                    char act;
                    switch (esc) {
                        case 'n': act = '\n'; break;
                        case 't': act = '\t'; break;
                        case 'r': act = '\r'; break;
                        case 'b': act = '\b'; break;
                        case 'f': act = '\f'; break;
                        case '\\': act = '\\'; break;
                        case '"': act = '"'; break;
                        case '{': act = '{'; break;
                        case '}': act = '}'; break;
                        default: throw ErrorLogger.unknownEscape(source.getLine(), source.getColumn() - 1, esc);
                    }
                    currentLine.append(act);
                }
                continue;
            }
            
            if (c == '{') {
                if (currentLine.length() > 0) {
                    int skip = 0;
                    while (skip < currentLine.length() && skip < baseline - 1) {
                        char ch = currentLine.charAt(skip);
                        if (ch == ' ' || ch == '\t') skip++; else break;
                    }
                    if (skip < currentLine.length()) {
                        SourceSpan sp = new SourceSpan(startLine, startCol, startPos);
                        char[] chars = currentLine.substring(skip).toCharArray();
                        interps.add(Token.createTextLiteral(chars, 0, chars.length, sp));
                    }
                    currentLine.setLength(0);
                }
                int bLine = source.getLine();
                int bCol = source.getColumn();
                source.consume(); length++;
                int exprStart = source.getPosition();
                int exprLen = 0;
                int depth = 1;
                while (source.getPosition() < source.getInputArray().length && depth > 0) {
                    char ch = source.peek();
                    if (ch == '{') depth++; else if (ch == '}') depth--;
                    source.consume(); exprLen++;
                }
                SourceSpan sp = new SourceSpan(bLine, bCol, exprStart);
                interps.add(Token.createInterpolation(source.getInputArray(), exprStart, exprLen - 1, sp, null));
            } else {
                source.consume();
                currentLine.append(c);
                length++;
            }
        }
        throw new LexError("Unterminated multiline string");
    }

    public List<String> extractAllStrings() {
        extractionMode = true;
        extractedStrings.clear();
        int savedPos = source.getPosition();
        int savedLine = source.getLine();
        int savedCol = source.getColumn();
        
        source.setPosition(0);
        source.setLine(1);
        source.setColumn(1);
        
        while (source.getPosition() < source.getInputArray().length) {
            Token t = scan();
            if (t == null) source.consume();
        }
        
        source.setPosition(savedPos);
        source.setLine(savedLine);
        source.setColumn(savedCol);
        extractionMode = false;
        return new ArrayList<String>(extractedStrings);
    }
}