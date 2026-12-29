// ExpressionParser.java
package cod.compiler.parser;


import cod.compiler.ast.Factory;
import cod.compiler.ast.node.*;
import cod.error.InternalError;
import cod.error.ErrorLogger;
import cod.compiler.lexer.MainLexer;
import cod.source.Token;
import cod.value.Numeric;
import cod.compiler.parser.context.*;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import static cod.source.TokenType.*;
import static cod.source.TokenType.Keyword.*;
import static cod.source.TokenType.Symbol.*;

public class ExpressionParser extends BaseParser {
    private static final String LOG_TAG = "EXPR_PARSER";
    private static final String SELF_CALL_PLACEHOLDER = "^~";
    
    private static final class UnicodeEscapeParseResult {
        private final String text;
        private final int nextPos;
        private UnicodeEscapeParseResult(String text, int nextPos) {
            this.text = text;
            this.nextPos = nextPos;
        }
    }
    
    private static final int PREC_ASSIGNMENT = 10;
    private static final int PREC_EQUALITY = 50;
    private static final int PREC_PATTERN_OR = 52;
    private static final int PREC_CHAIN = 55;
    private static final int PREC_COMPARISON = 60;
    private static final int PREC_TERM = 70;
    private static final int PREC_FACTOR = 80;
    private static final int PREC_UNARY = 90;
    private static final int PREC_CALL = 100;
    private static final int PREC_IS = 40;
    private static final int PREC_RANGE = 45;
    private static final int[] REDUCTION_PRECEDENCE_ORDER = {
        PREC_FACTOR, PREC_TERM, PREC_COMPARISON, PREC_PATTERN_OR, PREC_EQUALITY, PREC_IS, PREC_RANGE
    };
    
    private final NativeFunctionCatalog globalRegistry;
    private Set<String> globalFunctionNames;
    private StatementParser statementParser;
    private int bareInferredLambdaDisabledDepth = 0;
    
    private final ItemParser<Expr> exprParser = new ItemParser<Expr>() {
        public Expr parse() { return parseExpr(); }
    };
    
    public ExpressionParser(ParserContext ctx) {
        this(ctx, null, null);
    }
    
    public ExpressionParser(ParserContext ctx, NativeFunctionCatalog globalRegistry) {
        this(ctx, globalRegistry, null);
    }
    
    public ExpressionParser(ParserContext ctx, NativeFunctionCatalog globalRegistry, StatementParser statementParser) {
        super(ctx);
        this.globalRegistry = globalRegistry;
        this.statementParser = statementParser;
        if (globalRegistry != null) {
            this.globalFunctionNames = globalRegistry.getGlobalFunctionNames();
        }
    }
    
    public void setStatementParser(StatementParser statementParser) {
        this.statementParser = statementParser;
    }
    
    @Override
    protected BaseParser createIsolatedParser(ParserContext isolatedCtx) {
        return new ExpressionParser(isolatedCtx, this.globalRegistry, this.statementParser);
    }

    public Expr parseExpr() {
        Token current = now();
        if (current == null) {
            return parsePrecedence(PREC_ASSIGNMENT);
        }

        if (bareInferredLambdaDisabledDepth == 0) {
            if (is(DOLLAR)) {
                Expr inferredLambdaExpr = tryParseBareInferredLambdaExpression();
                if (inferredLambdaExpr != null) return inferredLambdaExpr;
            }
        }
        if (is(ALL, ANY)) {
            Token nextToken = next();
            if (nextToken != null && is(nextToken, LPAREN)) {
                return parseMethodCall();
            }
            return parseBooleanChain();
        }

        Expr expr = parsePrecedence(PREC_ASSIGNMENT);

        if (expr instanceof RangeLiteral && is(COMMA)) {
            Token startToken = ((RangeLiteral) expr).rangeToken != null ?
                ((RangeLiteral) expr).rangeToken : now();
            List<Expr> ranges = new ArrayList<Expr>();
            ranges.add(expr);
            while (consume(COMMA)) {
                Expr nextRange = parsePrecedence(PREC_RANGE);
                if (!(nextRange instanceof RangeLiteral)) {
                    throw ErrorLogger.expectedRangeOperator(now());
                }
                ranges.add(nextRange);
                if (!is(COMMA)) break;
            }
            Tuple tuple = Factory.createTuple(ranges, startToken);
            tuple.setSpan(startToken.span);
            tuple.bareRanges = true;
            return tuple;
        }

        return expr;
    }

    private Expr parseConstructorCall() {
        Token classNameToken = now();
        String className = expect(ID).getText();
        expect(LPAREN);
        List<Expr> args;
        List<String> argNames;
        if (isNamedArgument()) {
            args = new ArrayList<Expr>();
            argNames = new ArrayList<String>();
            parseNamedArgumentList(args, argNames);
            expect(RPAREN);
        } else {
            args = parseList(exprParser, RPAREN);
            expect(RPAREN);
            argNames = new ArrayList<String>();
            for (int i = 0; i < args.size(); i++) argNames.add(null);
        }
        ConstructorCall call = Factory.createConstructorCall(className, args, classNameToken);
        call.argNames = argNames;
        call.setSpan(classNameToken.span); 
        return call;
    }

    private boolean isNamedArgument() {
        return like(ID, COLON);
    }

    private void parseNamedArgumentList(List<Expr> args, List<String> argNames) {
        do {
            String argName = expect(ID).getText();
            expect(COLON);
            Expr value = parseExpr();
            args.add(value);
            argNames.add(argName);
            if (!is(COMMA)) break;
            expect(COMMA);
        } while (!is(RPAREN));
    }

    public MethodCall parseMethodCall() {
        Token nameStartToken = now();
        String qualifiedNameStr = parseQualifiedNameOrKeyword();
        String methodName = qualifiedNameStr;
        
        if (qualifiedNameStr.contains(".")) {
            methodName = qualifiedNameStr.substring(qualifiedNameStr.lastIndexOf('.') + 1);
        }
        
        MethodCall call = Factory.createMethodCall(methodName, qualifiedNameStr, nameStartToken);
        call.setSpan(nameStartToken.span); 
        
        if (!qualifiedNameStr.contains(".") && globalFunctionNames != null && 
            globalFunctionNames.contains(methodName)) {
            call.isGlobal = true;
        }        
        expect(LPAREN);        
        if (isNamedArgument()) {
            parseNamedArgumentList(call.exprArgs, call.argNames);
            expect(RPAREN);
        } else {
            call.exprArgs = parseList(exprParser, RPAREN);
            expect(RPAREN);
            call.argNames = new ArrayList<String>();
            for (int i = 0; i < call.exprArgs.size(); i++) call.argNames.add(null);
        }
        return call;
    }

