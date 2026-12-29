package cod.compiler.validation;

import cod.compiler.ast.node.Policy;
import cod.compiler.ast.node.Type;

/** What the parser needs from import resolution; implemented by the build layer. */
public interface ImportLookup {
    Type findType(String qualifiedTypeName);
    Policy findPolicy(String qualifiedPolicyName);
}
