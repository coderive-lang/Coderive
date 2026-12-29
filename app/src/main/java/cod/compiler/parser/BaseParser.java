package cod.compiler.parser;

import cod.error.ParseError;
import cod.error.ErrorLogger;
import cod.source.Token;
import cod.source.TokenType;
import static cod.source.TokenType.*;
import cod.compiler.parser.context.*;
import cod.source.TokenType.Keyword;
import static cod.source.TokenType.Keyword.*;
import cod.source.TokenType.Symbol;
import static cod.source.TokenType.Symbol.*;
import cod.compiler.validation.ObjectValidator;
import cod.debug.DebugSystem;

import java.util.*;

public abstract class BaseParser {
  /**
   * Compile-time switch for parser trace logging. Trace messages are built with string
   * concatenation (including Token.getText(), which allocates), so even a disabled logger
   * pays for them on every token. When false, javac removes the guarded calls.
   */
  protected static final boolean TRACE = false;

  protected final ParserContext ctx;
  protected final List<Token> tokens;

  // Common Modifiers for Like Windows
  protected static final Object[] VISIBILITY = {SHARE, LOCAL};
  protected static final Object[] MODIFIERS = {SHARE, LOCAL, UNSAFE, NATIVE, POLICY};

  // ========== ITEM PARSER INTERFACE (Java 7 compatible) ==========
  protected interface ItemParser<T> {
    T parse() throws ParseError;
  }

  public BaseParser(ParserContext ctx) {
    this.ctx = ctx;
    this.tokens = ctx.getTokens();
    if (TRACE) DebugSystem.trace("BASE_PARSER", "Parser initialized with " + tokens.size() + " tokens");
  }

  // === LL(k) Window Matching ===

  /** Longest pattern window like(...) accepts (class headers need CLASS ID IS ID LBRACE). */
  private static final int MAX_LIKE_WINDOW = 5;

  protected boolean like(Object... patterns) {
    if (patterns.length > MAX_LIKE_WINDOW) {
      throw new IllegalArgumentException("LL(k) window size limit exceeded");
    }
    for (int i = 0; i < patterns.length; i++) {
      Token t = (i == 0) ? now() : next(i);
      Object pattern = patterns[i];
      if (pattern == null) continue;
      // Lookahead past the end of the token list (e.g. a temporary lexer with no EOF token)
      // simply cannot match; only the current token being null is an error.
      if (t == null && i > 0) return false;
      if (!matchSingle(t, pattern)) {
        if (TRACE) DebugSystem.trace("BASE_PARSER", "like(" + describe(patterns) + ") -> false at token " + i);
        return false;
      }
    }
    if (TRACE) DebugSystem.trace("BASE_PARSER", "like(" + describe(patterns) + ") -> true");
    return true;
  }

  private static String describe(Object[] patterns) {
    StringBuilder sb = new StringBuilder();
    for (int i = 0; i < patterns.length; i++) {
      if (patterns[i] != null) {
        if (i > 0) sb.append(' ');
        sb.append(patterns[i]);
      }
    }
    return sb.toString();
  }

  private boolean matchSingle(Token t, Object pattern) {
    if (t == null) {
      throw ErrorLogger.nullToken("matchSingle", getPosition());
    }
    if (pattern instanceof Symbol) return ObjectValidator.is(t, (Symbol) pattern);
    if (pattern instanceof Keyword) return ObjectValidator.is(t, (Keyword) pattern);
    if (pattern instanceof TokenType) return ObjectValidator.is(t, (TokenType) pattern);
    if (pattern instanceof Object[]) {
      for (Object p : (Object[]) pattern) {
        if (matchSingle(t, p)) return true;
      }
      return false;
    }
    return false;
  }

  // Fast token checks - THROW on null to find the source
  protected boolean is(Symbol... sb) { 
    Token t = now();
    if (t == null) {
      throw ErrorLogger.nullToken("is(Symbol)", getPosition());
    }
    boolean result = ObjectValidator.is(t, sb);
    if (TRACE) DebugSystem.trace("BASE_PARSER", "is(" + Arrays.toString(sb) + ") -> " + result + " at token '" + t.getText() + "'");
    return result;
  }
  
