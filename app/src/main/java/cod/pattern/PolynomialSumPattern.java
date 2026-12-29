// PolynomialSumPattern.java - detects `s = s + P(i)` loops where P is a polynomial in the iterator.
package cod.pattern;

import cod.compiler.ast.node.*;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * A loop whose whole body is one accumulation into a scalar:
 *
 *     for i of a to b { s = s + 2 * i + (i + 1) * (i + 2) - k }
 *
 * The additive chain is flattened, so any mix of + and - terms is accepted. Each term may use the
 * iterator, integer or float literals and loop-invariant names, combined with + - * and unary minus.
 * The pattern does not extract coefficients. It records the per-iteration term as an expression and
 * the polynomial degree; the runtime samples the term at degree+1 points and sums the progression
 * exactly with Newton forward differences (see cod.vm.formula.PolynomialSum). Any degree works.
 */
public final class PolynomialSumPattern {

    public static final int MAX_DEGREE = 12;

    public final String target;
    public final String iterator;
    /** The value added on each iteration, signs already folded in. Never mentions the target. */
    public final Expr term;
    public final int degree;
    public final Expr start;
    public final Expr end;
    /** Null for the default step of 1, otherwise an integer literal. */
    public final Expr step;
    /**
     * Every loop of the nest, outermost first (a single loop gives one entry). Inner bounds may be
     * linear in the enclosing iterators (triangular nests); see guards. They may not mention the
     * accumulator.
     */
    public final List<For> levels;
    /** Degree of the term in each level's iterator, parallel to levels. degree == degrees[0]. */
    public final int[] degrees;

    /**
     * Conditions that must all be true before the sum is taken. A range whose end is below its start
     * counts down, so the inner sum is one polynomial only if `end - start >= 0` at every outer value
     * (`>= -1` with `by 1`, where the range is empty instead).
     * The difference is linear, so testing it at the corners of the outer ranges is enough.
     */
    public final List<Expr> guards = new ArrayList<Expr>();

    private PolynomialSumPattern(String target, String iterator, Expr term, int degree,
                                 Expr start, Expr end, Expr step, List<For> levels, int[] degrees) {
        this.target = target;
        this.iterator = iterator;
        this.term = term;
        this.degree = degree;
        this.start = start;
        this.end = end;
        this.step = step;
        this.levels = levels;
        this.degrees = degrees;
    }

    /** The same loop and accumulator with another term. */
    PolynomialSumPattern withTerm(Expr newTerm, int newDegree) {
        return new PolynomialSumPattern(target, iterator, newTerm, newDegree, start, end, step, levels,
                new int[] {newDegree});
    }

    /**
     * True when every inner loop's last value is known without running: fixed bounds (no guards) and no
     * step, so no inner range is empty. Only then can a nest reuse a variable declared earlier.
     */
    public boolean innerValuesKnown() {
        if (!guards.isEmpty()) return false;
        for (int k = 1; k < levels.size(); k++) {
            if (rangeOf(levels.get(k)).step != null) return false;
        }
        return true;
    }

    /** The range literal that drives the loop (`a to b`), or null. */
    public static RangeLiteral rangeOf(For node) {
        if (node.range != null) return node.range;
        Expr src = node.arraySource;
        if (src instanceof RangeLiteral) return (RangeLiteral) src;
        return null;
    }

    public static PolynomialSumPattern extract(For node) {
        return extract(node, null);
    }

