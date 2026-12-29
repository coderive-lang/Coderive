// DeclarationParser.java
package cod.compiler.parser;

import cod.compiler.validation.ImportLookup;


import cod.debug.DebugSystem;
import cod.compiler.ast.Factory;
import cod.compiler.ast.node.*;
import cod.compiler.parser.context.*;
import cod.compiler.validation.NamingValidator;
import cod.compiler.validation.PolicyValidator;
import cod.compiler.validation.ReturnContractValidator;
import cod.source.Token;
import cod.source.TokenType.Keyword;
import cod.error.ErrorLogger;

import java.util.*;

import static cod.source.TokenType.*;
import static cod.source.TokenType.Keyword.*;
import static cod.source.TokenType.Symbol.*;

public class DeclarationParser extends BaseParser {

  private static final String LOG_TAG = "DECL_PARSER";

  private final StatementParser statementParser;
  private final SlotParser slotParser;
  private final PolicyValidator policyValidator;

  private Type currentParsingClass = null;
  private Method currentParsingMethod = null;

  private final ItemParser<Decl> paramParser = new ItemParser<Decl>() {
    public Decl parse() { return parseParameter(); }
  };

  private final ItemParser<Expr> exprParser = new ItemParser<Expr>() {
    public Expr parse() { return statementParser.expressionParser.parseExpr(); }
  };

  public DeclarationParser(ParserContext ctx, StatementParser statementParser, ImportLookup importResolver) {
    super(ctx);
    this.statementParser = statementParser;
    this.slotParser = new SlotParser(this);
    this.policyValidator = new PolicyValidator(importResolver);
    if (TRACE) DebugSystem.trace(LOG_TAG, "DeclarationParser initialized");
  }

  @Override
  protected BaseParser createIsolatedParser(ParserContext isolatedCtx) {
    return new DeclarationParser(isolatedCtx, this.statementParser, this.policyValidator.getImportResolver());
  }

  public StatementParser getStatementParser() { return statementParser; }

  private void setCurrentParsingClass(Type type) { currentParsingClass = type; }
  private Type getCurrentParsingClass() { return currentParsingClass; }
  private void setCurrentParsingMethod(Method method) { currentParsingMethod = method; }

  @Override
  protected boolean isUnsafeTypeContext() {
    if (super.isUnsafeTypeContext()) return true;
    if (currentParsingMethod != null && currentParsingMethod.isUnsafe) return true;
    return currentParsingClass != null && currentParsingClass.isUnsafe;
  }

  public void validateClassViralPolicies(Type type, Program currentProgram) { policyValidator.validateClassViralPolicies(type, currentProgram); }
  public void validateAllPolicyMethods(Type type, Program currentProgram) { policyValidator.validateAllPolicyMethods(type, currentProgram); }

  public boolean isConstructorDeclaration() {
    if (like(THIS, LPAREN)) return true;
    if (like(VISIBILITY, THIS, LPAREN)) return true;
    return false;
  }

  public boolean isPolicyDeclaration() {
    if (like(POLICY, ID)) return true;
    if (like(VISIBILITY, POLICY, ID)) return true;
    return false;
  }

  public boolean isPolicyMethodDeclarationStart() {
    if (is(POLICY)) return true;
    Token nameToken = now();
    if (!(is(nameToken, ID) || canBeMethod(nameToken))) return false;
    if (!is(next(), LPAREN)) return false;
    // nextAfterMatchingParen expects the index of '(' (the token after the name).
    Token afterParen = nextAfterMatchingParen(getPosition() + 1);
    return afterParen == null || !is(afterParen, LBRACE);
  }

