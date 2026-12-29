// SplitPlan.java - what a split sum must add: conditions on the iterator and the terms behind them.
package cod.vm.formula;

import java.util.ArrayList;
import java.util.List;

/**
 * Shared by the AST reducer and the compiled FSPLIT instruction. encode/decode keep the plan inside the
 * compiled term lambda's name, so it travels with the artifact.
 */
public final class SplitPlan {

    /** `i % modulus == residue` (op "%", or "!%" for `!=`), or `i op constant[index]` with op one of == != < <= > >=. */
    public static final class Test {
        public final String op;
        public final long modulus;
        public final long residue;
        public final int constant;

        public Test(String op, long modulus, long residue, int constant) {
            this.op = op;
            this.modulus = modulus;
            this.residue = residue;
            this.constant = constant;
        }
    }

    /** One addend. path holds (test index + 1), negated when the test must be false. */
    public static final class Leaf {
        public final int target;
        public final int degree;
        public final int[] path;

        public Leaf(int target, int degree, int[] path) {
            this.target = target;
            this.degree = degree;
            this.path = path;
        }
    }

    public final List<Test> tests = new ArrayList<Test>();
    public final List<Leaf> leaves = new ArrayList<Leaf>();

    public String encode() {
        StringBuilder b = new StringBuilder("#");
        for (Test t : tests) {
            b.append(t.op).append(',').append(t.modulus).append(',').append(t.residue).append(',')
                    .append(t.constant).append(';');
        }
        b.append('#');
        for (Leaf l : leaves) {
            b.append(l.target).append(',').append(l.degree);
            for (int p : l.path) b.append(',').append(p);
            b.append(';');
        }
        return b.toString();
    }

    public static SplitPlan decode(String name) {
        String[] parts = name.split("#", -1);
        SplitPlan plan = new SplitPlan();
        for (String t : parts[1].split(";")) {
            if (t.length() == 0) continue;
            String[] f = t.split(",");
            plan.tests.add(new Test(f[0], Long.parseLong(f[1]), Long.parseLong(f[2]), Integer.parseInt(f[3])));
        }
        for (String l : parts[2].split(";")) {
            if (l.length() == 0) continue;
            String[] f = l.split(",");
            int[] path = new int[f.length - 2];
            for (int k = 0; k < path.length; k++) path[k] = Integer.parseInt(f[k + 2]);
            plan.leaves.add(new Leaf(Integer.parseInt(f[0]), Integer.parseInt(f[1]), path));
        }
        return plan;
    }
}
