package cod.error;

import cod.source.Token;
import cod.source.SourceSpan;

/**
 * ErrorLogger - Centralized factory for parser error messages with error codes.
 *
 * Error codes: <letter><3 digits>
 *   P - Parser errors (P001-P199)
 *   T - Type errors (T001-T099)
 *   S - Syntax errors (S001-S099)
 *   D - Declaration errors (D001-D099)
 *   I - Import errors (I001-I099)
 *   L - Lambda errors (L001-L099)
 *   R - Reserved/Illegal errors (R001-R099)
 *   X - Interpolation errors (X001-X099)
 *   C - Self-Call errors (C001-C099)
 *   B - Boolean Chain errors (B001-B099)
 *   M - Multi-Declaration errors (M001-M099)
 *   E - Precedence/Parser Stuck errors (E001-E099)
 *   O - Policy errors (O001-O099)
 *   U - Unsafe errors (U001-U099)
 *
 * Format: ERROR<CODE> @[line: X, column: Y] message
 */
public final class ErrorLogger {

    private ErrorLogger() {} // Prevent instantiation

    // ========================================================================
    // PARSER CODE ENUM
    // ========================================================================

    public enum ParserCode {
        // ==================== PARSER ERRORS (P001-P099) ====================
        P001("Expected '%s', but found '%s'"),
        P002("Expected '%s' to close %s opened at line %d"),
        P003("Unexpected token '%s'%s"),
        P004("Parser stuck at '%s'"),

        // ==================== NULL TOKEN ERRORS (P100-P199) ====================
        P100("'%s' called with null token at position %d"),
        P101("'%s' called with null token at line %d, column %d"),

        // ==================== TYPE ERRORS (T001-T099) ====================
        T001("Type mismatch: expected %s, got %s"),
        T002("Invalid type: '%s'"),
        T003("Unsafe type '%s' can only be used inside an unsafe class or method"),
        T004("Expected type name, got '%s'"),
        T005("Expected at least one type after `type of`"),

        // ==================== STATIC CHECK ERRORS (N001-N099) ====================
        N001("Type mismatch: '%s' is declared %s, but the value has type %s"),
        N002("'%s' may be none here (type %s). Test it first: `if %s is none { ... } else { ... }`"),
        N004("Unreachable else branch: '%s' has type none, so it can never hold a value there"),
        N005("'%s' is none inside this branch and cannot be assigned. Copy it to a new name instead"),
        N007("Type alias '%s' must be declared with 'fin' (it is a constant)"),
        N008("'%s' is a value, not a type, so it cannot be used as the type of '%s'"),
        N009("'^~%s(...)' is only valid inside lambda bodies"),
        N006("'%s' is declared with 'fin' and cannot be reassigned. Declare it with 'let' to make it mutable"),
        N010("'break %s' must name a loop that contains it, and no enclosing loop has that variable"),

        // ==================== SYNTAX ERRORS (S001-S099) ====================
        S001("Invalid assignment target"),
        S002("Invalid expression starting with '%s'"),
        S003("Invalid statement at '%s'"),
        S004("Unexpected trailing comma before '%s'"),
        S005("Expected range operator `..` or `to`"),
        S006("Range must have both start and end values"),

        // ==================== DECLARATION ERRORS (D001-D099) ====================
        D001("Immutable declaration '%s' must have an initial value"),
        D002("Constructor must be named `this`, found: '%s'"),
        D003("Expected method name, got '%s'"),
        D004("Duplicate declaration: '%s' already declared"),
        D005("Constructors cannot have return slots contracts (:: syntax)"),
        D006("Constructors cannot use inline return (~>) syntax"),
        D007("Constructor must have a body: this(...) { ... }"),
        D008("Expected 'class' keyword before class name"),
        D009("Expected method name (identifier or allowed keyword)"),
        D010("Native method '%s' cannot have a body"),
        D011("Expected `~>` or `{` after method signature"),
        D012("Immutable field '%s' must have an initial value"),
        D013("Expected parameter name (identifier), got '%s'"),
        D014("Visibility modifier must appear before other modifiers"),
        D015("Unsafe methods require an explicit visibility modifier before `unsafe`"),

