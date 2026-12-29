// SplitSumPattern.java - detects sum loops whose additions are guarded by tests on the iterator.
package cod.pattern;

import cod.compiler.ast.node.*;
import cod.vm.formula.SplitPlan;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * A body made of `s = s + P(i)` statements and `if` / `else if` / `else` blocks of the same, nested as
 * deep as they come, over any number of accumulators:
 *
 *     for i of 100 to 1 by -3 {
 *         if i % 3 == 0 { a = a + i } else if i < limit { b = b + i * i } else { a = a - 1 }
 *     }
 *
 * A condition is `i % m ==/!= r` (integer literals) or `i` compared with a value that does not change
 * inside the loop. The range may step by any integer literal, in either direction. See SplitSum.
 */
public final class SplitSumPattern {

    private static final int MAX_LEAVES = 32;

    public final For node;
    public final String iterator;
    public final Expr start;
    public final Expr end;
    /** Integer literal, or null for the default direction. */
    public final Expr step;
    public final SplitPlan plan = new SplitPlan();
    /** Accumulator names; SplitPlan.Leaf.target indexes this. */
    public final List<String> targets = new ArrayList<String>();
    /** Term of each leaf, signs folded in. */
    public final List<Expr> terms = new ArrayList<Expr>();
    /** Right-hand sides of the comparisons; SplitPlan.Test.constant indexes this. */
    public final List<Expr> constants = new ArrayList<Expr>();

    private final For scratch;
    private String failure;

    private SplitSumPattern(For node, RangeLiteral r) {
        this.node = node;
        this.iterator = node.iterator;
        this.start = r.start;
        this.end = r.end;
        this.step = r.step;
        this.scratch = new For(node.iterator, new RangeLiteral(null, r.start, r.end));
    }

    public static SplitSumPattern extract(For node) {
        return extract(node, null);
    }

    /** On a miss, why[0] (when why is non-null) receives the reason. */
    public static SplitSumPattern extract(For node, String[] why) {
        if (!cod.config.CoderiveConfig.optimizerEnabled()) return no(why, "optimizer is off");
        if (node == null || node.step != null || node.iterator == null) return no(why, "has a step clause");
        RangeLiteral r = PolynomialSumPattern.rangeOf(node);
        if (r == null || r.start == null || r.end == null) return no(why, "does not iterate a plain `a to b` range");
        if (r.step != null && !(r.step instanceof Literal && ((Literal) r.step).kind == Literal.Kind.INT)
                && !(r.step instanceof Unary && "-".equals(((Unary) r.step).op)
                && isIntLiteral(((Unary) r.step).operand))) {
            return no(why, "the range step is not an integer literal");
        }
        if (node.body == null || node.body.statements == null || node.body.statements.isEmpty()) {
            return no(why, "the body is empty");
        }

        SplitSumPattern out = new SplitSumPattern(node, r);
        if (!out.collectTargets(node.body)) return no(why, "the body holds something other than `if` and `s = s + ...`");
        if (out.targets.contains(node.iterator)) return no(why, "an accumulator has the iterator's name");
        Set<String> changing = new HashSet<String>(out.targets);
        changing.add(node.iterator);
        if (!PolynomialSumPattern.isInvariant(r.start, changing)
                || !PolynomialSumPattern.isInvariant(r.end, changing)) {
            return no(why, "a range bound is not a simple pure expression");
        }
        if (!out.walk(node.body, new ArrayList<Integer>(), changing)) return no(why, out.failure);
        if (out.terms.isEmpty()) return no(why, "nothing is accumulated");
        return out;
    }

    private boolean collectTargets(Block block) {
        if (block == null || block.statements == null) return true;
        for (Stmt s : block.statements) {
            if (s instanceof StmtIf) {
                if (!collectTargets(((StmtIf) s).thenBlock) || !collectTargets(((StmtIf) s).elseBlock)) return false;
            } else if (s instanceof Assign && ((Assign) s).left instanceof Identifier) {
                String name = ((Identifier) ((Assign) s).left).name;
                if (!targets.contains(name)) targets.add(name);
            } else {
                return false;
            }
        }
        return true;
    }

