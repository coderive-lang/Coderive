// FormulaSafety.java - a lazy formula may only replace a loop that could not have raised an error.
package cod.pattern;

import cod.compiler.ast.node.*;
import cod.compiler.pattern.Purity;
import cod.source.TokenType.Keyword;
import cod.vm.array.LazyArray;
import cod.vm.types.TypeChecker;
import cod.value.Numeric;

import java.math.BigInteger;
import java.util.*;

/**
 * A lazy formula computes an element only when it is read, so an error the loop would have raised
 * (index out of bounds, wrong element type, division by zero) would be late or never happen.
 *
 * describe() records, as a string that also travels in compiled lambda names, what the loop body
 * writes and reads. allows() checks that against the live values before any formula is attached.
 * Anything not provable keeps the plain loop.
 *
 * A call is allowed only when the method can be inlined as an expression: no loops, recursion,
 * array access or side effects. Any other call keeps the plain loop.
 *
 * Format: entries joined by ';'. "Wname=EXPR" is a write, "CEXPR" a condition. EXPR is prefix form
 * with space-separated tokens.
 */
public final class FormulaSafety {

    /** Names to values, as the loop sees them now. */
    public interface Lookup {
        Object get(String name);
    }

    // Kinds are a bit set, so a value that depends on a branch keeps every possibility.
    private static final int INT = 1, FLOAT = 2, TEXT = 4, BOOL = 8, UNKNOWN = 16;

    private FormulaSafety() {
    }

    /** The description of a loop body, or null when it can never be proven safe. */
    public static String describe(List<Stmt> body, String iterator, Type owner) {
        List<String> out = new ArrayList<String>();
        if (!statements(body, iterator, new Env(owner, out), out, false)) return null;
        StringBuilder s = new StringBuilder();
        for (String entry : out) {
            if (s.length() > 0) s.append(';');
            s.append(entry);
        }
        return s.toString();
    }

    private static boolean statements(List<Stmt> body, String iterator, Env temps,
                                      List<String> out, boolean inBranch) {
        if (body == null) return true;
        for (Stmt s : body) {
            if (s instanceof DeclStmt) {
                Decl d = ((DeclStmt) s).declaration;
                if (!define(d.name, d.value, iterator, temps, out, inBranch)) return false;
            } else if (s instanceof Assign) {
                Assign a = (Assign) s;
                if (!a.isSingle()) return false;
                if (a.left instanceof Identifier) {
                    if (!define(((Identifier) a.left).name, a.right, iterator, temps, out, inBranch)) return false;
                } else if (a.left instanceof IndexAccess
                        && ((IndexAccess) a.left).array instanceof Identifier) {
                    String value = encode(a.right, iterator, temps, inBranch);
                    if (value == null) return false;
                    out.add("W" + ((Identifier) ((IndexAccess) a.left).array).name + "=" + value);
                } else {
                    return false;
                }
            } else if (s instanceof StmtIf) {
                StmtIf i = (StmtIf) s;
                String condition = encode(i.condition, iterator, temps, inBranch);
                if (condition == null) return false;
                out.add("C" + condition);
                if (i.thenBlock != null && !statements(i.thenBlock.statements, iterator,
                        new Env(temps), out, true)) return false;
                if (i.elseBlock != null && !statements(i.elseBlock.statements, iterator,
                        new Env(temps), out, true)) return false;
            } else {
                return false;
            }
        }
        return true;
    }

    private static boolean define(String name, Expr value, String iterator, Env temps,
                                  List<String> out, boolean inBranch) {
        String encoded = value == null ? null : encode(value, iterator, temps, inBranch);
        if (encoded == null || encoded.length() > 4000) return false;
        temps.put(name, encoded);
        out.add("A" + name); // its value before the loop says nothing about its value inside it
        out.add("C" + encoded); // a temporary is evaluated even if its value is unused
        return true;
    }

