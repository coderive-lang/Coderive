// StatementParser.java
package cod.compiler.parser;


import cod.debug.DebugSystem;
import cod.compiler.ast.Factory;
import cod.compiler.validation.NamingValidator;
import cod.compiler.ast.node.*;
import cod.error.ErrorLogger;

import java.util.ArrayList;
import java.util.List;

import cod.source.Token;
import static cod.source.TokenType.*;
import cod.compiler.parser.context.*;

import static cod.source.TokenType.Symbol.*;
import static cod.source.TokenType.Keyword.*;

public class StatementParser extends BaseParser {

  private static final String LOG_TAG = "STMT_PARSER";

  public final ExpressionParser expressionParser;
  private final SlotParser slotParser;

  public StatementParser(ParserContext ctx, ExpressionParser expressionParser) {
    super(ctx);
    this.expressionParser = expressionParser;
    this.slotParser = new SlotParser(this);
    if (TRACE) DebugSystem.trace(LOG_TAG, "StatementParser initialized");
  }

  @Override
  protected BaseParser createIsolatedParser(ParserContext isolatedCtx) {
    ExpressionParser isolatedExprParser = new ExpressionParser(
        isolatedCtx, 
        this.expressionParser.getGlobalRegistry(),
        null
    );
    StatementParser isolatedStmtParser = new StatementParser(isolatedCtx, isolatedExprParser);
    isolatedExprParser.setStatementParser(isolatedStmtParser);
    return isolatedStmtParser;
  }

  public Stmt parseStmt() {
    return parseStmtInternal();
  }

  private Stmt parseStmtInternal() {
    if (TRACE) DebugSystem.trace(LOG_TAG, "parseStmtInternal() at position " + getPosition());
    checkIllegalDeclaration();

    if (like(IF)) return parseIfStmt();
    if (isMatchWhere()) return parseMatchWhere();
    if (like(FOR)) return parseForStmt();
    if (like(SKIP)) return parseSkipStmt();
    if (like(BREAK)) return parseBreakStmt();
    if (like(TILDE_ARROW, LPAREN, RPAREN)) return parseVoidReturn();

    if (is(LET) || is(FIN)) {
        return parseDeclaration();
    }

    if (like(TILDE_ARROW)) {
      return parseSlotAssignment();
    }

    if (like(ID, COLON, ASSIGN)) throw ErrorLogger.inferenceDeclarationRemoved(now());
    if (like(ID, COLON)) throw ErrorLogger.bareDeclarationRemoved(now());

    Expr target = expressionParser.parseExpr();

    if (is(now(), ASSIGN)) {
        Token assignToken = consume();
        Expr value = expressionParser.parseExpr();
        if (target instanceof Identifier && "_".equals(((Identifier) target).name)) {
            throw ErrorLogger.cannotAssignToUnderscore(assignToken);
        }
        Assign assign = Factory.createAssignment(target, value, false, assignToken);
        assign.setSpan(assignToken.span); 
        return assign;
    }

    return Factory.createExprStmt(target);
  }

  private Stmt parseVoidReturn() {
    Token tildeArrowToken = expect(TILDE_ARROW);
    expect(LPAREN);
    expect(RPAREN);
    SlotAssignment voidReturn = Factory.createSlotAssignment(tildeArrowToken);
    voidReturn.setSpan(tildeArrowToken.span); 
    return voidReturn;
  }

