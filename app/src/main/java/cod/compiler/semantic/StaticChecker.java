// StaticChecker.java
package cod.compiler.semantic;

import cod.compiler.ast.node.*;
import cod.debug.DebugSystem;
import cod.error.ErrorLogger;
import cod.error.ParseError;
import cod.source.SourceSpan;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Static pass that runs after parsing and before execution, in both modes.
 * Design: docs/static-types.md.
 *
 * Gradual: it rejects a program only when the error can be proven from the text. An expression
 * whose type is not known has type {@code null} ("unknown"), and unknown is accepted everywhere.
 *
 * Rules (error codes in ErrorLogger):
 *   N001  a value is stored in a variable whose declared type cannot hold it
 *   N002  a name whose type includes none is used in arithmetic, ordering or concatenation
 *   N004  the else branch of `x is none` where x can only be none
 *   N005  assignment to x inside the then-branch of `x is none`
 *   N006  assignment to a local declared with `fin`
 *   N007  a `type` alias declared with `let` (aliases are constants)
 *   N008  a local value used as the type of a declaration
 *   N009  a leveled self-call (`^~0(...)`) outside a lambda body
 *   N010  `break name` where no enclosing loop has the variable `name`
 *
 * Narrowing: `if x is none` narrows plain local identifiers (parameters and let/fin locals) only.
 * Fields and other expressions are not narrowed. `any[...]` and `all[...]` conditions do not
 * narrow (docs/static-types.md, question 3, option A).
 *
 * Java 7 source level: no lambdas, streams or default methods.
 */
public final class StaticChecker {

    private static final String NONE = "none";

    /** Iterators of the loops around the statement being checked, innermost last (for `break name`). */
    private final List<String> loopIters = new ArrayList<String>();

    private static final Set<String> INT_SIZED = setOf("i8", "i16", "i32", "i64", "u8", "u16", "u32", "u64");
    private static final Set<String> FLOAT_SIZED = setOf("f32", "f64");

    /** A tracked name. {@code declared} is null when the type was inferred. */
    private static final class Var {
        Set<String> declared;
        Set<String> current;
        boolean field;
        boolean immutable;
        boolean typeAlias;

        Var(Set<String> declared, Set<String> current, boolean field) {
            this.declared = declared;
            this.current = current;
            this.field = field;
        }

        Var copy() {
            Var c = new Var(declared, current, field);
            c.immutable = immutable;
            c.typeAlias = typeAlias;
            return c;
        }
    }

    private Map<String, Var> vars = new HashMap<String, Var>();
    private Map<String, Var> fields = new HashMap<String, Var>();
    private final Set<String> noneBranch = new HashSet<String>();
    private Type currentType;
    private int line = 1;
    private int column = 1;

    private StaticChecker() {}

    /** Checks the program's own types. Throws ParseError (N-code) for the first proven error. */
    public static void check(Program program) {
        if (program == null || program.unit == null) return;
        try {
            new StaticChecker().checkUnit(program.unit);
        } catch (ParseError e) {
            throw e;
        } catch (RuntimeException e) {
            // The checker is best effort: a bug here must never stop a valid program.
            DebugSystem.error("STATICCHECK", "Static checker failed, skipping: " + e);
        }
    }

    // ======================================================================
    // Structure
    // ======================================================================

    private void checkUnit(Unit unit) {
        for (Type type : unit.types) {
            checkType(type);
        }
        if (unit.statements != null && !unit.statements.isEmpty()) {
            currentType = null;
            resetScope();
            statements(unit.statements);
        }
    }

    private void checkType(Type type) {
        currentType = type;
        fields = new HashMap<String, Var>();
        resetScope();

        for (Decl f : type.fields) {
            Set<String> declared = declaredOf(f);
            fields.put(f.name, new Var(declared, declared, true));
        }
        for (Decl f : type.fields) {
            noteSpan(f);
            if (f.value != null) {
                Set<String> vt = eval(f.value);
                Set<String> declared = declaredOf(f);
                if (declared != null && !compatible(vt, declared)) {
                    throw mismatch(f.name, declared, vt, f.value);
                }
            }
        }

        if (type.statements != null) {
            resetScope();
            statements(type.statements);
        }

        for (Method m : type.methods) {
            if (m.isNative || m.body == null) continue;
            noteSpan(m);
            resetScope();
            for (Decl p : m.parameters) {
                defineParam(p);
            }
            statements(m.body);
        }

        List<Constructor> ctors = new ArrayList<Constructor>();
        if (type.constructor != null) ctors.add(type.constructor);
        for (Constructor c : type.constructors) {
            boolean seen = false;
            for (Constructor k : ctors) {
                if (k == c) seen = true;
            }
            if (!seen) ctors.add(c);
        }
        for (Constructor c : ctors) {
            noteSpan(c);
            resetScope();
            for (Decl p : c.parameters) {
                defineParam(p);
            }
            statements(c.body);
        }
    }