    private MethodCall parseSuperMethodCall() {
        Token superToken = now();
        expect(SUPER);
        expect(DOT);
        Token methodToken = now();
        String methodName;
        if (is(methodToken, ID)) methodName = expect(ID).getText();
        else if (canBeMethod(methodToken)) methodName = expect(KEYWORD).getText();
        else throw ErrorLogger.expectedMethodName(methodToken);
        
        MethodCall call = Factory.createMethodCall(methodName, "super." + methodName, superToken);
        call.isSuperCall = true;
        call.isGlobal = false;
        call.setSpan(superToken.span); 
        
        expect(LPAREN);
        if (isNamedArgument()) {
            parseNamedArgumentList(call.exprArgs, call.argNames);
            expect(RPAREN);
        } else {
            call.exprArgs = parseList(exprParser, RPAREN);
            expect(RPAREN);
            call.argNames = new ArrayList<String>();
            for (int i = 0; i < call.exprArgs.size(); i++) call.argNames.add(null);
        }
        return call;
    }

    private boolean isSuperMethodCall() {
        if (now() == null || !is(SUPER)) return false;
        if (!is(next(), DOT)) return false;
        Token nameToken = next(2);
        if (nameToken == null || !(is(nameToken, ID) || canBeMethod(nameToken))) return false;
        return is(next(3), LPAREN);
    }

    private String parseQualifiedNameOrKeyword() {
        Token token = now();
        if (canBeMethod(token)) {
            String name = expect(KEYWORD).getText();
            if (consume(DOT)) {
                StringBuilder fullName = new StringBuilder(name);
                fullName.append(".");
                fullName.append(expect(ID).getText());
                while (consume(DOT)) {
                    fullName.append(".");
                    fullName.append(expect(ID).getText());
                }
                return fullName.toString();
            }
            return name;
        }
        return parseQualifiedName();
    }

    public IndexAccess parseIndexAccessContinuation(Expr arrayExpr) {
        Token lbracketToken = expect(LBRACKET);
        Expr firstExpr = parsePrecedence(PREC_RANGE + 1);
        boolean isRange = is(TO);
        if (isRange) {
            firstExpr = parseRangeIndexRest(firstExpr, lbracketToken);
        }

        List<Expr> indices = new ArrayList<Expr>();
        indices.add(firstExpr);
        if (consume(COMMA)) {
            while (!is(RBRACKET)) {
                // A list that starts with a range holds only ranges.
                indices.add(isRange ? parseSingleRangeIndex() : parsePrecedence(PREC_ASSIGNMENT));
                if (is(COMMA)) consume();
                else if (!is(RBRACKET)) {
                    if (isRange) throw ErrorLogger.expectedRangeOperator(now());
                    throw ErrorLogger.expectedButFound(now(), "',' or ']'");
                }
            }
        }
        expect(RBRACKET);
        IndexAccess ia = Factory.createIndexAccess(arrayExpr, indices, lbracketToken);
        ia.setSpan(lbracketToken.span);
        return ia;
    }

    private RangeIndex parseRangeIndexRest(Expr start, Token spanToken) {
        Token rangeToken = expect(TO);
        Expr end = parsePrecedence(PREC_RANGE + 1);
        Expr step = null;
        Token stepToken = null;
        if (is(BY)) {
            stepToken = consume();
            step = parsePrecedence(PREC_RANGE + 1);
        }
        RangeIndex ri = Factory.createRangeIndex(step, start, end, stepToken, rangeToken);
        ri.setSpan(spanToken.span);
        return ri;
    }

    private RangeIndex parseSingleRangeIndex() {
        Token startToken = now();
        Expr start = parsePrecedence(PREC_RANGE + 1);
        if (!is(TO)) throw ErrorLogger.expectedRangeOperator(null);
        return parseRangeIndexRest(start, startToken);
    }

    private Expr parseIfExpr() {
        Token ifToken = expect(IF);
        Expr condition = parseExpr();
        
        Expr thenExpr;
        if (is(LBRACE)) {
            expect(LBRACE);
            thenExpr = parseExpr();
            expect(RBRACE);
        } else {
            thenExpr = parseExpr();
        }
        
        Token elseToken = expect(ELSE);
        Expr elseExpr;
        if (is(LBRACE)) {
            expect(LBRACE);
            elseExpr = parseExpr();
            expect(RBRACE);
        } else {
            elseExpr = parseExpr();
        }
        
        ExprIf exprIf = Factory.createIfExpr(condition, thenExpr, elseExpr, ifToken, elseToken);
        exprIf.setSpan(ifToken.span); 
        return exprIf;
    }

    public boolean isLambdaExpression() {
        return is(LAMBDA);
    }

    public Lambda parseLambdaSignature() {
        Token lambdaToken = expect(LAMBDA);
        SlotParser slotParser = new SlotParser(this);
        expect(LPAREN);
        
        LambdaParamsParseResult lambdaParams = parseLambdaParameters();
        List<Decl> parameters = lambdaParams.parameters;
        expect(RPAREN);
        
        if (!is(DOUBLE_COLON) && !is(TILDE_ARROW) && !is(LBRACE)) {
            Lambda lambda = Factory.createLambda(parameters, null, null, lambdaToken);
            lambda.inferParameters = lambdaParams.inferParameters;
            lambda.expressionBody = parseExprWithoutBareInferredLambda();
            lambda.setSpan(lambdaToken.span); 
            return lambda;
        }
        
        List<Decl> returnSlots = null;
        if (is(DOUBLE_COLON)) returnSlots = slotParser.parseSlotContract();
        
        Stmt body;
        Token tildeArrowToken = null;
        
        if (is(LBRACE)) {
            if (statementParser == null) throw new InternalError("INTERNAL ERROR: statementParser not available for lambda block");
            expect(LBRACE);
            Block block = new Block();
            while (!is(RBRACE) && !is(EOF)) {
                block.statements.add(statementParser.parseStmt());
            }
            expect(RBRACE);
            body = block;
        } else if (is(TILDE_ARROW)) {
            tildeArrowToken = expect(TILDE_ARROW);
            SlotAssignment slots = slotParser.parseParenthesizedSlotAssignments(tildeArrowToken);
            if (returnSlots != null) {
                slotParser.validateSlotCount(returnSlots, slots, tildeArrowToken);
            }
            Block block = new Block();
            block.statements.add(slots);
            body = block;
        } else {
            throw ErrorLogger.lambdaNeedsBody(now());
        }
        
        Lambda lambda = Factory.createLambda(parameters, returnSlots, body, lambdaToken);
        lambda.inferParameters = lambdaParams.inferParameters;
        lambda.setSpan(lambdaToken.span); 
        return lambda;
    }