    private boolean walk(Block block, List<Integer> path, Set<String> changing) {
        if (block == null || block.statements == null) return true;
        for (Stmt s : block.statements) {
            if (s instanceof StmtIf) {
                StmtIf ifs = (StmtIf) s;
                int test = addTest(ifs.condition, changing);
                if (test < 0) return false;
                path.add(Integer.valueOf(test + 1));
                if (!walk(ifs.thenBlock, path, changing)) return false;
                path.set(path.size() - 1, Integer.valueOf(-(test + 1)));
                if (!walk(ifs.elseBlock, path, changing)) return false;
                path.remove(path.size() - 1);
            } else if (!addLeaf((Assign) s, path, changing)) {
                return false;
            }
        }
        return true;
    }

    /** Checks one accumulation exactly as an unconditional polynomial sum. */
    private boolean addLeaf(Assign assign, List<Integer> path, Set<String> changing) {
        scratch.body.statements.clear();
        scratch.body.statements.add(assign);
        String[] why = new String[1];
        PolynomialSumPattern p = PolynomialSumPattern.extract(scratch, why);
        if (p == null) {
            failure = "a statement is not a polynomial accumulation: " + why[0];
            return false;
        }
        for (String other : targets) {
            if (PolynomialSumPattern.degreeOf(p.term, iterator, other) < 0) {
                failure = "a term reads the accumulator `" + other + "`";
                return false;
            }
        }
        int[] steps = new int[path.size()];
        for (int k = 0; k < steps.length; k++) steps[k] = path.get(k).intValue();
        plan.leaves.add(new SplitPlan.Leaf(targets.indexOf(p.target), p.degree, steps));
        terms.add(p.term);
        if (terms.size() > MAX_LEAVES) {
            failure = "more than " + MAX_LEAVES + " accumulations in one body";
            return false;
        }
        return true;
    }

    /** Index of the new test, or -1 (with failure set). */
    private int addTest(Expr condition, Set<String> changing) {
        String op = null;
        Expr left = null;
        Expr right = null;
        if (condition instanceof BinaryOp) {
            op = ((BinaryOp) condition).op;
            left = ((BinaryOp) condition).left;
            right = ((BinaryOp) condition).right;
        } else if (condition instanceof ChainedComparison
                && ((ChainedComparison) condition).operators.size() == 1) {
            op = ((ChainedComparison) condition).operators.get(0);
            left = ((ChainedComparison) condition).expressions.get(0);
            right = ((ChainedComparison) condition).expressions.get(1);
        }
        failure = "a condition is not `i % m == r` or a comparison of `i` with a fixed value";
        if (op == null || !(op.equals("==") || op.equals("!=") || op.equals("<") || op.equals("<=")
                || op.equals(">") || op.equals(">="))) {
            return -1;
        }
        if (left instanceof BinaryOp && "%".equals(((BinaryOp) left).op)) {
            BinaryOp mod = (BinaryOp) left;
            if (!(op.equals("==") || op.equals("!=")) || !isIterator(mod.left) || !isIntLiteral(mod.right)
                    || !isIntLiteral(right)) {
                return -1;
            }
            long m = intValue(mod.right);
            long rem = intValue(right);
            if (m <= 0 || rem < 0 || rem >= m) return -1;
            plan.tests.add(new SplitPlan.Test(op.equals("==") ? "%" : "!%", m, rem, -1));
            return plan.tests.size() - 1;
        }
        if (!isIterator(left)) {
            if (!isIterator(right)) return -1;
            Expr swap = left;
            left = right;
            right = swap;
            if (op.startsWith("<")) op = ">" + op.substring(1);
            else if (op.startsWith(">")) op = "<" + op.substring(1);
        }
        if (!PolynomialSumPattern.isInvariant(right, changing)) return -1;
        plan.tests.add(new SplitPlan.Test(op, 0, 0, constants.size()));
        constants.add(right);
        return plan.tests.size() - 1;
    }

    private boolean isIterator(Expr e) {
        return e instanceof Identifier && ((Identifier) e).name.equals(iterator);
    }

    private static boolean isIntLiteral(Expr e) {
        return e instanceof Literal && ((Literal) e).kind == Literal.Kind.INT;
    }

    private static long intValue(Expr e) {
        return ((cod.value.Numeric) ((Literal) e).value).longValue();
    }

    private static SplitSumPattern no(String[] why, String reason) {
        if (why != null && why.length > 0) why[0] = reason;
        return null;
    }
}
