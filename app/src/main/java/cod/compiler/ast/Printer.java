// Printer.java (only showing the updated visit method for Assign)
package cod.compiler.ast;


import static cod.source.TokenType.Keyword.*;
import cod.compiler.ast.node.*;
import cod.value.Numeric;

public class Printer extends Visitor<Void> {
    private int indent = 0;
    
    private String getIndent() {
        return new String(new char[indent]).replace("\0", "|   ");
    }
    
    private void print(String message) {
        System.out.print(getIndent() + message);
    }
    
    private void println(String message) {
        System.out.print(getIndent() + message + "\n");
    }
    
    @Override
    public Void visit(Program node) {
        println("\nPROGRAM");
        println("|   ");
        if (node.unit != null) visit(node.unit);
        return null;
    }
    
    @Override
    public Void visit(Unit node) {
        println("|   UNIT: " + node.name);
        
        if (node.imports != null) visit(node.imports);
        visitAll(node.types);
        println("|   ");
        return null;
    }
    
    @Override
    public Void visit(Use node) {
            println("|   USE imports: " + (node.imports.isEmpty() ? "[]" : node.imports));
        return null;
    }
    
    @Override
    public Void visit(Type node) {
        println("|   CLASS TYPE: " + node.name + " extends: " + node.extendName + " visibility: " + node.visibility + "\n|   |   ");
        indent++;
        visitAll(node.fields);
        if (node.constructor != null) visit(node.constructor);
        visitAll(node.methods);
        visitAll(node.statements);
        indent--;
        return null;
    }
    
    @Override
    public Void visit(Method node) {
        print("|   METHOD: " + node.methodName + " slots: ");
        for (Decl s : node.returnSlots) System.out.print(s.name + " ");
        System.out.println(" visibility: " + node.visibility);
        visitAll(node.parameters);
        visitAll(node.body);
        return null;
    }
    
    @Override
    public Void visit(Constructor node) {
        println("CONSTRUCTOR PARAMS: " + node.parameters.size());
        indent++;
        visitAll(node.parameters);
        visitAll(node.body);
        indent--;
        return null;
    }
    
    @Override
    public Void visit(Block node) {
        println("BLOCK:");
        indent++;
        visitAll(node.statements);
        indent--;
        return null;
    }
    
    @Override
    public Void visit(ExprStmt node) {
        println("EXPRESSION STATEMENT:");
        indent++;
        if (node.expr != null) visit(node.expr);
        indent--;
        return null;
    }
    
    @Override
    public Void visit(Assign node) {
        if (node.isSingle()) {
            println("ASSIGNMENT:");
            println("|   target:");
            indent += 2;
            if (node.left != null) visit(node.left);
            indent -= 2;
            println("|   value:");
            indent += 2;
            if (node.right != null) visit(node.right);
            indent -= 2;
        } else {
            println("MULTI ASSIGNMENT:");
            println("|   left:");
            indent++;
            for (Expr expr : node.leftExprs) {
                visit(expr);
            }
            indent--;
            println("|   right:");
            indent++;
            for (Expr expr : node.rightExprs) {
                visit(expr);
            }
            indent--;
        }
        return null;
    }
    
    @Override
    public Void visit(Decl node) {
        switch (node.kind) {
            case VAR:
                print("VAR: " + node.name);
                if (node.type != null) {
                    System.out.print(" (type: " + node.type + ")");
                }
                if (node.value != null) {
                    System.out.println(" =");
                    indent++;
                    visit(node.value);
                    indent--;
                } else {
                    System.out.println();
                }
                break;
                
            case FIELD:
                println("FIELD: " + node.type + " " + node.name + 
                        " visibility: " + (node.visibility != null ? node.visibility : "default") +
                        (node.mutable ? " mutable" : ""));
                if (node.value != null) {
                    println("|   value:");
                    indent += 2;
                    visit(node.value);
                    indent -= 2;
                }
                break;
                
            case PARAM:
                println("PARAM: " + (node.type != null ? node.type : "inferred") + " " + node.name +
                        (node.hasDefaultValue ? " = default" : ""));
                break;
                
            case SLOT:
                println("SLOT: " + node.name + " (type: " + node.type + ")");
                break;
                
            default:
                println("DECL: " + node.kind + " " + node.name);
        }
        return null;
    }
    
