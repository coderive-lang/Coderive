// TypeConstraint.java
package cod.compiler.ast.node;

import java.util.Collections;
import java.util.List;

public class TypeConstraint extends Expr {
    public final List<String> allowedTypes;
    
    public TypeConstraint(List<String> allowedTypes) {
        this.allowedTypes = Collections.unmodifiableList(allowedTypes);
    }
}