    /**
     * Same as {@link #extract(For)}. When the loop does not match and why is a non-null array, why[0]
     * receives a short reason, which is what `--explain` shows. The reason is only built on a miss.
     */
    public static PolynomialSumPattern extract(For node, String[] why) {
        if (!cod.config.CoderiveConfig.optimizerEnabled()) return no(why, "optimizer is off");
        if (node == null) return no(why, "no loop");

        List<For> levels = new ArrayList<For>();
        For cur = node;
        Stmt inner;
        while (true) {
            if (cur.step != null) return no(why, "has a step clause outside the range literal");
            if (cur.iterator == null) return no(why, "no iterator variable");
            int n = cur.body == null || cur.body.statements == null ? 0 : cur.body.statements.size();
            if (n != 1) {
                return no(why, "body has " + n + " statements; a reducible loop body is one `s = s + ...` assignment");
            }
            RangeLiteral r = rangeOf(cur);
            if (r == null || r.start == null || r.end == null) {
                return no(why, "does not iterate a plain `a to b` range (it iterates a list or a variable)");
            }
            if (r.step != null
                    && !(r.step instanceof Literal && ((Literal) r.step).kind == Literal.Kind.INT)) {
                return no(why, "the range step is not an integer literal");
            }
            levels.add(cur);
            inner = cur.body.statements.get(0);
            if (inner instanceof For) {
                cur = (For) inner;
            } else {
                break;
            }
        }

        if (!(inner instanceof Assign)) {
            return no(why, "body is " + describeStmt(inner) + ", not an assignment");
        }
        Assign assign = (Assign) inner;
        if (!assign.isSingle() || assign.isDeclaration || !(assign.left instanceof Identifier)) {
            return no(why, "the assignment target is not an existing plain variable (array element, field, tuple or new declaration)");
        }
        String target = ((Identifier) assign.left).name;

        Set<String> names = new HashSet<String>();
        names.add(target);
        for (For level : levels) {
            if (!names.add(level.iterator)) return no(why, "an iterator has the same name as the accumulator or another iterator");
        }
        // Inner bounds are either invariant (rectangular) or linear in enclosing iterators (triangular).
        List<Integer> dependent = new ArrayList<Integer>();
        for (int k = 1; k < levels.size(); k++) {
            RangeLiteral r = rangeOf(levels.get(k));
            if (isInvariant(r.start, names) && isInvariant(r.end, names)) continue;
            Set<String> outer = new HashSet<String>();
            for (int l = 0; l < k; l++) outer.add(levels.get(l).iterator);
            Set<String> forbidden = new HashSet<String>(names);
            forbidden.removeAll(outer);
            if (!isLinear(r.start, outer, forbidden) || !isLinear(r.end, outer, forbidden)) {
                return no(why, "an inner loop bound is not linear in the outer iterators, or uses the accumulator");
            }
            dependent.add(Integer.valueOf(k));
        }
        if (!dependent.isEmpty()) {
            if (levels.size() > 5) return no(why, "a triangular nest deeper than 5 loops");
            for (For level : levels) {
                Expr s = rangeOf(level).step;
                if (s != null && !"1".equals(String.valueOf(((Literal) s).value))) {
                    return no(why, "a triangular nest with a range step other than 1");
                }
            }
        }

        List<Expr> leaves = new ArrayList<Expr>();
        List<Boolean> signs = new ArrayList<Boolean>();
        flatten(assign.right, true, leaves, signs);

        int selfIndex = -1;
        for (int k = 0; k < leaves.size(); k++) {
            Expr leaf = leaves.get(k);
            if (leaf instanceof Identifier && ((Identifier) leaf).name.equals(target)) {
                if (!signs.get(k).booleanValue() || selfIndex >= 0) {
                    return no(why, "the accumulator is subtracted or appears twice on the right side");
                }
                selfIndex = k;
            }
        }
        if (selfIndex < 0 || leaves.size() < 2) {
            return no(why, "right side is not of the form `s + <term>` (the accumulator is not added to itself)");
        }

        Expr term = null;
        int[] degrees = new int[levels.size()];
        for (int k = 0; k < leaves.size(); k++) {
            if (k == selfIndex) continue;
            Expr leaf = leaves.get(k);
            for (int l = 0; l < levels.size(); l++) {
                int d = degreeOf(leaf, levels.get(l).iterator, target);
                if (d < 0) {
                    return no(why, "the term is not a polynomial in the iterator: " + whyNotPolynomial(leaf, levels.get(l).iterator, target));
                }
                if (d > MAX_DEGREE) return no(why, "the term has degree " + d + " (limit " + MAX_DEGREE + ")");
                if (d > degrees[l]) degrees[l] = d;
            }
            boolean positive = signs.get(k).booleanValue();
            if (term == null) {
                term = positive ? leaf : new Unary("-", leaf);
            } else {
                term = new BinaryOp(term, positive ? "+" : "-", leaf);
            }
        }
        if (term == null) return no(why, "nothing is added besides the accumulator");

        if (!dependent.isEmpty()) {
            // Summing over a linear bound raises the degree by at most one per inner loop. A degree
            // that is too high is still exact; it only takes more samples.
            Set<String> iterators = new HashSet<String>();
            for (For level : levels) iterators.add(level.iterator);
            int total = totalDegree(term, iterators);
            for (int l = 0; l < levels.size(); l++) {
                degrees[l] = total + levels.size() - 1 - l;
                if (degrees[l] > MAX_DEGREE) return no(why, "the nest has degree " + degrees[l] + " (limit " + MAX_DEGREE + ")");
            }
        }

        RangeLiteral outer = rangeOf(levels.get(0));
        PolynomialSumPattern result = new PolynomialSumPattern(target, levels.get(0).iterator, term, degrees[0],
                outer.start, outer.end, outer.step, levels, degrees);
        for (Integer k : dependent) {
            RangeLiteral r = rangeOf(levels.get(k.intValue()));
            List<Expr> corners = new ArrayList<Expr>();
            corners.add(new BinaryOp(r.end, "-", r.start));
            for (int l = k.intValue() - 1; l >= 0; l--) {
                RangeLiteral o = rangeOf(levels.get(l));
                String name = levels.get(l).iterator;
                List<Expr> next = new ArrayList<Expr>();
                for (Expr c : corners) {
                    next.add(substitute(c, name, o.start));
                    next.add(substitute(c, name, o.end));
                }
                corners = next;
            }
            // With `by 1` an end just below the start is an empty range, which sums to 0 like the formula.
            long least = r.step != null ? -1L : 0L;
            for (Expr c : corners) result.guards.add(new BinaryOp(c, ">=", new Literal(least)));
        }
        return result;
    }