    private void resetScope() {
        vars = new HashMap<String, Var>();
        noneBranch.clear();
    }

    private void defineParam(Decl p) {
        Set<String> declared = declaredOf(p);
        vars.put(p.name, new Var(declared, declared, false));
    }

    private Set<String> declaredOf(Decl d) {
        if (d.type == null || d.typeInferred) return null;
        return atoms(d.type);
    }

    // ======================================================================
    // Statements
    // ======================================================================

    private void statements(List<Stmt> list) {
        if (list == null) return;
        for (Stmt s : list) {
            statement(s);
        }
    }

    private void statement(Stmt s) {
        if (s == null) return;
        noteSpan(s);

        if (s instanceof DeclStmt) {
            declare(((DeclStmt) s).declaration);
        } else if (s instanceof Assign) {
            assignStatement((Assign) s);
        } else if (s instanceof ExprStmt) {
            eval(((ExprStmt) s).expr);
        } else if (s instanceof StmtIf) {
            ifStatement((StmtIf) s);
        } else if (s instanceof For) {
            forStatement((For) s);
        } else if (s instanceof Block) {
            statements(((Block) s).statements);
        } else if (s instanceof SlotAssignment) {
            SlotAssignment sa = (SlotAssignment) s;
            if (sa.values != null) {
                for (Expr e : sa.values) eval(e);
            }
        } else if (s instanceof SlotAccess) {
            SlotAccess sa = (SlotAccess) s;
            if (sa.methodCall != null) eval(sa.methodCall);
        }
        else if (s instanceof Break) {
            String target = ((Break) s).target;
            if (target != null && !loopIters.contains(target)) {
                throw ErrorLogger.breakTargetNotEnclosing(target, line, column);
            }
        }
        // Skip, SlotDeclaration and unknown statements need no checking.
    }

    private void declare(Decl d) {
        noteSpan(d);
        if (d.isTupleDestructuring || d.tupleElements != null) {
            if (d.value != null) eval(d.value);
            if (d.tupleElements != null) {
                for (String n : d.tupleElements) defineUnknown(n);
            }
            return;
        }
        if ("type".equals(d.type) && !d.typeInferred && !d.immutable) {
            throw ErrorLogger.aliasNotConstant(d.name, line, column);
        }
        if (d.type != null && !d.typeInferred && d.type.matches("[A-Za-z_][A-Za-z0-9_]*")) {
            Var tv = vars.get(d.type);
            if (tv != null && !tv.typeAlias) {
                throw ErrorLogger.valueUsedAsType(d.type, d.name, line, column);
            }
        }
        declareName(d.name, declaredOf(d), d.value);
        if ("type".equals(d.type)) {
            Var av = vars.get(d.name);
            if (av != null) av.typeAlias = true;
        }
        if (d.immutable) {
            Var v = vars.get(d.name);
            if (v != null) v.immutable = true;
        }
    }

    private void declareName(String name, Set<String> declared, Expr value) {
        Set<String> vt = value != null ? eval(value) : null;
        if (declared != null && value != null && !compatible(vt, declared)) {
            throw mismatch(name, declared, vt, value);
        }
        Set<String> current;
        if (declared != null) {
            current = (vt != null) ? vt : declared;
        } else {
            current = vt;
        }
        noneBranch.remove(name);
        vars.put(name, new Var(declared, current, false));
    }

    private void defineUnknown(String name) {
        if (name == null) return;
        noneBranch.remove(name);
        vars.put(name, new Var(null, null, false));
    }