        // ==================== IMPORT ERRORS (I001-I099) ====================
        I001("Invalid import path: '%s'"),
        I002("Circular dependency detected: %s -> %s"),
        I003("Empty import spec"),
        I004("Expected identifier after `.`"),
        I005("Expected identifier or keyword after `.`"),
        I006("Invalid relative import: %s"),
        I007("Expected a number after '^' in relative import: %s"),
        I008("Invalid number in relative import: %s"),
        I009("Relative level must be a positive integer: %d"),
        I010("Missing path after relative import: %s"),
        I011("Invalid module wildcard: %s"),
        I012("Invalid class import: %s"),
        I013("Invalid method import: %s"),
        I014("Invalid function import: %s"),
        I015("Invalid grouped import: %s"),
        I016("Nested [] not allowed in module list: %s"),
        I017("Unclosed bracket in import: %s"),

        // ==================== POLICY ERRORS (O001-O099) ====================
        O001("Undefined policy: '%s'"),
        O002("Policy can only contain method declarations and cannot have a body"),
        O003("Policy composes undefined policy: '%s'"),

        // ==================== UNSAFE ERRORS (U001-U099) ====================
        U001("Pointer types can only be used inside an unsafe class or method"),

        // ==================== LAMBDA ERRORS (L001-L099) ====================
        L001("Expected `~>` or `{` after lambda parameters"),
        L002("~> requires at least one return value assignment"),
        L003("Slot contract expects %d values, but %d provided"),

        // ==================== SLOT ERRORS (S101-S199) ====================
        S101("Inconsistent slot contract: expected named slot (name: type) after previous named slot"),
        S102("Inconsistent slot contract: expected unnamed slot (type only) after previous unnamed slot"),
        S103("Expected ':' after slot name in return contract"),

        // ==================== RESERVED/ILLEGAL ERRORS (R001-R099) ====================
        R001("Cannot assign to `_`. Underscore is reserved for discard/placeholder"),
        R002("Illegally used reserved keyword `%s` for declaration"),
        R003("Nothing can follow `%s` in the same statement. `%s` must be the complete statement"),
        R004("Expected identifier but got '%s'"),
        R005("`:=` is not supported. Declare with `name: type = value` instead"),
        R006("Local declarations need `let` or `fin`. Write `let name: type = value` or `fin name: type = value`"),
        R007("Fields need `let` or `fin`. Write `let name: type` or `fin name: type = value`"),
        R008("`is` tests a type, not a value. Use `==` to compare with values, e.g. `x == \"a\"|\"b\"`"),

        // ==================== INTERPOLATION ERRORS (X001-X099) ====================
        X001("Unclosed interpolation in text"),
        X002("Interpolation token has no child tokens"),
        X003("Extra tokens in interpolation expression"),
        X004("Incomplete Unicode escape in text literal"),
        X005("Invalid Unicode escape in text literal"),
        X006("Unexpected low surrogate in text Unicode escape"),
        X007("Missing low surrogate in text Unicode escape"),
        X008("Expected low surrogate Unicode escape"),
        X009("Invalid low surrogate in text Unicode escape"),
        X010("Unknown escape `\\%s` in text literal"),

        // ==================== SELF-CALL ERRORS (C001-C099) ====================
        C001("Invalid self-call level after `^~`: %s"),
        C002("`^~` cannot be used without `()`. Use `^~(...)` for self-calls"),
        C003("Invalid trailing operation after `^~(...)`. Wrap the complete expression"),

        // ==================== BOOLEAN CHAIN ERRORS (B001-B099) ====================
        B001("Equality chains via variables are removed. Use a standard `all[...]` evaluation instead."),
        B002("Boolean chain requires at least two expressions or a comma after the first expression"),
        B003("Expected array variable or `[` after `all/any`"),

        // ==================== MULTI-DECLARATION ERRORS (M001-M099) ====================
        M001("Multi-declaration requires an initial value"),
        M002("Declaration count mismatch: %d variables, %d values"),
        M003("Missing value for variable '%s'"),
        M004("Immutable declaration must have an initial value"),
        M005("Expected '=' in declaration"),
        M006("Nested groups are not allowed in declarations"),