  protected boolean is(Keyword... kw) { 
    Token t = now();
    if (t == null) {
      throw ErrorLogger.nullToken("is(Keyword)", getPosition());
    }
    boolean result = ObjectValidator.is(t, kw);
    if (TRACE) DebugSystem.trace("BASE_PARSER", "is(" + Arrays.toString(kw) + ") -> " + result + " at token '" + t.getText() + "'");
    return result;
  }
  
  protected boolean is(TokenType... type) { 
    Token t = now();
    if (t == null) {
      throw ErrorLogger.nullToken("is(TokenType)", getPosition());
    }
    boolean result = ObjectValidator.is(t, type);
    if (TRACE) DebugSystem.trace("BASE_PARSER", "is(" + Arrays.toString(type) + ") -> " + result + " at token '" + t.getText() + "'");
    return result;
  }
  
  protected boolean is(Token tk, Symbol... sb) { 
    if (tk == null) {
      throw ErrorLogger.nullToken("is(Token, Symbol)", getLine(), getColumn());
    }
    return ObjectValidator.is(tk, sb); 
  }
  
  protected boolean is(Token tk, Keyword... kw) { 
    if (tk == null) {
      throw ErrorLogger.nullToken("is(Token, Keyword)", getLine(), getColumn());
    }
    return ObjectValidator.is(tk, kw); 
  }
  
  protected boolean is(Token tk, TokenType... type) { 
    if (tk == null) {
      throw ErrorLogger.nullToken("is(Token, TokenType)", getLine(), getColumn());
    }
    return ObjectValidator.is(tk, type); 
  }
  
  // Fixed-arity fast paths. Same results as the varargs versions above, but no array is
  // allocated per call and ObjectValidator's dedicated 1/2/3-argument checks are used.
  protected boolean is(Symbol a1) {
    Token t = now();
    if (t == null) {
      throw ErrorLogger.nullToken("is(Symbol)", getPosition());
    }
    return ObjectValidator.is(t, a1);
  }

  protected boolean is(Token tk, Symbol a1) {
    if (tk == null) {
      throw ErrorLogger.nullToken("is(Token, Symbol)", getLine(), getColumn());
    }
    return ObjectValidator.is(tk, a1);
  }

  protected boolean is(Symbol a1, Symbol a2) {
    Token t = now();
    if (t == null) {
      throw ErrorLogger.nullToken("is(Symbol)", getPosition());
    }
    return ObjectValidator.is(t, a1, a2);
  }

  protected boolean is(Token tk, Symbol a1, Symbol a2) {
    if (tk == null) {
      throw ErrorLogger.nullToken("is(Token, Symbol)", getLine(), getColumn());
    }
    return ObjectValidator.is(tk, a1, a2);
  }

  protected boolean is(Symbol a1, Symbol a2, Symbol a3) {
    Token t = now();
    if (t == null) {
      throw ErrorLogger.nullToken("is(Symbol)", getPosition());
    }
    return ObjectValidator.is(t, a1, a2, a3);
  }

  protected boolean is(Token tk, Symbol a1, Symbol a2, Symbol a3) {
    if (tk == null) {
      throw ErrorLogger.nullToken("is(Token, Symbol)", getLine(), getColumn());
    }
    return ObjectValidator.is(tk, a1, a2, a3);
  }

  protected boolean is(Keyword a1) {
    Token t = now();
    if (t == null) {
      throw ErrorLogger.nullToken("is(Keyword)", getPosition());
    }
    return ObjectValidator.is(t, a1);
  }

  protected boolean is(Token tk, Keyword a1) {
    if (tk == null) {
      throw ErrorLogger.nullToken("is(Token, Keyword)", getLine(), getColumn());
    }
    return ObjectValidator.is(tk, a1);
  }

  protected boolean is(Keyword a1, Keyword a2) {
    Token t = now();
    if (t == null) {
      throw ErrorLogger.nullToken("is(Keyword)", getPosition());
    }
    return ObjectValidator.is(t, a1, a2);
  }

  protected boolean is(Token tk, Keyword a1, Keyword a2) {
    if (tk == null) {
      throw ErrorLogger.nullToken("is(Token, Keyword)", getLine(), getColumn());
    }
    return ObjectValidator.is(tk, a1, a2);
  }

  protected boolean is(Keyword a1, Keyword a2, Keyword a3) {
    Token t = now();
    if (t == null) {
      throw ErrorLogger.nullToken("is(Keyword)", getPosition());
    }
    return ObjectValidator.is(t, a1, a2, a3);
  }

