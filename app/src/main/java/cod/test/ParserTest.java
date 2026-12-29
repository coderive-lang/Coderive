// ParserTest.java - Updated to use VMEntry
package cod.test;


import cod.compiler.lexer.MainLexer;
import cod.source.Token;
import cod.compiler.parser.MainParser;
import cod.compiler.ast.node.Program;
import cod.error.ParseError;
import cod.vm.VMEntry;

import java.util.List;

/**
 * ParserTest - Comprehensive parser validation.
 * Pure Java 7, no external dependencies.
 * 
 * Tests:
 *   - Valid syntax parsing
 *   - Invalid syntax error detection
 *   - Error codes and messages
 *   - Edge cases
 * 
 * Run: java cod.test.ParserTest
 */
public class ParserTest {

    private VMEntry vmEntry;
    private int passed = 0;
    private int failed = 0;
    private int total = 0;

    public ParserTest() {
        this.vmEntry = new VMEntry(VMEntry.AST);
    }

    // ========================================================================
    // TEST RUNNER
    // ========================================================================

    public void run() {
        System.out.println("========================================");
        System.out.println("ParserTest - Comprehensive Parser Tests");
        System.out.println("========================================");
        System.out.println();

        // Valid syntax tests
        testVariableDeclaration();
        testFunctionDeclaration();
        testIfStatement();
        testForLoop();
        testRangeLiteral();
        testClassDeclaration();
        testImportDeclaration();
        testTypeConstraint();
        testLambda();
        testArrayLiteral();
        testInterpolation();
        testSlotContract();
        testUnsafeTypes();
        testPolicy();

        // Invalid syntax tests
        testMissingMethodBody();
        testMissingClassBody();
        testUnclosedBrace();
        testInvalidConstructor();
        testMissingInitializer();
        testUnsafeTypeInSafeContext();
        testPointerInSafeContext();
        testConstructorWithReturnSlots();
        testConstructorWithInlineReturn();
        testEmptyImportSpec();
        testInvalidImportPath();
        testInvalidTypeName();
        testExpectedExpression();
        testUnderscoreAssignment();
        testRangeWithoutEnd();
        testUnclosedString();

        // Edge case tests
        testEmptyFile();
        testCommentsOnly();
        testLargeNumbers();
        testUnicodeIdentifiers();
        testDeepNesting();
        testMultilineString();
        testInterpolationWithExpression();
        testMultipleRanges();
        testRangeWithStep();
        testNegativeIndices();

        // Error format tests
        testErrorMessageFormat();
        testErrorMessageLine();

        // Summary
        System.out.println();
        System.out.println("========================================");
        System.out.println("RESULTS: " + passed + " passed, " + failed + " failed, " + total + " total");
        System.out.println("========================================");
    }

    // ========================================================================
    // HELPER METHODS
    // ========================================================================

    private Program parse(String source) {
        MainLexer lexer = new MainLexer(source);
        List<Token> tokens = lexer.tokenize();
        MainParser parser = new MainParser(tokens, vmEntry);
        return parser.parseProgram();
    }

    private void assertParses(String source) {
        total++;
        try {
            Program result = parse(source);
            if (result == null || result.unit == null) {
                fail("Parsing failed: AST is null", source);
            } else {
                pass();
            }
        } catch (ParseError e) {
            fail("Unexpected parse error: " + e.getMessage(), source);
        } catch (Exception e) {
            fail("Unexpected exception: " + e.getMessage(), source);
        }
    }

    private void assertParseError(String source, String expectedErrorCode, String expectedMessage) {
        total++;
        try {
            parse(source);
            fail("Expected ParseError but none was thrown", source);
        } catch (ParseError e) {
            String msg = e.getMessage();
            if (msg.contains(expectedErrorCode) && msg.contains(expectedMessage)) {
                pass();
            } else {
                fail("Expected error code: " + expectedErrorCode + " and message: " + expectedMessage + 
                     "\nGot: " + msg, source);
            }
        } catch (Exception e) {
            fail("Unexpected exception: " + e.getMessage(), source);
        }
    }

    private void pass() {
        passed++;
        System.out.println("✓ PASS");
    }

    private void fail(String message, String source) {
        failed++;
        System.out.println("✗ FAIL");
        System.out.println("  Source: " + source.replace('\n', ' '));
        System.out.println("  Reason: " + message);
    }

    // ========================================================================
    // VALID SYNTAX TESTS
    // ========================================================================

    public void testVariableDeclaration() {
        System.out.print("Variable declaration... ");
        assertParses("let x: int = 5");
        assertParses("fin x: int = 5");
        assertParses("x := 5");
    }

    public void testFunctionDeclaration() {
        System.out.print("Function declaration... ");
        assertParses("main() { out(\"Hello\") }");
        assertParses("add(a: int, b: int): int { return a + b }");
        assertParses("voidFunc() ~> (out(\"Hello\"))");
    }