    /**
     * A single loop whose body is several independent sums, `s = s + P(i)` then `t = t + Q(i)`.
     * Returns one pattern per statement, or null. No term may read any of the accumulators.
     */
    public static List<PolynomialSumPattern> extractAll(For node) {
        if (node == null || node.step != null || node.body == null || node.body.statements == null
                || node.body.statements.size() < 2) {
            return null;
        }
        List<PolynomialSumPattern> parts = new ArrayList<PolynomialSumPattern>();
        Set<String> targets = new HashSet<String>();
        for (Stmt s : node.body.statements) {
            if (!(s instanceof Assign)) return null;
            For one = new For();
            one.iterator = node.iterator;
            one.range = node.range;
            one.arraySource = node.arraySource;
            one.iteratorMutable = node.iteratorMutable;
            one.body = new Block();
            one.body.statements.add(s);
            PolynomialSumPattern p = extract(one);
            if (p == null || !targets.add(p.target)) return null;
            parts.add(p);
        }
        for (PolynomialSumPattern p : parts) {
            if (!isInvariant(p.term, targets)) return null;
        }
        return parts;
    }

    /** True when e is built from literals, + - * and names that are not in forbidden. */
    static boolean isInvariant(Expr e, Set<String> forbidden) {
        if (e instanceof Literal) return true;
        if (e instanceof Identifier) return !forbidden.contains(((Identifier) e).name);
        if (e instanceof Unary) return isInvariant(((Unary) e).operand, forbidden);
        if (e instanceof BinaryOp) {
            BinaryOp b = (BinaryOp) e;
            return isInvariant(b.left, forbidden) && isInvariant(b.right, forbidden);
        }
        return false;
    }

    /** True when e is a polynomial of degree at most 1 in the names of vars, avoiding forbidden names. */
    private static boolean isLinear(Expr e, Set<String> vars, Set<String> forbidden) {
        if (e instanceof Literal) return ((Literal) e).kind == Literal.Kind.INT;
        if (e instanceof Identifier) return !forbidden.contains(((Identifier) e).name);
        if (e instanceof Unary) {
            return "-".equals(((Unary) e).op) && isLinear(((Unary) e).operand, vars, forbidden);
        }
        if (e instanceof BinaryOp) {
            BinaryOp b = (BinaryOp) e;
            if (!isLinear(b.left, vars, forbidden) || !isLinear(b.right, vars, forbidden)) return false;
            if ("+".equals(b.op) || "-".equals(b.op)) return true;
            return "*".equals(b.op) && totalDegree(b.left, vars) + totalDegree(b.right, vars) <= 1;
        }
        return false;
    }

    /** Degree of a polynomial counting every name in vars as the variable. */
    private static int totalDegree(Expr e, Set<String> vars) {
        if (e instanceof Identifier) return vars.contains(((Identifier) e).name) ? 1 : 0;
        if (e instanceof Unary) return totalDegree(((Unary) e).operand, vars);
        if (e instanceof BinaryOp) {
            BinaryOp b = (BinaryOp) e;
            int l = totalDegree(b.left, vars);
            int r = totalDegree(b.right, vars);
            return "*".equals(b.op) ? l + r : Math.max(l, r);
        }
        return 0;
    }