  private Stmt parseDeclaration() {
    Token startToken = now();
    boolean isMutable = false;
    boolean isImmutable = false;
    boolean isFin = false;
    
    if (is(FIN)) { consume(); isImmutable = true; isFin = true; } 
    else if (is(LET)) { consume(); isMutable = true; }
    
    List<DeclaratorInfo> declarators = parseDeclaratorList();

    if (isFin) {
        if (!is(ASSIGN)) throw ErrorLogger.missingInitializer("fin", now());
    }

    if (!is(ASSIGN)) {
        if (!isMutable || isFin) throw ErrorLogger.expectedEqualsInDecl(now());
        if (declarators.size() == 1) {
            DeclaratorInfo info = declarators.get(0);
            Decl d = createVarFromDeclarator(info, null);
            d.mutable = true;
            d.immutable = false;
            return new DeclStmt(d);
        }
        throw ErrorLogger.multiDeclNeedsInitialValue(now());
    }
    
    Token assignToken = expect(ASSIGN);
    List<Expr> values = parseValueList();

    List<DeclaratorInfo> flatDeclarators = flattenDeclarators(declarators);
    int varCount = flatDeclarators.size();
    int valCount = values.size();
    
    if (varCount > 1 && valCount == 1 && values.get(0) instanceof Tuple) {
        values = ((Tuple) values.get(0)).elements;
        valCount = values.size();
    }

    boolean isUnpacking = false;
    if (varCount != valCount) {
        if (valCount == 1) isUnpacking = true;
        else throw ErrorLogger.declarationCountMismatch(varCount, valCount, assignToken);
    }

    if (flatDeclarators.size() == 1 && !isUnpacking) {
        DeclaratorInfo info = flatDeclarators.get(0);
        Expr value = values.get(0);
        Decl d = createVarFromDeclarator(info, value);
        d.mutable = isMutable || info.mutable;
        d.immutable = isImmutable || info.immutable;
        
        if (d.immutable && value == null) throw ErrorLogger.immutableNeedsInitialValue(assignToken);
        
        return new DeclStmt(d);
    } else {
        return buildMultiDeclaration(flatDeclarators, values, isUnpacking, assignToken, isMutable, isImmutable);
    }
  }

  private List<DeclaratorInfo> parseDeclaratorList() {
    List<DeclaratorInfo> declarators = new ArrayList<DeclaratorInfo>();
    do {
        declarators.add(parseDeclarator());
    } while (consume(COMMA));
    return declarators;
  }

  private DeclaratorInfo parseDeclarator() {
    boolean hasLet = false;
    boolean hasFin = false;
    if (is(LET)) { consume(); hasLet = true; } 
    else if (is(FIN)) { consume(); hasFin = true; }

    if (is(LPAREN)) return parseGroupDeclarator(hasLet, hasFin);
    else return parseSimpleDeclarator(hasLet, hasFin);
  }

  private DeclaratorInfo parseGroupDeclarator(boolean groupLet, boolean groupFin) {
    expect(LPAREN);
    List<DeclaratorInfo> innerDeclarators = new ArrayList<DeclaratorInfo>();
    do {
        boolean innerLet = false;
        boolean innerFin = false;
        if (is(LET)) { consume(); innerLet = true; } 
        else if (is(FIN)) { consume(); innerFin = true; }
        
        DeclaratorInfo inner;
        if (is(LPAREN)) throw ErrorLogger.nestedGroupsNotAllowed(now());
        else inner = parseSimpleDeclarator(innerLet, innerFin);
        
        if (groupLet) inner.mutable = true;
        if (groupFin) inner.immutable = true;
        innerDeclarators.add(inner);
    } while (consume(COMMA));
    expect(RPAREN);

    DeclaratorInfo groupInfo = new DeclaratorInfo();
    groupInfo.isGroup = true;
    groupInfo.children = innerDeclarators;
    groupInfo.mutable = groupLet;
    groupInfo.immutable = groupFin;
    return groupInfo;
  }

  private DeclaratorInfo parseSimpleDeclarator(boolean hasLet, boolean hasFin) {
    Token nameToken = now();
    String varName = expect(ID).getText();
    NamingValidator.validateVariableDeclarationName(varName, nameToken);

    String explicitType = null;
    List<String> typeConstraintTypes = null;
    boolean isInferred = true;

    if (consume(COLON)) {
        isInferred = false;
        Token current = now();
        if (isTypeConstraint()) {
            typeConstraintTypes = parseTypeConstraint();
            explicitType = "type";
        } else if (isTypeStart(current)) {
            explicitType = parseTypeReference();
        } else {
            throw ErrorLogger.expectedTypeName(current);
        }
    }

    DeclaratorInfo info = new DeclaratorInfo();
    info.name = varName;
    info.explicitType = explicitType;
    info.typeConstraintTypes = typeConstraintTypes;
    info.isInferred = isInferred;
    info.mutable = hasLet;
    info.immutable = hasFin;
    info.nameToken = nameToken;
    info.isGroup = false;
    return info;
  }

