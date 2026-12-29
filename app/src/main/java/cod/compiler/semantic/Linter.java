// Linter.java
package cod.compiler.semantic;

import cod.compiler.validation.NamingValidator;

import cod.compiler.ast.node.*;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

public class Linter {

    private boolean completed;
    
    private Set<String> definedMethods;
    private Set<String> calledMethods;
    private Map<String, Method> methodMap;

    private Set<String> definedVariables;
    private Set<String> usedVariables;

    private boolean silentMode = false;

    public Linter() {
        this(false);
    }

    public Linter(boolean silentMode) {
        this.completed = false;
        this.silentMode = silentMode;
    }

    public void setSilentMode(boolean silent) {
        this.silentMode = silent;
    }

    public void lint(Program program) {
        completed = false;
        
        try {
            if (program.unit != null) {
                visitUnit(program.unit);
            }
            completed = true;
        } catch (Exception e) {
            System.err.println("Linter failed with internal error: " + e.getMessage());
            e.printStackTrace();
            completed = false;
        }
    }

    public boolean isCompleted() {
        return completed;
    }

    private void report(String message) {
        if (!silentMode) {
            System.err.println(message);
        }
    }

    private void checkNamingConventions(Type type) {
        if (type.name.equals("__StaticModule__") ||
            type.name.equals("__Script__") ||
            (type.name.startsWith("__") && type.name.endsWith("__"))) {
            return;
        }
        
        if (!NamingValidator.isPascalCase(type.name)) {
            report("Type name '" + type.name + "' should use PascalCase");
        }
        
        for (Method method : type.methods) {
            if (!NamingValidator.startsWithLowerCase(method.methodName)) {
                report("Method '" + method.methodName + "' should start with lowercase letter");
            }
        }
        
        for (Decl field : type.fields) {
            if (field.kind == Decl.Kind.FIELD) {
                if (NamingValidator.isPascalCase(field.name)) {
                    report("Field '" + field.name + "' should not use PascalCase (reserved for classes)");
                }
            }
        }
    }

    private void visitUnit(Unit unit) {
        for (Type type : unit.types) {
            visitType(type);
        }
    }

    private void visitType(Type type) {
        this.definedMethods = new HashSet<String>();
        this.calledMethods = new HashSet<String>();
        this.methodMap = new HashMap<String, Method>();

        checkNamingConventions(type);

        for (Method method : type.methods) {
            definedMethods.add(method.methodName);
            methodMap.put(method.methodName, method);
        }
        
        if (definedMethods.contains("main")) {
            calledMethods.add("main");
        }

        for (Method method : type.methods) {
            visitMethod(method, type.name);
        }

        for (String methodName : definedMethods) {
            if (!calledMethods.contains(methodName)) {
                Method method = methodMap.get(methodName);
                if (method != null && "local".equals(method.visibility)) {
                    report("Method '" + methodName + "' is 'local' and is never called.");
                }
            }
        }
    }

    private void visitMethod(Method method, String typeName) {
        this.definedVariables = new HashSet<String>();
        this.usedVariables = new HashSet<String>();

        for (Decl param : method.parameters) {
            if (param.kind == Decl.Kind.PARAM) {
                definedVariables.add(param.name);
                usedVariables.add(param.name); 
            }
        }

        for (Decl slot : method.returnSlots) {
            if (slot.kind == Decl.Kind.SLOT) {
                definedVariables.add(slot.name);
            }
        }

        for (Stmt stmt : method.body) {
            visitStatement(stmt);
        }

        for (String varName : definedVariables) {
            if (!usedVariables.contains(varName)) {
                boolean isSlot = false;
                for (Decl slot : method.returnSlots) {
                    if (slot.kind == Decl.Kind.SLOT && slot.name.equals(varName)) {
                        isSlot = true;
                        break;
                    }
                }
                
                if (!isSlot) {
                    report("Local variable '" + varName + "' is defined but its value is never used.");
                }
            }
        }
    }

