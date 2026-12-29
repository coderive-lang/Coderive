// REPL.java - Updated to use VMEntry
package cod;

import cod.source.Token;

import cod.compiler.ast.Factory;
import cod.compiler.validation.NamingValidator;
import cod.compiler.ast.node.*;
import cod.debug.DebugSystem;

import cod.vm.VMEntry;
import cod.runtime.ObjectInstance;

import cod.compiler.lexer.*;
import cod.compiler.parser.MainParser;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.util.*;

import cod.source.TokenType.Keyword;

public class REPL {

    private static final String NAME = "REPL";
    
    private static boolean lineNumbersEnabled = true;
    private static boolean replRunning = false;
    private static int currentLine = 0;
    
    // ========== PUBLIC API ==========
    public static void showLine(boolean show) {
        if (replRunning) {
            throw new IllegalStateException("Cannot change line number setting while REPL is running");
        }
        lineNumbersEnabled = show;
    }
    
    public static boolean isLineShown() {
        return lineNumbersEnabled;
    }
    
    public static int getCurrentLine() {
        return currentLine;
    }
    // ====================================
    
    private static VMEntry vmEntry = new VMEntry(VMEntry.AST);
    private static ObjectInstance globalInstance = new ObjectInstance(Factory.createType(NAME + "Global", Keyword.LOCAL, null, null));
    private static Map<String, Object> globalLocals = new HashMap<String, Object>();
    private static Map<String, Object> globalSlots = new HashMap<String, Object>();

    public static void main(String[] args) {
        out("Welcome to the Coderive " + NAME + ". Type 'exit' to quit.");
        out("Special commands: ';reset' to clear state, ';help' for help");
        
        DebugSystem.setLevel(DebugSystem.Level.ERROR);
        DebugSystem.info(NAME, "Starting Coderive " + NAME);
        
        vmEntry.setFilePath(System.getProperty("user.dir") + "/repl.cod");
        
        Scanner scanner = new Scanner(System.in);
        int lineNumber = 1;
        
        replRunning = true;
        
        while (true) {
            if (lineNumbersEnabled) {
                System.out.print(lineNumber + " |   ");
            } else {
                System.out.print(">   ");
            }
            System.out.flush();
            String line = scanner.nextLine().trim();

            if (line.isEmpty()) {
                continue;
            }
            
            if (line.equalsIgnoreCase(";exit") || line.equalsIgnoreCase(";quit")) {
                DebugSystem.info(NAME, "Exiting" + NAME);
                break;
            }
            if (line.equalsIgnoreCase(";reset")) {
                globalLocals.clear();
                globalSlots.clear();
                DebugSystem.info(NAME, "State reset");
                out("State reset.");
                lineNumber = 1;
                currentLine = 0;
                continue;
            }
            if (line.equalsIgnoreCase(";help")) {
                printHelp();
                continue;
            }

            try {
                currentLine = lineNumber;
                String result = eval(line);
                currentLine = 0;
                if (result != null && !result.isEmpty()) {
                    out(result);
                    out();  // Blank line after result
                }
            } catch (Exception e) {
                currentLine = 0;
                outE("Error: " + e.getMessage());
                outE();  // Blank line after error
                DebugSystem.error(NAME, "Error: " + e.getMessage());
            }
            
            if (!line.startsWith(";")) {
                lineNumber++;
            }
        }
        scanner.close();
        out("Exiting " + NAME + ".");
    }
    