  protected boolean is(Token tk, Keyword a1, Keyword a2, Keyword a3) {
    if (tk == null) {
      throw ErrorLogger.nullToken("is(Token, Keyword)", getLine(), getColumn());
    }
    return ObjectValidator.is(tk, a1, a2, a3);
  }

  protected boolean is(TokenType a1) {
    Token t = now();
    if (t == null) {
      throw ErrorLogger.nullToken("is(TokenType)", getPosition());
    }
    return ObjectValidator.is(t, a1);
  }

  protected boolean is(Token tk, TokenType a1) {
    if (tk == null) {
      throw ErrorLogger.nullToken("is(Token, TokenType)", getLine(), getColumn());
    }
    return ObjectValidator.is(tk, a1);
  }

  protected boolean is(TokenType a1, TokenType a2) {
    Token t = now();
    if (t == null) {
      throw ErrorLogger.nullToken("is(TokenType)", getPosition());
    }
    return ObjectValidator.is(t, a1, a2);
  }

  protected boolean is(Token tk, TokenType a1, TokenType a2) {
    if (tk == null) {
      throw ErrorLogger.nullToken("is(Token, TokenType)", getLine(), getColumn());
    }
    return ObjectValidator.is(tk, a1, a2);
  }

  protected boolean is(TokenType a1, TokenType a2, TokenType a3) {
    Token t = now();
    if (t == null) {
      throw ErrorLogger.nullToken("is(TokenType)", getPosition());
    }
    return ObjectValidator.is(t, a1, a2, a3);
  }

  protected boolean is(Token tk, TokenType a1, TokenType a2, TokenType a3) {
    if (tk == null) {
      throw ErrorLogger.nullToken("is(Token, TokenType)", getLine(), getColumn());
    }
    return ObjectValidator.is(tk, a1, a2, a3);
  }

  protected boolean any(boolean... values) { return ObjectValidator.any(values); }
  protected boolean nil(Object... obj) { return ObjectValidator.nil(obj); }
  
  protected boolean matches(String expected) {
    Token t = now();
    if (t == null) {
      throw ErrorLogger.nullToken("matches(String)", getPosition());
    }
    boolean result = t.matches(expected);
    if (TRACE) DebugSystem.trace("BASE_PARSER", "matches(\"" + expected + "\") -> " + result);
    return result;
  }

  protected boolean matchesIgnoreCase(String expected) {
    Token t = now();
    if (t == null) {
      throw ErrorLogger.nullToken("matchesIgnoreCase(String)", getPosition());
    }
    boolean result = t.matchesIgnoreCase(expected);
    if (TRACE) DebugSystem.trace("BASE_PARSER", "matchesIgnoreCase(\"" + expected + "\") -> " + result);
    return result;
  }

  protected String getText() {
    Token t = now();
    if (t == null) {
      throw ErrorLogger.nullToken("getText()", getPosition());
    }
    return t.getText();
  }

  protected Token expect(TokenType expectedType) { 
    if (TRACE) DebugSystem.trace("BASE_PARSER", "expect(" + expectedType + ") at position " + getPosition());
    return ctx.expect(expectedType); 
  }
  
  protected Token expect(Symbol expectedSymbol) { 
    if (TRACE) DebugSystem.trace("BASE_PARSER", "expect(" + expectedSymbol + ") at position " + getPosition());
    return ctx.expect(expectedSymbol); 
  }
  
  protected Token expect(Keyword expectedKeyword) { 
    if (TRACE) DebugSystem.trace("BASE_PARSER", "expect(" + expectedKeyword + ") at position " + getPosition());
    return ctx.expect(expectedKeyword); 
  }

  protected BaseParser createIsolatedParser(ParserContext isolatedCtx) {
    return new BaseParser(isolatedCtx) {};
  }

  protected boolean isClassStartWithoutModifier() {
    if (TRACE) DebugSystem.trace("BASE_PARSER", "isClassStartWithoutModifier() called at position " + getPosition());
    Token current = now();
    if (current == null) {
      throw ErrorLogger.nullToken("isClassStartWithoutModifier", getPosition());
    }
    
    // Must start with CLASS keyword
    if (!is(current, CLASS)) return false;
    
    // After CLASS, expect an identifier (class name)
    Token nextToken = next();
    if (nextToken == null) return false;
    if (!is(nextToken, ID)) return false;
    // Class names must start with uppercase
    if (nextToken.getLength() == 0 || !Character.isUpperCase(nextToken.firstChar())) return false;
    
    // Check for class body patterns: class Name { or class Name is Parent { or class Name with Policy {
    if (like(CLASS, ID, LBRACE)) return true;
    if (like(CLASS, ID, IS, ID, LBRACE)) return true;
    if (like(CLASS, ID, WITH, ID, LBRACE)) return true;
    
    return false;
  }