    private void assignStatement(Assign a) {
        if (a.isMulti) {
            List<Expr> lefts = a.leftExprs;
            List<Expr> rights = a.rightExprs;
            boolean pairwise = lefts.size() == rights.size();
            if (a.isDeclaration) {
                if (pairwise) {
                    for (int i = 0; i < lefts.size(); i++) {
                        String typeStr = (a.explicitTypes != null && i < a.explicitTypes.size())
                                ? a.explicitTypes.get(i) : null;
                        declareTarget(lefts.get(i), typeStr, rights.get(i));
                    }
                } else {
                    for (Expr r : rights) eval(r);
                    for (Expr l : lefts) {
                        if (l instanceof Identifier) defineUnknown(((Identifier) l).name);
                    }
                }
            } else if (pairwise) {
                // Evaluate all values first: `a, b = b, a` reads the old values.
                List<Set<String>> types = new ArrayList<Set<String>>();
                for (Expr r : rights) types.add(eval(r));
                for (int i = 0; i < lefts.size(); i++) {
                    storeTarget(lefts.get(i), rights.get(i), types.get(i));
                }
            } else {
                for (Expr r : rights) eval(r);
                for (Expr l : lefts) {
                    if (l instanceof Identifier) forgetNarrowing(((Identifier) l).name);
                    else eval(l);
                }
            }
            return;
        }

        if (a.isDeclaration) {
            String typeStr = (a.explicitTypes != null && !a.explicitTypes.isEmpty())
                    ? a.explicitTypes.get(0) : null;
            declareTarget(a.left, typeStr, a.right);
        } else {
            Set<String> rt = eval(a.right);
            storeTarget(a.left, a.right, rt);
        }
    }

    private void declareTarget(Expr target, String typeStr, Expr value) {
        if (target instanceof Identifier) {
            declareName(((Identifier) target).name, typeStr != null ? atoms(typeStr) : null, value);
        } else {
            if (value != null) eval(value);
        }
    }

    /** `target = value` where the value's type is already computed. */
    private void storeTarget(Expr target, Expr value, Set<String> vt) {
        if (target instanceof Identifier) {
            store(((Identifier) target).name, value, vt);
        } else if (target != null) {
            eval(target);
        }
    }

    private void store(String name, Expr value, Set<String> vt) {
        Var v = vars.get(name);
        if (v == null) {
            Var f = fields.get(name);
            if (f != null && f.declared != null && !compatible(vt, f.declared)) {
                throw mismatch(name, f.declared, vt, value);
            }
            return;
        }
        if (v.immutable) {
            throw ErrorLogger.reassignImmutable(name, line, column);
        }
        if (noneBranch.contains(name)) {
            throw ErrorLogger.assignToNone(name, line, column);
        }
        if (v.declared != null && !compatible(vt, v.declared)) {
            throw mismatch(name, v.declared, vt, value);
        }
        if (v.declared != null) {
            v.current = (vt != null) ? vt : v.declared;
        } else {
            v.current = vt;
        }
    }

    private void forgetNarrowing(String name) {
        Var v = vars.get(name);
        if (v != null) v.current = v.declared;
    }

    private void ifStatement(StmtIf s) {
        eval(s.condition);
        String narrowed = narrowedName(s.condition);

        Map<String, Var> pre = snapshot();

        // then-branch
        boolean wasNone = narrowed != null && noneBranch.contains(narrowed);
        if (narrowed != null) {
            vars.get(narrowed).current = setOf(NONE);
            noneBranch.add(narrowed);
        }
        statement(s.thenBlock);
        Map<String, Var> thenEnd = snapshot();
        boolean thenTerm = terminates(s.thenBlock);
        if (narrowed != null && !wasNone) noneBranch.remove(narrowed);
        restore(pre);

        // else-branch (an absent else is the same state without statements)
        boolean hasElse = s.elseBlock != null && s.elseBlock.statements != null
                && !s.elseBlock.statements.isEmpty();
        if (narrowed != null) {
            Var v = vars.get(narrowed);
            Set<String> rest = without(v.current, NONE);
            if (rest != null && rest.isEmpty()) {
                if (hasElse) {
                    noteSpan(s.elseBlock);
                    throw ErrorLogger.unreachableElse(narrowed, line, column);
                }
                rest = null;
            }
            v.current = rest;
        }
        if (hasElse) statement(s.elseBlock);
        Map<String, Var> elseEnd = snapshot();
        boolean elseTerm = hasElse && terminates(s.elseBlock);

        restore(merge(pre, thenEnd, thenTerm, elseEnd, elseTerm));
    }