    public static String eval(String line) {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        PrintStream ps = new PrintStream(baos);
        PrintStream oldOut = System.out;
        PrintStream oldErr = System.err;
        
        System.setOut(ps);
        System.setErr(ps);
        
        try {
            if (line == null || line.trim().isEmpty()) {
                return "";
            }
            
            line = line.trim();
            
            if (line.equalsIgnoreCase(";reset")) {
                globalLocals.clear();
                globalSlots.clear();
                return "State reset.";
            }
            if (line.equalsIgnoreCase(";help")) {
                return getHelpText();
            }
            if (line.equalsIgnoreCase(";exit") || line.equalsIgnoreCase(";quit")) {
                return "";
            }
            
            MainLexer lexer = new MainLexer(line);
            List<Token> tokens = lexer.tokenize();
            
            if (tokens.isEmpty()) {
                return "";
            }
            
            MainParser parser = new MainParser(tokens, vmEntry);
            Stmt astNode = parser.parseSingleLine();
            
            if (astNode == null) {
                return "";
            }
            
            validateREPLNaming(astNode, globalLocals);
            
            Object result = vmEntry.evalReplStatement(
                astNode,
                globalInstance,
                globalLocals,
                globalSlots
            );
            
            String output = baos.toString();
            
            // Handle ExprStmt
            if (astNode instanceof ExprStmt) {
                if (result != null) {
                    return output + String.valueOf(result);
                }
            }
            
            // DeclStmt - extract the underlying Decl
            if (astNode instanceof DeclStmt) {
                return output;
            }
            
            // Assign - handle arithmetic results
            if (astNode instanceof Assign) {
                Assign assign = (Assign) astNode;
                if (assign.isSingle() && result != null) {
                    Expr right = assign.right;
                    if (right instanceof BinaryOp) {
                        BinaryOp binOp = (BinaryOp) right;
                        String op = binOp.op;
                        if (op.equals("+") || op.equals("-") || op.equals("*") || 
                            op.equals("/") || op.equals("%")) {
                            return output + "= " + String.valueOf(result);
                        }
                    }
                }
                return output;
            }
            
            // Arithmetic binary operations get "= " prefix (for ExprStmt wrapping)
            if (astNode instanceof ExprStmt) {
                ExprStmt exprStmt = (ExprStmt) astNode;
                if (exprStmt.expr instanceof BinaryOp && result != null) {
                    BinaryOp binOp = (BinaryOp) exprStmt.expr;
                    String op = binOp.op;
                    if (op.equals("+") || op.equals("-") || op.equals("*") || 
                        op.equals("/") || op.equals("%")) {
                        return output + "= " + String.valueOf(result);
                    }
                }
            }
            
            // All other expressions
            if (astNode instanceof ExprStmt) {
                if (result != null) {
                    return output + String.valueOf(result);
                }
            }
            
            return output;
            
        } catch (Exception e) {
            return "Error: " + e.getMessage();
        } finally {
            System.setOut(oldOut);
            System.setErr(oldErr);
        }
    }
    
    public static void reset() {
        globalLocals.clear();
        globalSlots.clear();
    }
    
    private static String getHelpText() {
        StringBuilder help = new StringBuilder();
        help.append("Coderive REPL Help:\n");
        help.append("  Expressions: 5 + 3, x * 2, \"hello\" + \" world\"\n");
        help.append("  Variables:   x = 10, name = \"Alice\"\n");
        help.append("  Output:      out(\"Hello\")\n");
        help.append("  Slots:       ~> result: 42\n");
        help.append("  Control:     if x > 5 { out(\"big\") }\n");
        help.append("  Loops:       for i of 1 to 5 { out(i) }\n");
        help.append("  Multi-line:  Use { } for blocks\n");
        help.append("  Commands:    ;help, ;reset, ;exit/;quit");
        return help.toString();
    }
    
