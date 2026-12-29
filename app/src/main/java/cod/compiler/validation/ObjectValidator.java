package cod.compiler.validation;

import cod.source.Token;
import cod.source.TokenType;

import cod.compiler.lexer.*;
import cod.source.TokenType.Keyword;
import cod.source.TokenType.Symbol;
import cod.error.InternalError;

public final class ObjectValidator {
    
    private static final String ERR_NONULL_CHECK = "Token as null reached Object validation. Make sure you check it before it reaches ObjectValidator's token null checking.";
    
    private ObjectValidator() {}

    // --- FAST PATHS FOR TokenType ---
    public static boolean is(Token token, TokenType t1) {
        if (token == null) throw new InternalError(ERR_NONULL_CHECK);
        return token.type == t1;
    }

    public static boolean is(Token token, TokenType t1, TokenType t2) {
        if (token == null) throw new InternalError(ERR_NONULL_CHECK);
        TokenType type = token.type;
        return type == t1 || type == t2;
    }

    public static boolean is(Token token, TokenType t1, TokenType t2, TokenType t3) {
        if (token == null) throw new InternalError(ERR_NONULL_CHECK);
        TokenType type = token.type;
        return type == t1 || type == t2 || type == t3;
    }

    public static boolean is(Token token, TokenType... types) {
        if (token == null) throw new InternalError(ERR_NONULL_CHECK);
        TokenType tokenType = token.type;
        if (tokenType == null) return false;
        for (TokenType type : types) {
            if (tokenType == type) return true;
        }
        return false;
    }

    // --- FAST PATHS FOR Symbol ---
    public static boolean is(Token token, Symbol s1) {
        if (token == null) throw new InternalError(ERR_NONULL_CHECK);
        return token.type == TokenType.SYMBOL && token.symbol == s1;
    }

    public static boolean is(Token token, Symbol s1, Symbol s2) {
        if (token == null) throw new InternalError(ERR_NONULL_CHECK);
        if (token.type != TokenType.SYMBOL) return false;
        Symbol sym = token.symbol;
        return sym == s1 || sym == s2;
    }

    public static boolean is(Token token, Symbol s1, Symbol s2, Symbol s3) {
        if (token == null) throw new InternalError(ERR_NONULL_CHECK);
        if (token.type != TokenType.SYMBOL) return false;
        Symbol sym = token.symbol;
        return sym == s1 || sym == s2 || sym == s3;
    }

    public static boolean is(Token token, Symbol... symbols) {
        if (token == null) throw new InternalError(ERR_NONULL_CHECK);
        if (token.type != TokenType.SYMBOL) return false;
        Symbol tokenSymbol = token.symbol;
        if (tokenSymbol == null) return false;
        for (Symbol symbol : symbols) {
            if (tokenSymbol == symbol) return true;
        }
        return false;
    }

    // --- FAST PATHS FOR Keyword ---
    public static boolean is(Token token, Keyword k1) {
        if (token == null) throw new InternalError(ERR_NONULL_CHECK);
        return token.type == TokenType.KEYWORD && token.keyword == k1;
    }

    public static boolean is(Token token, Keyword k1, Keyword k2) {
        if (token == null) throw new InternalError(ERR_NONULL_CHECK);
        if (token.type != TokenType.KEYWORD) return false;
        Keyword kw = token.keyword;
        return kw == k1 || kw == k2;
    }

    public static boolean is(Token token, Keyword k1, Keyword k2, Keyword k3) {
        if (token == null) throw new InternalError(ERR_NONULL_CHECK);
        if (token.type != TokenType.KEYWORD) return false;
        Keyword kw = token.keyword;
        return kw == k1 || kw == k2 || kw == k3;
    }

    public static boolean is(Token token, Keyword... keywords) {
        if (token == null) throw new InternalError(ERR_NONULL_CHECK);
        if (token.type != TokenType.KEYWORD) return false;
        Keyword tokenKeyword = token.keyword;
        if (tokenKeyword == null) return false;
        for (Keyword keyword : keywords) {
            if (tokenKeyword == keyword) return true;
        }
        return false;
    }
    
    public static boolean any(boolean... values) {
        if (values == null) throw new InternalError(ERR_NONULL_CHECK);
        for (boolean bool : values) {
            if (bool) return true;
        }
        return false;
    }

    public static boolean nil(Object... objects) {
        if (objects == null || objects.length == 0)
            throw new InternalError("nil() of ObjectValidator requires at least one object.");
        for (Object obj : objects) {
            if (obj == null) return true;
        }
        return false;
    }
}