    private void forStatement(For f) {
        if (f.range != null) eval(f.range);
        if (f.arraySource != null) eval(f.arraySource);
        if (f.step != null) eval(f.step);

        // The body may run many times and assign to outer names: forget what is known about them.
        Set<String> assigned = new HashSet<String>();
        collectAssigned(f.body, assigned);
        for (For nested : f.nestedLoops) collectAssigned(nested.body, assigned);
        for (String name : assigned) {
            Var v = vars.get(name);
            if (v != null && !v.field) v.current = v.declared;
        }
        Map<String, Var> afterWiden = snapshot();

        defineUnknown(f.iterator);
        loopIters.add(f.iterator);
        try {
            statement(f.body);
            for (For nested : f.nestedLoops) {
                defineUnknown(nested.iterator);
                loopIters.add(nested.iterator);
                try {
                    statement(nested.body);
                } finally {
                    loopIters.remove(loopIters.size() - 1);
                }
            }
        } finally {
            loopIters.remove(loopIters.size() - 1);
        }

        // The loop may run zero times, so only the widened state holds afterwards.
        restore(afterWiden);
    }

    private void collectAssigned(Stmt s, Set<String> out) {
        if (s == null) return;
        if (s instanceof Block) {
            for (Stmt c : ((Block) s).statements) collectAssigned(c, out);
        } else if (s instanceof StmtIf) {
            StmtIf i = (StmtIf) s;
            collectAssigned(i.thenBlock, out);
            collectAssigned(i.elseBlock, out);
        } else if (s instanceof For) {
            For f = (For) s;
            collectAssigned(f.body, out);
            for (For n : f.nestedLoops) collectAssigned(n.body, out);
        } else if (s instanceof Assign) {
            Assign a = (Assign) s;
            if (a.isMulti) {
                for (Expr l : a.leftExprs) addIdentifier(l, out);
            } else {
                addIdentifier(a.left, out);
            }
        } else if (s instanceof ExprStmt) {
            Expr e = ((ExprStmt) s).expr;
            if (e instanceof BinaryOp && isAssignOp(((BinaryOp) e).op)) {
                addIdentifier(((BinaryOp) e).left, out);
            }
        } else if (s instanceof DeclStmt) {
            out.add(((DeclStmt) s).declaration.name);
        }
    }

    private void addIdentifier(Expr e, Set<String> out) {
        if (e instanceof Identifier) out.add(((Identifier) e).name);
    }

    /** True when control cannot flow out of the end of the block (return, break, skip). */
    private boolean terminates(Stmt s) {
        if (s == null) return false;
        if (s instanceof SlotAssignment || s instanceof Break || s instanceof Skip) return true;
        if (s instanceof Block) {
            for (Stmt c : ((Block) s).statements) {
                if (terminates(c)) return true;
            }
            return false;
        }
        if (s instanceof StmtIf) {
            StmtIf i = (StmtIf) s;
            boolean hasElse = i.elseBlock != null && i.elseBlock.statements != null
                    && !i.elseBlock.statements.isEmpty();
            return hasElse && terminates(i.thenBlock) && terminates(i.elseBlock);
        }
        return false;
    }

    // ======================================================================
    // Flow state
    // ======================================================================

    private Map<String, Var> snapshot() {
        Map<String, Var> copy = new HashMap<String, Var>();
        for (Map.Entry<String, Var> e : vars.entrySet()) {
            copy.put(e.getKey(), e.getValue().copy());
        }
        return copy;
    }

    private void restore(Map<String, Var> state) {
        vars = state;
    }

    private Map<String, Var> merge(Map<String, Var> pre, Map<String, Var> a, boolean aTerm,
                                   Map<String, Var> b, boolean bTerm) {
        if (aTerm && bTerm) return b;
        if (aTerm) return b;
        if (bTerm) return a;
        Map<String, Var> out = new HashMap<String, Var>();
        for (Map.Entry<String, Var> e : pre.entrySet()) {
            Var va = a.get(e.getKey());
            Var vb = b.get(e.getKey());
            Var v = e.getValue().copy();
            if (va != null && vb != null) {
                v.current = join(va.current, vb.current);
            }
            out.put(e.getKey(), v);
        }
        return out;
    }

