// ArrayLoopGuard.java - decides whether an array loop may be replaced by lazy element formulas.
package cod.pattern;

import cod.compiler.ast.node.*;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * A lazy formula computes element i on demand, from the finished values of whatever it reads. That
 * equals the loop only when every read of a written array is this element or an earlier iteration.
 */
public final class ArrayLoopGuard {

    /** Keep the loop. */
    public static final int REJECT = 0;
    /** Same result whichever direction the loop runs. */
    public static final int ANY_DIRECTION = 1;
    /** Reads `a[i - k]`, so only an ascending run matches. */
    public static final int ASCENDING = 2;

    /** Bit set on a formula instruction when the same loop attaches further formulas after it. */
    public static final int MORE_FOLLOW = 4;

    private final String iterator;
    private final List<String> targets = new ArrayList<String>();
    private final Set<String> locals = new LinkedHashSet<String>();
    private boolean backward;
    private Set<String> found;

    private ArrayLoopGuard(String iterator) {
        this.iterator = iterator;
    }

    public static int check(For node) {
        if (node == null || node.step != null || node.iterator == null
                || node.body == null || node.body.statements == null) {
            return REJECT;
        }
        ArrayLoopGuard g = new ArrayLoopGuard(node.iterator);
        List<Stmt> body = node.body.statements;
        g.collect(body);
        // Loops that write no array (sums and the like) are not this guard's business.
        if (g.targets.isEmpty()) return ANY_DIRECTION;
        boolean ok = body.size() == 1 && body.get(0) instanceof StmtIf
                ? g.branch((StmtIf) body.get(0))
                : g.assignments(body, false);
        if (!ok) return REJECT;
        return g.backward ? ASCENDING : ANY_DIRECTION;
    }

    /**
     * What a formula built from these statements reads, as "name@d" entries joined by ';'. d is how far
     * the affected element lies above the one written (`a[i - 2]` gives 2); `*` means any element.
     */
    public static String readsOf(List<Stmt> statements, String iterator) {
        ArrayLoopGuard g = new ArrayLoopGuard(iterator);
        g.found = new LinkedHashSet<String>();
        g.scan(statements);
        StringBuilder out = new StringBuilder();
        for (String entry : g.found) {
            if (out.length() > 0) out.append(';');
            out.append(entry);
        }
        return out.toString();
    }

    private void scan(List<Stmt> statements) {
        for (Stmt s : statements) {
            if (s instanceof DeclStmt) {
                reads(((DeclStmt) s).declaration.value, 0);
            } else if (s instanceof Assign) {
                reads(((Assign) s).right, 0);
            } else if (s instanceof StmtIf) {
                StmtIf i = (StmtIf) s;
                reads(i.condition, 0);
                if (i.thenBlock != null) scan(i.thenBlock.statements);
                if (i.elseBlock != null) scan(i.elseBlock.statements);
            }
        }
    }

    private String delta(Expr index) {
        if (isIterator(index)) return "0";
        if (index instanceof BinaryOp) {
            BinaryOp b = (BinaryOp) index;
            if (isIterator(b.left) && b.right instanceof Literal && ((Literal) b.right).kind == Literal.Kind.INT) {
                String k = String.valueOf(((Literal) b.right).value);
                if ("-".equals(b.op)) return k;
                if ("+".equals(b.op)) return "-" + k;
            }
        }
        return "*";
    }

    /** Whether the body assigns any array element. */
    public static boolean writesArray(For node) {
        ArrayLoopGuard g = new ArrayLoopGuard(node.iterator);
        g.collect(node.body.statements);
        return !g.targets.isEmpty();
    }

    private void collect(List<Stmt> statements) {
        for (Stmt s : statements) {
            if (s instanceof Assign && ((Assign) s).left instanceof IndexAccess) {
                Expr array = ((IndexAccess) ((Assign) s).left).array;
                if (array instanceof Identifier && !targets.contains(((Identifier) array).name)) {
                    targets.add(((Identifier) array).name);
                }
            } else if (s instanceof StmtIf) {
                StmtIf i = (StmtIf) s;
                if (i.thenBlock != null) collect(i.thenBlock.statements);
                if (i.elseBlock != null) collect(i.elseBlock.statements);
            }
        }
    }

    private boolean branch(StmtIf i) {
        if (!reads(i.condition, 0)) return false;
        return (i.thenBlock == null || nested(i.thenBlock.statements))
                && (i.elseBlock == null || nested(i.elseBlock.statements));
    }