    private static String encode(Expr e, String iterator, Env temps, boolean inBranch) {
        if (e instanceof Literal) {
            Literal l = (Literal) e;
            if (l.kind == Literal.Kind.INT) return "k" + l.value;
            if (l.kind == Literal.Kind.FLOAT) return "f";
            if (l.kind == Literal.Kind.BOOL) return "b";
            if (l.kind == Literal.Kind.NONE) return "u";
            return "t";
        }
        if (e instanceof Identifier) {
            String name = ((Identifier) e).name;
            if (name.equals(iterator)) return "i";
            if (temps.containsKey(name)) return temps.get(name);
            return temps.inMethod ? constant(name, temps.owner) : "V" + name;
        }
        if (e instanceof BinaryOp) {
            BinaryOp b = (BinaryOp) e;
            String left = encode(b.left, iterator, temps, inBranch);
            String right = encode(b.right, iterator, temps, inBranch);
            if (left == null || right == null) return null;
            if ("+".equals(b.op) || "-".equals(b.op) || "*".equals(b.op)) {
                return b.op + " " + left + " " + right;
            }
            if ("/".equals(b.op) || "%".equals(b.op)) {
                // "v" marks a divisor that must be shown to be non-zero from live values.
                String op = isNonZeroLiteral(b.right) ? b.op : b.op + "v";
                return op + " " + left + " " + right;
            }
            boolean ordering = "<".equals(b.op) || ">".equals(b.op) || "<=".equals(b.op) || ">=".equals(b.op);
            return (ordering ? "?n " : "? ") + left + " " + right; // comparison or logic
        }
        if (e instanceof Unary) {
            String operand = encode(((Unary) e).operand, iterator, temps, inBranch);
            if (operand == null) return null;
            return "-".equals(((Unary) e).op) ? "n " + operand : "! " + operand;
        }
        if (e instanceof IndexAccess) {
            IndexAccess x = (IndexAccess) e;
            if (temps.inMethod || !(x.array instanceof Identifier) || x.indices.size() != 1) return null;
            Long back = offset(x.singleIndex(), iterator);
            if (back == null) return null;
            return "R" + ((Identifier) x.array).name + "@" + back + (inBranch ? "?" : "");
        }
        if (e instanceof MethodCall) return call((MethodCall) e, iterator, temps, inBranch);
        if (e instanceof ExprIf) {
            ExprIf x = (ExprIf) e;
            String c = encode(x.condition, iterator, temps, true);
            String a = encode(x.thenExpr, iterator, temps, true);
            String b = encode(x.elseExpr, iterator, temps, true);
            return c == null || a == null || b == null ? null : "E " + c + " " + a + " " + b;
        }
        if (e instanceof BooleanChain) return list(((BooleanChain) e).expressions, iterator, temps);
        if (e instanceof ChainedComparison) return list(((ChainedComparison) e).expressions, iterator, temps);
        return null;
    }

    /** Loop temporaries, or a method's parameters and locals, as expressions in the loop's terms. */
    private static final class Env extends HashMap<String, String> {
        final Type owner;
        final List<String> out;
        final Set<Method> active;
        final boolean inMethod;

        Env(Type owner, List<String> out) {
            this.owner = owner;
            this.out = out;
            this.active = new HashSet<Method>();
            this.inMethod = false;
        }

        Env(Env other) {
            super(other);
            this.owner = other.owner;
            this.out = other.out;
            this.active = other.active;
            this.inMethod = other.inMethod;
        }

        Env(Env caller, Type owner) {
            this.owner = owner;
            this.out = caller.out;
            this.active = caller.active;
            this.inMethod = true;
        }
    }

    // Longest expression, and most entries, that inlining may build before giving up.
    private static final int MAX_LENGTH = 4000, MAX_ENTRIES = 500;

    private static final Set<String> TOTAL_SAME = new HashSet<String>(
            Arrays.asList("abs", "min", "max", "square", "cube"));
    private static final Set<String> TOTAL_WHOLE = new HashSet<String>(
            Arrays.asList("sign", "floor", "ceil", "round", "trunc"));