    @Override
    public Void visit(DeclStmt node) {
       println("DECLARATION STATEMENT:");
       indent++;
       visit(node.declaration);
       indent--;
       return null;
   }
    
    @Override
    public Void visit(StmtIf node) {
        println("|   |   IF condition:");
        indent ++;
        if (node.condition != null) visit(node.condition);
        indent --;
        println("|   |   |   THEN execute:");
        indent += 2;
        if (node.thenBlock != null) visit(node.thenBlock);
        indent -= 2;
        if (node.elseBlock != null && !node.elseBlock.statements.isEmpty()) {
            println("|   |   ELSE:");
            indent += 2;
            visit(node.elseBlock);
            indent -= 2;
        }
        return null;
    }
    
    @Override
    public Void visit(For node) {
        println("FOR iterator: " + node.iterator);
        indent += 2;
        if (node.range != null) visit(node.range);
        indent -= 2;
        println("|   BODY:");
        indent += 2;
        if (node.body != null) visit(node.body);
        indent -= 2;
        return null;
    }
    
    @Override
    public Void visit(RangeLiteral node) {
        println("|   step:");
        indent += 2;
        if (node.step != null) visit(node.step);
        indent -= 2;
        println("RANGE:");
        println("|   start:");
        indent += 2;
        if (node.start != null) visit(node.start);
        indent -= 2;
        println("|   end:");
        indent += 2;
        if (node.end != null) visit(node.end);
        indent -= 2;
        return null;
    }
    
    @Override
    public Void visit(Skip node) {
        println("SKIP");
        return null;
    }
    
    @Override
    public Void visit(Break node) {
        println("BREAK" + (node.target != null ? " " + node.target : ""));
        return null;
    }
    
    @Override
    public Void visit(SlotAccess node) {
        println("SLOT ACCESS (captures return values):");
        println("|   VARIABLES: " + node.variables.size());
        if (node.methodCall != null) {
            println("|   METHOD CALL:");
            indent += 2;
            visit(node.methodCall);
            indent -= 2;
        }
        if (node.lambda != null) {
            println("|   LAMBDA:");
            indent += 2;
            visit(node.lambda);
            indent -= 2;
        }
        return null;
    }
    
    @Override
    public Void visit(SlotDeclaration node) {
        println("SLOT DECLARATION: " + node.slots.size() + " slots");
        return null;
    }
    
    @Override
    public Void visit(SlotAssignment node) {
        if (node.values.isEmpty()) {
            println("VOID RETURN (~>())");
            return null;
        }
        
        if (node.values.size() == 1 && node.slots.get(0) == null) {
            println("SLOT ASSIGNMENT (implicit):");
            println("|   value:");
            indent += 2;
            visit(node.values.get(0));
            indent -= 2;
        } else if (node.values.size() == 1) {
            println("SLOT ASSIGNMENT (named):");
            println("|   slot: " + node.slots.get(0).name);
            println("|   value:");
            indent += 2;
            visit(node.values.get(0));
            indent -= 2;
        } else {
            println("SLOT ASSIGNMENT (multiple):");
            indent++;
            for (int i = 0; i < node.values.size(); i++) {
                Decl slot = node.slots.get(i);
                println("ASSIGNMENT " + i + ":");
                println("|   slot: " + (slot != null ? slot.name : "(positional)"));
                println("|   value:");
                indent += 2;
                visit(node.values.get(i));
                indent -= 2;
            }
            indent--;
        }
        return null;
    }
    
    @Override
    public Void visit(Identifier node) {
        println("IDENTIFIER: " + node.name);
        return null;
    }
    