  protected boolean isClassStart() {
    if (TRACE) DebugSystem.trace("BASE_PARSER", "isClassStart() called at position " + getPosition());
    // Check for modifiers before CLASS
    if (is(SHARE, LOCAL)) {
      // [share|local] [unsafe] class
      Token nextToken = next(1);
      if (nextToken != null && is(nextToken, UNSAFE)) nextToken = next(2);
      if (nextToken != null && is(nextToken, CLASS)) {
        return true;
      }
      return false;
    }
    if (is(UNSAFE)) {
      Token nextToken = next();
      if (nextToken != null && is(nextToken, CLASS)) {
        return true;
      }
      return false;
    }
    return isClassStartWithoutModifier();
  }

  protected Token now() { 
    Token t = ctx.now();
    if (t != null) {
      if (TRACE) DebugSystem.trace("BASE_PARSER", "now() -> '" + t.getText() + "' at position " + getPosition());
    }
    return t;
  }
  
  protected Token consume() { 
    Token t = ctx.consume();
    if (TRACE) DebugSystem.trace("BASE_PARSER", "consume() -> '" + (t != null ? t.getText() : "null") + "' at position " + (getPosition() - 1));
    return t;
  }
  
  protected boolean consume(TokenType type) { 
    boolean result = ctx.consume(type);
    if (TRACE) DebugSystem.trace("BASE_PARSER", "consume(" + type + ") -> " + result);
    return result;
  }
  
  protected Token next(int offset) { 
    Token t = ctx.next(offset);
    if (t != null) {
      if (TRACE) DebugSystem.trace("BASE_PARSER", "next(" + offset + ") -> '" + t.getText() + "'");
    }
    return t;
  }
  
  protected Token next() { 
    Token t = ctx.next();
    if (t != null) {
      if (TRACE) DebugSystem.trace("BASE_PARSER", "next() -> '" + t.getText() + "'");
    }
    return t;
  }

  protected boolean consume(Symbol expectedSymbol) {
    if (is(expectedSymbol)) {
      consume();
      return true;
    }
    return false;
  }

  protected String getTypeName(TokenType type) { return type.toString(); }

  protected boolean isTypeStart(Token token) {
    if (token == null) return false;
    return is(token, INT, TEXT, FLOAT, BOOL, RANGE, TYPE, NONE, I8, I16, I32, I64, U8, U16, U32, U64, F32, F64)
        || is(token, ID)
        || is(token, LPAREN, LBRACKET, MUL);
  }

  protected boolean isUnsafeTypeContext() { return ctx.isInUnsafeDeclaration(); }

  protected boolean isUnsafeNumericTypeKeyword(Token token) {
    return is(token, I8, I16, I32, I64, U8, U16, U32, U64, F32, F64);
  }

  protected boolean isUnsafeNumericTypeName(String typeName) {
    if (typeName == null) return false;
    return typeName.equals("i8") || typeName.equals("i16") || typeName.equals("i32") || typeName.equals("i64") || typeName.equals("u8") || typeName.equals("u16") || typeName.equals("u32") || typeName.equals("u64") || typeName.equals("f32") || typeName.equals("f64");
  }

  protected String parseQualifiedName() {
    if (TRACE) DebugSystem.trace("BASE_PARSER", "parseQualifiedName() at position " + getPosition());
    Token token = now();
    if (token == null) throw ErrorLogger.expectedIdentifier(token);
    
    String firstName = is(KEYWORD) ? expect(KEYWORD).getText() : expect(ID).getText();
    StringBuilder name = new StringBuilder(firstName);
    
    while (consume(DOT)) {
        Token nextToken = now();
        if (nextToken == null) {
            throw ErrorLogger.expectedIdentifierAfterDot(nextToken);
        }
        
        if (is(nextToken, ID)) {
            name.append(".").append(expect(ID).getText());
        } else if (is(nextToken, KEYWORD)) {
            name.append(".").append(expect(KEYWORD).getText());
        } else {
            throw ErrorLogger.expectedIdentifierOrKeywordAfterDot(nextToken);
        }
    }
    if (TRACE) DebugSystem.trace("BASE_PARSER", "parseQualifiedName() -> '" + name.toString() + "'");
    return name.toString();
  }

