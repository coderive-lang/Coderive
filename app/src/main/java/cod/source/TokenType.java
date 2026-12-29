package cod.source;

import java.util.HashMap;
import java.util.Map;

public enum TokenType {
    KEYWORD,
    INT_LIT,
    FLOAT_LIT,
    TEXT_LIT,
    BOOL_LIT,
    ID,
    SYMBOL,
    EOF,
    INVALID,
    LINE_COMMENT,
    BLOCK_COMMENT,
    WS,
    INTERPOL;
    
  private final String lowerCaseName = name().toLowerCase();

  @Override
  public String toString() {
    return lowerCaseName;
  }

  public enum Keyword {
    SHARE,
    LOCAL,
    UNIT,
    USE,
    IS,
    THIS,
    SUPER,
    IF,
    ELSE,
    OF,
    FOR,
    BREAK,
    SKIP,
    TO,
    BY,
    INT,
    TEXT,
    FLOAT,
    BOOL,
    RANGE,
    TYPE,
    POLICY,
    WITH,
    NATIVE,
    ALL,
    ANY,
    NONE,
    TRUE,
    FALSE,
    GET,
    SET,
    UNSAFE,
    I8,
    I16,
    I32,
    I64,
    U8,
    U16,
    U32,
    U64,
    F32,
    F64,
    LET,
    FIN,
    CLASS;

    private final String lowerCaseName = name().toLowerCase();

    private static final Map<String, Keyword> STRING_TO_KEYWORD = new HashMap<String, Keyword>();

    static {
      for (Keyword keyword : values()) {
        STRING_TO_KEYWORD.put(keyword.lowerCaseName, keyword);
      }
    }

    public static Keyword fromString(String text) {
      return STRING_TO_KEYWORD.get(text.toLowerCase());
    }

    @Override
    public String toString() {
      return lowerCaseName;
    }
  }

  public enum Symbol {
    // Multi-character symbols
    DOUBLE_COLON("::"),
    EQ("=="),
    NEQ("!="),
    GTE(">="),
    LTE("<="),
    PLUS_ASSIGN("+="),
    MINUS_ASSIGN("-="),
    MUL_ASSIGN("*="),
    DIV_ASSIGN("/="),
    TILDE_ARROW("~>"),
    CARET_TILDE("^~"),
    
    // Single-character symbols
    PIPE("|"),
    AMPERSAND("&"),
    QUESTION("?"),
    DOLLAR("$"),
    MOD("%"),
    COMMA(","),
    LPAREN("("),
    RPAREN(")"),
    LBRACE("{"),
    RBRACE("}"),
    LBRACKET("["),
    RBRACKET("]"),
    UNDERSCORE("_"),
    LAMBDA("\\"),
    COLON(":"),
    ASSIGN("="),
    GT(">"),
    LT("<"),
    BANG("!"),
    PLUS("+"),
    MINUS("-"),
    MUL("*"),
    DIV("/"),
    DOT(".");

    private final String text;

    private Symbol(String text) {
        this.text = text;
    }

    public String getText() {
        return text;
    }

    private static final Map<String, Symbol> TEXT_TO_SYMBOL = new HashMap<String, Symbol>();

    static {
        for (Symbol sym : values()) {
            TEXT_TO_SYMBOL.put(sym.text, sym);
        }
    }

    public static Symbol fromText(String text) {
        return TEXT_TO_SYMBOL.get(text);
    }

    public boolean isMultiChar() {
        return text.length() > 1;
    }

    public char firstChar() {
        return text.charAt(0);
    }

    @Override
    public String toString() {
        return text;
    }
  }
}