  public Constructor parseConstructor() {
    Token thisToken = null;
    if (is(SHARE, LOCAL)) consume();
    thisToken = now();
    Token current = consume();
    if (!is(current, THIS)) throw ErrorLogger.invalidConstructor(current);

    Constructor constructor = Factory.createConstructor(null, null, thisToken);
    constructor.parameters = parseList(paramParser, LPAREN, RPAREN);

    if (is(DOUBLE_COLON)) throw ErrorLogger.constructorNoReturnSlots(now());
    if (is(TILDE_ARROW)) throw ErrorLogger.constructorNoInlineReturn(now());

    boolean hasSuperCall = false;
    if (looksLikeSuperConstructorCall()) {
      hasSuperCall = true;
      MethodCall superCall = parseSuperConstructorCall();
      constructor.body.add(Factory.createExprStmt(superCall));
    }

    if (is(LBRACE)) {
      expect(LBRACE);
      while (!is(RBRACE)) {
        int startPosition = getPosition();
        constructor.body.add(statementParser.parseStmt());
        if (getPosition() == startPosition) throw ErrorLogger.parserStuckInConstructor(now());
      }
      expect(RBRACE);
    } else if (!hasSuperCall) throw ErrorLogger.constructorNeedsBody(now());

    return constructor;
  }

  private boolean looksLikeSuperConstructorCall() { return like(SUPER, LPAREN); }

  private MethodCall parseSuperConstructorCall() {
    Token superToken = expect(SUPER);
    String zuper = SUPER.toString();
    MethodCall superCall = Factory.createMethodCall(zuper, zuper, superToken);
    superCall.isSuperCall = true;
    superCall.setSpan(superToken.span);

    expect(LPAREN);
    if (!is(RPAREN)) {
      if (isNamedArgument()) parseNamedArgumentList(superCall.exprArgs, superCall.argNames);
      else {
        superCall.exprArgs = parseList(exprParser, LPAREN, RPAREN);
        superCall.argNames = new ArrayList<String>();
        for (int i = 0; i < superCall.exprArgs.size(); i++) superCall.argNames.add(null);
      }
    }
    expect(RPAREN);
    return superCall;
  }

  private boolean isNamedArgument() { return like(ID, COLON); }

  private void parseNamedArgumentList(List<Expr> args, List<String> argNames) {
    do {
      String argName = expect(ID).getText();
      expect(COLON);
      Expr value = statementParser.expressionParser.parseExpr();
      args.add(value);
      argNames.add(argName);
      if (!is(COMMA)) break;
      expect(COMMA);
    } while (!is(RPAREN));
  }

  public Type parseType() {
    Token startToken = now();
    Keyword visibility = null;
    boolean isUnsafeType = false;

    if (is(SHARE, LOCAL)) {
      Token currentVisibility = consume();
      if (is(currentVisibility, SHARE)) visibility = Keyword.SHARE;
      else if (is(currentVisibility, LOCAL)) visibility = Keyword.LOCAL;
    }

    if (is(UNSAFE)) { consume(); isUnsafeType = true; }
    if (!is(CLASS)) throw ErrorLogger.expectedClassKeyword(now());
    consume();

    Token typeNameToken = now();
    String typeName = expect(ID).getText();
    if (is(LPAREN)) return null;
    NamingValidator.validateClassName(typeName, typeNameToken);

    String extendName = null;
    Token extendToken = null;
    Token parentToken = null;

    if (is(IS)) {
      extendToken = now();
      expect(IS);
      parentToken = now();
      extendName = parseQualifiedName();
    }

    List<String> implementedPolicies = new ArrayList<String>();
    java.util.Map<String, Token> policyTokens = new java.util.HashMap<String, Token>();

    while (is(WITH)) {
      expect(WITH);
      Token policyToken = now();
      String policyName = parseQualifiedName();
      implementedPolicies.add(policyName);
      policyTokens.put(policyName, policyToken);

      while (consume(COMMA)) {
        policyToken = now();
        policyName = parseQualifiedName();
        implementedPolicies.add(policyName);
        policyTokens.put(policyName, policyToken);
      }
    }

    Type type = Factory.createType(typeName, visibility, extendName, typeNameToken);
    type.isUnsafe = isUnsafeType;
    type.implementedPolicies = implementedPolicies;
    type.policyTokens = policyTokens;
    type.extendToken = extendToken;
    type.parentToken = parentToken;
    type.setSpan(startToken.span);

    setCurrentParsingClass(type);

    if (type.isUnsafe) ctx.enterUnsafeDeclaration();
    try {
      expect(LBRACE);
      while (!is(RBRACE)) {
        int startPosition = getPosition();

        if (is(CLASS)) {
            throw ErrorLogger.missingBrace(typeName, startToken);
        }

        if (isFieldDeclaration()) {
          type.fields.add(parseField());
        } else if (isConstructorDeclaration()) {
          Token ctorToken = now();
          Constructor ctor = parseConstructor();
          for (Constructor existing : type.constructors) {
            if (sameParameterTypes(existing.parameters, ctor.parameters)) {
              throw ErrorLogger.duplicateDeclaration("this(...)", ctorToken);
            }
          }
          type.constructors.add(ctor);
        } else if (isMethodDeclaration()) {
          Token methodToken = now();
          Method method = parseMethod();
          method.associatedClass = type.name;
          method.ownerType = type;
          for (Method existing : type.methods) {
            if (sameMethodSignature(existing, method)) {
              throw ErrorLogger.duplicateDeclaration(method.methodName, methodToken);
            }
          }
          type.methods.add(method);
        } else {
          type.statements.add(statementParser.parseStmt());
        }

        if (getPosition() == startPosition) {
          throw ErrorLogger.parserStuckInClass(typeName, now());
        }
      }
      expect(RBRACE);
    } finally {
      if (type.isUnsafe) ctx.exitUnsafeDeclaration();
      setCurrentParsingClass(null);
    }
    return type;
  }

