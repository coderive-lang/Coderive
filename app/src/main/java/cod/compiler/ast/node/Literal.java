// Literal.java
package cod.compiler.ast.node;

import cod.value.Numeric;

public class Literal extends Expr {

    public enum Kind {
        INT,
        FLOAT,
        BOOL,
        TEXT,
        NONE
    }

    public final Kind kind;
    public final Object value;          
    public final boolean isInterpolated; 

    public Literal(int value) {
        this.kind = Kind.INT;
        this.value = Numeric.fromLong(value);
        this.isInterpolated = false;
    }

    public Literal(long value) {
        this.kind = Kind.INT;
        this.value = Numeric.fromLong(value);
        this.isInterpolated = false;
    }

    public Literal(Numeric value) {
        this.kind = Kind.FLOAT;
        this.value = value;
        this.isInterpolated = false;
    }

    public Literal(boolean value) {
        this.kind = Kind.BOOL;
        this.value = value;
        this.isInterpolated = false;
    }

    public Literal(String value) {
        this.kind = Kind.TEXT;
        this.value = value;
        this.isInterpolated = false;
    }

    public Literal(String value, boolean isInterpolated) {
        this.kind = Kind.TEXT;
        this.value = value;
        this.isInterpolated = isInterpolated;
    }

    public static Literal none() {
        return NONE_INSTANCE;
    }

    private static final Literal NONE_INSTANCE = new Literal(Kind.NONE);

    private Literal(Kind kind) {
        this.kind = kind;
        this.value = null;
        this.isInterpolated = false;
    }

    public int getIntValue() {
        if (kind != Kind.INT) throw new IllegalStateException("Not an INT literal: " + kind);
        return (int) ((Numeric) value).longValue();
    }

    public long getLongValue() {
        if (kind != Kind.INT) throw new IllegalStateException("Not an INT literal: " + kind);
        try {
            return ((Numeric) value).longValueExact();
        } catch (ArithmeticException e) {
            return ((Numeric) value).longValue();
        }
    }

    public Numeric getFloatValue() {
        if (kind != Kind.FLOAT) throw new IllegalStateException("Not a FLOAT literal: " + kind);
        return (Numeric) value;
    }

    public boolean getBoolValue() {
        if (kind != Kind.BOOL) throw new IllegalStateException("Not a BOOL literal: " + kind);
        return (Boolean) value;
    }

    public String getTextValue() {
        if (kind != Kind.TEXT) throw new IllegalStateException("Not a TEXT literal: " + kind);
        return (String) value;
    }

    public boolean isNumeric() {
        return kind == Kind.INT || kind == Kind.FLOAT;
    }

    public boolean isNone() {
        return kind == Kind.NONE;
    }

    @Override
    public String toString() {
        switch (kind) {
            case INT: return "int(" + value + ")";
            case FLOAT: return "float(" + value + ")";
            case BOOL: return "bool(" + value + ")";
            case TEXT: return "text(\"" + value + "\")" + (isInterpolated ? " [interpolated]" : "");
            case NONE: return "none";
            default: return "literal(" + kind + ")";
        }
    }

    @Override
    public boolean equals(Object obj) {
        if (this == obj) return true;
        if (!(obj instanceof Literal)) return false;
        Literal other = (Literal) obj;
        if (kind != other.kind) return false;
        if (isInterpolated != other.isInterpolated) return false;
        if (value == null) return other.value == null;
        return value.equals(other.value);
    }

    @Override
    public int hashCode() {
        int result = kind.hashCode();
        result = 31 * result + (value != null ? value.hashCode() : 0);
        result = 31 * result + (isInterpolated ? 1 : 0);
        return result;
    }
}