    private LambdaParamsParseResult parseLambdaParameters() {
        List<Decl> parameters = new ArrayList<Decl>();
        boolean inferParameters = false;

        if (!is(RPAREN)) {
            Token current = now();
            boolean underscoreInferMarker = (is(UNDERSCORE) || (is(current, ID) && "_".equals(current.getText()))) && is(next(), RPAREN);
            if (underscoreInferMarker) {
                consume();
                inferParameters = true;
            } else {
                parameters = parseList(new ItemParser<Decl>() {
                    public Decl parse() { return parseLambdaParameter(); }
                }, RPAREN);
            }
        }
        return new LambdaParamsParseResult(parameters, inferParameters);
    }

    private Expr tryParseBareInferredLambdaExpression() {
        if (!is(DOLLAR)) return null;
        Token lambdaToken = now();
        Expr expressionBody = parsePrecedence(PREC_ASSIGNMENT);
        Lambda lambda = Factory.createLambda(new ArrayList<Decl>(), null, null, lambdaToken);
        lambda.inferParameters = true;
        lambda.expressionBody = expressionBody;
        lambda.setSpan(lambdaToken.span); 
        return lambda;
    }

    private Expr parseExprWithoutBareInferredLambda() {
        bareInferredLambdaDisabledDepth++;
        try {
            return parseExpr();
        } finally {
            bareInferredLambdaDisabledDepth--;
        }
    }

    private static final class LambdaParamsParseResult {
        private final List<Decl> parameters;
        private final boolean inferParameters;
        private LambdaParamsParseResult(List<Decl> parameters, boolean inferParameters) {
            this.parameters = parameters;
            this.inferParameters = inferParameters;
        }
    }

    private Decl parseLambdaParameter() {
        Token paramToken = now();
        boolean isMutable = false;
        if (is(LET)) { consume(); isMutable = true; }
        
        if (is(LPAREN)) {
            expect(LPAREN);
            List<String> tupleElements = new ArrayList<String>();
            if (!is(RPAREN)) {
                tupleElements = parseList(new ItemParser<String>() {
                    public String parse() { return expect(ID).getText(); }
                }, RPAREN);
            }
            expect(RPAREN);
            Decl param = Factory.createParam("_tuple", null, null, true, paramToken);
            param.isTupleDestructuring = true;
            param.tupleElements = tupleElements;
            param.isLambdaParameter = true;
            param.mutable = isMutable;
            param.setSpan(paramToken.span); 
            return param;
        }
        
        String paramName = expect(ID).getText();
        String paramType = null;
        List<String> typeConstraintTypes = null;
        
        if (consume(COLON)) {
            if (isTypeConstraint()) {
                typeConstraintTypes = parseTypeConstraint();
                paramType = "type";
            } else {
                paramType = parseTypeReference();
            }
        }
        
        Expr defaultValue = null;
        if (consume(ASSIGN)) {
            defaultValue = parseExpr();
        }
        
        boolean typeInferred = (paramType == null);
        Decl param;
        if (typeConstraintTypes != null) {
            param = Factory.createParamWithTypeConstraint(paramName, typeConstraintTypes, defaultValue, typeInferred, paramToken);
        } else {
            param = Factory.createParam(paramName, paramType, defaultValue, typeInferred, paramToken);
        }
        param.isLambdaParameter = true;
        param.hasDefaultValue = (defaultValue != null);
        param.mutable = isMutable;
        param.setSpan(paramToken.span); 
        return param;
    }

    private Expr parseRangeLiteral(Expr start) {
        Token rangeToken = null;
        if (is(TO)) rangeToken = expect(TO);
        else throw ErrorLogger.expectedRangeOperator(now());
        
        Expr end = parseExpr();
        Expr step = null;
        Token stepToken = null;
        if (is(BY)) {
            stepToken = consume();
            step = parseExpr();
        }
        
        if (start == null || end == null) throw ErrorLogger.rangeNeedsStartAndEnd(rangeToken);
        
        RangeLiteral range = Factory.createRange(step, start, end, stepToken, rangeToken);
        range.rangeToken = rangeToken;
        if (rangeToken != null) range.setSpan(rangeToken.span); 
        return range;
    }

    private Expr parseArrayLiteral() {
        Token lbracketToken = expect(LBRACKET);
        List<Expr> elements = new ArrayList<Expr>();
        if (!is(RBRACKET)) {
            Expr first = parseExpr();
            if (is(TO)) elements.add(parseRangeLiteral(first));
            else if (first instanceof Tuple && ((Tuple) first).bareRanges) elements.addAll(((Tuple) first).elements);
            else elements.add(first);
            
            while (consume(COMMA)) {
                Expr next = parseExpr();
                if (is(TO)) elements.add(parseRangeLiteral(next));
                else elements.add(next);
            }
        }
        expect(RBRACKET);
        Array array = Factory.createArray(elements, lbracketToken);
        array.setSpan(lbracketToken.span); 
        return array;
    }