  public Policy parsePolicy() {
    Token startToken = now();
    Keyword visibility = null;
    Token visibilityToken = null;
    if (is(SHARE, LOCAL)) {
      visibilityToken = consume();
      if (is(visibilityToken, SHARE)) visibility = Keyword.SHARE;
      else if (is(visibilityToken, LOCAL)) visibility = Keyword.LOCAL;
    }

    expect(POLICY);
    Token nameToken = now();
    String policyName = expect(ID).getText();
    NamingValidator.validatePolicyName(policyName, nameToken);

    List<String> composedPolicies = new ArrayList<String>();
    if (is(WITH)) {
      expect(WITH);
      composedPolicies = parseList(new ItemParser<String>() {
          public String parse() { return parseQualifiedName(); }
      }, RBRACE);
    }

    Policy policy = Factory.createPolicy(policyName, visibility, nameToken);
    policy.composedPolicies = composedPolicies;
    policy.setSpan(startToken.span);

    expect(LBRACE);
    while (!is(RBRACE)) {
      int startPosition = getPosition();
      if (isPolicyMethodDeclarationStart()) policy.methods.add(parsePolicyMethod());
      else if (!is(RBRACE)) throw ErrorLogger.policyBodyNotAllowed(now());
      if (getPosition() == startPosition) throw ErrorLogger.parserStuckInPolicy(policyName, now());
    }
    expect(RBRACE);

    policyValidator.registerLocalPolicy(policy);
    policyValidator.validatePolicyComposition(policy, nameToken);
    return policy;
  }

  /** Two methods clash when they share a name and parameter types (overloads by type stay legal). */
  private static boolean sameMethodSignature(Method a, Method b) {
    if (a.methodName == null || !a.methodName.equals(b.methodName)) return false;
    return sameParameterTypes(a.parameters, b.parameters);
  }

  /** Two parameter lists clash when they have the same length and the same declared types in order. */
  private static boolean sameParameterTypes(List<Decl> first, List<Decl> second) {
    List<Decl> pa = first == null ? new ArrayList<Decl>() : first;
    List<Decl> pb = second == null ? new ArrayList<Decl>() : second;
    if (pa.size() != pb.size()) return false;
    for (int i = 0; i < pa.size(); i++) {
      String ta = pa.get(i).type, tb = pb.get(i).type;
      if (ta == null ? tb != null : !ta.equals(tb)) return false;
    }
    return true;
  }

  public PolicyMethod parsePolicyMethod() {
    Token startToken = now();
    boolean isViral = false;
    if (is(POLICY)) { consume(); isViral = true; }

    Token methodNameToken = now();
    String methodName;
    if (canBeMethod(now())) methodName = consume().getText();
    else if (is(ID)) methodName = expect(ID).getText();
    else throw ErrorLogger.expectedMethodName(now());

    List<Decl> parameters = parseList(paramParser, LPAREN, RPAREN);
    String returnType = null;
    List<String> returnTypeConstraint = null;

    if (is(DOUBLE_COLON)) {
      List<Decl> returnSlots = parseSlotContractList();
      if (!returnSlots.isEmpty()) {
        returnType = returnSlots.get(0).type;
        returnTypeConstraint = returnSlots.get(0).typeConstraintTypes;
      }
    }

    PolicyMethod method = Factory.createPolicyMethod(methodName, returnType, parameters, methodNameToken);
    method.isViral = isViral;
    method.returnTypeConstraint = returnTypeConstraint;
    method.setSpan(startToken.span);
    return method;
  }