  private List<DeclaratorInfo> flattenDeclarators(List<DeclaratorInfo> declarators) {
    List<DeclaratorInfo> flat = new ArrayList<DeclaratorInfo>();
    for (DeclaratorInfo info : declarators) {
        if (info.isGroup) flat.addAll(info.children);
        else flat.add(info);
    }
    return flat;
  }

  private Decl createVarFromDeclarator(DeclaratorInfo info, Expr value) {
    Token nameToken = info.nameToken;
    Decl d;
    if (info.typeConstraintTypes != null) {
        d = Factory.createVarWithTypeConstraint(info.name, info.typeConstraintTypes, value, nameToken);
        d.mutable = info.mutable;
        d.immutable = info.immutable;
        d.typeInferred = false;
    } else if (info.isInferred) {
        d = Factory.createVar(info.name, value, nameToken);
        d.type = null;
        d.typeInferred = true;
        d.mutable = info.mutable;
        d.immutable = info.immutable;
    } else if (info.explicitType != null) {
        d = Factory.createVar(info.name, value, nameToken);
        d.type = info.explicitType;
        d.typeInferred = false;
        d.mutable = info.mutable;
        d.immutable = info.immutable;
    } else {
        d = Factory.createVar(info.name, value, nameToken);
        d.mutable = info.mutable;
        d.immutable = info.immutable;
    }
    
    if (nameToken != null) d.setSpan(nameToken.span); 
    return d;
  }

  private Stmt buildMultiDeclaration(List<DeclaratorInfo> declarators, List<Expr> values, 
                                      boolean isUnpacking, Token assignToken,
                                      boolean isMutable, boolean isImmutable) {
    Assign assign = (Assign) Factory.createAssignment(
        Factory.createIdentifier("dummy", assignToken), values.get(0), true, assignToken);
    
    assign.setSpan(assignToken.span); 
    assign.isMulti = true;
    
    assign.leftExprs = new ArrayList<Expr>();
    assign.rightExprs = values;
    assign.explicitTypes = new ArrayList<String>();
    assign.mutableFlags = new ArrayList<Boolean>();
    
    for (DeclaratorInfo info : declarators) {
        assign.leftExprs.add(Factory.createIdentifier(info.name, info.nameToken));
        assign.explicitTypes.add(info.explicitType);
        assign.mutableFlags.add(isMutable || info.mutable);
    }
    
    return assign;
  }

  private List<Expr> parseValueList() {
    List<Expr> values = new ArrayList<Expr>();
    Expr firstValue = expressionParser.parseExpr();
    values.add(firstValue);
    
    if (firstValue instanceof Tuple) {
        Tuple tuple = (Tuple) firstValue;
        boolean allRanges = true;
        for (Expr elem : tuple.elements) {
            if (!(elem instanceof RangeLiteral)) { allRanges = false; break; }
        }
        if (allRanges) return values;
    }
    
    while (consume(COMMA)) {
        values.add(expressionParser.parseExpr());
    }
    
    return values;
  }

  private void checkIllegalDeclaration() {
    Token current = now();
    if (current.type != KEYWORD) return;
    if (is(current, IF, ELSE, FOR, SKIP, BREAK)) return;
    if (isTypeStart(current)) return;

    if (like(ANY, ID, ASSIGN) || like(ANY, ID, LBRACKET, RBRACKET)) {
        throw ErrorLogger.illegalReservedKeyword(current.getText(), current);
    }
  }

  private Stmt parseSkipStmt() {
    Token skipToken = expect(SKIP);
    Token nextToken = now();
    if (!(any(is(nextToken, EOF), is(nextToken, RBRACE)) || isStmtStart())) {
      throw ErrorLogger.nothingCanFollow("skip", skipToken);
    }
    return Factory.createSkipStmt(skipToken);
  }

