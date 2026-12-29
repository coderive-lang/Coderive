package cod.compiler.validation;

import cod.error.ParseError;
import cod.source.Token;
import cod.compiler.ast.node.Decl;

public class NamingValidator {
    
    private static int getLine(Token token) {
        return (token != null && token.span != null) ? token.span.line : 1;
    }
    
    private static int getColumn(Token token) {
        return (token != null && token.span != null) ? token.span.column : 1;
    }
    
    public static void validateClassName(String name, Token token) {
        if (!isPascalCase(name)) {
            throw new ParseError(
                "Class name '" + name + "' must use PascalCase (start with uppercase letter)",
                getLine(token), getColumn(token)
            );
        }
    }
    
    public static void validateMethodName(String name, Token token) {
        if (!startsWithLowerCase(name)) {
            throw new ParseError(
                "Method name '" + name + "' must start with lowercase letter",
                getLine(token), getColumn(token)
            );
        }
    }

    public static void validatePolicyName(String name, Token token) {
        if (name == null || name.isEmpty() || !Character.isUpperCase(name.charAt(0))) {
            throw new ParseError(
                "Policy name '" + name + "' must start with an uppercase letter",
                getLine(token), getColumn(token)
            );
        }
    }

    public static void validatePolicyMethodName(String name, Token token) {
        if (name == null || name.isEmpty() || !Character.isLowerCase(name.charAt(0))) {
            throw new ParseError(
                "Method name '" + name + "' must start with a lowercase letter",
                getLine(token), getColumn(token)
            );
        }
    }

    public static void validateDeclarationName(Decl.Kind kind, String name, Token token) {
        if ("_".equals(name)) {
            if (kind == Decl.Kind.PARAM) {
                return;
            }
            throw new ParseError(
                "Declaration name cannot be '_'. Underscore is reserved for discard/placeholder in parameters.",
                getLine(token), getColumn(token)
            );
        }
        
        if ("this".equals(name)) {
            throw new ParseError("Cannot declare variable named 'this'", getLine(token), getColumn(token));
        }
        
        if (kind == Decl.Kind.FIELD || kind == Decl.Kind.VAR) {
            if (isPascalCase(name)) {
                throw new ParseError(
                    "Name '" + name + "' cannot use PascalCase (reserved for classes). " +
                    "Use camelCase or snake_case instead",
                    getLine(token), getColumn(token)
                );
            }
        }
    }
    
    public static void validateVariableName(String name, Token token) {
        validateDeclarationName(Decl.Kind.VAR, name, token);
    }

    public static void validateParameterName(String name, Token token) {
        validateDeclarationName(Decl.Kind.PARAM, name, token);
    }

    public static void validateVariableDeclarationName(String name, Token token) {
        validateDeclarationName(Decl.Kind.VAR, name, token);
    }

    public static void validateFieldName(String name, Token token) {
        validateDeclarationName(Decl.Kind.FIELD, name, token);
    }
    
    public static boolean isPascalCase(String name) {
        if (name == null || name.isEmpty()) return false;
        return Character.isUpperCase(name.charAt(0));
    }
    
    public static boolean startsWithLowerCase(String name) {
        if (name == null || name.isEmpty()) return false;
        return Character.isLowerCase(name.charAt(0));
    }
}