    public Expr parsePrimaryExpr() {
        Expr baseExpr;
        Token startToken = now();
        
        if (startToken == null) throw ErrorLogger.unexpectedEndInPrimary(startToken);
        
        // Number and text literals can never begin a super/this/constructor/method-call form
        // (each of those requires an identifier, 'super' or 'this' first), so skip those lookaheads.
        boolean literalStart = startToken.type == INT_LIT || startToken.type == FLOAT_LIT || startToken.type == TEXT_LIT;
        // Likewise an identifier token (never a keyword or symbol) cannot match the symbol/keyword/literal
        // branches below, so those checks are skipped for the most common primary expression.
        boolean idStart = startToken.type == ID;

        if (!idStart && is(LAMBDA)) baseExpr = parseLambdaSignature();
        else if (!literalStart && !idStart && isSuperMethodCall()) baseExpr = parseSuperMethodCall();
        else if (!idStart && is(SUPER)) {
            Token superToken = expect(SUPER);
            baseExpr = Factory.createSuperExpr(superToken);
            baseExpr.setSpan(superToken.span);
        }
        else if (!literalStart && isThisKeyword()) baseExpr = parseThisExpr();
        else if (!literalStart && isConstructorCall() && !isMethodCallFollows()) baseExpr = parseConstructorCall();
        else if (!idStart && is(LBRACKET)) baseExpr = parseArrayLiteral();
        else if (!literalStart && isMethodCallFollows()) baseExpr = parseMethodCall();
        else if (!idStart && is(IF)) baseExpr = parseIfExpr();
        else if (!idStart && is(INT_LIT)) {
            Token intToken = expect(INT_LIT);
            String intText = intToken.getText();
            try {
                int intValue = Integer.parseInt(intText);
                baseExpr = Factory.createLiteral(intValue, intToken);
            } catch (NumberFormatException e1) {
                try {
                    long longValue = Long.parseLong(intText);
                    baseExpr = Factory.createLiteral(longValue, intToken);
                } catch (NumberFormatException e2) {
                    Numeric bigValue = Numeric.valueOf(intText);
                    baseExpr = Factory.createLiteral(bigValue, intToken);
                }
            }
            baseExpr.setSpan(intToken.span);
        }
        else if (!idStart && is(FLOAT_LIT)) {
            Token floatToken = expect(FLOAT_LIT);
            String floatText = floatToken.getText();
            Object resolvedValue = resolveFloatLiteralValue(floatText);
            if (resolvedValue instanceof Numeric) {
                baseExpr = Factory.createLiteral((Numeric) resolvedValue, floatToken);
            } else {
                try {
                    Numeric value = Numeric.valueOf(floatText);
                    baseExpr = Factory.createLiteral(value, floatToken);
                } catch (NumberFormatException e) {
                    throw ErrorLogger.invalidType(floatToken);
                }
            }
            baseExpr.setSpan(floatToken.span);
        }
        else if (!idStart && is(TRUE)) {
            Token trueToken = expect(TRUE);
            baseExpr = Factory.createLiteral(true, trueToken);
            baseExpr.setSpan(trueToken.span);
        }
        else if (!idStart && is(FALSE)) {
            Token falseToken = expect(FALSE);
            baseExpr = Factory.createLiteral(false, falseToken);
            baseExpr.setSpan(falseToken.span);
        }
        else if (!idStart && is(NONE)) {
            Token noneToken = expect(NONE);
            baseExpr = Factory.createNoneLiteral(noneToken);
            baseExpr.setSpan(noneToken.span);
        }
        else if (!idStart && is(INT, TEXT, FLOAT, BOOL, TYPE, I8, I16, I32, I64, U8, U16, U32, U64, F32, F64)) {
            Token typeToken = now();
            if (isTypeConstraint()) {
                List<String> allowedTypes = parseTypeConstraint();
                baseExpr = Factory.createTypeConstraint(allowedTypes);
                baseExpr.setSpan(typeToken.span);
            } else {
                String typeName = expect(KEYWORD).getText();
                baseExpr = Factory.createLiteral(typeName, typeToken);
                baseExpr.setSpan(typeToken.span);
                typeNameNodes.add(baseExpr);
            }
        }
        else if (is(ID) || canBeMethod(now())) {
            if (isMethodCallFollows()) baseExpr = parseMethodCall();
            else {
                Token idToken = now();
                String idName = is(KEYWORD) ? expect(KEYWORD).getText() : expect(ID).getText();
                baseExpr = Factory.createIdentifier(idName, idToken);
                baseExpr.setSpan(idToken.span);
            }
        }
        else if (is(TEXT_LIT, INTERPOL)) {
            Token textToken = now();
            if (textToken.type == INTERPOL && textToken.hasChildTokens()) {
                List<Expr> parts = new ArrayList<Expr>();
                for (Token part : textToken.getChildTokens()) {
                    if (part.type == TEXT_LIT) {
                        Expr lit = Factory.createLiteral(part.getText(), false, part);
                        lit.setSpan(part.span);
                        parts.add(lit);
                    } else if (part.type == INTERPOL && part.hasInterpolation()) {
                        String exprStr = part.getInterpolationExpression();
                        if (isSimpleIdentifier(exprStr)) {
                            Expr id = interpolatedName(exprStr, part);
                            id.setSpan(part.span);
                            parts.add(id);
                        } else {
                            MainLexer tempLexer = new MainLexer(part.getInterpolationChars(), true);
                            List<Token> exprTokens = tempLexer.tokenize();
                            ParserContext subCtx = new ParserContext(exprTokens);
                            subCtx.inheritBindings(ctx);
                            ExpressionParser subParser = new ExpressionParser(subCtx, globalRegistry, null);
                            subParser.setStatementParser(statementParser);
                            parts.add(subParser.parseExpr());
                        }
                    }
                }
                if (parts.isEmpty()) {
                    baseExpr = Factory.createLiteral("", false, textToken);
                    baseExpr.setSpan(textToken.span);
                } else if (parts.size() == 1) {
                    baseExpr = parts.get(0);
                } else {
                    baseExpr = parts.get(0);
                    for (int i = 1; i < parts.size(); i++) {
                        baseExpr = Factory.createBinaryOp(baseExpr, "+", parts.get(i), textToken);
                        baseExpr.setSpan(textToken.span);
                    }
                }
                consume();
            }
            else if (textToken.type == INTERPOL && textToken.hasInterpolation()) {
                String exprStr = textToken.getInterpolationExpression();
                if (isSimpleIdentifier(exprStr)) {
                    baseExpr = interpolatedName(exprStr, textToken);
                    baseExpr.setSpan(textToken.span);
                } else {
                    MainLexer tempLexer = new MainLexer(textToken.getInterpolationChars(), true);
                    List<Token> exprTokens = tempLexer.tokenize();
                    ParserContext subCtx = new ParserContext(exprTokens);
                    subCtx.inheritBindings(ctx);
                    ExpressionParser subParser = new ExpressionParser(subCtx, globalRegistry, null);
                    subParser.setStatementParser(statementParser);
                    baseExpr = subParser.parseExpr();
                }
                consume();
            }
            else {
                String text = textToken.getText();
                if (text.startsWith("|\"") && text.endsWith("\"|")) baseExpr = handleMultilineTextInterpolation(textToken);
                else {
                    baseExpr = Factory.createLiteral(text, false, textToken);
                    baseExpr.setSpan(textToken.span);
                }
                consume();
            }
        }
        else if (is(DOLLAR)) {
            Token dollarToken = expect(DOLLAR);
            Token nameToken = expect(ID);
            baseExpr = Factory.createIdentifier("$" + nameToken.getText(), dollarToken);
            baseExpr.setSpan(dollarToken.span);
        }
        else if (is(LPAREN)) {
            if (isTypeCast()) baseExpr = parseTypeCast();
            else {
                Token lparenToken = expect(LPAREN);
                Expr firstExpr = parseExpr();
                if (consume(COMMA)) {
                    List<Expr> elements = new ArrayList<Expr>();
                    elements.add(firstExpr);
                    elements.addAll(parseList(exprParser, RPAREN));
                    if (elements.size() == 1 && !is(RPAREN)) throw ErrorLogger.expectedExpression(now());
                    expect(RPAREN);
                    baseExpr = Factory.createTuple(elements, lparenToken);
                    baseExpr.setSpan(lparenToken.span);
                } else {
                    expect(RPAREN);
                    baseExpr = firstExpr;
                }
            }
        }
        else throw ErrorLogger.invalidExpression(startToken);
        
        while (now() != null && is(LPAREN)) {
            Token lparenToken = expect(LPAREN);
            List<Expr> args;
            List<String> argNames;
            if (isNamedArgument()) {
                args = new ArrayList<Expr>();
                argNames = new ArrayList<String>();
                parseNamedArgumentList(args, argNames);
                expect(RPAREN);
            } else {
                args = parseList(exprParser, RPAREN);
                expect(RPAREN);
                argNames = new ArrayList<String>();
                for (int i = 0; i < args.size(); i++) argNames.add(null);
            }
            // A call on a lambda literal (`\() :: r: int { ... }()`) invokes the value itself.
            String callName = (baseExpr instanceof Lambda) ? "__invoke" : "";
            MethodCall call = Factory.createMethodCall(callName, callName, lparenToken);
            call.target = baseExpr;
            call.exprArgs = args;
            call.argNames = argNames;
            call.setSpan(lparenToken.span); 
            baseExpr = call;
        }
        
        Token shouldBeDot = now();
        if (shouldBeDot == null) return baseExpr;

        while (now() != null && is(DOT)) {
            Token dotToken = expect(DOT);
            Expr property = parsePrimaryExpr();
            baseExpr = Factory.createPropertyAccess(baseExpr, property, dotToken);
            baseExpr.setSpan(dotToken.span);
        }

        while (now() != null && (is(LBRACKET) || (is(LPAREN) && baseExpr instanceof IndexAccess))) {
            if (is(LBRACKET)) baseExpr = parseIndexAccessContinuation(baseExpr);
            else baseExpr = parseValueInvocation(baseExpr);
        }

        return baseExpr;
    }

