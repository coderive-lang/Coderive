// Visitor.java - Complete unified visitor with visitAll and visitList
package cod.compiler.ast;

import cod.compiler.ast.node.*;
import java.util.ArrayList;
import java.util.List;

public abstract class Visitor<T> {
    
    // ============================================
    // DISPATCHER - Handles Base references
    // ============================================
    
    public final T visit(Base node) {
        if (node == null) return null;
        
        if (node instanceof Program) return visit((Program) node);
        if (node instanceof Unit) return visit((Unit) node);
        if (node instanceof Use) return visit((Use) node);
        if (node instanceof Type) return visit((Type) node);
        if (node instanceof Method) return visit((Method) node);
        if (node instanceof Constructor) return visit((Constructor) node);
        if (node instanceof ConstructorCall) return visit((ConstructorCall) node);
        if (node instanceof Decl) return visit((Decl) node);
        if (node instanceof DeclStmt) return visit((DeclStmt) node);
        if (node instanceof Block) return visit((Block) node);
        if (node instanceof ExprStmt) return visit((ExprStmt) node);
        if (node instanceof Assign) return visit((Assign) node);
        if (node instanceof StmtIf) return visit((StmtIf) node);
        if (node instanceof ExprIf) return visit((ExprIf) node);
        if (node instanceof For) return visit((For) node);
        if (node instanceof Skip) return visit((Skip) node);
        if (node instanceof Break) return visit((Break) node);
        if (node instanceof Tuple) return visit((Tuple) node);
        if (node instanceof BinaryOp) return visit((BinaryOp) node);
        if (node instanceof Unary) return visit((Unary) node);
        if (node instanceof TypeCast) return visit((TypeCast) node);
        if (node instanceof MethodCall) return visit((MethodCall) node);
        if (node instanceof Array) return visit((Array) node);
        if (node instanceof IndexAccess) return visit((IndexAccess) node);
        if (node instanceof RangeIndex) return visit((RangeIndex) node);
        if (node instanceof BooleanChain) return visit((BooleanChain) node);
        if (node instanceof ChainedComparison) return visit((ChainedComparison) node);
        if (node instanceof PropertyAccess) return visit((PropertyAccess) node);
        if (node instanceof Literal) return visit((Literal) node);
        if (node instanceof Lambda) return visit((Lambda) node);
        if (node instanceof Identifier) return visit((Identifier) node);
        if (node instanceof This) return visit((This) node);
        if (node instanceof Super) return visit((Super) node);
        if (node instanceof RangeLiteral) return visit((RangeLiteral) node);
        if (node instanceof TypeConstraint) return visit((TypeConstraint) node);
        if (node instanceof SlotAccess) return visit((SlotAccess) node);
        if (node instanceof SlotDeclaration) return visit((SlotDeclaration) node);
        if (node instanceof SlotAssignment) return visit((SlotAssignment) node);
        if (node instanceof Policy) return visit((Policy) node);
        if (node instanceof PolicyMethod) return visit((PolicyMethod) node);
        
        throw new UnsupportedOperationException(
            "Unknown node type: " + node.getClass().getName()
        );
    }
    
    // ============================================
    // UTILITY METHODS - Visit collections
    // ============================================
    
    public void visitAll(List<? extends Base> nodes) {
        if (nodes == null) return;
        for (Base node : nodes) {
            visit(node);
        }
    }
    
    public List<T> visitList(List<? extends Base> nodes) {
        if (nodes == null) return null;
        List<T> results = new ArrayList<T>();
        for (Base node : nodes) {
            results.add(visit(node));
        }
        return results;
    }
    
    // ============================================
    // ALL OVERLOADED visit() METHODS - Default no-ops
    // ============================================
    
    // Program structure
    public T visit(Program node) { return null; }
    public T visit(Unit node) { return null; }
    public T visit(Use node) { return null; }
    
    // Type declarations
    public T visit(Type node) { return null; }
    public T visit(Method node) { return null; }
    public T visit(Constructor node) { return null; }
    public T visit(ConstructorCall node) { return null; }
    public T visit(Decl node) { return null; }
    public T visit(DeclStmt node) { return null; }
    
    // Policy declarations
    public T visit(Policy node) { return null; }
    public T visit(PolicyMethod node) { return null; }
    
    // Statements
    public T visit(Block node) { return null; }
    public T visit(ExprStmt node) { return null; }
    public T visit(Assign node) { return null; }
    public T visit(StmtIf node) { return null; }
    public T visit(ExprIf node) { return null; }
    public T visit(For node) { return null; }
    public T visit(Skip node) { return null; }
    public T visit(Break node) { return null; }
    public T visit(Tuple node) { return null; }
    
    // Slot-related statements
    public T visit(SlotAccess node) { return null; }
    public T visit(SlotDeclaration node) { return null; }
    public T visit(SlotAssignment node) { return null; }
    
    // Expressions
    public T visit(BinaryOp node) { return null; }
    public T visit(Unary node) { return null; }
    public T visit(TypeCast node) { return null; }
    public T visit(MethodCall node) { return null; }
    public T visit(Array node) { return null; }
    public T visit(IndexAccess node) { return null; }
    public T visit(RangeIndex node) { return null; }
    public T visit(BooleanChain node) { return null; }
    public T visit(ChainedComparison node) { return null; }
    public T visit(PropertyAccess node) { return null; }
    
    // Literals
    public T visit(Literal node) { return null; }
    
    // Other nodes
    public T visit(Lambda node) { return null; }
    public T visit(Identifier node) { return null; }
    public T visit(This node) { return null; }
    public T visit(Super node) { return null; }
    public T visit(RangeLiteral node) { return null; }
    public T visit(TypeConstraint node) { return null; }
}