  private Stmt parseBreakStmt() {
    Token breakToken = expect(BREAK);
    String target = null;
    if (is(ID)) target = expect(ID).getText();
    Token nextToken = now();
    if (!(any(is(nextToken, EOF), is(nextToken, RBRACE)) || isStmtStart())) {
      throw ErrorLogger.nothingCanFollow("break", breakToken);
    }
    Break breakStmt = new Break();
    breakStmt.target = target;
    return breakStmt;
  }

  private Stmt parseSlotAssignment() {
    Token tildeArrowToken = expect(TILDE_ARROW);
    return slotParser.parseSlotAssignmentsAsStmt(tildeArrowToken);
  }

  private Stmt parseIfStmt() {
    Token ifToken = expect(IF);
    Expr condition = expressionParser.parseExpr();
    StmtIf rootIfNode = Factory.createIfStmt(condition, ifToken);
    StmtIf currentNode = rootIfNode;

    parseControlFlowBlock(currentNode.thenBlock);

    while (is(ELSE)) {
        expect(ELSE);
        if (is(IF)) {
            StmtIf elseIfNode = (StmtIf) parseIfStmt();
            currentNode.elseBlock = new Block();
            currentNode.elseBlock.statements.add(elseIfNode);
            currentNode = elseIfNode;
        } else {
            parseControlFlowBlock(currentNode.elseBlock);
            break;
        }
    }
    return rootIfNode;
  }

  private static final int MAX_MATCH_EXPANSION = 1000;

  // "match" and "where" are ordinary names everywhere else.
  private boolean isMatchWhere() {
    return isWord(ctx.now(), "match") && ctx.next(1) != null && ctx.next(1).type == ID
        && isWord(ctx.next(2), "of");
  }

  private static boolean isWord(Token token, String word) {
    return token != null && word.equals(token.getText());
  }

  /**
   * match n of A to B [by S] where COND body else other
   *
   * The first value in range order that satisfies COND wins. Small literal ranges expand to an
   * if / else-if chain, which the loop optimizer sees as an ordinary conditional. Variable bounds
   * and larger ranges search with a loop at run time.
   */
  private Stmt parseMatchWhere() {
    Token matchToken = ctx.consume();
    String name = ctx.consume().getText();
    ctx.consume(); // of
    Expr values = expressionParser.parseExpr(); // "A to B [by S]" reads as one range value
    if (!(values instanceof RangeLiteral)) throw matchError("expected a range, A to B", matchToken);
    RangeLiteral range = (RangeLiteral) values;
    Expr from = range.start;
    Expr to = range.end;
    Expr step = range.step;
    if (!isWord(ctx.now(), "where")) throw matchError("expected 'where'", matchToken);
    ctx.consume();

    Long first = wholeLiteral(from);
    Long last = wholeLiteral(to);
    Long by = step == null ? null : wholeLiteral(step);
    if (first != null && last != null && (step == null || by != null)) {
      long stride = by != null ? by.longValue() : (first <= last ? 1 : -1);
      if (stride == 0 || (last - first) / stride < 0) {
        throw matchError("the step never reaches the end of the range", matchToken);
      }
      long count = (last - first) / stride + 1;
      if (count > 0 && count <= MAX_MATCH_EXPANSION) {
        return expandMatch(matchToken, name, first, stride, count);
      }
    }
    return searchMatch(matchToken, name, range);
  }

  private Stmt expandMatch(Token matchToken, String name, long from, long step, long count) {
    int start = getPosition();
    Object outerValue = ctx.boundValue(name); // set when an outer match uses the same name
    StmtIf root = null;
    StmtIf current = null;
    for (long k = 0; k < count; k++) {
      ctx.bindName(name, Long.valueOf(from + k * step));
      ctx.resetTo(start);
      StmtIf node = Factory.createIfStmt(expressionParser.parseExpr(), matchToken);
      parseControlFlowBlock(node.thenBlock);
      if (root == null) root = node;
      else current.elseBlock.statements.add(node);
      current = node;
    }
    ctx.bindName(name, outerValue);
    parseMatchElse(matchToken, current.elseBlock);
    return root;
  }