    /** Calls a function value taken from an index, such as ode[0](t, y). */
    private Expr parseValueInvocation(Expr callee) {
        Token lparenToken = now();
        MethodCall call = Factory.createMethodCall("__invoke", "__invoke", lparenToken);
        call.target = callee;
        expect(LPAREN);
        call.exprArgs = parseList(exprParser, RPAREN);
        expect(RPAREN);
        call.setSpan(lparenToken.span);
        return call;
    }

    private boolean isSimpleIdentifier(String s) {
        if (s == null || s.isEmpty()) return false;
        char first = s.charAt(0);
        if (Character.isDigit(first)) return false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (!((c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || 
                  (c >= '0' && c <= '9') || c == '_')) {
                return false;
            }
        }
        return true;
    }
    
    private Expr handleMultilineTextInterpolation(Token token) {
        String fullText = token.getText();
        if (!fullText.startsWith("|\"") || !fullText.endsWith("\"|")) {
            Expr lit = Factory.createLiteral(fullText, false, token);
            lit.setSpan(token.span);
            return lit;
        }
        if (token.hasChildTokens()) return handleInterpolatedTextWithTokens(token);
        return parseInterpolatedText(token);
    }

    private Expr handleInterpolatedTextWithTokens(Token token) {
        List<Token> exprTokens = token.getChildTokens();
        if (exprTokens == null || exprTokens.isEmpty()) {
            Expr lit = Factory.createLiteral(token.getText(), false, token);
            lit.setSpan(token.span);
            return lit;
        }
        List<Expr> parts = new ArrayList<Expr>();
        String fullText = token.getText();
        if (fullText.startsWith("\"") && fullText.endsWith("\"")) fullText = fullText.substring(1, fullText.length() - 1);
        else if (fullText.startsWith("|\"") && fullText.endsWith("\"|")) fullText = fullText.substring(2, fullText.length() - 2);
        
        int braceCount = 0;
        StringBuilder currentText = new StringBuilder();
        boolean inEscape = false;
        
        for (int i = 0; i < fullText.length(); i++) {
            char c = fullText.charAt(i);
            if (inEscape) { currentText.append('\\').append(c); inEscape = false; }
            else if (c == '\\') inEscape = true;
            else if (c == '{') {
                if (braceCount == 0) {
                    if (currentText.length() > 0) {
                        Expr lit = Factory.createLiteral(currentText.toString(), false, token);
                        lit.setSpan(token.span);
                        parts.add(lit);
                        currentText.setLength(0);
                    }
                    braceCount++;
                } else currentText.append(c);
            } else if (c == '}') {
                if (braceCount == 1) {
                    if (!exprTokens.isEmpty()) {
                        Token exprToken = exprTokens.get(0);
                        if (exprToken.getChildTokens() != null && !exprToken.getChildTokens().isEmpty()) {
                            parts.add(parsePreTokenizedInterpolation(exprToken));
                        } else {
                            Expr id = interpolatedName(exprToken.getText(), exprToken);
                            id.setSpan(token.span);
                            parts.add(id);
                        }
                    } else {
                        Expr lit = Factory.createLiteral("", false, token);
                        lit.setSpan(token.span);
                        parts.add(lit);
                    }
                    braceCount = 0;
                } else currentText.append(c);
            } else currentText.append(c);
        }
        if (currentText.length() > 0) {
            Expr lit = Factory.createLiteral(currentText.toString(), false, token);
            lit.setSpan(token.span);
            parts.add(lit);
        }
        if (parts.isEmpty()) {
            Expr lit = Factory.createLiteral("", false, token);
            lit.setSpan(token.span);
            return lit;
        } else if (parts.size() == 1) return parts.get(0);
        
        Expr result = parts.get(0);
        for (int i = 1; i < parts.size(); i++) {
            result = Factory.createBinaryOp(result, "+", parts.get(i), token);
            result.setSpan(token.span);
        }
        return result;
    }

    private Expr parsePreTokenizedInterpolation(Token token) {
        List<Token> exprTokens = token.getChildTokens();
        if (exprTokens == null || exprTokens.isEmpty()) throw ErrorLogger.interpolationNoChildTokens(token);
        ParserContext subCtx = new ParserContext(exprTokens);
        subCtx.inheritBindings(ctx);
        ExpressionParser subParser = new ExpressionParser(subCtx, globalRegistry, statementParser);
        Expr result = subParser.parseExpr();
        if (!subParser.ctx.atEOF()) throw ErrorLogger.extraTokensInInterpolation(token);
        return result;
    }

