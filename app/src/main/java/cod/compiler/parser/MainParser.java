// MainParser.java - Updated with Span support
package cod.compiler.parser;

import cod.compiler.validation.ImportLookup;


import cod.debug.DebugSystem;
import cod.compiler.ast.Factory;
import cod.compiler.ast.node.*;
import cod.source.Token;
import cod.compiler.parser.context.ParserContext;
import cod.error.ErrorLogger;
import cod.error.ParseError;

import java.util.*;

import static cod.source.TokenType.*;
import static cod.source.TokenType.Keyword.*;
import static cod.source.TokenType.Symbol.*;

public class MainParser extends BaseParser implements cod.compiler.ast.node.LazyClassResolver {

    private static final String LOG_TAG = "MAIN_PARSER";

    private static final String DEFAULT_UNIT_NAME = "default";
  /** Unit declared by the file this parser is reading (lazy mode); stamped onto classes it resolves. */
  private String lazyFileUnitName;

    private final boolean isLazy;
    private final ExpressionParser expressionParser;
    private final StatementParser statementParser;
    private final DeclarationParser declarationParser;
    private final ParseEnvironment vmEntry;

    // Lazy parsing state
    private final Map<String, ParserContext> lazyClassPositions = new HashMap<String, ParserContext>();
    private final Map<String, ParserContext> lazyPolicyPositions = new HashMap<String, ParserContext>();
    private final Map<String, Type> lazyParsedClasses = new HashMap<String, Type>();
    private final Map<String, Policy> lazyParsedPolicies = new HashMap<String, Policy>();

    // Circular dependency detection - LinkedHashSet preserves insertion order
    private final Set<String> currentlyParsing = new LinkedHashSet<String>();

    public MainParser(List<Token> tokens) {
        this(tokens, null, false);
    }

    public MainParser(List<Token> tokens, ParseEnvironment vmEntry) {
        this(tokens, vmEntry, false);
    }

    public MainParser(List<Token> tokens, ParseEnvironment vmEntry, boolean isLazy) {
        super(new ParserContext(tokens));
        this.isLazy = isLazy;
        this.vmEntry = vmEntry;

        NativeFunctionCatalog globalRegistry = vmEntry != null ? vmEntry.getNativeFunctions() : null;

        this.expressionParser = new ExpressionParser(ctx, globalRegistry, null);
        this.statementParser = new StatementParser(ctx, expressionParser);
        this.expressionParser.setStatementParser(this.statementParser);
        this.declarationParser = new DeclarationParser(
            ctx, statementParser, vmEntry != null ? vmEntry.getImportResolver() : null);
        if (TRACE) DebugSystem.trace(LOG_TAG, "MainParser initialized with " + tokens.size() + " tokens, lazy=" + isLazy);
    }

    @Override
    protected BaseParser createIsolatedParser(ParserContext isolatedCtx) {
        return new MainParser(isolatedCtx.getTokens(), vmEntry, isLazy);
    }

    public boolean isLazy() {
        return isLazy;
    }

    @Override
    public Type resolveClass(String className, Object importResolver) {
        return resolveClass(className, (ImportLookup) importResolver);
    }

    public Type resolveClass(String className, ImportLookup importResolver) {
        if (TRACE) DebugSystem.trace(LOG_TAG, "resolveClass() -> '" + className + "'");
        if (currentlyParsing.contains(className)) {
            throw ErrorLogger.circularDependency(
                currentlyParsing.toString(), className, null
            );
        }

        Type cached = lazyParsedClasses.get(className);
        if (cached != null) {
            if (TRACE) DebugSystem.trace(LOG_TAG, "resolveClass() -> cache hit: '" + className + "'");
            return cached;
        }

        if (importResolver != null) {
            try {
                Type imported = importResolver.findType(className);
                if (imported != null) {
                    lazyParsedClasses.put(className, imported);
                    if (TRACE) DebugSystem.trace(LOG_TAG, "resolveClass() -> found in imports: '" + className + "'");
                    return imported;
                }
            } catch (ParseError e) {
                // Type not found in imports, continue
            }
        }

        ParserContext pos = lazyClassPositions.get(className);
        if (pos == null) {
            if (TRACE) DebugSystem.trace(LOG_TAG, "resolveClass() -> not found: '" + className + "'");
            return null;
        }

        ParserContext saved = ctx.snapshot();

        try {
            currentlyParsing.add(className);
            ctx.restore(pos);

            if (!isClassStart()) {
                return null;
            }

            Type type = declarationParser.parseType();
            if (type != null && type.name.equals(className)) {
                type.unitName = lazyFileUnitName;
                lazyParsedClasses.put(className, type);
                if (TRACE) DebugSystem.trace(LOG_TAG, "resolveClass() -> parsed lazily: '" + className + "'");
                return type;
            }
            return null;
        } finally {
            currentlyParsing.remove(className);
            ctx.restore(saved);
        }
    }