  /**
   * A search loop, then the body outside it, so break, skip and return in the body act on whatever
   * encloses the match.
   */
  private Stmt searchMatch(Token matchToken, String name, RangeLiteral range) {
    String candidate = ctx.hiddenName("candidate");
    String chosen = ctx.hiddenName("match");
    String found = ctx.hiddenName("found");
    Object outerValue = ctx.boundValue(name);

    ctx.bindName(name, candidate);
    ctx.resetTo(getPosition());
    StmtIf test = Factory.createIfStmt(expressionParser.parseExpr(), matchToken);
    test.thenBlock.statements.add(setHidden(chosen, Factory.createIdentifier(candidate, matchToken), matchToken));
    test.thenBlock.statements.add(setHidden(found, Factory.createLiteral(1, matchToken), matchToken));
    test.thenBlock.statements.add(Factory.createBreakStmt(matchToken));
    For search = Factory.createFor(candidate, range, matchToken, matchToken);
    search.body.statements.add(test);

    StmtIf result = Factory.createIfStmt(
        Factory.createBinaryOp(Factory.createIdentifier(found, matchToken), "==",
            Factory.createLiteral(1, matchToken), matchToken),
        matchToken);
    ctx.bindName(name, chosen);
    ctx.resetTo(getPosition());
    parseControlFlowBlock(result.thenBlock);
    ctx.bindName(name, outerValue);
    parseMatchElse(matchToken, result.elseBlock);

    // One statement must come back: an always-true if holds the three steps.
    StmtIf all = Factory.createIfStmt(Factory.createLiteral(true, matchToken), matchToken);
    all.thenBlock.statements.add(declareHidden(chosen, matchToken));
    all.thenBlock.statements.add(declareHidden(found, matchToken));
    all.thenBlock.statements.add(search);
    all.thenBlock.statements.add(result);
    return all;
  }

  private Stmt declareHidden(String name, Token at) {
    Decl d = Factory.createVar(name, Factory.createLiteral(0, at), at);
    d.mutable = true;
    return new DeclStmt(d);
  }

  private Stmt setHidden(String name, Expr value, Token at) {
    return Factory.createAssignment(Factory.createIdentifier(name, at), value, false, at);
  }

  private void parseMatchElse(Token matchToken, Block block) {
    ctx.resetTo(getPosition()); // re-read the current token without the binding
    if (!is(ELSE)) throw matchError("an 'else' branch is required", matchToken);
    expect(ELSE);
    parseControlFlowBlock(block);
  }

  /** The value of a whole number literal, possibly negated, or null. */
  private Long wholeLiteral(Expr e) {
    boolean negative = e instanceof Unary && "-".equals(((Unary) e).op);
    if (negative) e = ((Unary) e).operand;
    if (!(e instanceof Literal) || ((Literal) e).kind != Literal.Kind.INT) return null;
    String digits = String.valueOf(((Literal) e).value);
    if (!digits.matches("[0-9]{1,15}")) return null;
    long v = Long.parseLong(digits);
    return Long.valueOf(negative ? -v : v);
  }

  private cod.error.ParseError matchError(String message, Token at) {
    return new cod.error.ParseError("match-where: " + message, at.span.line, at.span.column);
  }

  private void parseControlFlowBlock(Block block) {
    if (is(LBRACE)) {
      expect(LBRACE);
      while (!is(RBRACE) && !is(EOF)) {
        int startPosition = getPosition();
        block.statements.add(parseStmtInternal());
        if (getPosition() == startPosition) {
            throw ErrorLogger.parserStuckInControlFlow(now());
        }
      }
      expect(RBRACE);
    } else {
      Token next = now();
      if (!any(is(next, EOF), is(next, RBRACE), is(next, ELSE))) {
        block.statements.add(parseStmtInternal());
      }
    }
  }

