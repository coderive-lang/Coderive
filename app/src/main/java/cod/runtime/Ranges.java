// Ranges.java - Updated to use Interpreter directly in fromRangeLiteral
package cod.runtime;

import cod.value.Numeric;

import java.util.*;

/**
 * Centralized range utilities with no VM coupling.
 * All range logic is consolidated here.
 * Java 7 compatible.
 */
public final class Ranges {

    // ===== Range data container =====
    public static class RangeSpec {
        public final Numeric start;
        public final Numeric end;
        public final Numeric step;
        public Map<Long, Object> mutations;
        public List<RangeFormula> formulas;

        public RangeSpec(Numeric start, Numeric end, Numeric step) {
            if (start == null) throw new NullPointerException("start cannot be null");
            if (end == null) throw new NullPointerException("end cannot be null");
            if (step == null) throw new NullPointerException("step cannot be null");
            if (step.isZero()) throw new RangeException("Step cannot be zero");
            this.start = start;
            this.end = end;
            this.step = step;
            this.mutations = null;
            this.formulas = null;
        }

        public Object get(long index) {
            if (mutations != null && mutations.containsKey(Long.valueOf(index))) {
                return mutations.get(Long.valueOf(index));
            }
            return Ranges.valueAt(start, step, index);
        }

        public void set(long index, Object value) {
            if (mutations == null) {
                mutations = new HashMap<Long, Object>();
            }
            mutations.put(Long.valueOf(index), value);
        }

        public boolean contains(long index) {
            return Ranges.contains(start, end, step, index);
        }

        public void addFormula(RangeFormula formula) {
            if (formula == null) {
                throw new NullPointerException("formula cannot be null");
            }
            if (formulas == null) {
                formulas = new ArrayList<RangeFormula>();
            }
            formulas.add(formula);
        }

        public List<RangeFormula> getFormulas() {
            return formulas != null ? Collections.unmodifiableList(formulas) : null;
        }

        public Map<Long, Object> getMutations() {
            return mutations != null ? Collections.unmodifiableMap(mutations) : null;
        }

        public long size() {
            return Ranges.size(start, end, step);
        }

        public boolean hasPendingMutations() {
            return mutations != null && !mutations.isEmpty();
        }

        @Override
        public String toString() {
            return String.format("RangeSpec[%s to %s step %s, size=%d]",
                start, end, step, size());
        }
    }

    // ===== Core operations =====

    public static long size(Numeric start, Numeric end, Numeric step) {
        if (step.isZero()) {
            throw new RangeException("Step cannot be zero");
        }

        if (start.isCompact() && end.isCompact() && step.isCompact()) {
            try {
                long s = start.longValueExact();
                long e = end.longValueExact();
                long st = step.longValueExact();
                
                if (st == 0) throw new RangeException("Step cannot be zero");
                boolean inc = st > 0;
                if (inc && s > e) return 0L;
                if (!inc && s < e) return 0L;
                
                long distance = inc ? (e - s) : (s - e);
                if (distance < 0) return 0L;
                return (distance / Math.abs(st)) + 1L;
            } catch (ArithmeticException e) {
                // Fall through to Numeric path
            }
        }

        boolean inc = step.isPositive();
        if (inc && start.compareTo(end) > 0) return 0L;
        if (!inc && start.compareTo(end) < 0) return 0L;

        Numeric diff = end.subtract(start);
        Numeric steps = diff.divide(step);
        Numeric sizeNum = steps.add(Numeric.ONE);
        
        try {
            return sizeNum.longValueExact();
        } catch (ArithmeticException e) {
            throw new RangeException("Range size too large: " + sizeNum);
        }
    }

    public static boolean contains(Numeric start, Numeric end, Numeric step, long index) {
        if (step.isZero()) return false;

        if (start.isCompact() && end.isCompact() && step.isCompact()) {
            try {
                long s = start.longValueExact();
                long e = end.longValueExact();
                long st = step.longValueExact();
                
                if (st > 0) {
                    if (index < s || index > e) return false;
                } else {
                    if (index > s || index < e) return false;
                }
                return (index - s) % st == 0;
            } catch (ArithmeticException ex) {
                // Fall through to Numeric path
            }
        }

        Numeric idx = Numeric.fromLong(index);
        if (step.isPositive()) {
            if (idx.compareTo(start) < 0 || idx.compareTo(end) > 0) return false;
        } else {
            if (idx.compareTo(start) > 0 || idx.compareTo(end) < 0) return false;
        }
        Numeric diff = idx.subtract(start);
        return diff.remainder(step).isZero();
    }

    /** Largest magnitude for which start, step and every element of a progression stay on the compact long path. */
    private static final long SMALL_INT_LIMIT = 1L << 40;
    private static final long MAX_FAST_SIZE = 1L << 22;
    private static final long MAX_FAST_VALUE = 1L << 52;

