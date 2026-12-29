// PolynomialSum.java - exact O(degree) sum of a polynomial term over an arithmetic progression.
package cod.vm.formula;

import cod.value.Numeric;

import java.math.BigInteger;

/**
 * Sums term(start), term(start + step), ... up to and including end, without iterating.
 *
 * If term is a polynomial of degree d in its argument, it is fixed by d+1 samples. With the forward
 * differences D_j of those samples, the sum of the first n terms is
 *
 *     sum_{j=0..d} D_j * C(n, j + 1)
 *
 * All arithmetic is done in BigInteger, so the result is exact and equals what the loop would
 * compute. Anything outside that contract returns null and the caller runs the real loop.
 */
public final class PolynomialSum {

    /** Evaluates one term. Returns null when the term is not an integer number. */
    public interface Term {
        Numeric eval(Numeric i);
    }

    private PolynomialSum() {
    }

    /** The exact sum, or null when the formula does not apply (non-integers, empty range). */
    public static Numeric sum(Numeric start, Numeric end, Numeric step, int degree, Term term) {
        BigInteger a = toBig(start);
        BigInteger b = toBig(end);
        BigInteger s = toBig(step);
        if (a == null || b == null || s == null || s.signum() == 0 || b.subtract(a).signum() * s.signum() < 0 || degree < 0) {
            return null;
        }

        BigInteger n = b.subtract(a).divide(s).add(BigInteger.ONE);
        int needed = degree + 1;
        boolean direct = n.compareTo(BigInteger.valueOf(needed)) <= 0;
        int samples = direct ? n.intValue() : needed;

        BigInteger[] t = new BigInteger[samples];
        for (int k = 0; k < samples; k++) {
            BigInteger arg = a.add(s.multiply(BigInteger.valueOf(k)));
            Numeric v = term.eval(Numeric.valueOf(arg.toString()));
            if (v == null) return null;
            t[k] = toBig(v);
            if (t[k] == null) return null;
        }

        BigInteger total = BigInteger.ZERO;
        if (direct) {
            for (int k = 0; k < samples; k++) total = total.add(t[k]);
        } else {
            BigInteger binom = n;                       // C(n, 1)
            for (int j = 0; j < samples; j++) {
                total = total.add(t[0].multiply(binom));  // t[0] is now the j-th forward difference
                // C(n, j + 2) = C(n, j + 1) * (n - j - 1) / (j + 2)
                binom = binom.multiply(n.subtract(BigInteger.valueOf(j + 1)))
                        .divide(BigInteger.valueOf(j + 2));
                for (int k = 0; k < samples - j - 1; k++) {
                    t[k] = t[k + 1].subtract(t[k]);
                }
            }
        }
        return Numeric.valueOf(total.toString());
    }

    /** The first value >= start that is congruent to residue modulo m (m > 0), or null if start is not whole. */
    public static Numeric alignStart(Numeric start, long m, long residue) {
        BigInteger a = toBig(start);
        if (a == null || m <= 0) return null;
        BigInteger bm = BigInteger.valueOf(m);
        BigInteger d = BigInteger.valueOf(residue).subtract(a).mod(bm);
        return Numeric.valueOf(a.add(d).toString());
    }

    /** The integer value of x, or null when x is not a whole number. */
    static BigInteger toBig(Numeric x) {
        if (x == null) return null;
        String text = x.toString();
        int len = text.length();
        if (len == 0) return null;
        for (int k = 0; k < len; k++) {
            char c = text.charAt(k);
            if (!(c >= '0' && c <= '9') && !(k == 0 && (c == '-' || c == '+') && len > 1)) {
                return null;
            }
        }
        return new BigInteger(text);
    }
}