    private static void validateREPLNaming(Stmt stmt, Map<String, Object> locals) {
        DebugSystem.debug(NAME, "Validating naming for: " + stmt.getClass().getSimpleName());
        
        if (stmt instanceof DeclStmt) {
            DeclStmt ds = (DeclStmt) stmt;
            Decl d = ds.declaration;
            if (d.kind == Decl.Kind.VAR) {
                String varName = d.name;
                if (NamingValidator.isPascalCase(varName)) {
                    DebugSystem.error(NAME, "Invalid PascalCase variable: " + varName);
                    throw new RuntimeException("Variable name '" + varName + "' cannot use PascalCase (reserved for classes)");
                }
            }
            return;
        }
        
        if (stmt instanceof Assign) {
            Assign assign = (Assign) stmt;
            
            if (assign.isSingle()) {
                if (assign.left instanceof Identifier) {
                    Identifier target = (Identifier) assign.left;
                    String varName = target.name;
                    
                    if (NamingValidator.isPascalCase(varName)) {
                        DebugSystem.error(NAME, "Invalid PascalCase assignment: " + varName);
                        throw new RuntimeException("Variable name '" + varName + "' cannot use PascalCase (reserved for classes)");
                    }
                    return;
                }
                
                if (assign.left instanceof PropertyAccess) {
                    PropertyAccess prop = (PropertyAccess) assign.left;
                    
                    if (prop.left instanceof This || prop.left instanceof Super) {
                        if (prop.right instanceof Identifier) {
                            Identifier field = (Identifier) prop.right;
                            String fieldName = field.name;
                            
                            if (NamingValidator.isPascalCase(fieldName)) {
                                DebugSystem.error(NAME, "Invalid PascalCase field assignment: " + fieldName);
                                throw new RuntimeException("Field name '" + fieldName + "' cannot use PascalCase (reserved for classes)");
                            }
                        }
                    }
                    return;
                }
                
                if (assign.left instanceof IndexAccess) {
                    IndexAccess indexAccess = (IndexAccess) assign.left;
                    if (indexAccess.array instanceof Identifier) {
                        Identifier arrayVar = (Identifier) indexAccess.array;
                        String arrayName = arrayVar.name;
                        
                        if (NamingValidator.isPascalCase(arrayName)) {
                            DebugSystem.error(NAME, "Invalid PascalCase array variable: " + arrayName);
                            throw new RuntimeException("Array variable name '" + arrayName + "' cannot use PascalCase (reserved for classes)");
                        }
                    }
                    return;
                }
            } else {
                // Multi-assignment
                for (Expr left : assign.leftExprs) {
                    if (left instanceof Identifier) {
                        Identifier target = (Identifier) left;
                        String varName = target.name;
                        
                        if (NamingValidator.isPascalCase(varName)) {
                            DebugSystem.error(NAME, "Invalid PascalCase assignment: " + varName);
                            throw new RuntimeException("Variable name '" + varName + "' cannot use PascalCase (reserved for classes)");
                        }
                    }
                }
            }
            return;
        }
        
        if (stmt instanceof For) {
            For forNode = (For) stmt;
            String iterator = forNode.iterator;
            
            if (NamingValidator.isPascalCase(iterator)) {
                DebugSystem.error(NAME, "Invalid PascalCase loop iterator: " + iterator);
                throw new RuntimeException("Loop iterator '" + iterator + "' cannot use PascalCase (reserved for classes)");
            }
            return;
        }
        
        DebugSystem.debug(NAME, "Naming validation passed");
    }

    private static void printHelp() {
        out("Coderive " + NAME + " Help:");
        out("  Expressions: 5 + 3, x * 2, \"hello\" + \" world\"");
        out("  Variables:   x = 10, name = \"Alice\"");
        out("  Output:      out(\"Hello\")");
        out("  Slots:       ~> (result: 42)");
        out("  Control:     if x > 5 { out(\"big\") }");
        out("  Loops:       for i of 1 to 5 { out(i) }");
        out("  Multi-line:  Use { } for blocks (auto-detected)");
        out("  Commands:    ;help, ;reset, ;exit/;quit");
        out();
    }
    
    public static void out(String s) {
        System.out.println(s);
    }
    
    public static void outE(String err) {
        System.err.println(err);
    }
    
    public static void out() {
        System.out.println();
    }
    
    public static void outE() {
        System.err.println();
    }
}