        // ==================== PRECEDENCE/PARSER STUCK ERRORS (E001-E099) ====================
        E001("Parser stuck during operator precedence evaluation near: %s"),
        E002("Expected expression"),
        E003("Invalid expression near operator: %s"),
        E004("Invalid expression structure"),
        E005("Unexpected end of input in primary expression"),
        E006("Unexpected end of input in prefix expression"),
        E007("Parser stuck inside class `%s`"),
        E008("Parser stuck inside policy `%s`"),
        E009("Parser stuck inside method `%s`"),
        E010("Parser stuck inside constructor body"),
        E011("Parser stuck inside `else` block"),
        E012("Parser stuck inside control flow block"),
        E013("Parser stuck inside slot contract"),
        E014("Parser stuck inside slot assignment"),
        E015("Parser stuck at top-level");

        private final String messageFormat;

        ParserCode(String messageFormat) {
            this.messageFormat = messageFormat;
        }

        public String getMessageFormat() {
            return messageFormat;
        }
    }

    // ========================================================================
    // CORE CREATE METHOD
    // ========================================================================

    private static ParseError create(ParserCode code, Token token, Object... args) {
        String message = String.format(code.getMessageFormat(), args);
        
        SourceSpan span = (token != null) ? token.span : null;
        int line = (span != null) ? span.line : 1;
        int col = (span != null) ? span.column : 1;

        String fullMessage = "<" + code.name() + "> @[line: " + line + 
                             ", column: " + col + "] " + message;
                             
        return new ParseError(fullMessage, line, col);
    }

    private static ParseError create(ParserCode code, int line, int column, Object... args) {
        String message = String.format(code.getMessageFormat(), args);
        String fullMessage = "<" + code.name() + "> @[line: " + line + 
                             ", column: " + column + "] " + message;
        return new ParseError(fullMessage, line, column);
    }

    // ========================================================================
    // PARSER ERRORS (P001-P099)
    // ========================================================================

    public static ParseError expectedButFound(Token token, String expected) {
        return create(ParserCode.P001, token, expected, token.getText());
    }

    public static ParseError missingBrace(Token openToken, Token currentToken, String contextType) {
        SourceSpan span = (openToken != null) ? openToken.span : null;
        int line = (span != null) ? span.line : 1;
        return create(ParserCode.P002, currentToken, "}", contextType, line);
    }

    public static ParseError missingBrace(String contextName, Token token) {
        String message = "Missing closing brace '}' for class '" + contextName + "'";
        int line = (token != null && token.span != null) ? token.span.line : 1;
        int col = (token != null && token.span != null) ? token.span.column : 1;
        String fullMessage = "<P002> @[line: " + line + ", column: " + col + "] " + message;
        return new ParseError(fullMessage, line, col);
    }

    public static ParseError unexpectedToken(Token token, String expected) {
        String extra = (expected != null && !expected.isEmpty()) ? ". Expected " + expected : "";
        return create(ParserCode.P003, token, token.getText(), extra);
    }

    public static ParseError parserStuck(Token token, String location) {
        return create(ParserCode.P004, token, location);
    }

    // ========================================================================
    // NULL TOKEN ERRORS (P100-P199)
    // ========================================================================

    public static ParseError nullToken(String methodName, int position) {
        return create(ParserCode.P100, 1, 1, methodName, position);
    }

    public static ParseError nullToken(String methodName, int line, int column) {
        return create(ParserCode.P101, line, column, methodName, line, column);
    }

    // ========================================================================
    // TYPE ERRORS (T001-T099)
    // ========================================================================

    public static ParseError typeMismatch(String expected, String actual, Token token) {
        return create(ParserCode.T001, token, expected, actual);
    }

    public static ParseError invalidType(Token token) {
        return create(ParserCode.T002, token, token.getText());
    }

    public static ParseError unsafeTypeNotAllowed(Token token, String typeName) {
        return create(ParserCode.T003, token, typeName);
    }

    public static ParseError expectedTypeName(Token token) {
        if (token != null) {
            return create(ParserCode.T004, token, token.getText());
        }
        return create(ParserCode.T004, 1, 1, "null");
    }

    public static ParseError expectedAtLeastOneType(Token token) {
        return create(ParserCode.T005, token);
    }

    // ========================================================================
    // SYNTAX ERRORS (S001-S099)
    // ========================================================================

    public static ParseError invalidAssignment(Token token) {
        return create(ParserCode.S001, token);
    }

    public static ParseError invalidExpression(Token token) {
        return create(ParserCode.S002, token, token.getText());
    }

    public static ParseError invalidStatement(Token token) {
        return create(ParserCode.S003, token, token.getText());
    }