    private void visitStatement(Stmt stmt) {
        if (stmt == null) return;

        if (stmt instanceof DeclStmt) {
            DeclStmt declStmt = (DeclStmt) stmt;
            Decl d = declStmt.declaration;
            if (d.kind == Decl.Kind.VAR) {
                definedVariables.add(d.name);
                visitExpression(d.value);
            }
            return;
        }

        if (stmt instanceof ExprStmt) {
            ExprStmt exprStmt = (ExprStmt) stmt;
            visitExpression(exprStmt.expr);
            return;
        }
        
        if (stmt instanceof Assign) {
            Assign assign = (Assign) stmt;
            if (assign.isSingle()) {
                visitExpression(assign.right);
                visitExpression(assign.left);
            } else {
                for (Expr expr : assign.leftExprs) {
                    visitExpression(expr);
                }
                for (Expr expr : assign.rightExprs) {
                    visitExpression(expr);
                }
            }
            return;
        }
        
        if (stmt instanceof SlotAssignment) {
            SlotAssignment assign = (SlotAssignment) stmt;
            for (int i = 0; i < assign.values.size(); i++) {
                Decl slot = assign.slots.get(i);
                Expr valueExpr = assign.values.get(i);
                visitExpression(valueExpr);
                if (slot != null && slot.name != null && !"_".equals(slot.name)) {
                    usedVariables.add(slot.name);
                }
            }
            return;
        }
        
        if (stmt instanceof SlotAccess) {
            SlotAccess access = (SlotAccess) stmt;
            if (access.methodCall != null) visitExpression(access.methodCall);
            if (access.lambda != null) visitExpression(access.lambda);
            for (Decl d : access.variables) {
                if (d.kind == Decl.Kind.VAR) {
                    definedVariables.add(d.name);
                }
            }
            return;
        }
        
        if (stmt instanceof StmtIf) {
            StmtIf ifNode = (StmtIf) stmt;
            visitExpression(ifNode.condition);
            for (Stmt s : ifNode.thenBlock.statements) visitStatement(s);
            for (Stmt s : ifNode.elseBlock.statements) visitStatement(s);
            return;
        }
        
        if (stmt instanceof For) {
            For forNode = (For) stmt;
            definedVariables.add(forNode.iterator);
            if (forNode.range != null) {
                visitExpression(forNode.range.start);
                visitExpression(forNode.range.end);
                if (forNode.range.step != null) visitExpression(forNode.range.step);
            } else if (forNode.arraySource != null) {
                visitExpression(forNode.arraySource);
            }
            for (Stmt s : forNode.body.statements) visitStatement(s);
            return;
        }
        
        if (stmt instanceof Block) {
            Block block = (Block) stmt;
            for (Stmt s : block.statements) {
                visitStatement(s);
            }
            return;
        }
    }

    private void visitExpression(Expr expr) {
        if (expr == null) return;

        if (expr instanceof Identifier) {
            Identifier id = (Identifier) expr;
            usedVariables.add(id.name);
            return;
        }
        
        if (expr instanceof BinaryOp) {
            BinaryOp binOp = (BinaryOp) expr;
            visitExpression(binOp.left);
            visitExpression(binOp.right);
            return;
        }
        
        if (expr instanceof Unary) {
            Unary unary = (Unary) expr;
            visitExpression(unary.operand);
            return;
        }
        
        if (expr instanceof TypeCast) {
            TypeCast cast = (TypeCast) expr;
            visitExpression(cast.expression);
            return;
        }
        
        if (expr instanceof Array) {
            Array array = (Array) expr;
            for (Expr elem : array.elements) visitExpression(elem);
            return;
        }
        
        if (expr instanceof IndexAccess) {
            IndexAccess access = (IndexAccess) expr;
            visitExpression(access.array);
            for (Expr index : access.indices) visitExpression(index);
            return;
        }
        
        if (expr instanceof RangeIndex) {
            RangeIndex range = (RangeIndex) expr;
            if (range.step != null) visitExpression(range.step);
            visitExpression(range.start);
            visitExpression(range.end);
            return;
        }
        
        if (expr instanceof MethodCall) {
            MethodCall call = (MethodCall) expr;
            if (call.qualifiedName == null || !call.qualifiedName.contains(".")) {
                calledMethods.add(call.name);
            }
            for (Expr arg : call.exprArgs) visitExpression(arg);
            return;
        }
        
        if (expr instanceof PropertyAccess) {
            PropertyAccess prop = (PropertyAccess) expr;
            visitExpression(prop.left);
            visitExpression(prop.right);
            return;
        }
        
        if (expr instanceof BooleanChain) {
            BooleanChain chain = (BooleanChain) expr;
            for (Expr e : chain.expressions) visitExpression(e);
            return;
        }
        
        if (expr instanceof Lambda) {
            Lambda lambda = (Lambda) expr;
            for (Decl param : lambda.parameters) {
                if (param.kind == Decl.Kind.PARAM) {
                    definedVariables.add(param.name);
                    usedVariables.add(param.name);
                }
            }
            return;
        }
    }
}