    public void testIfStatement() {
        System.out.print("If statement... ");
        assertParses("if true { out(\"yes\") }");
        assertParses("if false { out(\"no\") } else { out(\"yes\") }");
        assertParses("if x > 5 { out(\"big\") } elif x < 5 { out(\"small\") } else { out(\"equal\") }");
    }

    public void testForLoop() {
        System.out.print("For loop... ");
        assertParses("for i of 0 to 10 { out(i) }");
        assertParses("for i of 0 to 10 by 2 { out(i) }");
        assertParses("for i of arr { out(i) }");
    }

    public void testRangeLiteral() {
        System.out.print("Range literal... ");
        assertParses("arr = (0 to 10).collect()");
        assertParses("arr = (0 to 10 by 2).collect()");
        assertParses("arr = (10 to 0).collect()");
    }

    public void testClassDeclaration() {
        System.out.print("Class declaration... ");
        assertParses("class MyClass { }");
        assertParses("class MyClass is Parent { }");
        assertParses("share class MyClass { }");
        assertParses("unsafe class MyClass { }");
    }

    public void testImportDeclaration() {
        System.out.print("Import declaration... ");
        assertParses("use { test.io }");
        assertParses("use { test.io.* }");
        assertParses("use { test.io.[readFile, writeFile] }");
    }

    public void testTypeConstraint() {
        System.out.print("Type constraint... ");
        assertParses("let x: type of int | float = 5");
        assertParses("field: type of text | none");
    }

    public void testLambda() {
        System.out.print("Lambda... ");
        assertParses("$x + 1");
        assertParses("lambda (x: int) { x * 2 }");
        assertParses("lambda (x: int) -> int { x * 2 }");
    }

    public void testArrayLiteral() {
        System.out.print("Array literal... ");
        assertParses("arr = [1, 2, 3]");
        assertParses("arr = [1 to 10]");
        assertParses("arr = [1 to 10 by 2]");
    }

    public void testInterpolation() {
        System.out.print("Interpolation... ");
        assertParses("out(\"Hello {name}\")");
        assertParses("out(\"|\"\"Multiline {name}\"\"|\")");
    }

    public void testSlotContract() {
        System.out.print("Slot contract... ");
        assertParses("getValue() :: result: int { return result }");
        assertParses("getValues() :: a: int, b: int { return a, b }");
        assertParses("getValue() ~> (result: int)");
    }

    public void testUnsafeTypes() {
        System.out.print("Unsafe types... ");
        assertParses("unsafe class UnsafeTest { let x: i32 = 0 }");
        assertParses("unsafe class UnsafeTest { let arr: i32[10] }");
        assertParses("unsafe class UnsafeTest { let ptr: *int = null }");
    }

    public void testPolicy() {
        System.out.print("Policy... ");
        assertParses("policy Printable { print() :: text }");
        assertParses("share policy Comparable { compare(other: type) :: int }");
        assertParses("class MyClass with Printable { }");
    }

    // ========================================================================
    // INVALID SYNTAX / ERROR CODE TESTS
    // ========================================================================

    public void testMissingMethodBody() {
        System.out.print("Missing method body... ");
        assertParseError(
            "main()",
            "D011",
            "Expected `~>` or `{` after method signature"
        );
    }

    public void testMissingClassBody() {
        System.out.print("Missing class body... ");
        assertParseError(
            "class MyClass",
            "E015",
            "Parser stuck at top-level"
        );
    }

    public void testUnclosedBrace() {
        System.out.print("Unclosed brace... ");
        assertParseError(
            "class MyClass { ",
            "E007",
            "Parser stuck inside class"
        );
    }

    public void testInvalidConstructor() {
        System.out.print("Invalid constructor... ");
        assertParseError(
            "foo() { }",
            "D002",
            "Constructor must be named `this`"
        );
    }

    public void testMissingInitializer() {
        System.out.print("Missing initializer... ");
        assertParseError(
            "fin x: int",
            "D001",
            "Immutable declaration 'fin' must have an initial value"
        );
    }

    public void testUnsafeTypeInSafeContext() {
        System.out.print("Unsafe type in safe context... ");
        assertParseError(
            "class Safe { let x: i32 = 0 }",
            "T003",
            "Unsafe type 'i32' can only be used inside an unsafe class or method"
        );
    }

    public void testPointerInSafeContext() {
        System.out.print("Pointer in safe context... ");
        assertParseError(
            "class Safe { let ptr: *int = null }",
            "U001",
            "Pointer types can only be used inside an unsafe class or method"
        );
    }

    public void testConstructorWithReturnSlots() {
        System.out.print("Constructor with return slots... ");
        assertParseError(
            "this() :: result: int { }",
            "D005",
            "Constructors cannot have return slots contracts (:: syntax)"
        );
    }