    public Policy resolvePolicy(String policyName, ImportLookup importResolver) {
        if (TRACE) DebugSystem.trace(LOG_TAG, "resolvePolicy() -> '" + policyName + "'");
        if (currentlyParsing.contains(policyName)) {
            throw ErrorLogger.circularDependency(
                currentlyParsing.toString(), policyName, null
            );
        }

        Policy cached = lazyParsedPolicies.get(policyName);
        if (cached != null) {
            if (TRACE) DebugSystem.trace(LOG_TAG, "resolvePolicy() -> cache hit: '" + policyName + "'");
            return cached;
        }

        if (importResolver != null) {
            try {
                Policy imported = importResolver.findPolicy(policyName);
                if (imported != null) {
                    lazyParsedPolicies.put(policyName, imported);
                    if (TRACE) DebugSystem.trace(LOG_TAG, "resolvePolicy() -> found in imports: '" + policyName + "'");
                    return imported;
                }
            } catch (ParseError e) {
                // Policy not found in imports, continue
            }
        }

        ParserContext pos = lazyPolicyPositions.get(policyName);
        if (pos == null) {
            if (TRACE) DebugSystem.trace(LOG_TAG, "resolvePolicy() -> not found: '" + policyName + "'");
            return null;
        }

        ParserContext saved = ctx.snapshot();

        try {
            currentlyParsing.add(policyName);
            ctx.restore(pos);

            Policy policy = declarationParser.parsePolicy();
            if (policy != null && policy.name.equals(policyName)) {
                lazyParsedPolicies.put(policyName, policy);
                if (TRACE) DebugSystem.trace(LOG_TAG, "resolvePolicy() -> parsed lazily: '" + policyName + "'");
                return policy;
            }
            return null;
        } finally {
            currentlyParsing.remove(policyName);
            ctx.restore(saved);
        }
    }

    public boolean hasClass(String className) {
        return lazyClassPositions.containsKey(className);
    }

    public boolean hasPolicy(String policyName) {
        return lazyPolicyPositions.containsKey(policyName);
    }

    public Set<String> getClassNames() {
        return new HashSet<String>(lazyClassPositions.keySet());
    }

    public Set<String> getPolicyNames() {
        return new HashSet<String>(lazyPolicyPositions.keySet());
    }

    private String generateFallbackName(String filePath) {
        if (filePath == null || filePath.isEmpty()) {
            return "Script_Unknown";
        }
        return "Script_" + Integer.toHexString(filePath.hashCode());
    }