    private boolean nested(List<Stmt> statements) {
        if (statements.size() == 1 && statements.get(0) instanceof StmtIf) {
            return branch((StmtIf) statements.get(0));
        }
        return assignments(statements, true);
    }

    /** Temporaries and `a[i] = ...` writes, in order. */
    private boolean assignments(List<Stmt> statements, boolean inBranch) {
        Set<String> written = new LinkedHashSet<String>();
        for (Stmt s : statements) {
            if (s instanceof DeclStmt) {
                if (!reads(((DeclStmt) s).declaration.value, 0)) return false;
                locals.add(((DeclStmt) s).declaration.name);
                continue;
            }
            if (!(s instanceof Assign)) return false;
            Assign a = (Assign) s;
            if (a.isMulti) return false;
            if (a.left instanceof IndexAccess) {
                IndexAccess left = (IndexAccess) a.left;
                if (!(left.array instanceof Identifier) || !isIterator(left.singleIndex())) return false;
                // A formula keeps one value per element, so a second write in one iteration would be lost.
                if (!written.add(((Identifier) left.array).name)) return false;
                if (!reads(a.right, inBranch ? 0 : targets.indexOf(((Identifier) left.array).name))) return false;
            } else if (!(a.left instanceof Identifier) || !locals.contains(((Identifier) a.left).name)
                    || !reads(a.right, 0)) {
                // A formula never runs an update of an outer variable, so such a loop must run.
                return false;
            }
        }
        return true;
    }

    private boolean isIterator(Expr e) {
        return e instanceof Identifier && iterator.equals(((Identifier) e).name);
    }

    private boolean isTarget(Expr e) {
        return e instanceof Identifier && targets.contains(((Identifier) e).name);
    }

    /** `x[i]` is readable only for arrays before position current: reading itself would recurse. */
    private boolean reads(Expr e, int current) {
        if (e == null || e instanceof Literal) return true;
        if (e instanceof Identifier) {
            if (found != null && !isIterator(e)) found.add(((Identifier) e).name + "@*");
            return !isTarget(e);
        }
        if (e instanceof IndexAccess) {
            IndexAccess x = (IndexAccess) e;
            Expr index = x.singleIndex();
            if (found != null) {
                if (x.array instanceof Identifier) {
                    found.add(((Identifier) x.array).name + "@" + delta(index));
                } else {
                    reads(x.array, current);
                }
                for (Expr each : x.indices) reads(each, current);
                return true;
            }
            if (!isTarget(x.array)) {
                if (!reads(x.array, current)) return false;
                for (Expr each : x.indices) {
                    if (!reads(each, current)) return false;
                }
                return true;
            }
            if (isIterator(index)) return targets.indexOf(((Identifier) x.array).name) < current;
            if (index instanceof BinaryOp) {
                BinaryOp b = (BinaryOp) index;
                if ("-".equals(b.op) && isIterator(b.left) && b.right instanceof Literal
                        && ((Literal) b.right).kind == Literal.Kind.INT) {
                    backward = true;
                    return true;
                }
            }
            return false;
        }
        if (e instanceof BinaryOp) {
            return reads(((BinaryOp) e).left, current) && reads(((BinaryOp) e).right, current);
        }
        if (e instanceof Unary) return reads(((Unary) e).operand, current);
        if (e instanceof TypeCast) return reads(((TypeCast) e).expression, current);
        if (e instanceof PropertyAccess) {
            PropertyAccess p = (PropertyAccess) e;
            return isTarget(p.left) || reads(p.left, current);
        }
        if (e instanceof MethodCall) return all(((MethodCall) e).exprArgs, current)
                && reads(((MethodCall) e).target, current);
        if (e instanceof Tuple) return all(((Tuple) e).elements, current);
        if (e instanceof BooleanChain) return all(((BooleanChain) e).expressions, current);
        if (e instanceof ChainedComparison) return all(((ChainedComparison) e).expressions, current);
        if (e instanceof ExprIf) {
            ExprIf x = (ExprIf) e;
            return reads(x.condition, current) && reads(x.thenExpr, current) && reads(x.elseExpr, current);
        }
        // Anything else is only safe when it cannot be looking at a written array.
        return false;
    }

    private boolean all(List<Expr> list, int current) {
        if (list == null) return true;
        for (Expr e : list) {
            if (!reads(e, current)) return false;
        }
        return true;
    }
}