    @Override
    public Void visit(Literal node) {
        switch (node.kind) {
            case INT:
                println("INT LITERAL: " + ((Numeric) node.value).toString());
                break;
            case FLOAT:
                println("FLOAT LITERAL: " + ((Numeric) node.value).toString());
                break;
            case BOOL:
                println("BOOL LITERAL: " + ((Boolean) node.value).toString());
                break;
            case TEXT:
                if (node.isInterpolated) {
                    println("INTERPOLATED TEXT: \"" + node.getTextValue() + "\"");
                } else {
                    println("TEXT LITERAL: \"" + node.getTextValue() + "\"");
                }
                break;
            case NONE:
                println("NONE LITERAL");
                break;
            default:
                println("LITERAL: " + node.kind);
        }
        return null;
    }
    
    @Override
    public Void visit(This node) {
        if (node.className != null) {
            println("THIS: " + node.className + ".this");
        } else {
            println("THIS");
        }
        return null;
    }
    
    @Override
    public Void visit(Super node) {
        println("SUPER");
        return null;
    }
    
    @Override
    public Void visit(BinaryOp node) {
        println("|   BINARY operation: " + node.op);
        println("|   left:");
        indent += 2;
        if (node.left != null) visit(node.left);
        indent -= 2;
        println("|   right:");
        indent += 2;
        if (node.right != null) visit(node.right);
        indent -= 2;
        return null;
    }
    
    @Override
    public Void visit(Unary node) {
        println("UNARY: " + node.op);
        indent++;
        if (node.operand != null) visit(node.operand);
        indent--;
        return null;
    }
    
    @Override
    public Void visit(TypeCast node) {
        println("TYPECAST: " + node.targetType);
        println("|   expression:");
        indent += 2;
        if (node.expression != null) visit(node.expression);
        indent -= 2;
        return null;
    }
    
    @Override
    public Void visit(MethodCall node) {
        print("IDENTIFIER/CALL: " + (node.qualifiedName != null ? node.qualifiedName : node.name));
        
        if (node.slotNames != null && !node.slotNames.isEmpty()) {
            System.out.print(" (slot_cast: ");
            for (int i = 0; i < node.slotNames.size(); i++) {
                if (i > 0) System.out.print(", ");
                System.out.print(node.slotNames.get(i));
            }
            System.out.print(")");
        }
        
        System.out.println();
        
        if (node.exprArgs != null && !node.exprArgs.isEmpty()) {
            println("|   EXPR ARGUMENTS:");
            indent += 2;
            for (Expr arg : node.exprArgs) {
                visit(arg);
            }
            indent -= 2;
        }
        
        if (node.runtimeArgs != null && !node.runtimeArgs.isEmpty()) {
            println("|   RUNTIME ARGUMENTS:");
            indent += 2;
            for (Object arg : node.runtimeArgs) {
                println("|   " + (arg != null ? arg.toString() : "null"));
            }
            indent -= 2;
        }
        
        if ((node.exprArgs == null || node.exprArgs.isEmpty()) && 
            (node.runtimeArgs == null || node.runtimeArgs.isEmpty())) {
            println("|   (no arguments)");
        }
        
        return null;
    }
    
    @Override
    public Void visit(Array node) {
        println("ARRAY literal with " + node.elements.size() + " elements:");
        indent++;
        for (int i = 0; i < node.elements.size(); i++) {
            println("[" + i + "]:");
            indent++;
            visit(node.elements.get(i));
            indent--;
        }
        indent--;
        return null;
    }
    
    @Override
    public Void visit(IndexAccess node) {
        println("INDEX access");
        println("|   ARRAY:");
        indent += 2;
        if (node.array != null) visit(node.array);
        indent -= 2;
        println("|   INDEX:");
        indent += 2;
        for (Expr index : node.indices) visit(index);
        indent -= 2;
        return null;
    }
    
    @Override
    public Void visit(RangeIndex node) {
        println("RANGE INDEX");
        if (node.step != null) {
            println("|   step:");
            indent += 2;
            visit(node.step);
            indent -= 2;
        }
        println("|   start:");
        indent += 2;
        if (node.start != null) visit(node.start);
        indent -= 2;
        println("|   end:");
        indent += 2;
        if (node.end != null) visit(node.end);
        indent -= 2;
        return null;
    }
    