    private String sanitizeIdentifier(String name, String filePath) {
        if (name == null || name.trim().isEmpty()) {
            return generateFallbackName(filePath);
        }

        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);
            if (i == 0) {
                if (Character.isLetter(c) || c == '_') {
                    sb.append(c);
                } else {
                    sb.append('_');
                    if (Character.isLetterOrDigit(c)) {
                        sb.append(c);
                    }
                }
            } else {
                if (Character.isLetterOrDigit(c) || c == '_') {
                    sb.append(c);
                } else {
                    sb.append('_');
                }
            }
        }

        String result = sb.toString();
        if (result.isEmpty() || result.replace("_", "").isEmpty()) {
            return generateFallbackName(filePath);
        }
        return result;
    }

    public Program parseProgram() {
        if (TRACE) DebugSystem.trace(LOG_TAG, "parseProgram() called, lazy=" + isLazy);
        if (isLazy) {
            if (TRACE) DebugSystem.trace(LOG_TAG, "parseProgram() -> lazy mode");
            return parseProgramLazy();
        } else {
            if (TRACE) DebugSystem.trace(LOG_TAG, "parseProgram() -> eager mode");
            return parseProgramEager();
        }
    }

    private Program parseProgramEager() {
        if (TRACE) DebugSystem.trace(LOG_TAG, "parseProgramEager() started");
        Program program = Factory.createProgram();

        String scriptUnitName = DEFAULT_UNIT_NAME;
        String scriptClassName = "__Script__";

        String filePath = vmEntry != null ? vmEntry.getCurrentFilePath() : null;
        if (filePath != null) {
            java.io.File f = new java.io.File(filePath);
            String fileName = f.getName();
            if (fileName.endsWith(".cod")) {
                String rawName = fileName.substring(0, fileName.length() - 4);
                scriptClassName = sanitizeIdentifier(rawName, filePath);
                scriptUnitName = "script." + scriptClassName.toLowerCase();
                if (TRACE) DebugSystem.trace(LOG_TAG, "parseProgramEager() -> script class: '" + scriptClassName + "', unit: '" + scriptUnitName + "'");
            }
        }

        boolean implicitUnit = false;

        if (is(UNIT)) {
            if (TRACE) DebugSystem.trace(LOG_TAG, "parseProgramEager() -> unit declaration found");
            program.unit = parseUnit();
        } else {
            implicitUnit = true;
            program.unit = Factory.createUnit(DEFAULT_UNIT_NAME, (Token) null);
            if (TRACE) DebugSystem.trace(LOG_TAG, "parseProgramEager() -> implicit unit: '" + DEFAULT_UNIT_NAME + "'");
        }

        while (is(USE)) {
            if (TRACE) DebugSystem.trace(LOG_TAG, "parseProgramEager() -> use declaration found");
            if (program.unit.imports == null) {
                program.unit.imports = parseUseNode();
            } else {
                Use additionalImports = parseUseNode();
                program.unit.imports.imports.addAll(additionalImports.imports);
            }
        }

        List<Type> typesInFile = new ArrayList<Type>();
        List<Stmt> topLevelStatements = new ArrayList<Stmt>();
        List<Method> topLevelMethods = new ArrayList<Method>();

        if (TRACE) DebugSystem.trace(LOG_TAG, "parseProgramEager() -> parsing top-level items");

        while (!is(EOF)) {
            int startPosition = getPosition();

            if (declarationParser.isPolicyDeclaration()) {
                if (TRACE) DebugSystem.trace(LOG_TAG, "parseProgramEager() -> policy declaration");
                program.unit.policies.add(declarationParser.parsePolicy());
            } else if (isClassStart()) {
                if (TRACE) DebugSystem.trace(LOG_TAG, "parseProgramEager() -> class declaration");
                Type type = declarationParser.parseType();
                if (type != null) {
                    type.unitName = program.unit.name;
                    program.unit.types.add(type);
                    typesInFile.add(type);
                }
            } else if (isTopLevelMethodDeclaration()) {
                if (TRACE) DebugSystem.trace(LOG_TAG, "parseProgramEager() -> top-level method");
                topLevelMethods.add(declarationParser.parseMethod());
            } else if (!implicitUnit && isTopLevelFieldDeclaration()) {
                if (TRACE) DebugSystem.trace(LOG_TAG, "parseProgramEager() -> top-level field");
                Decl field = declarationParser.parseField();
                Type staticModuleType = findOrCreateImplicitType(program.unit, "__StaticModule__");
                staticModuleType.fields.add(field);
            } else {
                if (TRACE) DebugSystem.trace(LOG_TAG, "parseProgramEager() -> top-level statement");
                Stmt stmt = statementParser.parseStmt();
                if (program.unit.statements == null) {
                    program.unit.statements = new ArrayList<Stmt>();
                }
                program.unit.statements.add(stmt);
                topLevelStatements.add(stmt);
            }

            if (getPosition() == startPosition) {
                throw ErrorLogger.parserStuckAtTopLevel(now());
            }
        }

        if (implicitUnit) {
            program.unit.name = scriptUnitName;
            program.unit.isScript = true;
            if (TRACE) DebugSystem.trace(LOG_TAG, "parseProgramEager() -> implicit unit name: '" + scriptUnitName + "'");
        }

        if (!topLevelMethods.isEmpty()) {
            if (TRACE) DebugSystem.trace(LOG_TAG, "parseProgramEager() -> creating StaticModule with " + topLevelMethods.size() + " methods");
            Type staticModuleType = findOrCreateImplicitType(program.unit, "__StaticModule__");
            staticModuleType.methods.addAll(topLevelMethods);
        }

        if (!topLevelStatements.isEmpty()) {
            if (TRACE) DebugSystem.trace(LOG_TAG, "parseProgramEager() -> creating script type with " + topLevelStatements.size() + " statements");
            Type scriptType = findOrCreateImplicitType(program.unit, scriptClassName);
            scriptType.statements.addAll(topLevelStatements);
            Method syntheticMain = Factory.createMethod("main", SHARE, null, null);
            syntheticMain.body = new ArrayList<Stmt>();
            syntheticMain.body.addAll(topLevelStatements);
            scriptType.methods.add(syntheticMain);
        }

        program.setLazyMode(false);

        validatePolicies(program, typesInFile, now());

        if (TRACE) DebugSystem.trace(LOG_TAG, "parseProgramEager() -> completed");
        return program;
    }

    private Program parseProgramLazy() {
        if (TRACE) DebugSystem.trace(LOG_TAG, "parseProgramLazy() started");
        Program program = Factory.createProgram();

        String scriptUnitName = DEFAULT_UNIT_NAME;
        String scriptClassName = "__Script__";

        String filePath = vmEntry != null ? vmEntry.getCurrentFilePath() : null;
        if (filePath != null) {
            java.io.File f = new java.io.File(filePath);
            String fileName = f.getName();
            if (fileName.endsWith(".cod")) {
                String rawName = fileName.substring(0, fileName.length() - 4);
                scriptClassName = sanitizeIdentifier(rawName, filePath);
                scriptUnitName = "script." + scriptClassName.toLowerCase();
                if (TRACE) DebugSystem.trace(LOG_TAG, "parseProgramLazy() -> script class: '" + scriptClassName + "', unit: '" + scriptUnitName + "'");
            }
        }

        boolean implicitUnit = false;

        if (is(UNIT)) {
            if (TRACE) DebugSystem.trace(LOG_TAG, "parseProgramLazy() -> unit declaration found");
            program.unit = parseUnit();
            lazyFileUnitName = program.unit.name;
        } else {
            implicitUnit = true;
            program.unit = Factory.createUnit(DEFAULT_UNIT_NAME, (Token) null);
            if (TRACE) DebugSystem.trace(LOG_TAG, "parseProgramLazy() -> implicit unit: '" + DEFAULT_UNIT_NAME + "'");
        }

        while (is(USE)) {
            if (TRACE) DebugSystem.trace(LOG_TAG, "parseProgramLazy() -> use declaration found");
            if (program.unit.imports == null) {
                program.unit.imports = parseUseNode();
            } else {
                Use additionalImports = parseUseNode();
                program.unit.imports.imports.addAll(additionalImports.imports);
            }
        }

        lazyClassPositions.clear();
        lazyPolicyPositions.clear();
        lazyParsedClasses.clear();
        lazyParsedPolicies.clear();
        currentlyParsing.clear();

        List<Stmt> topLevelStatements = new ArrayList<Stmt>();
        List<Method> topLevelMethods = new ArrayList<Method>();

        if (TRACE) DebugSystem.trace(LOG_TAG, "parseProgramLazy() -> scanning for top-level items (lazy)");

        while (!is(EOF)) {
            int startPosition = getPosition();

            if (declarationParser.isPolicyDeclaration()) {
                ParserContext policyStartPos = ctx.snapshot();
                if (is(SHARE, LOCAL)) {
                    consume();
                }
                expect(POLICY);
                String policyName = expect(ID).getText();
                lazyPolicyPositions.put(policyName, policyStartPos);
                if (TRACE) DebugSystem.trace(LOG_TAG, "parseProgramLazy() -> lazy policy: '" + policyName + "'");
                skipPolicyBody();
            } else if (isClassStart()) {
                ParserContext classStartPos = ctx.snapshot();
                while (is(SHARE, LOCAL, UNSAFE)) {
                    consume();
                }
                expect(CLASS);
                String className = expect(ID).getText();
                lazyClassPositions.put(className, classStartPos);
                if (TRACE) DebugSystem.trace(LOG_TAG, "parseProgramLazy() -> lazy class: '" + className + "'");
                skipClassBody();
            } else if (isTopLevelMethodDeclaration()) {
                if (TRACE) DebugSystem.trace(LOG_TAG, "parseProgramLazy() -> top-level method");
                topLevelMethods.add(declarationParser.parseMethod());
            } else if (!implicitUnit && isTopLevelFieldDeclaration()) {
                if (TRACE) DebugSystem.trace(LOG_TAG, "parseProgramLazy() -> top-level field");
                Decl field = declarationParser.parseField();
                Type staticModuleType = findOrCreateImplicitType(program.unit, "__StaticModule__");
                staticModuleType.fields.add(field);
            } else {
                if (TRACE) DebugSystem.trace(LOG_TAG, "parseProgramLazy() -> top-level statement");
                Stmt stmt = statementParser.parseStmt();
                topLevelStatements.add(stmt);
                if (program.unit.statements == null) {
                    program.unit.statements = new ArrayList<Stmt>();
                }
                program.unit.statements.add(stmt);
            }

            if (getPosition() == startPosition) {
                throw ErrorLogger.parserStuckAtTopLevel(now());
            }
        }

        if (implicitUnit) {
            program.unit.name = scriptUnitName;
            program.unit.isScript = true;
            if (TRACE) DebugSystem.trace(LOG_TAG, "parseProgramLazy() -> implicit unit name: '" + scriptUnitName + "'");
        }

        if (!topLevelMethods.isEmpty()) {
            if (TRACE) DebugSystem.trace(LOG_TAG, "parseProgramLazy() -> creating StaticModule with " + topLevelMethods.size() + " methods");
            Type staticModuleType = findOrCreateImplicitType(program.unit, "__StaticModule__");
            staticModuleType.methods.addAll(topLevelMethods);
        }

        if (!topLevelStatements.isEmpty()) {
            if (TRACE) DebugSystem.trace(LOG_TAG, "parseProgramLazy() -> creating script type with " + topLevelStatements.size() + " statements");
            Type scriptType = findOrCreateImplicitType(program.unit, scriptClassName);
            scriptType.statements.addAll(topLevelStatements);
            Method syntheticMain = Factory.createMethod("main", SHARE, null, null);
            syntheticMain.body = new ArrayList<Stmt>();
            syntheticMain.body.addAll(topLevelStatements);
            scriptType.methods.add(syntheticMain);
        }

        program.setLazyMode(true);
        program.setLazyParser(this);

        if (TRACE) DebugSystem.trace(LOG_TAG, "parseProgramLazy() -> completed");
        return program;
    }

    private void skipClassBody() {
        if (TRACE) DebugSystem.trace(LOG_TAG, "skipClassBody() at position " + getPosition());
        if (is(IS)) {
            consume();
            parseQualifiedName();
        }

        while (is(WITH)) {
            consume();
            parseQualifiedName();
            while (consume(COMMA)) {
                parseQualifiedName();
            }
        }

        expect(LBRACE);
        int braceDepth = 1;
        while (braceDepth > 0 && !is(EOF)) {
            Token t = consume();
            if (is(t, LBRACE)) {
                braceDepth++;
            } else if (is(t, RBRACE)) {
                braceDepth--;
            }
        }
        if (TRACE) DebugSystem.trace(LOG_TAG, "skipClassBody() -> completed");
    }

    private void skipPolicyBody() {
        if (TRACE) DebugSystem.trace(LOG_TAG, "skipPolicyBody() at position " + getPosition());
        while (is(WITH)) {
            consume();
            parseQualifiedName();
            while (consume(COMMA)) {
                parseQualifiedName();
            }
        }

        expect(LBRACE);
        int braceDepth = 1;
        while (braceDepth > 0 && !is(EOF)) {
            Token t = consume();
            if (is(t, LBRACE)) {
                braceDepth++;
            } else if (is(t, RBRACE)) {
                braceDepth--;
            }
        }
        if (TRACE) DebugSystem.trace(LOG_TAG, "skipPolicyBody() -> completed");
    }

    private void validatePolicies(Program program, List<Type> typesInFile, Token errorToken) {
        if (TRACE) DebugSystem.trace(LOG_TAG, "validatePolicies() -> " + typesInFile.size() + " types to validate");
        Map<String, Policy> policyMap = new HashMap<String, Policy>();
        if (program.unit.policies != null) {
            for (Policy policy : program.unit.policies) {
                policyMap.put(policy.name, policy);
            }
        }

        for (Type type : typesInFile) {
            if (type.implementedPolicies != null) {
                for (String policyName : type.implementedPolicies) {
                    if (!policyMap.containsKey(policyName)) {
                        throw ErrorLogger.undefinedPolicy(policyName, errorToken);
                    }
                }
            }
        }

        for (Policy policy : program.unit.policies) {
            if (policy.composedPolicies != null) {
                for (String composedName : policy.composedPolicies) {
                    if (!policyMap.containsKey(composedName)) {
                        throw ErrorLogger.policyComposesUndefined(composedName, errorToken);
                    }
                }
            }
        }
        if (TRACE) DebugSystem.trace(LOG_TAG, "validatePolicies() -> completed");
    }

    private boolean isTopLevelMethodDeclaration() {
        if (like(NATIVE)) {
            if (TRACE) DebugSystem.trace(LOG_TAG, "isTopLevelMethodDeclaration() -> native method");
            return true;
        }
        if (like(MODIFIERS, NATIVE)) {
            if (TRACE) DebugSystem.trace(LOG_TAG, "isTopLevelMethodDeclaration() -> modifier + native");
            return true;
        }
        if (like(MODIFIERS, MODIFIERS, NATIVE)) {
            if (TRACE) DebugSystem.trace(LOG_TAG, "isTopLevelMethodDeclaration() -> multiple modifiers + native");
            return true;
        }

        int offset = 0;
        if (is(next(offset), SHARE, LOCAL, UNSAFE)) {
            offset++;
        }
        if (!(is(next(offset), ID) || canBeMethod(next(offset)))) {
            return false;
        }
        if (!is(next(offset + 1), LPAREN)) {
            return false;
        }

        int scan = offset + 2;
        int depth = 1;
        while (depth > 0 && scan < tokens.size()) {
            Token t = next(scan++);
            if (t == null || t.type == EOF) {
                break;
            }
            if (is(t, LPAREN)) {
                depth++;
            } else if (is(t, RPAREN)) {
                depth--;
            }
        }

        Token afterParen = next(scan);
        return is(afterParen, DOUBLE_COLON, TILDE_ARROW, LBRACE);
    }

    private boolean isTopLevelFieldDeclaration() {
        int offset = 0;
        if (is(next(offset), SHARE, LOCAL)) {
            offset++;
        }
        if (is(next(offset), LET, FIN)) {
            offset++;
        }
        if (is(next(offset), SHARE, LOCAL)) {
            offset++;
        }
        if (!is(next(offset), ID)) {
            return false;
        }
        return is(next(offset + 1), COLON);
    }

    private Type findOrCreateImplicitType(Unit unit, String typeName) {
        for (Type type : unit.types) {
            if (type.name.equals(typeName)) {
                return type;
            }
        }
        Type implicitType = Factory.createType(typeName, SHARE, null, null);
        unit.types.add(implicitType);
        if (TRACE) DebugSystem.trace(LOG_TAG, "findOrCreateImplicitType() -> created: '" + typeName + "'");
        return implicitType;
    }

    private Unit parseUnit() {
        if (TRACE) DebugSystem.trace(LOG_TAG, "parseUnit() at position " + getPosition());
        Token unitToken = expect(UNIT);
        String unitName = parseQualifiedName();
        if (TRACE) DebugSystem.trace(LOG_TAG, "parseUnit() -> unit: '" + unitName + "'");
        return Factory.createUnit(unitName, unitToken);
    }

    private Use parseUseNode() {
        if (TRACE) DebugSystem.trace(LOG_TAG, "parseUseNode() at position " + getPosition());
        Token useToken = expect(USE);
        expect(LBRACE);

        ImportParser importParser = new ImportParser(ctx);
        List<ImportSpec> importSpecs = new ArrayList<ImportSpec>();
        List<String> importStrings = new ArrayList<String>();

        while (!is(RBRACE) && !is(EOF)) {
            ImportSpec spec = importParser.parseImportSpec();
            importSpecs.add(spec);
            importStrings.add(spec.fullPath);

            if (is(COMMA)) {
                consume();
            }
        }
        expect(RBRACE);

        Use useNode = Factory.createUseNode(importStrings, useToken);
        useNode.importSpecs = importSpecs;

        if (TRACE) DebugSystem.trace(LOG_TAG, "parseUseNode() -> " + importSpecs.size() + " import specs");
        return useNode;
    }

    public Stmt parseSingleLine() {
        if (TRACE) DebugSystem.trace(LOG_TAG, "parseSingleLine() at position " + getPosition());
        if (is(EOF)) {
            if (TRACE) DebugSystem.trace(LOG_TAG, "parseSingleLine() -> EOF");
            return null;
        }
        Stmt stmt = statementParser.parseStmt();
        if (!is(EOF)) {
            Token current = now();
            throw ErrorLogger.unexpectedToken(current, null);
        }
        if (TRACE) DebugSystem.trace(LOG_TAG, "parseSingleLine() -> completed");
        return stmt;
    }

    @Override
    public boolean isClassStart() {
        if (TRACE) DebugSystem.trace(LOG_TAG, "isClassStart() at position " + getPosition());
        if (is(SHARE, LOCAL)) {
            // [share|local] [unsafe] class
            Token nextToken = next(1);
            if (nextToken != null && is(nextToken, UNSAFE)) nextToken = next(2);
            if (nextToken != null && is(nextToken, CLASS)) {
                if (TRACE) DebugSystem.trace(LOG_TAG, "isClassStart() -> true (with visibility)");
                return true;
            }
            return false;
        }
        if (is(UNSAFE)) {
            Token nextToken = next();
            if (nextToken != null && is(nextToken, CLASS)) {
                if (TRACE) DebugSystem.trace(LOG_TAG, "isClassStart() -> true (with unsafe)");
                return true;
            }
            return false;
        }
        return isClassStartWithoutModifier();
    }

    @Override
    public boolean isClassStartWithoutModifier() {
        if (TRACE) DebugSystem.trace(LOG_TAG, "isClassStartWithoutModifier() at position " + getPosition());
        Token current = now();
        if (current == null) {
            throw ErrorLogger.nullToken("isClassStartWithoutModifier", getPosition());
        }

        if (!is(current, CLASS)) {
            return false;
        }

        Token nextToken = next();
        if (nextToken == null) {
            return false;
        }
        if (!is(nextToken, ID)) {
            return false;
        }
        if (nextToken.getLength() == 0 || !Character.isUpperCase(nextToken.firstChar())) {
            return false;
        }

        if (like(CLASS, ID, LBRACE)) {
            if (TRACE) DebugSystem.trace(LOG_TAG, "isClassStartWithoutModifier() -> true (simple class)");
            return true;
        }
        if (like(CLASS, ID, IS, ID, LBRACE)) {
            if (TRACE) DebugSystem.trace(LOG_TAG, "isClassStartWithoutModifier() -> true (with inheritance)");
            return true;
        }
        if (like(CLASS, ID, WITH, ID, LBRACE)) {
            if (TRACE) DebugSystem.trace(LOG_TAG, "isClassStartWithoutModifier() -> true (with policy)");
            return true;
        }

        if (TRACE) DebugSystem.trace(LOG_TAG, "isClassStartWithoutModifier() -> false");
        return false;
    }
}