  protected boolean canBeMethod(Token token) {
    if (token == null) return false;
    return is(token, OF, ALL, ANY, GET, SET, INT, TEXT, FLOAT, BOOL, TYPE);
  }

  // ==================== TYPE CONSTRAINT PARSING METHODS ====================
  
  protected String parseTypeName() {
    if (TRACE) DebugSystem.trace("BASE_PARSER", "parseTypeName() at position " + getPosition());
    Token current = now();
    if (current == null) {
      throw ErrorLogger.expectedTypeName(current);
    }
    
    if (is(current, INT, TEXT, FLOAT, BOOL, RANGE, TYPE, NONE,
          I8, I16, I32, I64, U8, U16, U32, U64, F32, F64)) {
      return expect(KEYWORD).getText();
    }
    
    if (is(current, ID)) {
      return expect(ID).getText();
    }
    
    throw ErrorLogger.expectedTypeName(current);
  }
  
  protected List<String> parseTypeConstraintTypes() {
    List<String> types = new ArrayList<String>();
    types.add(parseTypeName());
    while (consume(PIPE)) {
      types.add(parseTypeName());
    }
    return types;
  }
  
  protected boolean isTypeConstraint() {
    return is(TYPE) && is(next(), OF);
  }
  
  protected List<String> parseTypeConstraint() {
    expect(TYPE);
    expect(OF);
    List<String> types = parseTypeConstraintTypes();
    if (types.isEmpty()) {
      throw ErrorLogger.expectedAtLeastOneType(now());
    }
    return types;
  }
  
  // ==================== END TYPE CONSTRAINT PARSING METHODS ====================

  // ========================================================================
  // parseTypeReference() - Now supports type[] and type of syntax correctly
  // ========================================================================
  
  protected String parseTypeReference() {
    if (TRACE) DebugSystem.trace("BASE_PARSER", "parseTypeReference() at position " + getPosition());
    if (isTypeConstraint()) {
        parseTypeConstraint();
        return "type";
    }
    
    if (is(LBRACKET) && !isSizedArrayStart()) {
        expect(LBRACKET);
        expect(RBRACKET);
        return "[]";
    }
    
    String type = parseBaseType();
    
    while (is(LBRACKET)) {
        Token lbracketToken = expect(LBRACKET);
        
        boolean isSizedArray = is(INT_LIT);
        String size = null;
        if (isSizedArray) {
            size = expect(INT_LIT).getText();
        }
        expect(RBRACKET);
        
        boolean requiresUnsafe = false;
        
        if (isSizedArray) {
            requiresUnsafe = true;
        }
        
        if (isUnsafeNumericTypeName(type)) {
            requiresUnsafe = true;
        }
        
        if (type.startsWith("*")) {
            requiresUnsafe = true;
        }
        
        if (requiresUnsafe && !isUnsafeTypeContext()) {
            throw ErrorLogger.unsafeTypeNotAllowed(lbracketToken, type);
        }
        
        if (isSizedArray) {
            type = type + "[" + size + "]";
        } else {
            type = type + "[]";
        }
    }
    
    if (consume(QUESTION)) {
        type = type + "|none";
    }
    
    while (is(PIPE)) {
        expect(PIPE);
        type = type + "|" + parseBaseType();
    }
    
    return type;
  }

  private boolean isSizedArrayStart() {
    Token nextToken = next();
    return nextToken != null && is(nextToken, INT_LIT);
  }

  private String parseBaseType() {
    if (TRACE) DebugSystem.trace("BASE_PARSER", "parseBaseType() at position " + getPosition());
    if (is(MUL)) {
      Token pointerToken = expect(MUL);
      if (!isUnsafeTypeContext()) {
        throw ErrorLogger.pointerNotAllowed(pointerToken);
      }
      return "*" + parseBaseType();
    } else if (is(LPAREN)) {
      return parseGroupedType();
    } else {
      Token typeToken = now();
      if (typeToken == null) {
        throw ErrorLogger.expectedTypeName(typeToken);
      }
      if (isTypeStart(typeToken) && !is(typeToken, LBRACKET)) {
        String typeName = consume().getText();
        
        if (isUnsafeNumericTypeName(typeName) && !isUnsafeTypeContext()) {
          throw ErrorLogger.unsafeTypeNotAllowed(typeToken, typeName);
        }
        return typeName;
      } else {
        throw ErrorLogger.expectedTypeName(typeToken);
      }
    }
  }