    public static ParseError trailingComma(Token token, String expected) {
        return create(ParserCode.S004, token, expected);
    }

    public static ParseError expectedRangeOperator(Token token) {
        return create(ParserCode.S005, token);
    }

    public static ParseError rangeNeedsStartAndEnd(Token token) {
        return create(ParserCode.S006, token);
    }

    // ========================================================================
    // DECLARATION ERRORS (D001-D099)
    // ========================================================================

    public static ParseError missingInitializer(String varName, Token token) {
        return create(ParserCode.D001, token, varName);
    }

    public static ParseError invalidConstructor(Token token) {
        return create(ParserCode.D002, token, token.getText());
    }

    public static ParseError invalidMethodName(String actual, Token token) {
        return create(ParserCode.D003, token, actual);
    }

    public static ParseError duplicateDeclaration(String name, Token token) {
        return create(ParserCode.D004, token, name);
    }

    public static ParseError constructorNoReturnSlots(Token token) {
        return create(ParserCode.D005, token);
    }

    public static ParseError constructorNoInlineReturn(Token token) {
        return create(ParserCode.D006, token);
    }

    public static ParseError constructorNeedsBody(Token token) {
        return create(ParserCode.D007, token);
    }

    public static ParseError expectedClassKeyword(Token token) {
        return create(ParserCode.D008, token);
    }

    public static ParseError expectedMethodName(Token token) {
        return create(ParserCode.D009, token);
    }

    public static ParseError nativeMethodCannotHaveBody(String methodName, Token token) {
        return create(ParserCode.D010, token, methodName);
    }

    public static ParseError expectedMethodSignature(Token token) {
        return create(ParserCode.D011, token);
    }

    public static ParseError immutableFieldNeedsInitializer(String fieldName, Token token) {
        return create(ParserCode.D012, token, fieldName);
    }

    public static ParseError expectedParameterName(Token token) {
        return create(ParserCode.D013, token, token.getText());
    }

    public static ParseError visibilityBeforeModifiers(Token token) {
        return create(ParserCode.D014, token);
    }

    public static ParseError unsafeNeedsVisibility(Token token) {
        return create(ParserCode.D015, token);
    }

    // ========================================================================
    // IMPORT ERRORS (I001-I099)
    // ========================================================================

    public static ParseError invalidImportPath(Token token) {
        return create(ParserCode.I001, token, token.getText());
    }

    public static ParseError circularDependency(String current, String target, Token token) {
        return create(ParserCode.I002, token, current, target);
    }

    public static ParseError emptyImportSpec(Token token) {
        return create(ParserCode.I003, token);
    }

    public static ParseError expectedIdentifierAfterDot(Token token) {
        return create(ParserCode.I004, token);
    }

    public static ParseError expectedIdentifierOrKeywordAfterDot(Token token) {
        return create(ParserCode.I005, token);
    }

    public static ParseError invalidRelativeImport(String path, Token token) {
        return create(ParserCode.I006, token, path);
    }

    public static ParseError expectedNumberAfterCaret(String path, Token token) {
        return create(ParserCode.I007, token, path);
    }

    public static ParseError invalidNumberInRelativeImport(String num, Token token) {
        return create(ParserCode.I008, token, num);
    }

    public static ParseError relativeLevelMustBePositive(int level, Token token) {
        return create(ParserCode.I009, token, level);
    }

    public static ParseError missingPathAfterRelative(String path, Token token) {
        return create(ParserCode.I010, token, path);
    }

    public static ParseError invalidModuleWildcard(String path, Token token) {
        return create(ParserCode.I011, token, path);
    }

    public static ParseError invalidClassImport(String path, Token token) {
        return create(ParserCode.I012, token, path);
    }

    public static ParseError invalidMethodImport(String path, Token token) {
        return create(ParserCode.I013, token, path);
    }

    public static ParseError invalidFunctionImport(String path, Token token) {
        return create(ParserCode.I014, token, path);
    }

    public static ParseError invalidGroupedImport(String path, Token token) {
        return create(ParserCode.I015, token, path);
    }

    public static ParseError nestedBracketsNotAllowed(String item, Token token) {
        return create(ParserCode.I016, token, item);
    }

    public static ParseError unclosedBracket(String path, Token token) {
        return create(ParserCode.I017, token, path);
    }

    // ========================================================================
    // POLICY ERRORS (O001-O099)
    // ========================================================================