    public void testConstructorWithInlineReturn() {
        System.out.print("Constructor with inline return... ");
        assertParseError(
            "this() ~> (result: 5)",
            "D006",
            "Constructors cannot use inline return (~>) syntax"
        );
    }

    public void testEmptyImportSpec() {
        System.out.print("Empty import spec... ");
        assertParseError(
            "use { }",
            "I003",
            "Empty import spec"
        );
    }

    public void testInvalidImportPath() {
        System.out.print("Invalid import path... ");
        assertParseError(
            "use { invalid }",
            "I001",
            "Invalid import path"
        );
    }

    public void testInvalidTypeName() {
        System.out.print("Invalid type name... ");
        assertParseError(
            "let x: unknown = 5",
            "T004",
            "Expected type name, got 'unknown'"
        );
    }

    public void testExpectedExpression() {
        System.out.print("Expected expression... ");
        assertParseError(
            "x = ",
            "E002",
            "Expected expression"
        );
    }

    public void testUnderscoreAssignment() {
        System.out.print("Underscore assignment... ");
        assertParseError(
            "_ = 5",
            "R001",
            "Cannot assign to `_`"
        );
    }

    public void testRangeWithoutEnd() {
        System.out.print("Range without end... ");
        assertParseError(
            "arr = (0 to)",
            "P001",
            "Expected expression"
        );
    }

    public void testUnclosedString() {
        System.out.print("Unclosed string... ");
        assertParseError(
            "out(\"Hello)",
            "X001",
            "Unclosed interpolation in text"
        );
    }

    // ========================================================================
    // EDGE CASE TESTS
    // ========================================================================

    public void testEmptyFile() {
        System.out.print("Empty file... ");
        assertParses("");
    }

    public void testCommentsOnly() {
        System.out.print("Comments only... ");
        assertParses("// This is a comment\n/* Block comment */");
    }

    public void testLargeNumbers() {
        System.out.print("Large numbers... ");
        assertParses("let x: int = 1Qi");
        assertParses("let x: int = 1M");
        assertParses("let x: int = 1K");
    }

    public void testUnicodeIdentifiers() {
        System.out.print("Unicode identifiers... ");
        assertParses("let 名前: text = \"hello\"");
        assertParses("out(\"こんにちは\")");
    }

    public void testDeepNesting() {
        System.out.print("Deep nesting... ");
        StringBuilder sb = new StringBuilder();
        sb.append("if true {\n");
        for (int i = 0; i < 50; i++) {
            sb.append("    if true {\n");
        }
        for (int i = 0; i < 50; i++) {
            sb.append("    }\n");
        }
        sb.append("}");
        assertParses(sb.toString());
    }

    public void testMultilineString() {
        System.out.print("Multiline string... ");
        assertParses("out(\"|\"\"Hello\nWorld\"\"|\")");
    }

    public void testInterpolationWithExpression() {
        System.out.print("Interpolation with expression... ");
        assertParses("out(\"Hello {x + 1}\")");
        assertParses("out(\"Sum: {a + b + c}\")");
    }

    public void testMultipleRanges() {
        System.out.print("Multiple ranges... ");
        assertParses("arr = [1 to 5, 10 to 15, 20 to 25]");
    }

    public void testRangeWithStep() {
        System.out.print("Range with step... ");
        assertParses("arr = [0 to 100 by 2]");
        assertParses("arr = [100 to 0 by -2]");
    }

    public void testNegativeIndices() {
        System.out.print("Negative indices... ");
        assertParses("value = arr[-1]");
        assertParses("slice = arr[-5 to -1]");
    }

    // ========================================================================
    // ERROR FORMAT TESTS
    // ========================================================================

    public void testErrorMessageFormat() {
        System.out.print("Error message format... ");
        try {
            parse("main()");
            fail("Expected ParseError", "main()");
        } catch (ParseError e) {
            String msg = e.getMessage();
            if (msg.startsWith("ERROR<") && msg.contains("@[line:") && msg.contains("D011")) {
                pass();
            } else {
                fail("Invalid error format. Expected: ERROR<D011> @[line: X, column: Y] message\nGot: " + msg, "main()");
            }
        }
    }

    public void testErrorMessageLine() {
        System.out.print("Error message line... ");
        try {
            parse("class MyClass { ");
            fail("Expected ParseError", "class MyClass { ");
        } catch (ParseError e) {
            String msg = e.getMessage();
            if (msg.contains("@[line: 1")) {
                pass();
            } else {
                fail("Expected line 1, got: " + msg, "class MyClass { ");
            }
        }
    }

    // ========================================================================
    // MAIN
    // ========================================================================

    public static void main(String[] args) {
        ParserTest test = new ParserTest();
        test.run();
    }
}