  private String parseGroupedType() {
    expect(LPAREN);
    StringBuilder group = new StringBuilder("(");
    group.append(parseBaseType());
    while (consume(COMMA)) {
      group.append(",").append(parseBaseType());
    }
    expect(RPAREN);
    group.append(")");
    return group.toString();
  }

  public int getPosition() { return ctx.getPosition(); }
  public int getLine() { return ctx.getLine(); }
  public int getColumn() { return ctx.getColumn(); }
  
  public ParserContext snapshot() { return ctx.snapshot(); }
  public void restore(ParserContext snapshot) { ctx.restore(snapshot); }

  protected boolean isExprStart(Token t) {
    if (nil(t)) return false;
    return is(t, INT_LIT, FLOAT_LIT, TEXT_LIT, BOOL_LIT, ID)
        || is(t, LPAREN, LBRACKET, BANG, PLUS, MINUS, DOLLAR, AMPERSAND, MUL)
        || is(t, NONE, TRUE, FALSE, SUPER, THIS);
  }

  protected boolean isStmtStart() {
    Token token = now();
    if (token == null) {
      throw ErrorLogger.nullToken("isStmtStart", getPosition());
    }
    if (is(token, IF, FOR, SKIP, BREAK)) return true;
    if (is(token, TILDE_ARROW)) return true;

    if (is(token, ID)) {
      char first = token.firstChar();
      if (Character.isLowerCase(first)) return true;
      if (Character.isUpperCase(first)) {
        if (like(ID, COLON)) return true;
        return false;
      }
      return true;
    }
    return false;
  }
  
  protected Token nextAfterMatchingParen(int startPos) {
    int parenDepth = 1;
    int currentPos = startPos + 1;
    
    while (currentPos < tokens.size() && parenDepth > 0) {
      Token t = tokens.get(currentPos);
      if (is(t, LPAREN)) {
        parenDepth++;
      } else if (is(t, RPAREN)) {
        parenDepth--;
        if (parenDepth == 0) {
          if (currentPos + 1 < tokens.size()) {
            return tokens.get(currentPos + 1);
          }
          return null;
        }
      }
      currentPos++;
    }
    return null;
  }

  protected Token nextAfterMatchingParen() {
    return nextAfterMatchingParen(getPosition());
  }

  // ==================== UNIFIED LIST PARSING HELPERS ====================

  /**
   * Parse a delimited list: openToken item, item, ... closeToken.
   * Empty list is allowed.
   */
  protected <T> List<T> parseList(ItemParser<T> parser, Symbol openToken, Symbol closeToken) {
    if (TRACE) DebugSystem.trace("BASE_PARSER", "parseList(" + openToken + ", " + closeToken + ") at position " + getPosition());
    expect(openToken);
    List<T> items = new ArrayList<T>();
    if (!is(closeToken)) {
      items.add(parser.parse());
      while (consume(COMMA)) {
        if (is(closeToken)) {
          throw ErrorLogger.trailingComma(now(), closeToken.toString());
        }
        items.add(parser.parse());
      }
    }
    expect(closeToken);
    if (TRACE) DebugSystem.trace("BASE_PARSER", "parseList -> " + items.size() + " items");
    return items;
  }

  /**
   * Parse a comma‑separated list without delimiters, stopping at stopToken.
   * Empty list is allowed.
   */
  protected <T> List<T> parseList(ItemParser<T> parser, Symbol stopToken) {
    if (TRACE) DebugSystem.trace("BASE_PARSER", "parseList(stop=" + stopToken + ") at position " + getPosition());
    List<T> items = new ArrayList<T>();
    if (!is(stopToken)) {
      items.add(parser.parse());
      while (consume(COMMA)) {
        if (is(stopToken)) {
          throw ErrorLogger.trailingComma(now(), stopToken.toString());
        }
        items.add(parser.parse());
      }
    }
    if (TRACE) DebugSystem.trace("BASE_PARSER", "parseList -> " + items.size() + " items");
    return items;
  }
}