  private Stmt parseForStmt() {
    Token forToken = expect(FOR);
    ForIterator firstIter = parseForIterator();
    List<ForIterator> iterators = new ArrayList<ForIterator>();
    iterators.add(firstIter);
    
    while (consume(COMMA)) iterators.add(parseForIterator());
    
    if (iterators.size() == 1) {
        ForIterator iter = iterators.get(0);
        For forNode;
        if (iter.source instanceof RangeLiteral) {
            RangeLiteral range = (RangeLiteral) iter.source;
            if (range.step == null && iter.step != null) {
                range.step = iter.step;
                range.stepToken = iter.stepToken;
            }
            forNode = Factory.createFor(iter.iterator, range, forToken, iter.iteratorToken);
        } else {
            forNode = Factory.createFor(iter.iterator, iter.source, forToken, iter.iteratorToken);
            if (iter.step != null) {
                forNode.step = iter.step;
                forNode.stepToken = iter.stepToken;
            }
        }
        forNode.iteratorMutable = iter.isMutable;
        forNode.iteratorToken = iter.iteratorToken;
        forNode.step = iter.step;
        forNode.stepToken = iter.stepToken;
        parseForLoopBody(forNode);
        return forNode;
    }
    
    For root = null;
    For current = null;
    for (int i = 0; i < iterators.size(); i++) {
        ForIterator iter = iterators.get(i);
        For forNode;
        if (iter.source instanceof RangeLiteral) {
            RangeLiteral range = (RangeLiteral) iter.source;
            if (range.step == null && iter.step != null) {
                range.step = iter.step;
                range.stepToken = iter.stepToken;
            }
            forNode = Factory.createFor(iter.iterator, range, forToken, iter.iteratorToken);
        } else {
            forNode = Factory.createFor(iter.iterator, iter.source, forToken, iter.iteratorToken);
            if (iter.step != null) {
                forNode.step = iter.step;
                forNode.stepToken = iter.stepToken;
            }
        }
        forNode.iteratorMutable = iter.isMutable;
        forNode.iteratorToken = iter.iteratorToken;
        forNode.step = iter.step;
        forNode.stepToken = iter.stepToken;
        forNode.isMultiIterator = true;
        if (root == null) {
            root = forNode;
            current = forNode;
        } else {
            Block block = new Block();
            block.statements.add(forNode);
            current.body = block;
            current = forNode;
        }
    }
    parseForLoopBody(current);
    return root;
  }
  
  private ForIterator parseForIterator() {
    ForIterator iter = new ForIterator();
    if (is(LET)) { consume(); iter.isMutable = true; }
    iter.iteratorToken = now();
    iter.iterator = expect(ID).getText();
    expect(OF);
    Expr start = expressionParser.parseExpr();
    Expr end = null;
    Expr step = null;
    Token stepToken = null;
    if (is(TO)) {
        Token rangeToken = consume();
        end = expressionParser.parseExpr();
        if (is(BY)) {
            stepToken = consume();
            step = parseStepExpression(iter.iterator, iter.iteratorToken);
        }
        RangeLiteral range = Factory.createRange(step, start, end, stepToken, rangeToken);
        iter.source = range;
    } else {
        iter.source = start;
        if (is(BY)) {
            stepToken = consume();
            step = parseStepExpression(iter.iterator, iter.iteratorToken);
            iter.step = step;
            iter.stepToken = stepToken;
        }
    }
    return iter;
  }
  
  private Expr parseStepExpression(String iterator, Token iteratorToken) {
    return expressionParser.parseExpr();
  }

  private Stmt parseForLoopBody(For forNode) {
    parseControlFlowBlock(forNode.body);
    return forNode;
  }

  private static class ForIterator {
    String iterator;
    Token iteratorToken;
    Expr source;
    Expr step;
    Token stepToken;
    boolean isMutable;
  }

  private static class DeclaratorInfo {
    String name;
    String explicitType;
    List<String> typeConstraintTypes;
    boolean isInferred;
    boolean mutable;
    boolean immutable;
    Token nameToken;
    boolean isGroup;
    List<DeclaratorInfo> children;
  }
}