    public static ParseError undefinedPolicy(String policyName, Token token) {
        return create(ParserCode.O001, token, policyName);
    }

    public static ParseError policyBodyNotAllowed(Token token) {
        return create(ParserCode.O002, token);
    }

    public static ParseError policyComposesUndefined(String policyName, Token token) {
        return create(ParserCode.O003, token, policyName);
    }

    // ========================================================================
    // UNSAFE ERRORS (U001-U099)
    // ========================================================================

    public static ParseError pointerNotAllowed(Token token) {
        return create(ParserCode.U001, token);
    }

    // ========================================================================
    // LAMBDA ERRORS (L001-L099)
    // ========================================================================

    public static ParseError lambdaNeedsBody(Token token) {
        return create(ParserCode.L001, token);
    }

    public static ParseError lambdaNeedsReturnValue(Token token) {
        return create(ParserCode.L002, token);
    }

    public static ParseError slotCountMismatch(int expected, int actual, Token token) {
        return create(ParserCode.L003, token, expected, actual);
    }

    // ========================================================================
    // SLOT ERRORS (S101-S199)
    // ========================================================================

    public static ParseError inconsistentNamedSlot(Token token) {
        return create(ParserCode.S101, token);
    }

    public static ParseError inconsistentUnnamedSlot(Token token) {
        return create(ParserCode.S102, token);
    }

    public static ParseError expectedColonAfterSlotName(Token token) {
        return create(ParserCode.S103, token);
    }

    // ========================================================================
    // RESERVED/ILLEGAL ERRORS (R001-R099)
    // ========================================================================

    public static ParseError cannotAssignToUnderscore(Token token) {
        return create(ParserCode.R001, token);
    }

    public static ParseError illegalReservedKeyword(String keyword, Token token) {
        return create(ParserCode.R002, token, keyword);
    }

    public static ParseError nothingCanFollow(String keyword, Token token) {
        return create(ParserCode.R003, token, keyword, keyword);
    }

    public static ParseError expectedIdentifier(Token token) {
        return create(ParserCode.R004, token, token.getText());
    }

    public static ParseError inferenceDeclarationRemoved(Token token) {
        return create(ParserCode.R005, token);
    }

    public static ParseError bareDeclarationRemoved(Token token) {
        return create(ParserCode.R006, token);
    }

    public static ParseError bareFieldRemoved(Token token) {
        return create(ParserCode.R007, token);
    }

    // ========================================================================
    // INTERPOLATION ERRORS (X001-X099)
    // ========================================================================

    public static ParseError unclosedInterpolation(Token token) {
        return create(ParserCode.X001, token);
    }

    public static ParseError interpolationNoChildTokens(Token token) {
        return create(ParserCode.X002, token);
    }

    public static ParseError extraTokensInInterpolation(Token token) {
        return create(ParserCode.X003, token);
    }

    public static ParseError incompleteUnicodeEscape(Token token) {
        return create(ParserCode.X004, token);
    }

    public static ParseError invalidUnicodeEscape(Token token) {
        return create(ParserCode.X005, token);
    }

    public static ParseError unknownEscape(int line, int column, char escape) {
        return create(ParserCode.X010, line, column, escape);
    }

    public static ParseError unexpectedLowSurrogate(Token token) {
        return create(ParserCode.X006, token);
    }

    public static ParseError missingLowSurrogate(Token token) {
        return create(ParserCode.X007, token);
    }

    public static ParseError expectedLowSurrogateEscape(Token token) {
        return create(ParserCode.X008, token);
    }

    public static ParseError invalidLowSurrogate(Token token) {
        return create(ParserCode.X009, token);
    }

    // ========================================================================
    // SELF-CALL ERRORS (C001-C099)
    // ========================================================================

    public static ParseError invalidSelfCallLevel(String level, Token token) {
        return create(ParserCode.C001, token, level);
    }

    public static ParseError selfCallNeedsParens(Token token) {
        return create(ParserCode.C002, token);
    }

    public static ParseError invalidTrailingAfterSelfCall(Token token) {
        return create(ParserCode.C003, token);
    }

    // ========================================================================
    // BOOLEAN CHAIN ERRORS (B001-B099)
    // ========================================================================

    public static ParseError equalityChainsRemoved(Token token) {
        return create(ParserCode.B001, token);
    }