    private Set<String> join(Set<String> x, Set<String> y) {
        if (x == null || y == null) return null;
        Set<String> out = new LinkedHashSet<String>(x);
        out.addAll(y);
        return out;
    }

    private Set<String> without(Set<String> t, String atom) {
        if (t == null) return null;
        Set<String> out = new LinkedHashSet<String>();
        for (String a : t) {
            if (!a.equals(atom)) out.add(a);
        }
        return out;
    }

    /** The local this condition narrows (`x is none` on a plain local), or null. */
    private String narrowedName(Expr cond) {
        if (!(cond instanceof BinaryOp)) return null;
        BinaryOp b = (BinaryOp) cond;
        if (!"is".equals(b.op)) return null;
        if (!(b.left instanceof Identifier)) return null;
        if (!(b.right instanceof Literal) || ((Literal) b.right).kind != Literal.Kind.NONE) return null;
        String name = ((Identifier) b.left).name;
        Var v = vars.get(name);
        if (v == null || v.field || v.current == null) return null;
        return name;
    }

    // ======================================================================
    // Expressions: each returns the type (a set of atoms) or null when unknown
    // ======================================================================

    private Set<String> eval(Expr e) {
        if (e == null) return null;
        noteSpan(e);

        if (e instanceof Literal) {
            return literalType((Literal) e);
        }
        if (e instanceof Identifier) {
            String name = ((Identifier) e).name;
            Var v = vars.get(name);
            if (v == null) v = fields.get(name);
            return v != null ? v.current : null;
        }
        if (e instanceof BinaryOp) {
            return binary((BinaryOp) e);
        }
        if (e instanceof Unary) {
            Unary u = (Unary) e;
            Set<String> t = eval(u.operand);
            if ("!".equals(u.op)) return setOf("bool");
            requireNotNone(u.operand, t);
            return singleNumeric(t);
        }
        if (e instanceof ExprIf) {
            return exprIf((ExprIf) e);
        }
        if (e instanceof BooleanChain) {
            for (Expr x : ((BooleanChain) e).expressions) eval(x);
            return setOf("bool");
        }
        if (e instanceof ChainedComparison) {
            ChainedComparison c = (ChainedComparison) e;
            List<Set<String>> types = new ArrayList<Set<String>>();
            for (Expr x : c.expressions) types.add(eval(x));
            boolean ordering = false;
            for (String op : c.operators) {
                if (isOrdering(op)) ordering = true;
            }
            if (ordering) {
                for (int i = 0; i < c.expressions.size(); i++) {
                    requireNotNone(c.expressions.get(i), types.get(i));
                }
            }
            return setOf("bool");
        }
        if (e instanceof MethodCall) {
            return methodCall((MethodCall) e);
        }
        if (e instanceof ConstructorCall) {
            for (Expr x : ((ConstructorCall) e).arguments) eval(x);
            return null;
        }
        if (e instanceof Array) {
            for (Expr x : ((Array) e).elements) eval(x);
            return null;
        }
        if (e instanceof Tuple) {
            for (Expr x : ((Tuple) e).elements) eval(x);
            return null;
        }
        if (e instanceof IndexAccess) {
            eval(((IndexAccess) e).array);
            for (Expr index : ((IndexAccess) e).indices) eval(index);
            return null;
        }
        if (e instanceof RangeLiteral) {
            RangeLiteral r = (RangeLiteral) e;
            eval(r.start);
            eval(r.end);
            eval(r.step);
            return null;
        }
        if (e instanceof RangeIndex) {
            RangeIndex r = (RangeIndex) e;
            eval(r.start);
            eval(r.end);
            eval(r.step);
            return null;
        }
        if (e instanceof PropertyAccess) {
            eval(((PropertyAccess) e).left);
            return null;
        }
        if (e instanceof TypeCast) {
            TypeCast c = (TypeCast) e;
            eval(c.expression);
            Set<String> t = c.targetType != null ? atoms(c.targetType) : null;
            if (t != null) {
                for (String a : t) {
                    if (!isPrimitive(a)) return null;
                }
            }
            return t;
        }
        // Lambda bodies are not checked: they run later, when narrowing may no longer hold.
        // This, Super, TypeConstraint and anything else: unknown.
        return null;
    }