    @Override
    public Void visit(BooleanChain node) {
        println("BOOLEAN chain: " + (node.isAll ? ALL : ANY));
        indent++;
        for (Expr expr : node.expressions) {
            visit(expr);
        }
        indent--;
        return null;
    }
    
    @Override
    public Void visit(Lambda node) {
        print("LAMBDA with parameters: ");
        if (node.parameters != null && !node.parameters.isEmpty()) {
            for (int i = 0; i < node.parameters.size(); i++) {
                if (i > 0) System.out.print(", ");
                System.out.print(node.parameters.get(i).name);
            }
        }
        System.out.println();
        if (node.expressionBody != null) {
            println("|   EXPRESSION BODY:");
            indent++;
            visit(node.expressionBody);
            indent--;
        }
        if (node.body != null) {
            println("|   BODY:");
            indent++;
            visit(node.body);
            indent--;
        }
        return null;
    }
    
    @Override
    public Void visit(PropertyAccess node) {
        println("PROPERTY ACCESS (left HAS right)");
        println("|   left:");
        indent += 2;
        if (node.left != null) visit(node.left);
        indent -= 2;
        println("|   right:");
        indent += 2;
        if (node.right != null) visit(node.right);
        indent -= 2;
        return null;
    }
    
    @Override
    public Void visit(ChainedComparison node) {
        println("CHAINED COMPARISON:");
        indent++;
        for (int i = 0; i < node.expressions.size(); i++) {
            if (i > 0) {
                println("OPERATOR: " + node.operators.get(i-1));
            }
            println("EXPRESSION " + i + ":");
            indent++;
            visit(node.expressions.get(i));
            indent--;
        }
        indent--;
        return null;
    }
    
    @Override
    public Void visit(TypeConstraint node) {
        println("TYPE CONSTRAINT: " + node.allowedTypes);
        return null;
    }
    
    @Override
    public Void visit(ConstructorCall node) {
        println("CONSTRUCTOR CALL: " + node.className);
        if (node.arguments != null && !node.arguments.isEmpty()) {
            println("|   ARGUMENTS:");
            indent++;
            for (int i = 0; i < node.arguments.size(); i++) {
                println("ARG " + i + ":");
                indent++;
                visit(node.arguments.get(i));
                indent--;
            }
            indent--;
        }
        return null;
    }
    
    @Override
    public Void visit(ExprIf node) {
        println("IF EXPRESSION:");
        println("|   condition:");
        indent++;
        visit(node.condition);
        indent--;
        println("|   then:");
        indent++;
        visit(node.thenExpr);
        indent--;
        println("|   else:");
        indent++;
        visit(node.elseExpr);
        indent--;
        return null;
    }
    
    @Override
    public Void visit(Tuple node) {
        println("TUPLE with " + node.elements.size() + " elements:");
        indent++;
        for (int i = 0; i < node.elements.size(); i++) {
            println("[" + i + "]:");
            indent++;
            visit(node.elements.get(i));
            indent--;
        }
        indent--;
        return null;
    }
    
    @Override
    public Void visit(Policy node) {
        println("POLICY: " + node.name + " visibility: " + node.visibility);
        if (node.composedPolicies != null && !node.composedPolicies.isEmpty()) {
            println("|   COMPOSES: " + node.composedPolicies);
        }
        indent++;
        for (PolicyMethod method : node.methods) {
            visit(method);
        }
        indent--;
        return null;
    }
    
    @Override
    public Void visit(PolicyMethod node) {
        println("POLICY METHOD: " + node.methodName);
        if (node.parameters != null && !node.parameters.isEmpty()) {
            println("|   PARAMETERS:");
            indent++;
            for (Decl p : node.parameters) {
                visit(p);
            }
            indent--;
        }
        if (node.returnSlots != null && !node.returnSlots.isEmpty()) {
            println("|   RETURN SLOTS:");
            indent++;
            for (Decl s : node.returnSlots) {
                visit(s);
            }
            indent--;
        }
        return null;
    }
    
    public static void print(Base node) {
        Printer printer = new Printer();
        printer.visit(node);
    }
}