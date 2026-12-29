package cod.compiler.ast.node;


import cod.source.TokenType.Keyword;
import java.util.ArrayList;
import java.util.List;

public class Policy extends Node {
    public String name;
    public Keyword visibility;
    public List<PolicyMethod> methods = new ArrayList<PolicyMethod>();
    public String sourceUnit;
    
    // ONLY composition, NO inheritance
    public List<String> composedPolicies = new ArrayList<String>();

    public String getDisplayName() {
        if (sourceUnit != null && !sourceUnit.isEmpty()) {
            return sourceUnit + "." + name;
        }
        return name;
    }
    
    public boolean composesPolicy(String policyName) {
        return composedPolicies != null && composedPolicies.contains(policyName);
    }
    
    public List<String> getAllDependencies() {
        List<String> dependencies = new ArrayList<String>();
        if (composedPolicies != null) {
            dependencies.addAll(composedPolicies);
        }
        return dependencies;
    }
}