package cod.vm.types;

import cod.error.ProgramError;
import cod.runtime.ArrayValue;
import cod.runtime.Ranges;
import cod.runtime.Values;
import cod.vm.types.TypeChecker.Value;

import java.util.ArrayList;
import java.util.List;

/**
 * Element-wise arithmetic on arrays: + - * /.
 *
 * Rules (the same in AST and compiled mode):
 *  - array op scalar, scalar op array: the scalar is applied to every element.
 *  - two arrays of the same rank: element by element. Sizes must match, or one side has size 1
 *    and is stretched.
 *  - two arrays of different rank: the lower-rank array is applied to every element of the
 *    higher-rank one (matrix + vector adds the vector to each row).
 *  - between two arrays, every item of a list must be nested to the same depth; mixed lists
 *    such as [3, [1, 2]] are an error.
 *  - nested arrays recurse; the result is always a new mutable list.
 *
 * "Array" means a List, an ArrayValue (LazyArray) or a RangeSpec. Java 7 compatible.
 */
public final class ArrayMath {

    /** Largest result built in one operation. Larger results must stay formulas or ranges. */
    public static final long MAX_RESULT = 10000000L;

    private ArrayMath() {
    }

    public static boolean isArrayLike(Object value) {
        return value instanceof List
            || value instanceof ArrayValue
            || value instanceof Ranges.RangeSpec;
    }

    /** op is one of '+', '-', '*', '/'. */
    public static Object apply(char op, Object a, Object b) {
        a = unwrap(a);
        b = unwrap(b);
        boolean aArr = isArrayLike(a);
        boolean bArr = isArrayLike(b);

        if (!aArr && !bArr) {
            return scalar(op, a, b);
        }
        if (aArr && !bArr) {
            long n = size(a);
            check(n, op);
            List<Object> out = new ArrayList<Object>((int) n);
            for (long i = 0; i < n; i++) {
                out.add(apply(op, get(a, i), b));
            }
            return out;
        }
        if (!aArr) {
            long n = size(b);
            check(n, op);
            List<Object> out = new ArrayList<Object>((int) n);
            for (long i = 0; i < n; i++) {
                out.add(apply(op, a, get(b, i)));
            }
            return out;
        }

        // Rank is read from element 0, so mixed nesting would make order change the rule.
        depth(a, op);
        depth(b, op);

        int rankA = rank(a);
        int rankB = rank(b);
        if (rankA > rankB) {
            long n = size(a);
            check(n, op);
            List<Object> out = new ArrayList<Object>((int) n);
            for (long i = 0; i < n; i++) {
                out.add(apply(op, get(a, i), b));
            }
            return out;
        }
        if (rankB > rankA) {
            long n = size(b);
            check(n, op);
            List<Object> out = new ArrayList<Object>((int) n);
            for (long i = 0; i < n; i++) {
                out.add(apply(op, a, get(b, i)));
            }
            return out;
        }

        long sizeA = size(a);
        long sizeB = size(b);
        long n;
        if (sizeA == sizeB) {
            n = sizeA;
        } else if (sizeA == 1) {
            n = sizeB;
        } else if (sizeB == 1) {
            n = sizeA;
        } else {
            throw new ProgramError("Arrays not broadcast-compatible for '" + op + "': sizes "
                + sizeA + " and " + sizeB);
        }
        check(n, op);
        List<Object> out = new ArrayList<Object>((int) n);
        for (long i = 0; i < n; i++) {
            out.add(apply(op, get(a, sizeA == 1 ? 0 : i), get(b, sizeB == 1 ? 0 : i)));
        }
        return out;
    }

    /** Nesting depth; throws if items differ in depth. Row lengths may differ. */
    private static int depth(Object value, char op) {
        if (!isArrayLike(value)) return 0;
        if (value instanceof Ranges.RangeSpec) return 1;
        long n = size(value);
        check(n, op);
        int first = 0;
        for (long i = 0; i < n; i++) {
            int d = depth(get(value, i), op);
            if (i == 0) {
                first = d;
            } else if (d != first) {
                throw new ProgramError("Mixed array not allowed in '" + op
                    + "' with another array: item at index " + i
                    + " is nested differently from item at index 0");
            }
        }
        return first + 1;
    }

    private static void check(long n, char op) {
        if (n > MAX_RESULT) {
            throw new ProgramError("Array too large for '" + op + "' (" + n + " elements)");
        }
    }

    private static Object scalar(char op, Object a, Object b) {
        if (op == '+' && (Values.isString(a) || Values.isString(b))) {
            return Values.asString(a) + Values.asString(b);
        }
        if (op == '+') return Values.add(a, b);
        if (op == '-') return Values.subtract(a, b);
        if (op == '*') return Values.multiply(a, b);
        if (op == '/') {
            try {
                return Values.divide(a, b);
            } catch (ArithmeticException e) {
                throw new ProgramError("Division by zero");
            }
        }
        throw new ProgramError("Unknown array operator: " + op);
    }

    private static Object unwrap(Object v) {
        if (v instanceof Value) {
            return ((Value) v).value;
        }
        return v;
    }

    private static int rank(Object array) {
        int depth = 0;
        Object current = array;
        while (isArrayLike(current)) {
            depth++;
            if (size(current) == 0) {
                break;
            }
            current = unwrap(get(current, 0));
        }
        return depth;
    }

    private static long size(Object array) {
        if (array instanceof List) return ((List<?>) array).size();
        if (array instanceof ArrayValue) {
            ArrayValue av = (ArrayValue) array;
            if (av.hasPendingUpdates()) av.commitUpdates();
            return av.size();
        }
        return ((Ranges.RangeSpec) array).size();
    }

    private static Object get(Object array, long index) {
        if (array instanceof List) return unwrap(((List<?>) array).get((int) index));
        if (array instanceof ArrayValue) return unwrap(((ArrayValue) array).get(index));
        return ((Ranges.RangeSpec) array).get(index);
    }
}
