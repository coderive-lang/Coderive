// SplitSum.java - exact sums of polynomial terms guarded by tests on the iterator.
package cod.vm.formula;

import cod.value.Numeric;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * The loop visits v(k) = start + k * step for 0 <= k < n. The range of k is cut wherever a comparison or
 * the sign of v can change. Inside one piece every comparison is constant and every remainder test repeats
 * with a fixed period P in k (`%` keeps the sign of the left side, hence the cut at zero). So each of the
 * P interleaved progressions of a piece takes the same branches throughout, and PolynomialSum adds it.
 * The cost does not depend on n.
 */
public final class SplitSum {

    /** Longest combined period of the remainder tests that is still worth splitting. */
    private static final long MAX_PERIOD = 360;

    public interface Evaluator {
        /** Leaf's term at i; null when it is not a number. */
        Numeric term(int leaf, Numeric i);
    }

    private SplitSum() {
    }

    /**
     * One total per target (null when the loop never adds to that target), or null when the reduction does
     * not apply and the loop must run.
     */
    public static Numeric[] sum(Numeric start, Numeric end, Numeric step, SplitPlan plan,
                                Numeric[] constants, int targets, final Evaluator evaluator) {
        BigInteger a = PolynomialSum.toBig(start);
        BigInteger b = PolynomialSum.toBig(end);
        BigInteger s = PolynomialSum.toBig(step);
        if (a == null || b == null || s == null || s.signum() == 0
                || b.subtract(a).signum() * s.signum() < 0) {
            return null;
        }
        BigInteger n = b.subtract(a).divide(s).add(BigInteger.ONE);

        BigInteger[] values = new BigInteger[constants.length];
        for (int c = 0; c < constants.length; c++) {
            values[c] = PolynomialSum.toBig(constants[c]);
            if (values[c] == null) return null;
        }

        // Cut points in k. A boundary x separates values below x from values at or above x.
        List<BigInteger> boundaries = new ArrayList<BigInteger>();
        boundaries.add(BigInteger.ZERO);
        boundaries.add(BigInteger.ONE);
        long period = 1;
        for (SplitPlan.Test t : plan.tests) {
            if (t.op.endsWith("%")) {
                long p = t.modulus / gcd(s.abs().mod(BigInteger.valueOf(t.modulus)).longValue(), t.modulus);
                long g = gcd(period, p);
                if (p > MAX_PERIOD || period / g * p > MAX_PERIOD) return null;
                period = period / g * p;
            } else {
                boundaries.add(values[t.constant]);
                boundaries.add(values[t.constant].add(BigInteger.ONE));
            }
        }
        List<BigInteger> cuts = new ArrayList<BigInteger>();
        cuts.add(BigInteger.ZERO);
        cuts.add(n);
        for (BigInteger x : boundaries) {
            BigInteger k = s.signum() > 0
                    ? floorDiv(x.subtract(a).add(s).subtract(BigInteger.ONE), s)    // first k with v >= x
                    : floorDiv(a.subtract(x), s.negate()).add(BigInteger.ONE);      // first k with v < x
            if (k.signum() > 0 && k.compareTo(n) < 0) cuts.add(k);
        }
        Collections.sort(cuts);

        Numeric[] totals = new Numeric[targets];
        BigInteger bp = BigInteger.valueOf(period);
        BigInteger stride = s.multiply(bp);
        for (int c = 0; c + 1 < cuts.size(); c++) {
            BigInteger from = cuts.get(c);
            BigInteger length = cuts.get(c + 1).subtract(from);
            for (long j = 0; j < period && BigInteger.valueOf(j).compareTo(length) < 0; j++) {
                BigInteger first = a.add(s.multiply(from.add(BigInteger.valueOf(j))));
                BigInteger count = length.subtract(BigInteger.valueOf(j + 1)).divide(bp).add(BigInteger.ONE);
                BigInteger last = first.add(stride.multiply(count.subtract(BigInteger.ONE)));
                for (int l = 0; l < plan.leaves.size(); l++) {
                    SplitPlan.Leaf leaf = plan.leaves.get(l);
                    if (!taken(leaf, plan, values, first)) continue;
                    final int index = l;
                    Numeric part = PolynomialSum.sum(number(first), number(last), number(stride), leaf.degree,
                            new PolynomialSum.Term() {
                                public Numeric eval(Numeric i) {
                                    return evaluator.term(index, i);
                                }
                            });
                    if (part == null) return null;
                    totals[leaf.target] = totals[leaf.target] == null ? part : totals[leaf.target].add(part);
                }
            }
        }
        return totals;
    }

    private static boolean taken(SplitPlan.Leaf leaf, SplitPlan plan, BigInteger[] values, BigInteger v) {
        for (int p : leaf.path) {
            SplitPlan.Test t = plan.tests.get(Math.abs(p) - 1);
            boolean holds;
            if (t.op.endsWith("%")) {
                holds = v.remainder(BigInteger.valueOf(t.modulus)).equals(BigInteger.valueOf(t.residue))
                        == "%".equals(t.op);
            } else {
                int order = v.compareTo(values[t.constant]);
                if ("==".equals(t.op)) holds = order == 0;
                else if ("!=".equals(t.op)) holds = order != 0;
                else if ("<".equals(t.op)) holds = order < 0;
                else if ("<=".equals(t.op)) holds = order <= 0;
                else if (">".equals(t.op)) holds = order > 0;
                else holds = order >= 0;
            }
            if (holds != (p > 0)) return false;
        }
        return true;
    }

    private static Numeric number(BigInteger x) {
        return Numeric.valueOf(x.toString());
    }

    private static long gcd(long x, long y) {
        while (y != 0) {
            long r = x % y;
            x = y;
            y = r;
        }
        return x;
    }

    private static BigInteger floorDiv(BigInteger x, BigInteger positive) {
        BigInteger[] q = x.divideAndRemainder(positive);
        return q[1].signum() < 0 ? q[0].subtract(BigInteger.ONE) : q[0];
    }
}