    /**
     * A call as an expression over its arguments, or null when the callee cannot be proven unable to
     * fail. Every step of the callee is recorded, so the runtime check covers its body too.
     */
    private static String call(MethodCall call, String iterator, Env caller, boolean inBranch) {
        List<String> args = new ArrayList<String>();
        if (call.argNames != null) {
            for (String argName : call.argNames) {
                if (argName != null) return null;
            }
        }
        if (call.exprArgs != null) {
            for (Expr arg : call.exprArgs) {
                String encoded = encode(arg, iterator, caller, inBranch);
                if (encoded == null || !record(caller, "C" + encoded)) return null;
                args.add(encoded);
            }
        }
        String qualified = call.qualifiedName != null ? call.qualifiedName : call.name;
        if (call.target == null && qualified != null && qualified.startsWith("Core.")) {
            String core = qualified.substring(5);
            boolean whole = TOTAL_WHOLE.contains(core);
            if ((!whole && !TOTAL_SAME.contains(core)) || args.isEmpty()) return null;
            StringBuilder s = new StringBuilder(whole ? "Nw" : "Ns").append(args.size());
            for (String arg : args) s.append(' ').append(arg);
            return s.length() > MAX_LENGTH ? null : s.toString();
        }

        Method m = Purity.resolve(call, caller.owner);
        if (m == null || m.isNative || m.isUnsafe || m.isPolicyMethod || m.body == null) return null;
        Type declaring = m.ownerType != null ? m.ownerType : caller.owner;
        if (m.visibility != Keyword.SHARE && declaring != caller.owner) return null;
        if (args.size() != m.parameters.size() || m.returnSlots.size() > 1) return null;
        if (!caller.active.add(m)) return null; // recursion

        Env env = new Env(caller, declaring);
        String result = null;
        boolean bound = true;
        for (int k = 0; bound && k < args.size(); k++) {
            Decl parameter = m.parameters.get(k);
            String value = typed(parameter.type, args.get(k));
            bound = value != null && record(env, "C" + value);
            env.put(parameter.name, args.get(k));
        }
        if (bound) {
            String slot = m.returnSlots.isEmpty() ? null : m.returnSlots.get(0).name;
            String type = m.returnSlots.isEmpty() ? m.returnType : m.returnSlots.get(0).type;
            String value = run(new ArrayList<Stmt>(m.body), env, slot);
            result = value == null ? null : typed(type, value);
        }
        caller.active.remove(m);
        return result;
    }

    /** The value a method body returns, following both sides of every branch. */
    private static String run(List<Stmt> body, Env env, String slot) {
        for (int k = 0; k < body.size(); k++) {
            Stmt s = body.get(k);
            String name;
            Expr value;
            if (s instanceof SlotAssignment) {
                SlotAssignment r = (SlotAssignment) s;
                return r.values.size() == 1 ? encode(r.values.get(0), null, env, true) : null;
            } else if (s instanceof DeclStmt) {
                name = ((DeclStmt) s).declaration.name;
                value = ((DeclStmt) s).declaration.value;
            } else if (s instanceof Assign && ((Assign) s).isSingle()
                    && ((Assign) s).left instanceof Identifier) {
                name = ((Identifier) ((Assign) s).left).name;
                value = ((Assign) s).right;
                // Writing anything but a local or the return slot is a side effect.
                if (!((Assign) s).isDeclaration && !env.containsKey(name) && !name.equals(slot)) return null;
            } else if (s instanceof StmtIf) {
                StmtIf i = (StmtIf) s;
                String condition = encode(i.condition, null, env, true);
                if (condition == null || !record(env, "C" + condition)) return null;
                List<Stmt> rest = body.subList(k + 1, body.size());
                String a = run(join(i.thenBlock, rest), new Env(env), slot);
                String b = a == null ? null : run(join(i.elseBlock, rest), new Env(env), slot);
                if (b == null) return null;
                String both = "E " + condition + " " + a + " " + b;
                return both.length() > MAX_LENGTH ? null : both;
            } else {
                return null;
            }
            String encoded = value == null ? null : encode(value, null, env, true);
            if (encoded == null || !record(env, "C" + encoded)) return null;
            env.put(name, encoded);
        }
        return slot == null ? null : env.get(slot);
    }

    private static List<Stmt> join(Block first, List<Stmt> rest) {
        List<Stmt> all = new ArrayList<Stmt>();
        if (first != null) all.addAll(first.statements);
        all.addAll(rest);
        return all;
    }