    public static ParseError booleanChainNeedsExpressions(Token token) {
        return create(ParserCode.B002, token);
    }

    public static ParseError booleanChainNeedsArrayOrBracket(Token token) {
        return create(ParserCode.B003, token);
    }

    // ========================================================================
    // MULTI-DECLARATION ERRORS (M001-M099)
    // ========================================================================

    public static ParseError multiDeclNeedsInitialValue(Token token) {
        return create(ParserCode.M001, token);
    }

    public static ParseError declarationCountMismatch(int vars, int vals, Token token) {
        return create(ParserCode.M002, token, vars, vals);
    }

    public static ParseError missingValueForVariable(String varName, Token token) {
        return create(ParserCode.M003, token, varName);
    }

    public static ParseError immutableNeedsInitialValue(Token token) {
        return create(ParserCode.M004, token);
    }

    public static ParseError expectedEqualsInDecl(Token token) {
        return create(ParserCode.M005, token);
    }

    public static ParseError nestedGroupsNotAllowed(Token token) {
        return create(ParserCode.M006, token);
    }

    // ========================================================================
    // PRECEDENCE/PARSER STUCK ERRORS (E001-E099)
    // ========================================================================

    public static ParseError operatorPrecedenceStuck(Token token) {
        return create(ParserCode.E001, token, token.getText());
    }

    public static ParseError expectedExpression(Token token) {
        return create(ParserCode.E002, token);
    }

    public static ParseError invalidExpressionNearOperator(Token token) {
        return create(ParserCode.E003, token, token.getText());
    }

    // ========================================================================
    // STATIC CHECK ERRORS (N001-N099): raised by cod.compiler.semantic.StaticChecker
    // ========================================================================

    public static ParseError typeMismatch(String name, String declared, String actual, int line, int column) {
        return create(ParserCode.N001, line, column, name, declared, actual);
    }

    public static ParseError maybeNone(String name, String type, int line, int column) {
        return create(ParserCode.N002, line, column, name, type, name);
    }

    public static ParseError unreachableElse(String name, int line, int column) {
        return create(ParserCode.N004, line, column, name);
    }

    public static ParseError assignToNone(String name, int line, int column) {
        return create(ParserCode.N005, line, column, name);
    }

    public static ParseError reassignImmutable(String name, int line, int column) {
        return create(ParserCode.N006, line, column, name);
    }

    public static ParseError aliasNotConstant(String name, int line, int column) {
        return create(ParserCode.N007, line, column, name);
    }

    public static ParseError valueUsedAsType(String typeName, String declName, int line, int column) {
        return create(ParserCode.N008, line, column, typeName, declName);
    }

    public static ParseError breakTargetNotEnclosing(String name, int line, int column) {
        return create(ParserCode.N010, line, column, name);
    }

    public static ParseError selfCallLevelOutsideLambda(String level, int line, int column) {
        return create(ParserCode.N009, line, column, level);
    }

    public static ParseError isTestsValue(Token token) {
        return create(ParserCode.R008, token);
    }

    public static ParseError invalidExpressionStructure(Token token) {
        return create(ParserCode.E004, token);
    }

    public static ParseError unexpectedEndInPrimary(Token token) {
        return create(ParserCode.E005, token);
    }

    public static ParseError unexpectedEndInPrefix(Token token) {
        return create(ParserCode.E006, token);
    }

    public static ParseError parserStuckInClass(String className, Token token) {
        return create(ParserCode.E007, token, className);
    }

    public static ParseError parserStuckInPolicy(String policyName, Token token) {
        return create(ParserCode.E008, token, policyName);
    }

    public static ParseError parserStuckInMethod(String methodName, Token token) {
        return create(ParserCode.E009, token, methodName);
    }

    public static ParseError parserStuckInConstructor(Token token) {
        return create(ParserCode.E010, token);
    }

    public static ParseError parserStuckInElse(Token token) {
        return create(ParserCode.E011, token);
    }

    public static ParseError parserStuckInControlFlow(Token token) {
        return create(ParserCode.E012, token);
    }

    public static ParseError parserStuckInSlotContract(Token token) {
        return create(ParserCode.E013, token);
    }

    public static ParseError parserStuckInSlotAssignment(Token token) {
        return create(ParserCode.E014, token);
    }

    public static ParseError parserStuckAtTopLevel(Token token) {
        return create(ParserCode.E015, token);
    }
}