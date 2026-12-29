package cod.compiler.parser.context;


import cod.source.Token;
import cod.source.TokenType;
import cod.source.TokenType.Keyword;
import cod.source.TokenType.Symbol;
import cod.error.ParseError;
import static cod.compiler.validation.ObjectValidator.is;
import static cod.compiler.validation.ObjectValidator.nil;

import java.util.List;
import java.util.Objects;

public final class ParserContext {
    private final List<Token> tokens;
    private int position;
    private transient Token currentTokenCache;
    private int unsafeDeclarationDepth = 0;

    public ParserContext(List<Token> tokens) {
        this.tokens = Objects.requireNonNull(tokens, "tokens cannot be null");
        this.position = 0;
        updateCurrentTokenCache();
    }

    private ParserContext(List<Token> tokens, int position, int unsafeDeclarationDepth) {
        this.tokens = tokens;
        this.position = position;
        this.unsafeDeclarationDepth = unsafeDeclarationDepth;
        updateCurrentTokenCache();
    }

    // match-where: each name here reads as its number literal (Long), or as the hidden variable
    // holding the found value (String) when the match runs as a loop. Nested matches add to the map.
    private final java.util.Map<String, Object> bindings = new java.util.HashMap<String, Object>();
    private int hiddenNames;

    /** Binds name to value, or unbinds it when value is null. Returns what it was bound to before. */
    public Object bindName(String name, Object value) {
        return value == null ? bindings.remove(name) : bindings.put(name, value);
    }

    /** What a match-where bound name to, or null. */
    public Object boundValue(String name) { return bindings.get(name); }

    /** A variable name no program can write. */
    public String hiddenName(String base) { return base + "$" + (++hiddenNames); }

    /** For the separate parser of a text interpolation: it sees the same match names. */
    public void inheritBindings(ParserContext outer) {
        bindings.putAll(outer.bindings);
        updateCurrentTokenCache();
    }

    private Token substitute(Token token) {
        if (bindings.isEmpty() || token.type != TokenType.ID) return token;
        Object value = bindings.get(token.getText());
        if (value == null) return token;
        String before = textAt(position - 1);
        if (".".equals(before)) return token; // obj.n is a field
        if ("match".equals(before) && "of".equals(textAt(position + 1))) return token; // inner match, same name
        if ("let".equals(before) || "fin".equals(before) || "for".equals(before) || isAssignment(textAt(position + 1))) {
            throw new cod.error.ParseError("match-where: '" + token.getText()
                    + "' is read-only inside its match", token.span.line, token.span.column);
        }
        char[] digits = String.valueOf(value).toCharArray();
        if (value instanceof String) return Token.createIdentifier(digits, 0, digits.length, token.span);
        return Token.createNumber(digits, 0, digits.length, false, token.span);
    }

    private static boolean isAssignment(String text) {
        return "=".equals(text) || "+=".equals(text) || "-=".equals(text)
                || "*=".equals(text) || "/=".equals(text);
    }

    private String textAt(int index) {
        return index >= 0 && index < tokens.size() ? tokens.get(index).getText() : null;
    }

    private void updateCurrentTokenCache() {
        if (position >= 0 && position < tokens.size()) {
            currentTokenCache = substitute(tokens.get(position));
        } else {
            currentTokenCache = null;
        }
    }

    private void advance() {
        if (position >= tokens.size()) return;
        position++;
        updateCurrentTokenCache();
    }

    public Token now() { return currentTokenCache; }

    public Token previous() {
        if (position > 0 && position - 1 < tokens.size()) {
            return tokens.get(position - 1);
        }
        return null;
    }

    public Token consume() {
        Token token = now();
        advance();
        return token;
    }

    public boolean consume(TokenType expected) {
        Token token = now();
        if (is(token, expected)) {
            advance();
            return true;
        }
        return false;
    }

    public Token expect(TokenType expected) throws ParseError {
        Token token = now();
        if (is(token, expected)) {
            advance();
            return token;
        }
        int line = (token != null && token.span != null) ? token.span.line : 1;
        int col = (token != null && token.span != null) ? token.span.column : 1;

        throw new ParseError(
            "Expected " + expected + ", got " + (nil(token) ? "EOF" : token.type)
                + (!nil(token) && token.getLength() > 0 ? " ('" + token.getText() + "')" : ""),
            line, col);
    }

    public Token expect(Symbol expected) throws ParseError {
        Token token = now();
        if (is(token, expected)) {
            advance();
            return token;
        }
        int line = (token != null && token.span != null) ? token.span.line : 1;
        int col = (token != null && token.span != null) ? token.span.column : 1;

        throw new ParseError(
            "Expected symbol '" + expected + "', got " + (nil(token) ? "EOF" : token.type)
                + (!nil(token) && token.getLength() > 0 ? " ('" + token.getText() + "')" : ""),
            line, col);
    }

    public Token expect(Keyword expected) throws ParseError {
        Token token = now();
        if (is(token, expected)) {
            advance();
            return token;
        }
        int line = (token != null && token.span != null) ? token.span.line : 1;
        int col = (token != null && token.span != null) ? token.span.column : 1;

        throw new ParseError(
            "Expected keyword '" + expected + "', got " + (nil(token) ? "EOF" : token.type)
                + (!nil(token) && token.getLength() > 0 ? " ('" + token.getText() + "')" : ""),
            line, col);
    }

    public Token next(int offset) {
        int targetPos = position + offset;
        return (targetPos >= 0 && targetPos < tokens.size()) ? tokens.get(targetPos) : null;
    }

    public Token next() { return next(1); }

    public int getPosition() { return position; }
    
    public int getLine() { return now() != null && now().span != null ? now().span.line : 1; }
    public int getColumn() { return now() != null && now().span != null ? now().span.column : 1; }
    
    public boolean hasMore() { return position < tokens.size(); }
    public boolean atEOF() { return !hasMore(); }
    public List<Token> getTokens() { return tokens; }

    public void reset() {
        this.position = 0;
        updateCurrentTokenCache();
    }

    public void resetTo(int position) {
        if (position < 0 || position > tokens.size()) {
            throw new IllegalArgumentException("Invalid position: " + position);
        }
        this.position = position;
        updateCurrentTokenCache();
    }

    public ParserContext snapshot() {
        return new ParserContext(this.tokens, this.position, this.unsafeDeclarationDepth);
    }

    public void restore(ParserContext snapshot) {
        this.position = snapshot.position;
        this.unsafeDeclarationDepth = snapshot.unsafeDeclarationDepth;
        updateCurrentTokenCache();
    }

    public void enterUnsafeDeclaration() { unsafeDeclarationDepth++; }
    public void exitUnsafeDeclaration() { if (unsafeDeclarationDepth > 0) unsafeDeclarationDepth--; }
    public boolean isInUnsafeDeclaration() { return unsafeDeclarationDepth > 0; }

    @Override
    public String toString() {
        Token current = now();
        return String.format("ParserContext[pos=%d, current=%s]", 
            position, current != null ? "'" + current.getText() + "'" : "EOF");
    }
}