    private static boolean record(Env env, String entry) {
        if (entry.length() > MAX_LENGTH || env.out.size() >= MAX_ENTRIES) return false;
        env.out.add(entry);
        return true;
    }

    /** Marks a value that must fit a declared type. */
    private static String typed(String type, String value) {
        if (type == null) return value;
        return type.matches("(int|float|text|bool)(\\|(int|float|text|bool))*") ? "T" + type + " " + value : null;
    }

    /** A class constant that is a number literal, or null. */
    private static String constant(String name, Type owner) {
        if (owner == null) return null;
        for (Decl field : owner.fields) {
            if (!name.equals(field.name) || !(field.immutable || !field.mutable)) continue;
            if (!(field.value instanceof Literal)) return null;
            Literal l = (Literal) field.value;
            if (l.kind == Literal.Kind.INT) return "k" + l.value;
            return l.kind == Literal.Kind.FLOAT ? "f" : null;
        }
        return null;
    }

    private static String list(List<Expr> parts, String iterator, Env temps) {
        StringBuilder s = new StringBuilder("L" + parts.size());
        for (Expr part : parts) {
            String p = encode(part, iterator, temps, true);
            if (p == null) return null;
            s.append(' ').append(p);
        }
        return s.toString();
    }

    private static boolean isNonZeroLiteral(Expr e) {
        if (e instanceof Unary && "-".equals(((Unary) e).op)) e = ((Unary) e).operand;
        if (!(e instanceof Literal)) return false;
        Object v = ((Literal) e).value;
        return v instanceof Numeric && !((Numeric) v).isZero();
    }

    /** How far below the iterator an index lies (`i - 2` gives 2), or null for any other shape. */
    private static Long offset(Expr index, String iterator) {
        if (index instanceof Identifier) {
            return iterator.equals(((Identifier) index).name) ? Long.valueOf(0) : null;
        }
        if (!(index instanceof BinaryOp)) return null;
        BinaryOp b = (BinaryOp) index;
        if (!(b.left instanceof Identifier) || !iterator.equals(((Identifier) b.left).name)) return null;
        if (!(b.right instanceof Literal) || ((Literal) b.right).kind != Literal.Kind.INT) return null;
        long k = ((Numeric) ((Literal) b.right).value).longValue();
        if ("-".equals(b.op)) return Long.valueOf(k);
        if ("+".equals(b.op)) return Long.valueOf(-k);
        return null;
    }

    /** Whether formulas for indices min..max can be attached without hiding an error the loop raises. */
    public static boolean allows(String description, long min, long max, Lookup lookup, TypeChecker types) {
        if (description == null) return false;
        Set<String> written = new HashSet<String>();
        Set<String> assigned = new HashSet<String>();
        String[] entries = description.length() == 0 ? new String[0] : description.split(";");
        for (String entry : entries) {
            if (entry.charAt(0) == 'W') written.add(entry.substring(1, entry.indexOf('=')));
            if (entry.charAt(0) == 'A') assigned.add(entry.substring(1));
        }
        for (String name : written) {
            Object target = lookup.get(name);
            if (!(target instanceof LazyArray)) return false;
            LazyArray array = (LazyArray) target;
            if (min < 0 || max >= array.size()) return false;
        }
        Check check = new Check(min, max, lookup, types, written, assigned);
        for (String entry : entries) {
            if (entry.charAt(0) == 'A') continue;
            boolean write = entry.charAt(0) == 'W';
            check.tokens = entry.substring(write ? entry.indexOf('=') + 1 : 1).split(" ");
            check.next = 0;
            int kinds = check.kinds();
            if (kinds < 0) return false;
            if (write) {
                LazyArray array = (LazyArray) lookup.get(entry.substring(1, entry.indexOf('=')));
                if (!check.fits(array, kinds)) return false;
            }
        }
        return true;
    }

    private static final class Check {
        final long min, max;
        final Lookup lookup;
        final TypeChecker types;
        final Set<String> written;
        final Set<String> assigned;
        String[] tokens;
        int next;