    /**
     * Fast path for walking the integer indexes of a range. When start and step are exact integers
     * that fit comfortably in a long and every element start + step * i (0 <= i < size) stays within
     * +-2^52, the indexes can be produced with plain long arithmetic, giving exactly the values
     * valueAt(start, step, i).longValueExact() would, without allocating a Numeric per element.
     * Returns false (leaving {@code out} untouched) when any of that does not hold; callers must then
     * use the general valueAt path.
     */
    public static boolean smallIntegerProgression(Numeric start, Numeric step, long size, long[] out) {
        if (size < 0 || size > MAX_FAST_SIZE) return false;
        long s, d;
        try {
            s = start.longValueExact();
            d = step.longValueExact();
        } catch (ArithmeticException e) {
            return false;
        }
        if (s > SMALL_INT_LIMIT || s < -SMALL_INT_LIMIT || d > SMALL_INT_LIMIT || d < -SMALL_INT_LIMIT) return false;
        if (size > 0) {
            long last = s + d * (size - 1); // |d| <= 2^40 and size <= 2^22: cannot overflow
            if (last > MAX_FAST_VALUE || last < -MAX_FAST_VALUE) return false;
        }
        out[0] = s;
        out[1] = d;
        return true;
    }

    public static Numeric valueAt(Numeric start, Numeric step, long index) {
        Numeric idx = Numeric.fromLong(index);
        return start.add(idx.multiply(step));
    }


    public static long wrapNegativeIndex(long index, long size) {
        if (index < 0) {
            return size + index;
        }
        return index;
    }

    public static Numeric resolveStep(Numeric start, Numeric end, Numeric step) {
        if (step != null) {
            if (step.isZero()) throw new RangeException("Step cannot be zero");
            return step;
        }
        return start.compareTo(end) <= 0 ? Numeric.ONE : Numeric.MINUS_ONE;
    }

    public static boolean isAdjacent(RangeSpec a, RangeSpec b) {
        if (a == null || b == null) return false;
        if (!a.step.equals(b.step)) return false;
        
        Numeric aEndPlusStep = a.end.add(a.step);
        if (aEndPlusStep.equals(b.start)) return true;
        
        Numeric bEndPlusStep = b.end.add(b.step);
        if (bEndPlusStep.equals(a.start)) return true;
        
        return false;
    }

    public static RangeSpec mergeAdjacent(RangeSpec a, RangeSpec b) {
        if (!isAdjacent(a, b)) {
            throw new RangeException("Ranges are not adjacent");
        }
        
        Numeric newStart = a.start.compareTo(b.start) <= 0 ? a.start : b.start;
        Numeric newEnd = a.end.compareTo(b.end) >= 0 ? a.end : b.end;
        
        return new RangeSpec(newStart, newEnd, a.step);
    }


    // ===== Multi-range utilities =====

    public static List<Long> flattenMultiRange(List<RangeSpec> ranges) {
        if (ranges == null) return Collections.emptyList();
        
        List<Long> result = new ArrayList<Long>();
        long[] prog = new long[2];
        for (RangeSpec range : ranges) {
            long size = range.size();
            if (smallIntegerProgression(range.start, range.step, size, prog)) {
                for (long i = 0; i < size; i++) result.add(Long.valueOf(prog[0] + prog[1] * i));
                continue;
            }
            for (long i = 0; i < size; i++) {
                Numeric val = valueAt(range.start, range.step, i);
                try {
                    result.add(val.longValueExact());
                } catch (ArithmeticException e) {
                    // Skip non-integer values in flattening
                }
            }
        }
        return result;
    }

    public static boolean overlaps(RangeSpec a, List<RangeSpec> multiRange) {
        if (a == null || multiRange == null || multiRange.isEmpty()) return false;
        for (RangeSpec b : multiRange) {
            if (overlaps(a, b)) return true;
        }
        return false;
    }

    public static boolean overlaps(RangeSpec a, RangeSpec b) {
        if (a == null || b == null) return false;
        
        boolean aInc = a.step.isPositive();
        boolean bInc = b.step.isPositive();
        if (aInc != bInc) return false;
        
        if (aInc) {
            return !(a.end.compareTo(b.start) < 0 || b.end.compareTo(a.start) < 0);
        } else {
            return !(a.end.compareTo(b.start) > 0 || b.end.compareTo(a.start) > 0);
        }
    }

    public static boolean isIntegerRange(RangeSpec spec) {
        if (spec == null) return false;
        return spec.start.isCompact() && spec.end.isCompact() && spec.step.isCompact();
    }

    public static boolean isIncreasing(RangeSpec spec) {
        if (spec == null) return false;
        return spec.step.isPositive();
    }

    public static boolean isDecreasing(RangeSpec spec) {
        if (spec == null) return false;
        return spec.step.isNegative();
    }

    private Ranges() {
        // Utility class - no instantiation
    }
}