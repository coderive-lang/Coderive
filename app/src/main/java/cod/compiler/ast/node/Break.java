// Break.java
package cod.compiler.ast.node;

/**
 * Represents a 'break' statement that leaves a loop.
 * - break;         // leaves the innermost loop
 * - break i;       // leaves the enclosing loop whose variable is 'i' (N010 when there is none)
 * Nothing can follow 'break' in the same statement.
 */
public class Break extends Stmt {
    
    public String target;  // null = break all, otherwise break specific loop by iterator name
    
    public Break() {
        this.target = null;
    }
    
    public Break(String target) {
        this.target = target;
    }
}