  public Method parseMethod() {
    Token startToken = now();
    boolean isNative = false;
    Keyword visibility = null;
    boolean isPolicyMethod = false;
    boolean isUnsafeMethod = false;
    boolean sawVisibility = false;

    if (is(SHARE, LOCAL)) {
      sawVisibility = true;
      Token currentVisibility = consume();
      if (is(currentVisibility, SHARE)) visibility = Keyword.SHARE;
      else if (is(currentVisibility, LOCAL)) visibility = Keyword.LOCAL;
    }

    boolean consumedModifier = true;
    while (consumedModifier) {
      consumedModifier = false;
      if (is(POLICY)) { expect(POLICY); isPolicyMethod = true; consumedModifier = true; continue; }
      if (is(NATIVE)) { expect(NATIVE); isNative = true; consumedModifier = true; continue; }
      if (is(UNSAFE)) { expect(UNSAFE); isUnsafeMethod = true; consumedModifier = true; }
    }

    if (is(SHARE, LOCAL)) throw ErrorLogger.visibilityBeforeModifiers(now());
    if (isUnsafeMethod && !sawVisibility) throw ErrorLogger.unsafeNeedsVisibility(startToken);
    if (isPolicyMethod && !sawVisibility) {
      Type currentClass = getCurrentParsingClass();
      if (!nil(currentClass)) visibility = currentClass.visibility;
      else visibility = null;
    }

    String methodName;
    Token nameToken = now();
    if (canBeMethod(now())) { methodName = now().getText(); consume(); }
    else if (is(ID)) methodName = expect(ID).getText();
    else throw ErrorLogger.expectedMethodName(now());

    NamingValidator.validateMethodName(methodName, startToken);

    Method method = Factory.createMethod(methodName, visibility, null, nameToken);
    method.isNative = isNative;
    method.isPolicyMethod = isPolicyMethod;
    method.isUnsafe = isUnsafeMethod;
    method.setSpan(startToken.span);

    if (method.isUnsafe) ctx.enterUnsafeDeclaration();
    setCurrentParsingMethod(method);

    Token closingParenToken = null;

    try {
      if (isNative) {
        int parenDepth = 1;
        while (!is(EOF) && parenDepth > 0) {
          Token t = now();
          if (is(t, LPAREN)) parenDepth++;
          else if (is(t, RPAREN)) {
            parenDepth--;
            if (parenDepth == 0) { closingParenToken = expect(RPAREN); break; }
          }
          consume();
        }
      } else {
        Token lparenToken = expect(LPAREN);
        method.parameters = parseList(paramParser, RPAREN);
        closingParenToken = expect(RPAREN);
      }

      if (is(DOUBLE_COLON)) {
        method.returnSlots = parseSlotContractList();
        if (!method.returnSlots.isEmpty()) {
            method.returnType = method.returnSlots.get(0).type;
            method.returnTypeConstraint = method.returnSlots.get(0).typeConstraintTypes;
        }
      } else {
        method.returnSlots = new ArrayList<Decl>();
      }

      if (isNative) {
        while (getPosition() < tokens.size()) {
          Token current = now();
          if (is(current, RBRACE) || is(current, SHARE, LOCAL, NATIVE, POLICY, UNSAFE)) break;
          consume();
        }
        if (is(TILDE_ARROW, LBRACE)) throw ErrorLogger.nativeMethodCannotHaveBody(methodName, now());
        return method;
      }

      if (is(TILDE_ARROW)) {
        Token tildeArrowToken = expect(TILDE_ARROW);
        SlotAssignment slots = slotParser.parseParenthesizedSlotAssignments(tildeArrowToken);
        method.body.add(slots);
      } else if (is(LBRACE)) {
        expect(LBRACE);
        while (!is(RBRACE)) {
          int startPosition = getPosition();
          method.body.add(statementParser.parseStmt());
          if (getPosition() == startPosition) throw ErrorLogger.parserStuckInMethod(methodName, now());
        }
        expect(RBRACE);
        ReturnContractValidator.validateMethodReturnContract(method, currentParsingClass, startToken);
      } else {
        if (closingParenToken != null) {
            throw ErrorLogger.expectedMethodSignature(closingParenToken);
        } else {
            throw ErrorLogger.expectedMethodSignature(now());
        }
      }
    } finally {
      setCurrentParsingMethod(null);
      if (method.isUnsafe) ctx.exitUnsafeDeclaration();
    }
    return method;
  }