    private Expr parseInterpolatedText(Token token) {
        String text = token.getText();
        if (text.startsWith("\"") && text.endsWith("\"")) text = text.substring(1, text.length() - 1);
        else if (text.startsWith("|\"") && text.endsWith("\"|")) text = text.substring(2, text.length() - 2);
        
        List<Expr> parts = new ArrayList<Expr>();
        StringBuilder current = new StringBuilder();
        int pos = 0;
        boolean inEscape = false;
        
        while (pos < text.length()) {
            char c = text.charAt(pos);
            if (inEscape) {
                switch (c) {
                    case 'n': current.append('\n'); break;
                    case 't': current.append('\t'); break;
                    case 'r': current.append('\r'); break;
                    case 'b': current.append('\b'); break;
                    case 'f': current.append('\f'); break;
                    case '\\': current.append('\\'); break;
                    case '"': current.append('"'); break;
                    case '{': current.append('{'); break;
                    case 'u':
                        UnicodeEscapeParseResult unicodeResult = decodeUnicodeEscape(text, pos, token);
                        current.append(unicodeResult.text);
                        pos = unicodeResult.nextPos;
                        inEscape = false;
                        continue;
                    default: current.append('\\').append(c); break;
                }
                inEscape = false;
                pos++;
                continue;
            }
            if (c == '\\') { inEscape = true; pos++; }
            else if (c == '{') {
                if (current.length() > 0) {
                    Expr lit = Factory.createLiteral(current.toString(), false, token);
                    lit.setSpan(token.span);
                    parts.add(lit);
                    current.setLength(0);
                }
                int end = text.indexOf('}', pos + 1);
                if (end == -1) throw ErrorLogger.unclosedInterpolation(token);
                String exprText = text.substring(pos + 1, end);
                Expr expr = parseInterpolationExpressionDirectly(exprText, token);
                parts.add(expr);
                pos = end + 1;
            } else { current.append(c); pos++; }
        }
        if (inEscape) current.append('\\');
        if (current.length() > 0) {
            Expr lit = Factory.createLiteral(current.toString(), false, token);
            lit.setSpan(token.span);
            parts.add(lit);
        }
        if (parts.isEmpty()) {
            Expr lit = Factory.createLiteral("", false, token);
            lit.setSpan(token.span);
            return lit;
        } else if (parts.size() == 1) return parts.get(0);
        
        Expr result = parts.get(0);
        for (int i = 1; i < parts.size(); i++) {
            result = Factory.createBinaryOp(result, "+", parts.get(i), null);
            result.setSpan(token.span);
        }
        return result;
    }
    
    /** A plain `{name}` in text: what match-where bound the name to, else the variable. */
    private Expr interpolatedName(String name, Token at) {
        Object bound = ctx.boundValue(name);
        if (bound instanceof Long) return Factory.createLiteral(String.valueOf(bound), false, at);
        return Factory.createIdentifier(bound == null ? name : (String) bound, at);
    }

    private int hexValue(char ch) {
        if (ch >= '0' && ch <= '9') return ch - '0';
        if (ch >= 'a' && ch <= 'f') return ch - 'a' + 10;
        if (ch >= 'A' && ch <= 'F') return ch - 'A' + 10;
        return -1;
    }
    
    private int parseUnicodeUnit(String text, int start, Token token) {
        if (start + 4 > text.length()) throw ErrorLogger.incompleteUnicodeEscape(token);
        int value = 0;
        for (int i = 0; i < 4; i++) {
            int digit = hexValue(text.charAt(start + i));
            if (digit < 0) throw ErrorLogger.invalidUnicodeEscape(token);
            value = (value << 4) + digit;
        }
        return value;
    }
    
    private UnicodeEscapeParseResult decodeUnicodeEscape(String text, int escapePos, Token token) {
        int firstUnit = parseUnicodeUnit(text, escapePos + 1, token);
        int nextPos = escapePos + 5;
        if (Character.isLowSurrogate((char)firstUnit)) throw ErrorLogger.unexpectedLowSurrogate(token);
        if (Character.isHighSurrogate((char)firstUnit)) {
            if (nextPos + 5 >= text.length()) throw ErrorLogger.missingLowSurrogate(token);
            if (text.charAt(nextPos) != '\\' || text.charAt(nextPos + 1) != 'u') throw ErrorLogger.expectedLowSurrogateEscape(token);
            int secondUnit = parseUnicodeUnit(text, nextPos + 2, token);
            if (!Character.isLowSurrogate((char)secondUnit)) throw ErrorLogger.invalidLowSurrogate(token);
            return new UnicodeEscapeParseResult(new String(new char[] {(char)firstUnit, (char)secondUnit}), nextPos + 6);
        }
        return new UnicodeEscapeParseResult(String.valueOf((char)firstUnit), nextPos);
    }

    private Expr parseInterpolationExpressionDirectly(String exprText, Token textToken) {
        cod.compiler.lexer.MainLexer tempLexer = new cod.compiler.lexer.MainLexer(exprText, true);
        List<Token> tokens = tempLexer.tokenize();
        if (tokens.isEmpty()) {
            Expr lit = Factory.createLiteral("", false, textToken);
            lit.setSpan(textToken.span);
            return lit;
        }
        ParserContext subCtx = new ParserContext(tokens);
        subCtx.inheritBindings(ctx);
        ExpressionParser subParser = new ExpressionParser(subCtx, globalRegistry, statementParser);
        return subParser.parseExpr();
    }

    private boolean isThisKeyword() {
        Token current = now();
        if (current == null) return false;
        if (is(current, THIS)) return true;
        // ID '.' THIS, spelled out directly (same result as like(ID, DOT, THIS), no array allocation)
        if (current.type != ID) return false;
        Token afterId = next(1);
        if (afterId == null || !is(afterId, DOT)) return false;
        Token afterDot = next(2);
        return afterDot != null && is(afterDot, THIS);
    }

    private Expr parseThisExpr() {
        String className = null;
        if (like(ID, DOT, THIS)) {
            Token classNameToken = expect(ID);
            className = classNameToken.getText();
            expect(DOT);
            Token thisToken = expect(THIS);
            Expr expr = Factory.createThisExpr(className, thisToken);
            expr.setSpan(thisToken.span);
            return expr;
        }
        Token thisToken = expect(THIS);
        Expr expr = Factory.createThisExpr(null, thisToken);
        expr.setSpan(thisToken.span);
        return expr;
    }

    private Object resolveFloatLiteralValue(String literal) {
        if (literal.contains(".")) return null;
        String baseValueStr;
        String suffix;
        int exponent = 0;
        
        if (literal.endsWith("Qi")) { suffix = "Qi"; baseValueStr = literal.substring(0, literal.length() - 2); exponent = 18; } 
        else {
            char lastChar = literal.charAt(literal.length() - 1);
            if (lastChar == 'K' || lastChar == 'M' || lastChar == 'B' || lastChar == 'T' || lastChar == 'Q') {
                suffix = String.valueOf(lastChar);
                baseValueStr = literal.substring(0, literal.length() - 1);
                if ("K".equals(suffix)) exponent = 3;
                else if ("M".equals(suffix)) exponent = 6;
                else if ("B".equals(suffix)) exponent = 9;
                else if ("T".equals(suffix)) exponent = 12;
                else if ("Q".equals(suffix)) exponent = 15;
            } else return null;
        }
        try {
            Numeric base = Numeric.valueOf(baseValueStr);
            Numeric multiplier = Numeric.fromLong(10).pow(exponent);
            return base.multiply(multiplier);
        } catch (Exception e) {
            return null;
        }
    }