    private static Expr substitute(Expr e, String name, Expr value) {
        if (e instanceof Identifier) return name.equals(((Identifier) e).name) ? value : e;
        if (e instanceof Unary) return new Unary(((Unary) e).op, substitute(((Unary) e).operand, name, value));
        if (e instanceof BinaryOp) {
            BinaryOp b = (BinaryOp) e;
            return new BinaryOp(substitute(b.left, name, value), b.op, substitute(b.right, name, value));
        }
        return e;
    }

    private static void flatten(Expr e, boolean positive, List<Expr> leaves, List<Boolean> signs) {
        if (e instanceof BinaryOp) {
            BinaryOp b = (BinaryOp) e;
            if ("+".equals(b.op)) {
                flatten(b.left, positive, leaves, signs);
                flatten(b.right, positive, leaves, signs);
                return;
            }
            if ("-".equals(b.op)) {
                flatten(b.left, positive, leaves, signs);
                flatten(b.right, !positive, leaves, signs);
                return;
            }
        }
        leaves.add(e);
        signs.add(Boolean.valueOf(positive));
    }

    /** Degree of e as a polynomial in the iterator, or -1 when e is not one. */
    static int degreeOf(Expr e, String iterator, String target) {
        if (e instanceof Literal) {
            Literal.Kind kind = ((Literal) e).kind;
            return (kind == Literal.Kind.INT || kind == Literal.Kind.FLOAT) ? 0 : -1;
        }
        if (e instanceof Identifier) {
            String name = ((Identifier) e).name;
            if (name.equals(target)) return -1;
            if (name.equals(iterator)) return 1;
            return name.length() > 0 && Character.isUpperCase(name.charAt(0)) ? -1 : 0;
        }
        if (e instanceof Unary) {
            Unary u = (Unary) e;
            if (!"-".equals(u.op) && !"+".equals(u.op)) return -1;
            return degreeOf(u.operand, iterator, target);
        }
        if (e instanceof BinaryOp) {
            BinaryOp b = (BinaryOp) e;
            int l = degreeOf(b.left, iterator, target);
            if (l < 0) return -1;
            int r = degreeOf(b.right, iterator, target);
            if (r < 0) return -1;
            if ("+".equals(b.op) || "-".equals(b.op)) return Math.max(l, r);
            if ("*".equals(b.op)) return l + r;
        }
        return -1;
    }

    private static PolynomialSumPattern no(String[] why, String reason) {
        if (why != null && why.length > 0) why[0] = reason;
        return null;
    }

    private static String describeStmt(Stmt s) {
        if (s instanceof StmtIf) return "an `if`";
        if (s instanceof ExprStmt) return "a call or expression statement";
        if (s instanceof Block) return "a nested block";
        if (s instanceof Break) return "a `break`";
        if (s instanceof Skip) return "a `skip`";
        return "a " + (s == null ? "missing statement" : s.getClass().getSimpleName());
    }

    /** The first construct in e that keeps it from being a polynomial in the iterator. */
    static String whyNotPolynomial(Expr e, String iterator, String target) {
        if (e instanceof Literal) {
            return "a " + ((Literal) e).kind.toString().toLowerCase() + " literal";
        }
        if (e instanceof Identifier) {
            String name = ((Identifier) e).name;
            if (name.equals(target)) return "it uses the accumulator `" + name + "` again";
            return "`" + name + "` starts with an uppercase letter, so it is treated as a class name";
        }
        if (e instanceof Unary) {
            Unary u = (Unary) e;
            if (!"-".equals(u.op) && !"+".equals(u.op)) return "operator `" + u.op + "`";
            return whyNotPolynomial(u.operand, iterator, target);
        }
        if (e instanceof BinaryOp) {
            BinaryOp b = (BinaryOp) e;
            if (!"+".equals(b.op) && !"-".equals(b.op) && !"*".equals(b.op)) {
                return "operator `" + b.op + "` (only + - * are polynomial)";
            }
            if (degreeOf(b.left, iterator, target) < 0) return whyNotPolynomial(b.left, iterator, target);
            return whyNotPolynomial(b.right, iterator, target);
        }
        if (e instanceof MethodCall) return "a call to `" + ((MethodCall) e).name + "`";
        if (e instanceof IndexAccess) return "an array or list access";
        if (e instanceof PropertyAccess) return "a field access";
        if (e instanceof ExprIf) return "a conditional expression";
        return e == null ? "a missing expression" : "a " + e.getClass().getSimpleName() + " expression";
    }
}