        Check(long min, long max, Lookup lookup, TypeChecker types, Set<String> written,
              Set<String> assigned) {
            this.min = min;
            this.max = max;
            this.lookup = lookup;
            this.types = types;
            this.written = written;
            this.assigned = assigned;
        }

        private static String elementType(LazyArray array) {
            String t = array.getTargetElementType();
            return t != null ? t : array.getElementType();
        }

        boolean fits(LazyArray array, int kinds) {
            if (!TypeChecker.isEnforcing()) return true;
            String type = elementType(array);
            if ("any".equals(type)) return true;
            if ("text".equals(type) && array.needsConversion()) return true;
            if ((kinds & UNKNOWN) != 0) return false;
            return accepts(type, kinds);
        }

        private boolean accepts(String type, int kinds) {
            if ((kinds & INT) != 0 && !types.validateType(type, Numeric.fromLong(1))) return false;
            if ((kinds & FLOAT) != 0 && !types.validateType(type, Numeric.fromDouble(0.5))) return false;
            if ((kinds & TEXT) != 0 && !types.validateType(type, "x")) return false;
            if ((kinds & BOOL) != 0 && !types.validateType(type, Boolean.TRUE)) return false;
            return true;
        }

        private int ofValue(Object value) {
            value = types.unwrap(value);
            if (value instanceof String) return TEXT;
            if (value instanceof Boolean) return BOOL;
            if (value instanceof Numeric || value instanceof Long || value instanceof Integer) {
                return types.validateType("int", value) ? INT : FLOAT;
            }
            if (value instanceof Double) return FLOAT;
            return UNKNOWN;
        }

        /** The kinds the next expression can produce, or -1 when evaluating it could fail. */
        int kinds() {
            String t = tokens[next++];
            char c = t.charAt(0);
            if (t.equals("i") || c == 'k') return INT;
            if (t.equals("f")) return FLOAT;
            if (t.equals("t")) return TEXT;
            if (t.equals("b")) return BOOL;
            if (t.equals("u")) return UNKNOWN;
            if (c == 'V') return ofValue(lookup.get(t.substring(1)));
            if (c == 'R') return read(t.substring(1));
            if (c == 'L') {
                for (int k = Integer.parseInt(t.substring(1)); k > 0; k--) {
                    if (kinds() < 0) return -1;
                }
                return BOOL;
            }
            if (c == 'N') { // a Core function that cannot fail on numbers
                int all = 0;
                for (int k = Integer.parseInt(t.substring(2)); k > 0; k--) {
                    int a = kinds();
                    if (a < 0 || (a & ~(INT | FLOAT)) != 0) return -1;
                    all |= a;
                }
                return t.charAt(1) == 'w' ? INT : all;
            }
            if (c == 'T') {
                int a = kinds();
                return a < 0 || (a & UNKNOWN) != 0 || !accepts(t.substring(1), a) ? -1 : a;
            }
            if (c == 'n') {
                int a = kinds();
                return a < 0 || (a & (TEXT | BOOL)) != 0 ? -1 : a;
            }
            if (c == '!') return kinds() < 0 ? -1 : BOOL;
            if (c == 'E') {
                int condition = kinds();
                int a = kinds();
                int b = kinds();
                return condition < 0 || a < 0 || b < 0 ? -1 : a | b;
            }
            int start = next - 1;
            int a = kinds();
            int divisorAt = next;
            int b = kinds();
            if (a < 0 || b < 0) return -1;
            if (t.length() == 2 && t.charAt(1) == 'v') {
                BigInteger divisor = constant(divisorAt);
                if (divisor == null || divisor.signum() == 0) return -1;
            }
            if (c == '?') {
                return t.length() == 2 && ((a | b) & ~(INT | FLOAT)) != 0 ? -1 : BOOL;
            }
            int both = a | b;
            if (c == '+' && (both & TEXT) != 0) return TEXT;
            if ((both & (TEXT | BOOL)) != 0) return -1;
            if ((both & UNKNOWN) != 0) return UNKNOWN;
            if (c == '/') return both == INT && alwaysWhole(start, divisorAt) ? INT : FLOAT;
            if ((both & FLOAT) != 0) return FLOAT;
            return INT;
        }