    /** Type keywords (int, text, ...) parse as literals; these nodes are types, not values. */
    private final java.util.Set<Expr> typeNameNodes =
        java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<Expr, Boolean>());

    private Expr parsePrecedence(int precedence) {
        // The lists are only needed once an infix operator is found; most calls parse a single
        // operand, so they are created lazily.
        List<Expr> operands = null;
        List<Token> operators = null;
        Expr first = parsePrefix();

        while (true) {
            int startPosition = getPosition();
            Token op = now();
            if (op == null) break;
            int opPrecedence = getPrecedence(op);
            if (opPrecedence < precedence || !isReducibleInfixOperator(op)) break;

            if (operands == null) {
                operands = new ArrayList<Expr>();
                operators = new ArrayList<Token>();
                operands.add(first);
            }

            if (is(op, EQ, NEQ, GT, LT, GTE, LTE) && isChainComparison(1)) {
                Expr chainLeft = reduceFlatExpression(operands, operators);
                return parseComparisonChain(chainLeft);
            }

            if (is(TO)) {
                Expr rangeStart = reduceFlatExpression(operands, operators);
                operands.clear();
                operators.clear();
                
                Token rangeToken = consume();
                Expr end = parsePrecedence(PREC_RANGE + 1);
                Expr step = null;
                Token stepToken = null;
                
                if (is(BY)) {
                    stepToken = consume();
                    step = parsePrecedence(PREC_RANGE + 1);
                }
                
                RangeLiteral range = Factory.createRange(step, rangeStart, end, stepToken, rangeToken);
                range.rangeToken = rangeToken;
                range.setSpan(rangeToken.span); 
                operands.add(range);
                continue;
            }

            if (is(op, EQ, NEQ) && isAlternativesAhead(operators, opPrecedence)) {
                Token opTok = consume();
                Expr subject = operands.get(operands.size() - 1);
                List<Expr> alternatives = new ArrayList<Expr>();
                alternatives.add(Factory.createBinaryOp(subject, opTok.getText(), parsePrefix(), opTok));
                while (is(now(), PIPE)) {
                    consume();
                    alternatives.add(Factory.createBinaryOp(subject, opTok.getText(), parsePrefix(), opTok));
                }
                // x == a|b|c is any of the alternatives; x != a|b|c is none of them.
                operands.set(operands.size() - 1,
                    Factory.createBooleanChain(is(opTok, NEQ), alternatives, opTok));
                continue;
            }

            operators.add(consume());
            operands.add(parsePrefix());

            if (getPosition() == startPosition) throw ErrorLogger.operatorPrecedenceStuck(now());
        }
        return operands == null ? first : reduceFlatExpression(operands, operators);
    }

    private Expr parseComparisonChain(Expr first) {
        List<Expr> expressions = new ArrayList<Expr>();
        List<String> operators = new ArrayList<String>();
        Token firstToken = now();
        expressions.add(first);
        
        while (true) {
            int startPosition = getPosition();
            Token opToken = now();
            if (opToken == null) break;
            if (!is(opToken, EQ, NEQ, GT, LT, GTE, LTE)) break;
            
            operators.add(opToken.getText());
            consume();
            Expr nextExpr = parsePrecedence(PREC_COMPARISON + 1);
            expressions.add(nextExpr);
            
            Token nextToken = now();
            if (nextToken == null) break;
            if (!is(nextToken, EQ, NEQ, GT, LT, GTE, LTE)) break;
            if (getPosition() == startPosition) throw ErrorLogger.operatorPrecedenceStuck(now());
        }
        Expr chain = Factory.createChainedComparison(expressions, operators, firstToken);
        chain.setSpan(firstToken.span);
        return chain;
    }

    private Expr reduceFlatExpression(List<Expr> operands, List<Token> operators) {
        if (operands.isEmpty()) throw ErrorLogger.expectedExpression(now());
        if (operators.isEmpty()) return operands.get(0);

        for (int reductionPrecedence : REDUCTION_PRECEDENCE_ORDER) {
            reduceAtPrecedence(operands, operators, reductionPrecedence);
        }

        if (!operators.isEmpty()) throw ErrorLogger.invalidExpressionNearOperator(operators.get(0));
        if (operands.size() != 1) throw ErrorLogger.invalidExpressionStructure(now());
        return operands.get(0);
    }

    private void reduceAtPrecedence(List<Expr> operands, List<Token> operators, int precedence) {
        if (operators.isEmpty()) return;
        List<Expr> newOperands = new ArrayList<Expr>();
        List<Token> newOperators = new ArrayList<Token>();
        Expr current = operands.get(0);
        for (int i = 0; i < operators.size(); i++) {
            Token op = operators.get(i);
            Expr right = operands.get(i + 1);

            if (getPrecedence(op) == precedence) {
                if (is(op, IS)) {
                    if (containsValueLiteral(right)) throw ErrorLogger.isTestsValue(op);
                    current = Factory.createBinaryOp(current, IS.toString(), right, op);
                }
                else current = Factory.createBinaryOp(current, op.getText(), right, op);
                current.setSpan(op.span);
            } else {
                newOperands.add(current);
                newOperators.add(op);
                current = right;
            }
        }
        newOperands.add(current);
        operands.clear();
        operands.addAll(newOperands);
        operators.clear();
        operators.addAll(newOperators);
    }

    /**
     * At `==` or `!=` whose right side starts an alternatives list: the operators already in the
     * expression must bind looser than the comparison, so the subject is the whole last operand.
     */
    private boolean isAlternativesAhead(List<Token> operators, int opPrecedence) {
        if (operators != null) {
            for (Token prior : operators) {
                if (getPrecedence(prior) >= opPrecedence) return false;
            }
        }
        return true;
    }

    /** True when a value (not a type name or `none`) appears in an `is` right-hand side. */
    private boolean containsValueLiteral(Expr e) {
        if (typeNameNodes.contains(e)) return false;
        if (e instanceof Literal) return ((Literal) e).kind != Literal.Kind.NONE;
        if (e instanceof BinaryOp) {
            BinaryOp b = (BinaryOp) e;
            return containsValueLiteral(b.left) || containsValueLiteral(b.right);
        }
        return false;
    }

    private boolean isReducibleInfixOperator(Token token) {
        if (token == null) return false;
        return any(
            is(token, IS), is(token, TO), is(token, PIPE),
            is(token, PLUS, MINUS, MUL, DIV, MOD, EQ, NEQ, GT, LT, GTE, LTE)
        );
    }

    private Expr parsePrefix() {
        Token current = now();
        if (current == null) throw ErrorLogger.unexpectedEndInPrefix(current);
        if (is(current, CARET_TILDE)) return parseSelfCall();
        
        if (is(BANG, PLUS, MINUS, AMPERSAND, MUL)) {
            Token opToken = consume();
            Expr operand = parsePrecedence(PREC_UNARY);
            Expr unary = Factory.createUnaryOp(opToken.getText(), operand, opToken);
            unary.setSpan(opToken.span);
            return unary;
        }
        return parsePrimaryExpr();
    }

    private MethodCall parseSelfCall() {
        Token caretTildeToken = expect(CARET_TILDE);
        Integer selfCallLevel = null;
        String selfCallLevelConstantName = null;
        if (is(INT_LIT)) {
            Token levelToken = expect(INT_LIT);
            try { selfCallLevel = Integer.valueOf(levelToken.getText()); } 
            catch (NumberFormatException e) { throw ErrorLogger.invalidSelfCallLevel(levelToken.getText(), levelToken); }
        } else if (is(ID)) {
            Token levelToken = expect(ID);
            selfCallLevelConstantName = levelToken.getText();
        }
        if (!is(LPAREN)) throw ErrorLogger.selfCallNeedsParens(caretTildeToken);

        MethodCall call = Factory.createMethodCall(SELF_CALL_PLACEHOLDER, SELF_CALL_PLACEHOLDER, caretTildeToken);
        call.isSelfCall = true;
        call.selfCallLevel = selfCallLevel;
        call.selfCallLevelConstantName = selfCallLevelConstantName;
        call.setSpan(caretTildeToken.span);

        expect(LPAREN);
        if (isNamedArgument()) {
            parseNamedArgumentList(call.exprArgs, call.argNames);
            expect(RPAREN);
        } else {
            call.exprArgs = parseList(exprParser, RPAREN);
            expect(RPAREN);
            call.argNames = new ArrayList<String>();
            for (int i = 0; i < call.exprArgs.size(); i++) call.argNames.add(null);
        }
        if (is(now(), PLUS, MINUS, MUL, DIV, MOD, EQ, NEQ, GT, LT, GTE, LTE)) {
            throw ErrorLogger.invalidTrailingAfterSelfCall(now());
        }
        return call;
    }

    private Expr parseBooleanChain() {
        Token typeToken = now();
        boolean isAll = is(typeToken, ALL);
        consume();

        if (is(ID)) throw ErrorLogger.equalityChainsRemoved(now());
        else if (is(LBRACKET)) {
            expect(LBRACKET);
            List<Expr> expressions = new ArrayList<Expr>();
            if (!is(RBRACKET)) {
                expressions.add(parseExpr());
                if (!is(COMMA, RBRACKET)) throw ErrorLogger.booleanChainNeedsExpressions(now());
                while (consume(COMMA)) expressions.add(parseExpr());
            }
            expect(RBRACKET);
            Expr chain = Factory.createBooleanChain(isAll, expressions, typeToken);
            chain.setSpan(typeToken.span);
            return chain;
        } else throw ErrorLogger.booleanChainNeedsArrayOrBracket(now());
    }

    private Expr parseTypeCast() {
        Token lparenToken = expect(LPAREN);
        String type = parseTypeReference();
        expect(RPAREN);
        Expr expressionToCast = parsePrecedence(PREC_UNARY);
        Expr cast = Factory.createTypeCast(type, expressionToCast, lparenToken);
        cast.setSpan(lparenToken.span);
        return cast;
    }

    private boolean isConstructorCall() {
        Token first = now();
        if (first == null || !is(first, ID)) return false;
        // First character read straight from the token's source (an identifier's text is exactly that window)
        if (first.getLength() == 0 || Character.isLowerCase(first.source[first.start])) return false;
        Token afterId = next(1);
        return afterId != null && is(afterId, LPAREN);
    }

    private boolean isMethodCallFollows() {
        Token first = now();
        if (first == null || !(is(first, ID) || canBeMethod(first))) return false;
        if (isConstructorCall()) return false;
        int pos = 1;
        while (true) {
            Token dotToken = next(pos);
            if (dotToken == null || !is(dotToken, DOT)) break;
            pos++;
            Token afterDot = next(pos);
            if (afterDot == null || !(is(afterDot, ID) || canBeMethod(afterDot))) return false;
            pos++;
        }
        Token parenToken = next(pos);
        return parenToken != null && is(parenToken, LPAREN);
    }

    private boolean isTypeCast() {
        Token first = next(0);
        if (first == null || !is(first, LPAREN)) return false;
        Token second = next();
        if (second == null || !isTypeStart(second)) return false;
        int pos = getPosition();
        int parenDepth = 0;
        for (int i = 0; i < 50 && pos < tokens.size(); i++) {
            Token t = tokens.get(pos);
            if (t == null) return false;
            if (parenDepth > 0 && isIllegalTypeToken(t)) return false;
            if (is(t, LPAREN)) parenDepth++;
            else if (is(t, RPAREN)) {
                parenDepth--;
                if (parenDepth == 0) {
                    if (pos + 1 < tokens.size()) return isExprStart(tokens.get(pos + 1));
                    return false;
                }
            }
            pos++;
        }
        return false;
    }

    private boolean isIllegalTypeToken(Token t) {
        if (is(t, INT_LIT, FLOAT_LIT, TEXT_LIT, BOOL_LIT)) return true;
        if (is(t, PLUS, MINUS, MUL, DIV, MOD, EQ, NEQ, GT, LT, GTE, LTE)) return true;
        return false;
    }

    private int getPrecedence(Token token) {
        if (token == null) return 0;
        if (token.type == KEYWORD) {
            if (token.keyword == IS) return PREC_IS;
            if (token.keyword == TO) return PREC_RANGE;
            return 0;
        }
        if (token.type == SYMBOL) {
            if (token.symbol == PIPE) return PREC_PATTERN_OR;
            switch (token.symbol) {
                case EQ: case NEQ: 
                    if (isChainComparison(1)) return PREC_CHAIN;
                    return PREC_EQUALITY;
                case LT: case GT: case LTE: case GTE: 
                    if (isChainComparison(1)) return PREC_CHAIN;
                    return PREC_COMPARISON;
                case PLUS: case MINUS: return PREC_TERM;
                case MUL: case DIV: case MOD: return PREC_FACTOR;
                case LPAREN: case LBRACKET: return PREC_CALL;
                default: return 0;
            }
        }
        return 0;
    }

    private boolean isChainComparison(int offset) {
        Token currentOp = now();
        if (currentOp == null) return false;
        if (!is(currentOp, EQ, NEQ, GT, LT, GTE, LTE)) return false;
        int posOffset = offset;
        Token nextToken = next(posOffset);
        if (nextToken == null || !isExprStart(nextToken)) return false;
        
        while (true) {
            Token t = next(posOffset);
            if (t == null || t.type == EOF) break;
            if (is(t, RPAREN, RBRACE, RBRACKET, COMMA)) break;
            if (is(t, EQ, NEQ, GT, LT, GTE, LTE) && t != currentOp) return true;
            posOffset++;
        }
        return false;
    }
    
    public NativeFunctionCatalog getGlobalRegistry() {
        return globalRegistry;
    }
}