  public List<Decl> parseSlotContractList() {
    return slotParser.parseSlotContract();
  }

  public Decl parseField() {
    Token startToken = now();
    Keyword visibility = null;
    boolean isMutable = false;

    boolean hasKeyword = false;
    if (is(LET, FIN)) { hasKeyword = true; isMutable = is(LET); consume(); }

    if (is(SHARE, LOCAL)) {
      Token visibilityToken = consume();
      if (is(visibilityToken, SHARE)) visibility = SHARE;
      else if (is(visibilityToken, LOCAL)) visibility = LOCAL;
    }

    if (!hasKeyword && is(LET, FIN)) { hasKeyword = true; isMutable = is(LET); consume(); }
    if (!hasKeyword) throw ErrorLogger.bareFieldRemoved(now());

    Token fieldNameToken = now();
    String fieldName = expect(ID).getText();
    expect(COLON);

    String fieldType = null;
    List<String> typeConstraintTypes = null;

    if (isTypeConstraint()) { typeConstraintTypes = parseTypeConstraint(); fieldType = "type"; }
    else fieldType = parseTypeReference();

    NamingValidator.validateFieldName(fieldName, startToken);

    Decl field;
    if (typeConstraintTypes != null) field = Factory.createFieldWithTypeConstraint(fieldName, typeConstraintTypes, fieldNameToken);
    else field = Factory.createField(fieldName, fieldType, fieldNameToken);

    if (visibility != null) field.visibility = visibility;
    field.mutable = isMutable;
    field.setSpan(startToken.span);

    if (consume(ASSIGN)) field.value = statementParser.expressionParser.parseExpr();
    if (!isMutable && field.value == null) throw ErrorLogger.immutableFieldNeedsInitializer(fieldName, fieldNameToken);

    return field;
  }

  public Decl parseParameter() {
    Token startToken = now();
    boolean isMutable = false;
    if (is(LET)) { consume(); isMutable = true; }
    if (!is(ID)) throw ErrorLogger.expectedParameterName(startToken);

    String name = expect(ID).getText();
    expect(COLON);

    String type = null;
    List<String> typeConstraintTypes = null;

    if (isTypeConstraint()) { typeConstraintTypes = parseTypeConstraint(); type = "type"; }
    else type = parseTypeReference();

    Expr defaultValue = null;
    if (consume(ASSIGN)) defaultValue = statementParser.expressionParser.parseExpr();

    NamingValidator.validateParameterName(name, startToken);

    Decl param;
    if (typeConstraintTypes != null) param = Factory.createParamWithTypeConstraint(name, typeConstraintTypes, defaultValue, false, startToken);
    else param = Factory.createParam(name, type, defaultValue, false, startToken);

    if (defaultValue != null) param.hasDefaultValue = true;
    param.mutable = isMutable;
    param.setSpan(startToken.span);
    return param;
  }

  private boolean isMethodDeclaration() {
    int offset = 0;
    if (is(next(offset), SHARE, LOCAL, NATIVE, POLICY, UNSAFE)) {
      offset++;
      while (is(next(offset), NATIVE, POLICY, UNSAFE)) offset++;
    }
    Token nameToken = next(offset);
    if (!(is(nameToken, ID) || canBeMethod(nameToken))) return false;
    offset++;
    return is(next(offset), LPAREN);
  }

  private boolean isFieldDeclaration() {
    int offset = 0;
    if (is(next(offset), LET, FIN)) offset++;
    if (is(next(offset), SHARE, LOCAL)) offset++;
    if (!is(next(offset), ID)) return false;
    offset++;
    return is(next(offset), COLON);
  }
}