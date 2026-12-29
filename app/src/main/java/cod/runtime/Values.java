package cod.runtime;

import cod.runtime.Ranges;

import cod.value.Numeric;
import cod.compiler.ast.node.*;
import cod.runtime.ObjectInstance;
import java.util.*;

/** Bridges dynamic VM values (AST literals, ranges, objects) to Numeric. */
public final class Values {
    private Values() {}

    public static Numeric toNumeric(Object value) {
        if (value == null) return Numeric.ZERO;
        if (value instanceof Numeric) return (Numeric) value;
        if (value instanceof cod.value.NoneValue) {
            throw new cod.error.ProgramError("Cannot use 'none' in arithmetic");
        }
        if (value instanceof Number) {
            if (value instanceof Double || value instanceof Float) {
                return Numeric.fromDouble(((Number) value).doubleValue());
            }
            return Numeric.fromLong(((Number) value).longValue());
        }
        if (value instanceof Boolean) return ((Boolean) value) ? Numeric.ONE : Numeric.ZERO;
        if (value instanceof Literal) {
            Literal lit = (Literal) value;
            switch (lit.kind) {
                case INT:
                case FLOAT:
                    return (Numeric) lit.value;
                case BOOL:
                    return ((Boolean) lit.value) ? Numeric.ONE : Numeric.ZERO;
                case TEXT:
                    try {
                        return Numeric.valueOf((String) lit.value);
                    } catch (NumberFormatException e) {
                        throw new IllegalArgumentException("Cannot convert text to number: " + lit.value);
                    }
                case NONE:
                    return Numeric.ZERO;
                default:
                    throw new IllegalArgumentException("Cannot convert literal of kind " + lit.kind + " to number");
            }
        }
        if (value instanceof String) {
            try { return Numeric.valueOf((String) value); }
            catch (NumberFormatException e) {
                throw new IllegalArgumentException("Cannot convert string to number: " + value);
            }
        }
        if (value instanceof Ranges.RangeSpec) {
            throw new IllegalArgumentException("Cannot convert range to number");
        }
        if (value instanceof List) {
            List<?> list = (List<?>) value;
            if (!list.isEmpty() && list.get(0) instanceof Ranges.RangeSpec) {
                throw new IllegalArgumentException("Cannot convert multi-range to number");
            }
        }
        if (value instanceof ObjectInstance) {
            ObjectInstance inst = (ObjectInstance) value;
            String typeName = inst.type != null ? inst.type.name : "object";
            throw new IllegalArgumentException("Cannot convert " + typeName + " to number");
        }
        throw new IllegalArgumentException("Cannot convert to number: " + 
            (value != null ? value.getClass().getSimpleName() : "null"));
    }

    public static long toLongExact(Object value) {
        try {
            return toNumeric(value).longValueExact();
        } catch (ArithmeticException e) {
            throw new IllegalArgumentException("Value cannot be represented as exact long: " + value);
        }
    }

    public static long toLong(Object value) {
        return toNumeric(value).longValue();
    }

    public static int toIntExact(Object value) {
        long l = toLongExact(value);
        if (l < Integer.MIN_VALUE || l > Integer.MAX_VALUE) {
            throw new IllegalArgumentException("Value out of int range: " + l);
        }
        return (int) l;
    }

    public static double toDouble(Object value) {
        return toNumeric(value).doubleValue();
    }

    public static boolean isNumericValue(Object value) {
        if (value == null) return false;
        if (value instanceof Numeric) return true;
        if (value instanceof Number) return true;
        if (value instanceof Literal) {
            Literal lit = (Literal) value;
            return lit.kind == Literal.Kind.INT || lit.kind == Literal.Kind.FLOAT || lit.kind == Literal.Kind.BOOL;
        }
        if (value instanceof Boolean) return true;
        if (value instanceof String) {
            try { Numeric.valueOf((String) value); return true; }
            catch (NumberFormatException e) { return false; }
        }
        return false;
    }

    public static Object add(Object a, Object b) {
        Numeric numA = toNumeric(a);
        Numeric numB = toNumeric(b);
        return numA.add(numB);
    }

    public static Object subtract(Object a, Object b) {
        Numeric numA = toNumeric(a);
        Numeric numB = toNumeric(b);
        return numA.subtract(numB);
    }

    public static Object multiply(Object a, Object b) {
        Numeric numA = toNumeric(a);
        Numeric numB = toNumeric(b);
        return numA.multiply(numB);
    }

    public static Object divide(Object a, Object b) {
        Numeric numA = toNumeric(a);
        Numeric numB = toNumeric(b);
        if (numB.isZero()) {
            throw new ArithmeticException("Division by zero");
        }
        return numA.divide(numB);
    }

    public static Object modulus(Object a, Object b) {
        Numeric numA = toNumeric(a);
        Numeric numB = toNumeric(b);
        if (numB.isZero()) {
            throw new ArithmeticException("Modulo by zero");
        }
        return numA.remainder(numB);
    }

    public static Object negate(Object a) {
        return toNumeric(a).negate();
    }

    public static int compare(Object a, Object b) {
        Numeric numA = toNumeric(a);
        Numeric numB = toNumeric(b);
        return numA.compareTo(numB);
    }

    public static boolean areEqual(Object a, Object b) {
        if (a == null && b == null) return true;
        if (a == null || b == null) return false;
        if (a instanceof Numeric && b instanceof Numeric) {
            return ((Numeric) a).compareTo((Numeric) b) == 0;
        }
        return compare(a, b) == 0;
    }

    public static boolean isTruthy(Object value) {
        if (value == null) return false;
        if (value instanceof Boolean) return ((Boolean) value);
        if (value instanceof Literal) {
            Literal lit = (Literal) value;
            switch (lit.kind) {
                case INT:
                case FLOAT:
                    return !((Numeric) lit.value).isZero();
                case BOOL:
                    return (Boolean) lit.value;
                case TEXT:
                    String s = (String) lit.value;
                    return !s.isEmpty() && !"false".equalsIgnoreCase(s);
                case NONE:
                    return false;
                default:
                    return false;
            }
        }
        if (value instanceof Numeric) return !((Numeric) value).isZero();
        if (value instanceof Number) return ((Number) value).doubleValue() != 0.0;
        if (value instanceof String) {
            String s = (String) value;
            return !s.isEmpty() && !"false".equalsIgnoreCase(s);
        }
        if (value instanceof List) return !((List<?>) value).isEmpty();
        if (value instanceof cod.runtime.ArrayValue) return ((cod.runtime.ArrayValue) value).size() > 0;
        if (value instanceof ObjectInstance) return true;
        return true;
    }

    public static boolean isArray(Object value) {
        return value instanceof List || value instanceof cod.runtime.ArrayValue;
    }

    public static boolean isString(Object value) {
        if (value instanceof String) return true;
        if (value instanceof Literal) {
            return ((Literal) value).kind == Literal.Kind.TEXT;
        }
        return false;
    }

    public static String asString(Object value) {
        if (value instanceof cod.value.NoneValue) {
            throw new cod.error.ProgramError("Cannot output 'none': the value is undecided");
        }
        if (value == null) return "null";
        if (value instanceof String) return (String) value;
        if (value instanceof Literal) {
            Literal lit = (Literal) value;
            switch (lit.kind) {
                case INT:
                case FLOAT:
                    return lit.value.toString();
                case BOOL:
                    return ((Boolean) lit.value).toString();
                case TEXT:
                    return (String) lit.value;
                case NONE:
                    return "null";
                default:
                    return "literal";
            }
        }
        return String.valueOf(value);
    }

}