    private Set<String> literalType(Literal l) {
        switch (l.kind) {
            case INT: return setOf("int");
            case FLOAT: return setOf("float");
            case BOOL: return setOf("bool");
            case TEXT: return setOf("text");
            case NONE: return setOf(NONE);
            default: return null;
        }
    }

    private Set<String> binary(BinaryOp b) {
        String op = b.op;

        if ("is".equals(op)) {
            eval(b.left); // the right side is a type, not a value
            return setOf("bool");
        }
        if ("=".equals(op)) {
            Set<String> rt = eval(b.right);
            storeTarget(b.left, b.right, rt);
            return rt;
        }

        Set<String> lt = eval(b.left);
        Set<String> rt = eval(b.right);

        if (isCompoundAssign(op)) {
            if (!"+=".equals(op) || !isText(lt)) {
                requireNotNone(b.left, lt);
                requireNotNone(b.right, rt);
            } else {
                requireNotNone(b.right, rt);
            }
            if (b.left instanceof Identifier) {
                Var v = vars.get(((Identifier) b.left).name);
                if (v != null && !v.field) v.current = v.declared != null ? without(v.declared, NONE) : null;
            }
            return null;
        }
        if (isOrdering(op)) {
            requireNotNone(b.left, lt);
            requireNotNone(b.right, rt);
            return setOf("bool");
        }
        if ("==".equals(op) || "!=".equals(op)) {
            return setOf("bool");
        }
        if ("+".equals(op) || "-".equals(op) || "*".equals(op) || "/".equals(op) || "%".equals(op)) {
            requireNotNone(b.left, lt);
            requireNotNone(b.right, rt);
            if ("+".equals(op) && (isText(lt) || isText(rt))) {
                return setOf("text");
            }
            return arithmeticResult(op, lt, rt);
        }
        return null;
    }

    private Set<String> exprIf(ExprIf e) {
        eval(e.condition);
        String narrowed = narrowedName(e.condition);
        Map<String, Var> pre = snapshot();

        boolean wasNone = narrowed != null && noneBranch.contains(narrowed);
        if (narrowed != null) {
            vars.get(narrowed).current = setOf(NONE);
            noneBranch.add(narrowed);
        }
        Set<String> tt = eval(e.thenExpr);
        if (narrowed != null && !wasNone) noneBranch.remove(narrowed);
        restore(pre);

        if (narrowed != null) {
            Var v = vars.get(narrowed);
            Set<String> rest = without(v.current, NONE);
            if (rest != null && rest.isEmpty()) rest = null;
            v.current = rest;
        }
        Set<String> et = eval(e.elseExpr);
        restore(pre);
        return join(tt, et);
    }

    private Set<String> methodCall(MethodCall c) {
        if (c.isSelfCall && (c.selfCallLevel != null || c.selfCallLevelConstantName != null)) {
            throw ErrorLogger.selfCallLevelOutsideLambda(c.selfCallLevel != null
                    ? String.valueOf(c.selfCallLevel) : c.selfCallLevelConstantName, line, column);
        }
        if (c.target != null) eval(c.target);
        for (Expr a : c.exprArgs) eval(a);

        if (c.target != null || c.isSelfCall || c.isSuperCall || c.name == null) return null;
        if (vars.containsKey(c.name) || currentType == null) return null;

        Method only = null;
        for (Method m : currentType.methods) {
            if (c.name.equals(m.methodName)) {
                if (only != null) return null; // overloaded: unknown
                only = m;
            }
        }
        if (only == null || only.returnSlots == null || only.returnSlots.size() != 1) return null;
        Decl slot = only.returnSlots.get(0);
        if (slot.type == null) return null;
        return atoms(slot.type);
    }

    // ======================================================================
    // Type sets
    // ======================================================================

    private static Set<String> atoms(String typeStr) {
        if (typeStr == null) return null;
        Set<String> out = new LinkedHashSet<String>();
        String[] parts = typeStr.split("\\|");
        for (String p : parts) {
            String t = p.trim();
            if (!t.isEmpty()) out.add(t);
        }
        return out.isEmpty() ? null : out;
    }