        // Divisibility. An expression built from + - * and exact divisions of integers gives the same
        // answer to "are all its divisions whole?" for i and i + m, where m is the product of its
        // divisors. So testing m consecutive values of i settles it for the whole range.
        private static final long MAX_PERIOD = 100000L;
        private int cursor;

        private boolean alwaysWhole(int start, int divisorAt) {
            long period = 1;
            int end = next;
            for (int k = start; k < end; k++) {
                if (tokens[k].charAt(0) != '/') continue;
                cursor = k;
                BigInteger divisor = constant(divisorOf(k));
                if (divisor == null || divisor.signum() == 0 || divisor.abs().bitLength() > 30) return false;
                period *= divisor.abs().longValue();
                if (period > MAX_PERIOD) return false;
            }
            long span = max - min; // negative only if it overflowed
            long count = span >= 0 && span < period ? span + 1 : period;
            for (long r = 0; r < count; r++) {
                cursor = start;
                if (value(BigInteger.valueOf(min + r)) == null) return false;
            }
            return true;
        }

        /** Where the second operand of the binary operator at k begins. */
        private int divisorOf(int k) {
            return skip(k + 1);
        }

        /** The position after the expression that starts at the given token. */
        private int skip(int at) {
            String t = tokens[at++];
            char c = t.charAt(0);
            int operands = 0;
            if ("+-*/%?".indexOf(c) >= 0) operands = 2;
            else if (c == 'n' || c == '!' || c == 'T') operands = 1;
            else if (c == 'E') operands = 3;
            else if (c == 'L') operands = Integer.parseInt(t.substring(1));
            else if (c == 'N') operands = Integer.parseInt(t.substring(2));
            while (operands-- > 0) at = skip(at);
            return at;
        }

        private BigInteger constant(int at) {
            int saved = cursor;
            cursor = at;
            BigInteger result = value(null);
            cursor = saved;
            return result;
        }

        /** The exact integer value at iterator i (null i: constants only), or null when unknown. */
        private BigInteger value(BigInteger i) {
            String t = tokens[cursor++];
            char c = t.charAt(0);
            if (t.equals("i")) return i;
            if (c == 'k') return integer(t.substring(1));
            if (c == 'V') {
                String name = t.substring(1);
                if (assigned.contains(name)) return null;
                Object v = types.unwrap(lookup.get(name));
                return v != null && ofValue(v) == INT ? integer(String.valueOf(v)) : null;
            }
            if (c == 'T') return value(i);
            if (c == 'n') {
                BigInteger a = value(i);
                return a == null ? null : a.negate();
            }
            if (c != '+' && c != '-' && c != '*' && c != '/') return null;
            BigInteger a = value(i);
            if (a == null) return null;
            BigInteger b = value(i);
            if (b == null) return null;
            if (c == '+') return a.add(b);
            if (c == '-') return a.subtract(b);
            if (c == '*') return a.multiply(b);
            if (b.signum() == 0) return null;
            BigInteger[] parts = a.divideAndRemainder(b);
            return parts[1].signum() == 0 ? parts[0] : null;
        }

        private static BigInteger integer(String digits) {
            try {
                return new BigInteger(digits);
            } catch (NumberFormatException e) {
                return null;
            }
        }

        private int read(String spec) {
            boolean inBranch = spec.endsWith("?");
            if (inBranch) spec = spec.substring(0, spec.length() - 1);
            int at = spec.indexOf('@');
            String name = spec.substring(0, at);
            long back = Long.parseLong(spec.substring(at + 1));
            Object value = lookup.get(name);
            if (!(value instanceof LazyArray)) return -1;
            LazyArray array = (LazyArray) value;
            long size = array.size();
            // A negative index counts from the end. On a written array that element is not finished yet.
            long lowest = written.contains(name) && !inBranch ? 0 : -size;
            if (min - back < lowest || max - back >= size) return -1;
            String type = elementType(array);
            if ("int".equals(type) || "i64".equals(type)) return INT;
            if ("float".equals(type) || "f64".equals(type)) return FLOAT;
            if ("text".equals(type)) return TEXT;
            if ("bool".equals(type)) return BOOL;
            return UNKNOWN;
        }
    }
}
