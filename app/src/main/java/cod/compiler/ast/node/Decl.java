// Decl.java
package cod.compiler.ast.node;


import cod.source.TokenType.Keyword;
import java.util.List;

/**
 * Unified declaration node - replaces Field, Var, Param, and Slot.
 */
public class Decl extends Node {
    
    public enum Kind {
        VAR, FIELD, PARAM, SLOT
    }
    
    public Kind kind;
    public String name;
    public String type;
    public Expr value;
    public boolean mutable = false;
    public boolean immutable = false;
    public boolean typeInferred = false;
    public List<String> typeConstraintTypes = null;
    public Keyword visibility = null;
    public boolean hasDefaultValue = false;
    public boolean isLambdaParameter = false;
    public boolean isTupleDestructuring = false;
    public List<String> tupleElements;
    
    public boolean isNamed() {
        if (kind != Kind.SLOT) return false;
        if (name == null || name.isEmpty()) return false;
        return !Character.isDigit(name.charAt(0));
    }
    
    // ========== CONSTRUCTORS ==========
    public static Decl var(String name, Expr value) {
        Decl d = new Decl();
        d.kind = Kind.VAR;
        d.name = name;
        d.value = value;
        d.typeInferred = true;
        return d;
    }
    
    public static Decl var(String name, String type, Expr value) {
        Decl d = new Decl();
        d.kind = Kind.VAR;
        d.name = name;
        d.type = type;
        d.value = value;
        d.typeInferred = false;
        return d;
    }
    
    public static Decl field(String name, String type, Expr value) {
        Decl d = new Decl();
        d.kind = Kind.FIELD;
        d.name = name;
        d.type = type;
        d.value = value;
        d.mutable = false;
        return d;
    }
    
    public static Decl param(String name, String type, Expr defaultValue, boolean hasDefault) {
        Decl d = new Decl();
        d.kind = Kind.PARAM;
        d.name = name;
        d.type = type;
        d.value = defaultValue;
        d.hasDefaultValue = hasDefault;
        d.typeInferred = (type == null);
        return d;
    }
    
    public static Decl slot(String name, String type) {
        Decl d = new Decl();
        d.kind = Kind.SLOT;
        d.name = name;
        d.type = type;
        return d;
    }
    
    // ========== CONVENIENCE ==========
    public boolean isVar() { return kind == Kind.VAR; }
    public boolean isField() { return kind == Kind.FIELD; }
    public boolean isParam() { return kind == Kind.PARAM; }
    public boolean isSlot() { return kind == Kind.SLOT; }
    public boolean hasName() { return name != null && !name.isEmpty(); }
    public boolean hasType() { return type != null && !type.isEmpty(); }
    public boolean hasValue() { return value != null; }
    
    @Override
    public String toString() {
        StringBuilder sb = new StringBuilder("Decl{");
        sb.append(kind);
        if (name != null) sb.append(" name='").append(name).append('\'');
        if (type != null) sb.append(" type='").append(type).append('\'');
        if (value != null) sb.append(" hasValue=true");
        if (mutable) sb.append(" mutable=true");
        if (immutable) sb.append(" immutable=true");
        if (visibility != null) sb.append(" visibility=").append(visibility);
        if (hasDefaultValue) sb.append(" hasDefault=true");
        sb.append('}');
        return sb.toString();
    }
}