    private static boolean isPrimitive(String a) {
        return a.equals("int") || a.equals("float") || a.equals("text") || a.equals("bool")
                || a.equals(NONE) || a.equals("num") || INT_SIZED.contains(a) || FLOAT_SIZED.contains(a);
    }

    private static boolean isIntDecl(String a) {
        return a.equals("int") || INT_SIZED.contains(a);
    }

    private static boolean isNumericDecl(String a) {
        return a.equals("int") || a.equals("float") || INT_SIZED.contains(a) || FLOAT_SIZED.contains(a);
    }

    /** True when a value of type {@code actual} is certainly storable in {@code declared}. */
    private boolean compatible(Set<String> actual, Set<String> declared) {
        if (actual == null || declared == null) return true;
        for (String d : declared) {
            if (!isPrimitive(d)) return true; // a class, array or other type: the checker does not model it
        }
        for (String a : actual) {
            boolean ok = false;
            for (String d : declared) {
                if (atomCompatible(a, d)) ok = true;
            }
            if (!ok) return false;
        }
        return true;
    }

    private boolean atomCompatible(String a, String d) {
        if (a.equals(d)) return true;
        if (a.equals("int") || a.equals("num")) return isNumericDecl(d);
        if (a.equals("float")) return d.equals("float") || FLOAT_SIZED.contains(d);
        return false;
    }

    private boolean isText(Set<String> t) {
        return t != null && t.size() == 1 && t.contains("text");
    }

    private boolean isNumericKnown(Set<String> t) {
        if (t == null || t.isEmpty()) return false;
        for (String a : t) {
            if (!(a.equals("int") || a.equals("float") || a.equals("num"))) return false;
        }
        return true;
    }

    private Set<String> singleNumeric(Set<String> t) {
        if (t != null && t.size() == 1) {
            if (t.contains("int")) return setOf("int");
            if (t.contains("float")) return setOf("float");
        }
        return null;
    }

    private Set<String> arithmeticResult(String op, Set<String> lt, Set<String> rt) {
        if (!isNumericKnown(lt) || !isNumericKnown(rt)) return null;
        if (lt.size() == 1 && rt.size() == 1) {
            boolean li = lt.contains("int");
            boolean ri = rt.contains("int");
            if (li && ri && !"/".equals(op)) return setOf("int");
            if (lt.contains("float") || rt.contains("float")) return setOf("float");
        }
        return setOf("num");
    }

    private static boolean isOrdering(String op) {
        return "<".equals(op) || "<=".equals(op) || ">".equals(op) || ">=".equals(op);
    }

    private static boolean isCompoundAssign(String op) {
        return "+=".equals(op) || "-=".equals(op) || "*=".equals(op) || "/=".equals(op) || "%=".equals(op);
    }

    private static boolean isAssignOp(String op) {
        return "=".equals(op) || isCompoundAssign(op);
    }

    // ======================================================================
    // Errors and positions
    // ======================================================================

    /**
     * N002. A bare `none` literal is left to the runtime check (spec 2.4); this reports names and
     * expressions whose type merely includes none.
     */
    private void requireNotNone(Expr operand, Set<String> t) {
        if (t == null || !t.contains(NONE)) return;
        if (operand instanceof Literal) return;
        noteSpan(operand);
        String name = operand instanceof Identifier ? ((Identifier) operand).name : "expression";
        throw ErrorLogger.maybeNone(name, show(t), line, column);
    }

    private ParseError mismatch(String name, Set<String> declared, Set<String> actual, Base at) {
        noteSpan(at);
        return ErrorLogger.typeMismatch(name, show(declared), show(actual), line, column);
    }

    private void noteSpan(Base node) {
        if (node == null) return;
        SourceSpan s = node.getSpan();
        if (s != null) {
            line = s.line;
            column = s.column;
        }
    }

    private static String show(Set<String> t) {
        if (t == null) return "unknown";
        StringBuilder sb = new StringBuilder();
        for (Iterator<String> it = t.iterator(); it.hasNext();) {
            sb.append(it.next());
            if (it.hasNext()) sb.append('|');
        }
        return sb.toString();
    }

    private static Set<String> setOf(String... atoms) {
        Set<String> out = new LinkedHashSet<String>();
        for (String a : atoms) out.add(a);
        return out;
    }
}
