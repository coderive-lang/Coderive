package cod.compiler.pattern;

import cod.build.ImportResolver;
import cod.compiler.ast.node.*;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.*;

/**
 * Proves that calls are pure, so loops containing them can still be reduced.
 *
 * A method is pure when it only computes from its parameters, its own locals and class constants,
 * writes nothing but those locals and its return slots, and calls only pure methods. Anything that
 * cannot be proven (unknown node, unresolved call, object receiver) counts as impure.
 */
public final class Purity {

    private static final Set<String> PURE_CORE = new HashSet<String>(Arrays.asList(
            "abs", "cbrt", "ceil", "cube", "erf", "exp", "expm1", "floor", "frac", "hypot", "lerp",
            "log", "log10", "log1p", "log2", "max", "min", "pow", "powReal", "round", "sign", "sqrt",
            "square", "toDegrees", "toRadians", "trunc"));

    private static Program program;
    private static ImportResolver imports;
    private static final Map<Block, Boolean> CACHE = new WeakHashMap<Block, Boolean>();

    private Purity() {}

    /** Sets where calls are resolved from. Call before compiling or running a program. */
    public static synchronized void use(Program current, ImportResolver resolver) {
        program = current;
        imports = resolver;
        CACHE.clear();
    }

    /** The one method a plain or Class.name call reaches, or null when that is not certain. */
    public static synchronized Method resolve(MethodCall call, Type owner) {
        if (call.target != null || call.isSuperCall || call.isSelfCall) return null;
        String qualified = call.qualifiedName != null ? call.qualifiedName : call.name;
        if (qualified == null) return null;
        int dot = qualified.lastIndexOf('.');
        if (dot > 0 && !Character.isUpperCase(qualified.charAt(0))) return null;
        String name = qualified.substring(dot + 1);
        String className = dot > 0 ? qualified.substring(0, dot) : owner == null ? null : owner.name;
        List<Type> types = new ArrayList<Type>();
        if (owner != null) types.add(owner);
        if (program != null && program.unit != null && program.unit.types != null) {
            types.addAll(program.unit.types);
        }
        for (Type type : types) {
            if (className == null || !className.equals(type.name)) continue;
            for (Method m : type.methods) {
                if (name.equals(m.methodName)) return m;
            }
        }
        if (dot <= 0 || imports == null) return null;
        try {
            return imports.findMethod(qualified, owner == null ? null : owner.unitName);
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** True if the loop body makes any call that cannot be proven pure. */
    public static synchronized boolean hasImpureCall(Block body, Type owner) {
        if (body == null) return false;
        Boolean known = CACHE.get(body);
        if (known == null) {
            known = !new Check(owner, null, new IdentityHashMap<Method, Boolean>()).pure(body);
            CACHE.put(body, known);
        }
        return known;
    }

    /** One walk: a loop body (locals == null, only calls matter) or a method body. */
    private static final class Check {
        private final Type owner;
        private final Set<String> locals;
        private final Map<Method, Boolean> visiting;

        Check(Type owner, Set<String> locals, Map<Method, Boolean> visiting) {
            this.owner = owner;
            this.locals = locals;
            this.visiting = visiting;
        }

        boolean pure(Object value) {
            if (value instanceof Collection) {
                for (Object item : (Collection<?>) value) {
                    if (!pure(item)) return false;
                }
                return true;
            }
            if (!(value instanceof Base)) {
                // Helper classes of the node package (not AST nodes themselves) are walked too.
                return value == null || value instanceof Enum
                        || !value.getClass().getName().startsWith("cod.compiler.ast.node.")
                        || fields(value);
            }
            if (value instanceof ConstructorCall) return false;
            if (value instanceof MethodCall) return pureCall((MethodCall) value);
            if (value instanceof Literal) {
                Literal literal = (Literal) value;
                // Interpolated text is parsed at run time, so a "(" inside it may be a call.
                return !literal.isInterpolated || String.valueOf(literal.value).indexOf('(') < 0;
            }
            if (locals != null) {
                if (value instanceof Lambda || value instanceof This || value instanceof Super
                        || value instanceof SlotAccess) return false;
                if (value instanceof PropertyAccess) return false;
                if (value instanceof Identifier) {
                    String name = ((Identifier) value).name;
                    return locals.contains(name) || isConstant(name);
                }
                if (value instanceof Assign) {
                    Assign assign = (Assign) value;
                    List<Expr> targets = assign.isSingle()
                            ? Collections.singletonList(assign.left) : assign.leftExprs;
                    for (Expr target : targets) {
                        // Element and field writes can reach data owned by the caller.
                        if (!(target instanceof Identifier)
                                || !locals.contains(((Identifier) target).name)) return false;
                    }
                }
            }
            return fields(value);
        }

        private boolean fields(Object value) {
            for (Class<?> c = value.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
                for (Field field : c.getDeclaredFields()) {
                    if (Modifier.isStatic(field.getModifiers())) continue;
                    try {
                        field.setAccessible(true);
                        if (!pure(field.get(value))) return false;
                    } catch (IllegalAccessException e) {
                        return false;
                    }
                }
            }
            return true;
        }

        private boolean isConstant(String name) {
            if (owner == null) return false;
            for (Decl field : owner.fields) {
                if (name.equals(field.name)) return field.immutable || !field.mutable;
            }
            return false;
        }

        private boolean pureCall(MethodCall call) {
            if (call.target != null || call.isSuperCall || !pure(call.exprArgs)) return false;
            if (call.isSelfCall) return locals != null; // the method being checked
            String qualified = call.qualifiedName != null ? call.qualifiedName : call.name;
            if (qualified == null) return false;
            int dot = qualified.lastIndexOf('.');
            if (qualified.startsWith("Core.")) return PURE_CORE.contains(qualified.substring(5));

            List<Type> types = new ArrayList<Type>();
            if (program != null && program.unit != null && program.unit.types != null) {
                types.addAll(program.unit.types);
            }
            if (owner != null) types.add(owner);

            // Every method the call could reach at run time must be pure.
            List<Method> candidates = new ArrayList<Method>();
            String name = qualified.substring(dot + 1);
            if (dot > 0 && !Character.isUpperCase(qualified.charAt(0))) return false; // object receiver
            for (Type type : types) {
                if (dot > 0 && !qualified.substring(0, dot).equals(type.name)) continue;
                for (Method m : type.methods) {
                    if (name.equals(m.methodName)) candidates.add(m);
                }
            }
            if (candidates.isEmpty() && imports != null) {
                try {
                    Method m = imports.findMethod(qualified, owner == null ? null : owner.unitName);
                    if (m != null) candidates.add(m);
                } catch (RuntimeException e) {
                    return false; // unresolved: treat as impure
                }
            }
            if (candidates.isEmpty()) return false;
            for (Method m : candidates) {
                if (!pureMethod(m)) return false;
            }
            return true;
        }

        private boolean pureMethod(Method m) {
            if (m.isNative || m.isUnsafe || m.isPolicyMethod || m.body == null || m.body.isEmpty()) {
                return false;
            }
            if (visiting.containsKey(m)) return true; // recursion: judged by the rest of its body
            visiting.put(m, Boolean.TRUE);
            Set<String> names = new HashSet<String>();
            for (Decl d : m.parameters) names.add(d.name);
            for (Decl d : m.returnSlots) names.add(d.name);
            collectLocals(m.body, names);
            Type declaring = m.ownerType != null ? m.ownerType : owner;
            boolean result = new Check(declaring, names, visiting).pure(m.body);
            visiting.remove(m);
            return result;
        }

        private void collectLocals(Object value, Set<String> names) {
            if (value instanceof Collection) {
                for (Object item : (Collection<?>) value) collectLocals(item, names);
            } else if (value instanceof Block) {
                collectLocals(((Block) value).statements, names);
            } else if (value instanceof StmtIf) {
                collectLocals(((StmtIf) value).thenBlock, names);
                collectLocals(((StmtIf) value).elseBlock, names);
            } else if (value instanceof For) {
                names.add(((For) value).iterator);
                collectLocals(((For) value).body, names);
            } else if (value instanceof Decl) {
                names.add(((Decl) value).name);
            } else if (value instanceof Assign && ((Assign) value).isDeclaration) {
                Assign assign = (Assign) value;
                List<Expr> targets = assign.isSingle()
                        ? Collections.singletonList(assign.left) : assign.leftExprs;
                for (Expr target : targets) {
                    if (target instanceof Identifier) names.add(((Identifier) target).name);
                }
            } else if (value != null && value.getClass().getSimpleName().equals("DeclStmt")) {
                for (Field field : value.getClass().getDeclaredFields()) {
                    try {
                        field.setAccessible(true);
                        collectLocals(field.get(value), names);
                    } catch (IllegalAccessException ignored) {
                        // a name we miss only makes the method look impure
                    }
                }
            }
        }
    }
}
