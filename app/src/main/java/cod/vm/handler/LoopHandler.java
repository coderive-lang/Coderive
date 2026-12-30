// LoopHandler.java - Full file without HandlerBase
package cod.vm.handler;

import cod.runtime.Values;

import cod.compiler.ast.node.*;
import cod.vm.types.TypeChecker;
import cod.compiler.pattern.PatternDetector;
import cod.debug.DebugSystem;
import cod.error.InternalError;
import cod.error.ProgramError;
import cod.vm.context.Evaluator;
import cod.runtime.TailCallSignal;
import cod.vm.context.ExecutionContext;
import cod.value.Numeric;
import cod.runtime.ArrayTracker;
import cod.vm.array.LazyArray;
import cod.pattern.ArrayLoopGuard;
import cod.pattern.ConditionalPattern;
import cod.pattern.SequencePattern;
import cod.pattern.AccumulationPattern;
import cod.pattern.SplitSumPattern;
import cod.vm.formula.SplitSum;
import cod.pattern.PolynomialSumPattern;
import cod.runtime.LoopReport;
import cod.vm.formula.PolynomialSum;
import cod.vm.formula.AccumulationFormula;
import cod.vm.exception.BreakLoopException;
import cod.vm.exception.SkipIterationException;
import cod.source.TokenType;

import java.util.*;

public class LoopHandler {
    
    private static final int LAZY_THRESHOLD = 10;
    private static final int MAX_SUPPORTED_LAG = 64;
    private static final int MIN_VECTOR_SEQUENCES = 2;
    private static final int MAX_VECTOR_SEQUENCES = 64;
    private static final Numeric ZERO = Numeric.fromLong(0);
    private static final Numeric ONE = Numeric.fromLong(1);
    
    private final Evaluator interpreter;
    private final TypeChecker typeChecker;
    private final ExpressionHandler exprHandler;
    private final ArrayHandler arrHandler;
    private final PatternHandler patternHandler;

    public LoopHandler(Evaluator interpreter, TypeChecker typeChecker,
                       ExpressionHandler exprHandler,
                       ArrayHandler arrHandler,
                       PatternHandler patternHandler) {
        if (interpreter == null) {
            throw new InternalError("LoopHandler constructed with null interpreter");
        }
        if (typeChecker == null) {
            throw new InternalError("LoopHandler constructed with null typeChecker");
        }
        if (exprHandler == null) {
            throw new InternalError("LoopHandler constructed with null exprHandler");
        }
        if (arrHandler == null) {
            throw new InternalError("LoopHandler constructed with null arrHandler");
        }
        if (patternHandler == null) {
            throw new InternalError("LoopHandler constructed with null patternHandler");
        }
        this.interpreter = interpreter;
        this.typeChecker = typeChecker;
        this.exprHandler = exprHandler;
        this.arrHandler = arrHandler;
        this.patternHandler = patternHandler;
    }

    /** Set by the optimizer branches while --explain is on; read right after the branch returns. */
    private String lastTechnique;
    /** Set when a loop matched a pattern but the formula declined at run time. */
    private String lastDecline;

    private String plainReason(For node, boolean lazyTried, boolean hasSideEffects) {
        if (lastDecline != null) {
            String r = lastDecline;
            lastDecline = null;
            return r;
        }
        String[] why = new String[1];
        PolynomialSumPattern.extract(node, why);
        String reason = "not a closed-form sum: " + (why[0] == null ? "unknown" : why[0]);
        if (node.body != null && node.body.statements != null && node.body.statements.size() == 1
                && node.body.statements.get(0) instanceof cod.compiler.ast.node.StmtIf) {
            String[] cwhy = new String[1];
            SplitSumPattern.extract(node, cwhy);
            reason = "not a closed-form conditional sum: " + (cwhy[0] == null ? "unknown" : cwhy[0]);
        }
        if (node.arraySource != null && node.range == null && PolynomialSumPattern.rangeOf(node) == null) {
            return reason;
        }
        if (lazyTried) {
            reason += "; no array-formula pattern matched either";
        } else if (hasSideEffects) {
            reason += "; array-formula patterns are skipped when the body has side effects";
        }
        return reason;
    }

    public Object executeForLoop(For node) {
        if (node == null) {
            throw new InternalError("visit(For) called with null node");
        }
        lastTechnique = null;
        lastDecline = null;

        ExecutionContext ctx = interpreter.getCurrentContext();
        int originalDepth = ctx.getScopeDepth();

        if (node.step != null) {
            if (LoopReport.isEnabled()) {
                LoopReport.record(node, LoopReport.Outcome.LOOP, null,
                        "loop has a `by` step; closed-form reduction is only tried for unit-step loops in AST mode");
            }
            return executeForLoopWithStep(node);
        }

        long loopSize = estimateLoopSize(node, ctx);
        boolean hasSideEffects = PatternDetector.hasSideEffects(node.body);

        boolean hasCalls = cod.compiler.pattern.Purity.hasImpureCall(node.body, ctx.currentClass);
        boolean useLazyExecution = !hasCalls && shouldUseLazyExecution(loopSize, hasSideEffects);

        int loopId = ArrayTracker.beginLoop(node);

        ArrayTracker.setLoopSize(loopId, loopSize);
        ArrayTracker.setSideEffects(loopId, hasSideEffects);

        // A loop variable declared earlier keeps the last value, so a reduction has to write it back.
        boolean declared = isDeclared(ctx, node.iterator);
        boolean innerDeclared = declaresInnerIterator(ctx, node.body);

        try {
            ctx.pushScope();

            PolynomialSumPattern nest = innerDeclared ? PolynomialSumPattern.extract(node) : null;
            boolean settleNest = nest != null && nest.innerValuesKnown();
            Object polySum = hasCalls || (innerDeclared && !settleNest) ? null : tryPolynomialSum(ctx, node);
            if (polySum != null) {
                if (LoopReport.isEnabled()) {
                    LoopReport.record(node, LoopReport.Outcome.REDUCED, lastTechnique, null);
                }
                if (declared) settleLoopVariable(ctx, node);
                if (settleNest) {
                    for (int k = 1; k < nest.levels.size(); k++) {
                        if (isDeclared(ctx, nest.levels.get(k).iterator)) settleLoopVariable(ctx, nest.levels.get(k));
                    }
                }
                return polySum;
            }

            Object multiSum = innerDeclared || hasCalls ? null : tryMultiSum(ctx, node);
            if (multiSum != null) {
                if (LoopReport.isEnabled()) {
                    LoopReport.record(node, LoopReport.Outcome.REDUCED, lastTechnique, null);
                }
                if (declared) settleLoopVariable(ctx, node);
                return multiSum;
            }

            Object splitSum = innerDeclared || hasCalls ? null : trySplitSum(ctx, node);
            if (splitSum != null) {
                if (LoopReport.isEnabled()) {
                    LoopReport.record(node, LoopReport.Outcome.REDUCED, lastTechnique, null);
                }
                if (declared) settleLoopVariable(ctx, node);
                return splitSum;
            }

            boolean lazyTried = false;
            if (!innerDeclared && useLazyExecution && formulaMatchesLoop(node)) {
                lazyTried = true;
                lastTechnique = null;
                Object result = tryOptimizedExecution(node, loopId);
                if (result != null) {
                    if (LoopReport.isEnabled()) {
                        LoopReport.record(node, LoopReport.Outcome.REDUCED,
                                lastTechnique == null ? "array formula" : lastTechnique, null);
                    }
                    if (declared) settleLoopVariable(ctx, node);
                    return result;
                }
            } else {
                DebugSystem.debug("LOOP",
                    String.format("Skipping optimization: size=%d, sideEffects=%s",
                        loopSize, hasSideEffects));
            }

            ArrayTracker.incrementIteration();

            if (LoopReport.isEnabled()) {
                LoopReport.record(node, LoopReport.Outcome.LOOP, null,
                        hasCalls ? "the body makes a call not proven pure, so it runs in program order"
                                : plainReason(node, lazyTried, hasSideEffects));
            }

            if (node.range != null) {
                return executeRangeLoop(ctx, node, node.iterator);
            } else if (node.arraySource != null) {
                Object arrayObj = interpreter.visit(node.arraySource);
                arrayObj = typeChecker.unwrap(arrayObj);
                if (arrayObj instanceof cod.runtime.Ranges.RangeSpec) {
                    return executeRangeValuesLoop(ctx, node, (cod.runtime.Ranges.RangeSpec) arrayObj);
                }
                return arrHandler.executeArrayLoop(ctx, node, node.iterator, arrayObj);
            }
            throw new ProgramError("Invalid for loop: neither range nor array source specified");

        } catch (ProgramError e) {
            throw e;
        } catch (TailCallSignal e) {
            throw e;
        } catch (cod.vm.exception.EarlyFinException earlyFin) {
            throw earlyFin;
        } catch (BreakLoopException brk) {
            throw brk;
        } catch (Exception e) {
            throw new InternalError("For loop execution failed", e);
        } finally {
            ArrayTracker.LoopStats stats = ArrayTracker.endLoop();
            if (stats != null) {
                DebugSystem.debug("LOOP", stats.toString());
            }

            while (ctx.getScopeDepth() > originalDepth) {
                ctx.popScope();
            }
        }
    }

    /**
     * O(degree) reduction of `s = s + P(i)` where P is a polynomial in the iterator (see
     * PolynomialSumPattern). Returns the new value of the accumulator, or null when the loop does not
     * qualify and must run normally. It never throws for an ineligible loop.
     */
    private Object tryPolynomialSum(ExecutionContext ctx, For node) {
        PolynomialSumPattern p = PolynomialSumPattern.extract(node);
        if (p == null) {
            return null;
        }
        try {
            Object currentValue = typeChecker.unwrap(ctx.getVariable(p.target));
            Numeric current = asSumStart(currentValue, p.target);
            Numeric total = current == null ? null : totalOf(ctx, p);
            if (total == null) {
                return null;
            }
            return storeSum(ctx, p.target, currentValue, current, total);
        } catch (cod.vm.exception.EarlyFinException earlyFin) {
            throw earlyFin;
        } catch (BreakLoopException brk) {
            throw brk;
        } catch (Exception e) {
            DebugSystem.debug("OPTIMIZER", "Polynomial sum not applied: " + e.getMessage());
            lastDecline = "closed-form sum matched, but evaluating the term failed: " + e.getMessage();
            return null;
        }
    }

    /** Several independent sums in one body. All totals are computed before any variable changes. */
    private Object tryMultiSum(ExecutionContext ctx, For node) {
        List<PolynomialSumPattern> parts = PolynomialSumPattern.extractAll(node);
        if (parts == null) {
            return null;
        }
        try {
            Object[] values = new Object[parts.size()];
            Numeric[] currents = new Numeric[parts.size()];
            Numeric[] totals = new Numeric[parts.size()];
            for (int k = 0; k < parts.size(); k++) {
                PolynomialSumPattern p = parts.get(k);
                values[k] = typeChecker.unwrap(ctx.getVariable(p.target));
                currents[k] = asSumStart(values[k], p.target);
                totals[k] = currents[k] == null ? null : totalOf(ctx, p);
                if (totals[k] == null) {
                    return null;
                }
            }
            Object result = null;
            for (int k = 0; k < parts.size(); k++) {
                result = storeSum(ctx, parts.get(k).target, values[k], currents[k], totals[k]);
            }
            if (LoopReport.isEnabled()) {
                lastTechnique = "closed-form sums, " + parts.size() + " accumulators";
            }
            return result;
        } catch (cod.vm.exception.EarlyFinException earlyFin) {
            throw earlyFin;
        } catch (BreakLoopException brk) {
            throw brk;
        } catch (Exception e) {
            DebugSystem.debug("OPTIMIZER", "Multiple sums not applied: " + e.getMessage());
            return null;
        }
    }

    private Numeric asSumStart(Object value, String target) {
        if (value instanceof Numeric) {
            return (Numeric) value;
        }
        if (value instanceof Long || value instanceof Integer) {
            return Numeric.fromLong(((Number) value).longValue());
        }
        lastDecline = "closed-form sum matched, but the accumulator `" + target + "` is not a number at run time";
        return null;
    }

    private Numeric totalOf(ExecutionContext ctx, PolynomialSumPattern p) {
        int depth = p.levels.size();
        LoopVariableBinding[] bindings = new LoopVariableBinding[depth];
        for (int l = 0; l < depth; l++) {
            bindings[l] = resolveLoopVariableBinding(ctx, p.levels.get(l).iterator);
            if (bindings[l].typeInitialized) {
                lastDecline = "closed-form sum matched, but the iterator `" + p.levels.get(l).iterator
                        + "` was already declared with a type outside the loop";
                return null;
            }
        }
        for (cod.compiler.ast.node.Expr guard : p.guards) {
            if (!Boolean.TRUE.equals(typeChecker.unwrap(interpreter.visit(guard)))) {
                lastDecline = "triangular nest matched, but an inner range would be reversed for some outer value";
                return null;
            }
        }
        Numeric total = sumLevel(ctx, p, bindings, 0);
        if (total == null) {
            lastDecline = "closed-form sum matched, but it needs a non-empty range of whole numbers"
                    + " and a whole-number term; this run had an empty range or a fractional value";
        } else if (LoopReport.isEnabled()) {
            int maxDeg = 0;
            for (int d : p.degrees) maxDeg = Math.max(maxDeg, d);
            lastTechnique = "closed-form polynomial sum, degree " + maxDeg
                    + (depth > 1 ? ", " + depth + " nested loops" : "");
        }
        return total;
    }

    /** Whether lazy array formulas would give the same values as running this loop. */
    private boolean formulaMatchesLoop(For node) {
        if (node.body == null || !ArrayLoopGuard.writesArray(node)) {
            return true;
        }
        int need = ArrayLoopGuard.check(node);
        if (need == ArrayLoopGuard.REJECT) {
            return false;
        }
        try {
            RangeLiteral range = node.range;
            if (range == null) {
                // Formulas index by position, so every value must equal its position.
                Object source = typeChecker.unwrap(interpreter.visit(node.arraySource));
                return source instanceof LazyArray && ((LazyArray) source).isIdentity();
            }
            Numeric start = Values.toNumeric(interpreter.visit(range.start));
            Numeric end = Values.toNumeric(interpreter.visit(range.end));
            if (start == null || end == null) {
                return false;
            }
            boolean ascending = start.compareTo(end) <= 0;
            if (range.step != null) {
                Numeric step = Values.toNumeric(interpreter.visit(range.step));
                if (step == null || step.compareTo(ascending ? ONE : Numeric.minusOne(1)) != 0) {
                    return false;
                }
            }
            return ascending || need == ArrayLoopGuard.ANY_DIRECTION;
        } catch (ProgramError e) {
            // A step that reads the loop variable cannot be evaluated here; the plain loop handles it.
            return false;
        }
    }

    /** Guarded sums (see SplitSumPattern). All totals are computed before any variable changes. */
    private Object trySplitSum(final ExecutionContext ctx, For node) {
        final SplitSumPattern p = SplitSumPattern.extract(node);
        if (p == null) {
            return null;
        }
        try {
            Object[] values = new Object[p.targets.size()];
            Numeric[] currents = new Numeric[p.targets.size()];
            for (int k = 0; k < values.length; k++) {
                values[k] = typeChecker.unwrap(ctx.getVariable(p.targets.get(k)));
                currents[k] = asSumStart(values[k], p.targets.get(k));
                if (currents[k] == null) {
                    return null;
                }
            }
            final LoopVariableBinding binding = resolveLoopVariableBinding(ctx, p.iterator);
            if (binding.typeInitialized) {
                lastDecline = "split sum matched, but the iterator `" + p.iterator
                        + "` was already declared with a type outside the loop";
                return null;
            }
            final Object startObj = interpreter.visit(p.start);
            Numeric start = Values.toNumeric(startObj);
            Numeric end = Values.toNumeric(interpreter.visit(p.end));
            Numeric step = p.step != null ? Values.toNumeric(interpreter.visit(p.step))
                    : (start != null && end != null && start.compareTo(end) > 0 ? Numeric.minusOne(1) : ONE);
            Numeric[] constants = new Numeric[p.constants.size()];
            for (int k = 0; k < constants.length; k++) {
                constants[k] = Values.toNumeric(interpreter.visit(p.constants.get(k)));
            }
            Numeric[] totals = SplitSum.sum(start, end, step, p.plan, constants, values.length,
                    new SplitSum.Evaluator() {
                        public Numeric term(int leaf, Numeric i) {
                            writeLoopVariable(ctx, binding, convertToAppropriateType(i, startObj));
                            Object v = typeChecker.unwrap(interpreter.visit(p.terms.get(leaf)));
                            if (v instanceof Numeric) return (Numeric) v;
                            if (v instanceof Long || v instanceof Integer || v instanceof Short || v instanceof Byte) {
                                return Numeric.fromLong(((Number) v).longValue());
                            }
                            return null;
                        }
                    });
            if (totals == null) {
                lastDecline = "split sum matched, but it needs a non-empty range of whole numbers, whole-number"
                        + " terms and fixed values, and remainder tests that repeat within 360 steps";
                return null;
            }
            Object result = currents[0];
            for (int k = 0; k < values.length; k++) {
                if (totals[k] != null) {
                    result = storeSum(ctx, p.targets.get(k), values[k], currents[k], totals[k]);
                }
            }
            if (LoopReport.isEnabled()) {
                lastTechnique = "closed-form split sum, " + p.plan.tests.size() + " condition(s), "
                        + p.targets.size() + " accumulator(s)";
            }
            return result;
        } catch (cod.vm.exception.EarlyFinException earlyFin) {
            throw earlyFin;
        } catch (BreakLoopException brk) {
            throw brk;
        } catch (Exception e) {
            DebugSystem.debug("OPTIMIZER", "Split sum not applied: " + e.getMessage());
            lastDecline = "split sum matched, but evaluating it failed: " + e.getMessage();
            return null;
        }
    }

    /** True when a loop nested in this body reuses a variable declared earlier. */
    private boolean declaresInnerIterator(ExecutionContext ctx, cod.compiler.ast.node.Block body) {
        if (body == null || body.statements == null) return false;
        for (cod.compiler.ast.node.Stmt s : body.statements) {
            if (s instanceof For) {
                For inner = (For) s;
                if (isDeclared(ctx, inner.iterator) || declaresInnerIterator(ctx, inner.body)) return true;
            } else if (s instanceof cod.compiler.ast.node.StmtIf) {
                cod.compiler.ast.node.StmtIf ifs = (cod.compiler.ast.node.StmtIf) s;
                if (declaresInnerIterator(ctx, ifs.thenBlock) || declaresInnerIterator(ctx, ifs.elseBlock)) return true;
            }
        }
        return false;
    }

    /** Writes the value the loop variable would hold after the reduced loop had run. */
    private void settleLoopVariable(ExecutionContext ctx, For node) {
        RangeLiteral range = PolynomialSumPattern.rangeOf(node);
        LoopVariableBinding binding = resolveLoopVariableBinding(ctx, node.iterator);
        if (range == null) {
            // Array formulas over a list variable: it is reduced only when each value equals its position.
            Object source = typeChecker.unwrap(interpreter.visit(node.arraySource));
            if (source instanceof LazyArray && ((LazyArray) source).size() > 0) {
                LazyArray array = (LazyArray) source;
                writeLoopVariable(ctx, binding, array.get(array.size() - 1));
            }
            return;
        }
        Object startObj = interpreter.visit(range.start);
        Numeric start = Values.toNumeric(startObj);
        Numeric end = Values.toNumeric(interpreter.visit(range.end));
        Numeric step = range.step != null ? Values.toNumeric(interpreter.visit(range.step))
                : (start != null && end != null && start.compareTo(end) > 0 ? Numeric.minusOne(1) : ONE);
        if (start == null || end == null || step == null) return;
        java.math.BigInteger a = new java.math.BigInteger(start.toString());
        java.math.BigInteger d = new java.math.BigInteger(end.toString()).subtract(a);
        java.math.BigInteger s = new java.math.BigInteger(step.toString());
        if (s.signum() == 0 || d.signum() * s.signum() < 0) return;
        Numeric last = Numeric.valueOf(a.add(d.divide(s).multiply(s)).toString());
        writeLoopVariable(ctx, binding, convertToAppropriateType(last, startObj));
    }

    /** accumulator + total, keeping a machine integer while the value fits; writes it back and returns it. */
    private Object storeSum(ExecutionContext ctx, String target, Object currentValue,
                            Numeric currentNumeric, Numeric total) {
        Numeric sum = currentNumeric.add(total);
        Object result = sum;
        if (currentValue instanceof Long || currentValue instanceof Integer) {
            if (sum.compareTo(Numeric.fromLong(Long.MIN_VALUE)) >= 0
                    && sum.compareTo(Numeric.fromLong(Long.MAX_VALUE)) <= 0) {
                long exact = sum.longValue();
                result = (currentValue instanceof Integer && exact >= Integer.MIN_VALUE
                        && exact <= Integer.MAX_VALUE) ? (Object) Integer.valueOf((int) exact)
                        : (Object) Long.valueOf(exact);
            }
        }
        ctx.setVariable(target, result);
        if (ctx.getSlotCount() > 0 && ctx.hasSlot(target)) {
            ctx.setSlotValue(target, result);
            ctx.markSlotAssigned(target);
        }
        return result;
    }

    /**
     * Sum of the term over loop `level` and everything nested inside it. Each outer iteration's
     * value is the sum of the level below, which is a polynomial in the outer iterator because the
     * inner bounds are invariant or linear in outer iterators (see PolynomialSumPattern.guards).
     */
    private Numeric sumLevel(final ExecutionContext ctx, final PolynomialSumPattern p,
                             final LoopVariableBinding[] bindings, final int level) {
        RangeLiteral range = PolynomialSumPattern.rangeOf(p.levels.get(level));
        final Object startObj = interpreter.visit(range.start);
        Numeric start = Values.toNumeric(startObj);
        Numeric end = Values.toNumeric(interpreter.visit(range.end));
        Numeric step = range.step != null ? Values.toNumeric(interpreter.visit(range.step))
                : (start != null && end != null && start.compareTo(end) > 0 ? Numeric.minusOne(1) : ONE);
        if (start == null || end == null || step == null) {
            return null;
        }
        // An inner `a to a-1 by 1` is empty.
        if (level > 0 && step.compareTo(ONE) == 0 && end.add(ONE).compareTo(start) == 0) {
            return Numeric.fromLong(0);
        }
        final boolean innermost = level == p.levels.size() - 1;
        return PolynomialSum.sum(start, end, step, p.degrees[level], new PolynomialSum.Term() {
            public Numeric eval(Numeric i) {
                writeLoopVariable(ctx, bindings[level], convertToAppropriateType(i, startObj));
                if (innermost) {
                    Object v = typeChecker.unwrap(interpreter.visit(p.term));
                    if (v instanceof Numeric) return (Numeric) v;
                    // A bare `i` (or a constant) evaluates to a machine integer, not a Numeric.
                    if (v instanceof Long || v instanceof Integer || v instanceof Short || v instanceof Byte) {
                        return Numeric.fromLong(((Number) v).longValue());
                    }
                    return null;
                }
                return sumLevel(ctx, p, bindings, level + 1);
            }
        });
    }

    public boolean shouldUseLazyExecution(long loopSize, boolean hasSideEffects) {
        if (loopSize < 0) {
            return false;
        }

        if (loopSize < LAZY_THRESHOLD) {
            return !hasSideEffects;
        }

        return true;
    }

    public long estimateLoopSize(For node, ExecutionContext ctx) {
        try {
            if (node.range != null) {
                RangeLiteral range = node.range;
                Object startObj = interpreter.visit(range.start);
                Object endObj = interpreter.visit(range.end);
                Numeric start = Values.toNumeric(startObj);
                Numeric end = Values.toNumeric(endObj);
                if (start == null || end == null) return -1;
                Numeric diff = end.subtract(start);
                Numeric step = start.compareTo(end) > 0 ? Numeric.minusOne(1) : Numeric.one(1);
                if (step.isZero()) return 0;
                Numeric steps = diff.divide(step);
                Numeric size = steps.add(Numeric.one(1));
                return size.longValue();
            } else if (node.arraySource != null) {
                Object arrayObj = interpreter.visit(node.arraySource);
                arrayObj = typeChecker.unwrap(arrayObj);

                if (arrayObj instanceof LazyArray) {
                    LazyArray arr = (LazyArray) arrayObj;
                    if (arr.hasPendingUpdates()) {
                        arr.commitUpdates();
                    }
                    return arr.size();
                } else if (arrayObj instanceof List) {
                    return ((List<?>) arrayObj).size();
                }
            }
        } catch (cod.vm.exception.EarlyFinException earlyFin) {
            throw earlyFin;
        } catch (BreakLoopException brk) {
            throw brk;
        } catch (Exception e) {
            DebugSystem.debug("LOOP", "Failed to estimate size: " + e.getMessage());
        }

        return -1;
    }

    public Object tryOptimizedExecution(For node, int loopId) {

        List<PatternHandler.PatternResult> vectorRecurrencePatterns = extractVectorLinearRecurrencePatterns(node);
        if (!vectorRecurrencePatterns.isEmpty()) {
            try {
                Object result = patternHandler.applyPatterns(node, vectorRecurrencePatterns);
                lastTechnique = "vector linear recurrence";
                ArrayTracker.markLoopOptimized(loopId);
                return result;
            } catch (cod.vm.exception.EarlyFinException earlyFin) {
                throw earlyFin;
            } catch (BreakLoopException brk) {
                throw brk;
            } catch (Exception e) {
                DebugSystem.debug("OPTIMIZER", "Vector recurrence pattern failed: " + e.getMessage());
            }
        }

        List<PatternHandler.PatternResult> multiArrayPatterns = extractMultiArraySequencePatterns(node);
        if (!multiArrayPatterns.isEmpty()) {
            try {
                Object result = patternHandler.applyPatterns(node, multiArrayPatterns);
                lastTechnique = "multi-array sequence formula";
                ArrayTracker.markLoopOptimized(loopId);
                return result;
            } catch (cod.vm.exception.EarlyFinException earlyFin) {
                throw earlyFin;
            } catch (BreakLoopException brk) {
                throw brk;
            } catch (Exception e) {
                DebugSystem.debug("OPTIMIZER", "Multi-array pattern failed: " + e.getMessage());
            }
        }

        AccumulationPattern recurrencePattern = PatternDetector.detectAccumulationPattern(node);
        boolean scalarSum = recurrencePattern != null
                && (recurrencePattern.type == AccumulationPattern.AccumulationType.FSUM
                    || recurrencePattern.type == AccumulationPattern.AccumulationType.NSUM);
        // Scalar sums have no target array: the array handler would run the loop and report "not
        // optimized", so skip it and let the flat-sum branch below (or the plain loop) handle them.
        if (recurrencePattern != null && !scalarSum
                && PatternDetector.isAccumulationPatternOptimizable(recurrencePattern)) {
            try {
                List<PatternHandler.PatternResult> patterns = new ArrayList<PatternHandler.PatternResult>();
                patterns.add(new PatternHandler.PatternResult(
                    PatternHandler.PatternType.ARRAY_RECURRENCE, 
                    recurrencePattern, 
                    recurrencePattern.stateVars.length > 0 ? null : null
                ));
                Object result = patternHandler.applyPatterns(node, patterns);
                lastTechnique = "linear recurrence formula (lazy array)";
                ArrayTracker.markLoopOptimized(loopId);
                return result;
            } catch (cod.vm.exception.EarlyFinException earlyFin) {
                throw earlyFin;
            } catch (BreakLoopException brk) {
                throw brk;
            } catch (Exception e) {
                DebugSystem.debug("OPTIMIZER", "Linear recurrence pattern failed: " + e.getMessage());
            }
        }

        SequencePattern.Pattern seqPattern =
            PatternDetector.detectSequencePattern(node.body.statements, node.iterator);
        if (seqPattern != null && PatternDetector.isSequencePatternOptimizable(seqPattern)) {
            try {
                List<PatternHandler.PatternResult> patterns = new ArrayList<PatternHandler.PatternResult>();
                patterns.add(new PatternHandler.PatternResult(PatternHandler.PatternType.SEQUENCE, seqPattern, seqPattern.targetArray));
                Object result = patternHandler.applyPatterns(node, patterns);
                lastTechnique = "sequence formula (lazy array)";
                ArrayTracker.markLoopOptimized(loopId);
                return result;
            } catch (cod.vm.exception.EarlyFinException earlyFin) {
                throw earlyFin;
            } catch (BreakLoopException brk) {
                throw brk;
            } catch (Exception e) {
                DebugSystem.debug("OPTIMIZER", "Sequence pattern failed: " + e.getMessage());
            }
        }

        List<PatternHandler.PatternResult> allPatterns = new ArrayList<PatternHandler.PatternResult>();
        for (Stmt stmt : node.body.statements) {
            if (stmt instanceof StmtIf) {
                StmtIf ifStmt = (StmtIf) stmt;
                List<ConditionalPattern> patterns = extractConditionalPatterns(ifStmt, node.iterator);
                for (ConditionalPattern pattern : patterns) {
                    if (pattern != null && pattern.isOptimizable()) {
                        allPatterns.add(new PatternHandler.PatternResult(PatternHandler.PatternType.CONDITIONAL, pattern, pattern.array));
                    }
                }
            }
        }

        if (!allPatterns.isEmpty()) {
            try {
                Object result = patternHandler.applyPatterns(node, allPatterns);
                lastTechnique = "conditional formula (lazy array)";
                ArrayTracker.markLoopOptimized(loopId);
                return result;
            } catch (cod.vm.exception.EarlyFinException earlyFin) {
                throw earlyFin;
            } catch (BreakLoopException brk) {
                throw brk;
            } catch (Exception e) {
                DebugSystem.debug("OPTIMIZER", "Conditional pattern failed: " + e.getMessage());
            }
        }
        AccumulationPattern accPattern = PatternDetector.detectAccumulationPattern(node);

        // Only flat sums are validated here. Nested sums and recurrences fall through to the normal loop.
        if (accPattern != null && accPattern.isOptimizable
                && accPattern.type == AccumulationPattern.AccumulationType.FSUM) {
            try {
                Object result = executeAccumulation(node, accPattern, interpreter.getCurrentContext());
                lastTechnique = "flat sum";
                return result;
            } catch (cod.vm.exception.EarlyFinException earlyFin) {
                throw earlyFin;
            } catch (BreakLoopException brk) {
                throw brk;
            } catch (Exception e) {
            }
        }        
        return null;
    }

    private Numeric evaluateBoundAsAutoStacking(Expr bound, ExecutionContext ctx) {
        if (bound == null) {
            return ZERO;
        }
        try {
            Object val = interpreter.visit(bound);
            val = typeChecker.unwrap(val);
            return Values.toNumeric(val);
        } catch (cod.vm.exception.EarlyFinException earlyFin) {
            throw earlyFin;
        } catch (BreakLoopException brk) {
            throw brk;
        } catch (Exception e) {
            DebugSystem.debug("OPTIMIZER", "Failed to evaluate bound: " + e.getMessage());
            return ZERO;
        }
    }

    private Object convertToOriginalType(Numeric value, Object original) {
        if (original instanceof Integer) {
            return Integer.valueOf((int) value.longValue());
        }
        if (original instanceof Long) {
            return Long.valueOf(value.longValue());
        }
        if (original instanceof Double) {
            return Double.valueOf(value.doubleValue());
        }
        if (original instanceof Float) {
            return Float.valueOf((float) value.doubleValue());
        }
        if (original instanceof Literal) {
            Literal lit = (Literal) original;
            if (lit.kind == Literal.Kind.INT) {
                return Integer.valueOf((int) value.longValue());
            }
            if (lit.kind == Literal.Kind.FLOAT) {
                return Double.valueOf(value.doubleValue());
            }
        }
        return value;
    }

    private Object executeAccumulation(For node, AccumulationPattern pattern, ExecutionContext ctx) {
        Numeric start, end, step;
        
        if (node.range != null) {
            RangeLiteral range = node.range;
            // The flat-sum formula below assumes a step of +/-1. A `by` clause changes which values
            // are summed, so such a loop must run normally (it used to sum every value: 1 to 100 by 2
            // gave 5050 instead of 2500).
            if (range.step != null) {
                return null;
            }
            Object startObj = interpreter.visit(range.start);
            Object endObj = interpreter.visit(range.end);
            start = Values.toNumeric(startObj);
            end = Values.toNumeric(endObj);
            step = start.compareTo(end) <= 0 ? ONE : Numeric.minusOne(1);
        } else if (node.arraySource != null) {
            Object source = interpreter.visit(node.arraySource);
            source = typeChecker.unwrap(source);
            if (source instanceof LazyArray) {
                start = ZERO;
                end = Numeric.fromLong(((LazyArray) source).size() - 1);
                step = ONE;
            } else if (source instanceof List) {
                start = ZERO;
                end = Numeric.fromLong(((List<?>) source).size() - 1);
                step = ONE;
            } else {
                return null;
            }
        } else {
            return null;
        }
        
        if (step.compareTo(ZERO) <= 0) {
            return null;
        }

        // Over an array the iterator is the element, not the index. The closed form below sums the
        // iterator over start..end, which is only the element sum when the element equals its index.
        // So an array loop may only use it when the body ignores the iterator (a constant addend,
        // such as a counter); otherwise it must run normally.
        if (node.range == null && pattern.type == AccumulationPattern.AccumulationType.FSUM
                && pattern.constantExpr == null) {
            return null;
        }

        Numeric[] initialValues = new Numeric[pattern.stateVars.length];
        for (int i = 0; i < pattern.stateVars.length; i++) {
            Object val = ctx.getVariable(pattern.stateVars[i]);
            if (val == null) {
                return null;
            }
            initialValues[i] = Values.toNumeric(val);
        }
        
        Numeric result;
        
        switch (pattern.type) {
            case FSUM:
                if (pattern.constantExpr != null) {
                    Numeric constValue = Values.toNumeric(
                        interpreter.visit(pattern.constantExpr)
                    );
                    Numeric iterations = end.subtract(start).divide(step).add(ONE);
                    result = initialValues[0].add(constValue.multiply(iterations));
                } else {
                    AccumulationFormula sumFormula = new AccumulationFormula(
                        pattern.polynomialCoeffs, initialValues[0], start, end, step
                    );
                    result = sumFormula.evaluate();
                }
                break;
                
            case FREC:
                Numeric diff = end.subtract(start);
                Numeric steps = diff.divide(step);
                Numeric iterations = steps;
                
                AccumulationFormula recFormula = new AccumulationFormula(
                    pattern.recurrenceCoeffs, initialValues
                );
                result = recFormula.evaluate(iterations);
                break;
                
            case NSUM:
                List<Numeric> bounds = new ArrayList<Numeric>();
                for (Expr boundExpr : pattern.nestedBounds) {
                    bounds.add(evaluateBoundAsAutoStacking(boundExpr, ctx));
                }
                
                AccumulationFormula nestedFormula = new AccumulationFormula(
                    bounds, pattern.nestedFactorCoeffs, pattern.isProductOfSums, initialValues[0]
                );
                result = nestedFormula.evaluate();
                break;
                
            case NREC:
                Numeric[] dimBounds = new Numeric[pattern.dimensions];
                for (int i = 0; i < pattern.dimensions; i++) {
                    dimBounds[i] = evaluateBoundAsAutoStacking(pattern.dimBounds.get(i), ctx);
                }
                
                Numeric[][][] ndCoeffs = pattern.ndCoeffs;
                Numeric[] ndInitialState = new Numeric[pattern.ndInitialState.length];
                for (int i = 0; i < ndInitialState.length; i++) {
                    ndInitialState[i] = pattern.ndInitialState[i];
                }
                
                AccumulationFormula ndFormula = new AccumulationFormula(
                    pattern.dimensions, dimBounds, ndCoeffs, ndInitialState
                );
                result = ndFormula.evaluate();
                break;
                
            case VEC:
                Numeric iterationsVec = end.subtract(start).divide(step).add(ONE);
                
                Numeric[][][] vecCoeffs = pattern.vectorCoeffs;
                Numeric[] vecConstants = pattern.vectorConstants;
                Numeric[][] seedValues = pattern.vectorSeedValues;
                
                AccumulationFormula vecFormula = new AccumulationFormula(
                    pattern.vectorDim, pattern.vectorOrder, vecCoeffs, vecConstants, seedValues
                );
                result = vecFormula.evaluate(iterationsVec);
                break;
                
            default:
                return null;
        }
        
        Object finalResult = convertToOriginalType(result, ctx.getVariable(pattern.stateVars[0]));
        ctx.setVariable(pattern.stateVars[0], finalResult);
        
        if (ctx.getSlotCount() > 0 && ctx.hasSlot(pattern.stateVars[0])) {
            ctx.setSlotValue(pattern.stateVars[0], finalResult);
            ctx.markSlotAssigned(pattern.stateVars[0]);
        }
        
        return finalResult;
    }

    public Object executeRangeLoop(ExecutionContext ctx, For node, String iter) {
        RangeLiteral range = node.range;
        if (range == null) {
            throw new ProgramError("Invalid range in for loop: missing range literal");
        }
        
        Object startObj = interpreter.visit(range.start);
        Object endObj = interpreter.visit(range.end);
        Numeric start = Values.toNumeric(startObj);
        Numeric end = Values.toNumeric(endObj);
        if (start == null || end == null) {
            throw new ProgramError("Range start or end could not be evaluated");
        }
        
        Expr stepExpr = range.step;
        // The step is read once, before the loop starts (spec 3.x): a name equal to the loop variable
        // means a variable declared earlier, or 0.
        Numeric fixedStep = stepExpr != null ? evaluateRangeStep(stepExpr, ctx, iter) : null;
        
        LoopVariableBinding binding = resolveLoopVariableBinding(ctx, iter);
        Numeric current = start;
        boolean increasing = start.compareTo(end) <= 0;
        // A one-point range with a negative step still has its one value, as in compiled mode.
        if (fixedStep != null && fixedStep.isNegative() && start.compareTo(end) == 0) increasing = false;
        Numeric defaultStep = increasing ? ONE : Numeric.minusOne(1);
        // Without an explicit step, a range whose start is above its end counts down by 1
        // (spec decision; compiled mode always did this).

        long iterationCount = 0;
        final long MAX_ITERATIONS = 100_000_000L;
        
        while (true) {
            if (increasing && current.compareTo(end) > 0) break;
            if (!increasing && current.compareTo(end) < 0) break;
            
            Numeric step;
            if (stepExpr != null) {
                step = fixedStep;
                if (step == null) {
                    step = defaultStep;
                }
                if (step.isZero()) {
                    throw new ProgramError("Loop step cannot be zero");
                }
                if (increasing && step.isNegative()) {
                    break;
                }
                if (!increasing && step.isPositive()) {
                    break;
                }
            } else {
                step = defaultStep;
            }
            
            try {
            
                executeIteration(ctx, node, current, startObj, binding);
            
            } catch (BreakLoopException e) {
            
                if (!e.endsLoop(node.iterator)) throw e;
                            break;
            
            }
            
            if (!ctx.slotsInCurrentPath.isEmpty()
            
                && interpreter.shouldReturnEarly(ctx.getSlotValues(), ctx.slotsInCurrentPath)) {
            
                break;
            
            }
            current = current.add(step);
            
            iterationCount++;
            if (iterationCount > MAX_ITERATIONS) {
                throw new ProgramError("Loop exceeded maximum iterations (" + MAX_ITERATIONS + "). Possible infinite loop.");
            }
        }
        return null;
    }

    public Object executeForLoopWithStep(For node) {
        if (node == null) {
            throw new InternalError("executeForLoopWithStep called with null node");
        }
        
        ExecutionContext ctx = interpreter.getCurrentContext();
        
        if (node.range != null) {
            RangeLiteral range = node.range;
            
            Object startObj = interpreter.visit(range.start);
            Object endObj = interpreter.visit(range.end);
            Numeric start = Values.toNumeric(startObj);
            Numeric end = Values.toNumeric(endObj);
            
            if (start == null || end == null) {
                throw new ProgramError("Range start or end could not be evaluated");
            }
            
            Numeric current = start;
            boolean increasing = start.compareTo(end) <= 0;
            final Numeric fixedStep = evaluateRangeStep(node.step, ctx, node.iterator);
            
            LoopVariableBinding binding = resolveLoopVariableBinding(ctx, node.iterator);
            
            long iterationCount = 0;
            final long MAX_ITERATIONS = 100_000_000L;
            
            while (true) {
                if (increasing && current.compareTo(end) > 0) break;
                if (!increasing && current.compareTo(end) < 0) break;
                
                Numeric step = fixedStep;
                
                if (step.isZero()) {
                    throw new ProgramError("Loop step cannot be zero");
                }
                
                if (increasing && step.isNegative()) {
                    break;
                }
                if (!increasing && step.isPositive()) {
                    break;
                }
                
                try {
                
                    executeIteration(ctx, node, current, startObj, binding);
                
                } catch (BreakLoopException e) {
                
                    if (!e.endsLoop(node.iterator)) throw e;
                                    break;
                
                }
                
                if (!ctx.slotsInCurrentPath.isEmpty()
                
                    && interpreter.shouldReturnEarly(ctx.getSlotValues(), ctx.slotsInCurrentPath)) {
                
                    break;
                
                }
                current = current.add(step);
                
                iterationCount++;
                if (iterationCount > MAX_ITERATIONS) {
                    throw new ProgramError("Loop exceeded maximum iterations (" + MAX_ITERATIONS + "). Possible infinite loop.");
                }
            }
            return null;
        }
        
        if (node.arraySource != null && node.step != null) {
            return executeArrayLoopWithStep(node, ctx);
        }
        
        return executeForLoop(node);
    }

    private Object executeArrayLoopWithStep(For node, ExecutionContext ctx) {
        Object arrayObj = interpreter.visit(node.arraySource);
        arrayObj = typeChecker.unwrap(arrayObj);
        
        Numeric stepValue = evaluateStepExpression(node.step, Numeric.fromLong(0), ctx, node.iterator);
        long step = stepValue.longValue();
        
        if (step <= 0) {
            throw new ProgramError("Array step must be positive");
        }
        
        LoopVariableBinding binding = resolveLoopVariableBinding(ctx, node.iterator);
        
        if (arrayObj instanceof String) {
            arrayObj = ArrayHandler.characters((String) arrayObj);
        }
        
        if (arrayObj instanceof LazyArray) {
            LazyArray natural = (LazyArray) arrayObj;
            long size = natural.size();
            for (long i = 0; i < size; i += step) {
                Object currentValue = natural.get(i);
                writeLoopVariable(ctx, binding, currentValue);
                try {
                    executeLoopBody(ctx, node);
                } catch (BreakLoopException e) {
                    if (!e.endsLoop(node.iterator)) throw e;
                    break;
                }
                if (!ctx.slotsInCurrentPath.isEmpty()
                    && interpreter.shouldReturnEarly(ctx.getSlotValues(), ctx.slotsInCurrentPath)) {
                    break;
                }
            }
        } else if (arrayObj instanceof List) {
            List<Object> list = (List<Object>) arrayObj;
            for (int i = 0; i < list.size(); i += (int) step) {
                Object currentValue = list.get(i);
                writeLoopVariable(ctx, binding, currentValue);
                try {
                    executeLoopBody(ctx, node);
                } catch (BreakLoopException e) {
                    if (!e.endsLoop(node.iterator)) throw e;
                    break;
                }
                if (!ctx.slotsInCurrentPath.isEmpty()
                    && interpreter.shouldReturnEarly(ctx.getSlotValues(), ctx.slotsInCurrentPath)) {
                    break;
                }
            }
        } else {
            throw new ProgramError("Cannot iterate over: " +
                (arrayObj != null ? arrayObj.getClass().getSimpleName() : "null"));
        }
        return null;
    }

    /** for x of r, where r is a range value: iterate the values of the range, not the range object itself. */
    private Object executeRangeValuesLoop(ExecutionContext ctx, For node, cod.runtime.Ranges.RangeSpec spec) {
        LoopVariableBinding binding = resolveLoopVariableBinding(ctx, node.iterator);
        long size = spec.size();
        for (long i = 0; i < size; i++) {
            Object value = (spec.mutations != null && spec.mutations.containsKey(Long.valueOf(i)))
                ? spec.mutations.get(Long.valueOf(i))
                : spec.get(i);
            writeLoopVariable(ctx, binding, value);
            try {
                executeLoopBody(ctx, node);
            } catch (BreakLoopException e) {
                if (!e.endsLoop(node.iterator)) throw e;
                break;
            }
            if (!ctx.slotsInCurrentPath.isEmpty()
                && interpreter.shouldReturnEarly(ctx.getSlotValues(), ctx.slotsInCurrentPath)) {
                break;
            }
        }
        return null;
    }

    /** True when name is a variable in scope (loop variables are removed when their loop ends). */
    private boolean isDeclared(ExecutionContext ctx, String name) {
        for (int i = ctx.getScopeDepth() - 1; i >= 0; i--) {
            Map<String, Object> scope = ctx.getScope(i);
            if (scope != null && scope.containsKey(name)) return true;
        }
        return false;
    }

    /**
     * A range step, evaluated once before the loop. The loop variable does not exist yet, so a name equal
     * to it means a variable declared earlier, and 0 when there is none.
     */
    private Numeric evaluateRangeStep(Expr stepExpr, ExecutionContext ctx, String iterator) {
        Numeric zero = Numeric.fromLong(0);
        if (iterator == null || isDeclared(ctx, iterator)) {
            return evaluateStepExpression(stepExpr, null, ctx, iterator);
        }
        return evaluateStepExpression(stepExpr, zero, ctx, iterator);
    }

    private Numeric evaluateStepExpression(Expr stepExpr, Numeric current, ExecutionContext ctx, String iterator) {
        ExecutionContext stepCtx = new ExecutionContext(
            ctx.objectInstance,
            new HashMap<String, Object>(),
            null,
            null,
            typeChecker
        );
        
        for (int i = 0; i < ctx.getScopeDepth(); i++) {
            Map<String, Object> scope = ctx.getScope(i);
            if (scope != null) {
                if (i >= stepCtx.getScopeDepth()) {
                    stepCtx.pushScope();
                }
                stepCtx.getScope(i).putAll(scope);
            }
        }
        
        if (current != null) {
            stepCtx.setVariable(iterator, current);
            stepCtx.setVariable("_", current);
        }
        
        interpreter.pushContext(stepCtx);
        try {
            Object result = interpreter.visit(stepExpr);
            return Values.toNumeric(result);
        } finally {
            interpreter.popContext();
        }
    }

    private class LoopVariableBinding {
        final String name;
        final int valueScopeIndex;
        final int typeScopeIndex;
        boolean typeInitialized;

        LoopVariableBinding(String name, int valueScopeIndex, int typeScopeIndex, boolean typeInitialized) {
            this.name = name;
            this.valueScopeIndex = valueScopeIndex;
            this.typeScopeIndex = typeScopeIndex;
            this.typeInitialized = typeInitialized;
        }
    }

    private LoopVariableBinding resolveLoopVariableBinding(ExecutionContext ctx, String iter) {
        int valueScopeIndex = ctx.resolveVariableScopeIndex(iter);
        int typeScopeIndex = ctx.resolveVariableTypeScopeIndex(iter);
        String existingType = ctx.getVariableTypeAtScope(typeScopeIndex, iter);
        return new LoopVariableBinding(iter, valueScopeIndex, typeScopeIndex, existingType != null);
    }

    private void writeLoopVariable(ExecutionContext ctx, LoopVariableBinding binding, Object value) {
        ctx.setVariableAtScope(binding.valueScopeIndex, binding.name, value);
    }

    private void executeIteration(ExecutionContext ctx, For node, Numeric current, Object startObj, LoopVariableBinding binding) {
        try {
            Object currentValue = convertToAppropriateType(current, startObj);
            writeLoopVariable(ctx, binding, currentValue);
            if (!binding.typeInitialized) {
                String inferredType = (current.fitsInLimbs(1) &&
                    (current.getWords()[0] & 0x7FFFFFFFFFFFFFFFL) < Long.MAX_VALUE)
                    ? TokenType.Keyword.INT.toString() : TokenType.Keyword.FLOAT.toString();
                ctx.setVariableTypeAtScope(binding.typeScopeIndex, binding.name, inferredType);
                binding.typeInitialized = true;
            }
            executeLoopBody(ctx, node);
        } catch (BreakLoopException e) {
            throw e;
        } catch (ProgramError e) {
            throw e;
        } catch (cod.vm.exception.EarlyFinException earlyFin) {
            throw earlyFin;
        } catch (Exception e) {
            throw new InternalError("Loop iteration failed", e);
        }
    }

    public void executeLoopBody(ExecutionContext ctx, For node) {
        ctx.pushScope();
        try {
            for (Stmt s : node.body.statements) {
                try {
                    if (s instanceof ExprStmt) {
                        ExprStmt exprStmt = (ExprStmt) s;
                        interpreter.visit(exprStmt.expr);
                    } else {
                        interpreter.visit(s);
                    }
                } catch (SkipIterationException e) {
                    break;
                } catch (BreakLoopException e) {
                    if (e.getTargetIterator() != null && !e.getTargetIterator().equals(node.iterator)) {
                        throw e;
                    }
                    throw e;
                }

                if (!ctx.slotsInCurrentPath.isEmpty()
                    && interpreter.shouldReturnEarly(ctx.getSlotValues(), ctx.slotsInCurrentPath)) {
                    return;
                }
            }
        } catch (BreakLoopException e) {
            throw e;
        } catch (ProgramError e) {
            throw e;
        } catch (cod.vm.exception.EarlyFinException earlyFin) {
            throw earlyFin;
        } catch (Exception e) {
            throw new InternalError("Loop body execution failed", e);
        } finally {
            ctx.popScope();
        }
    }

    private Object convertToAppropriateType(Numeric value, Object original) {
        if (original instanceof Integer || original instanceof Long) {
            if (value.fitsInLimbs(1)) {
                try {
                    return (int) value.longValue();
                } catch (ArithmeticException e) {
                    return value.longValue();
                }
            }
        }
        if (original instanceof Literal) {
            Literal lit = (Literal) original;
            if (lit.kind == Literal.Kind.INT && value.fitsInLimbs(1)) {
                try {
                    return (int) value.longValue();
                } catch (ArithmeticException e) {
                    return value.longValue();
                }
            }
        }
        return value;
    }

    private Numeric toNumericLiteral(Expr expr) {
        if (expr instanceof Literal) {
            Literal lit = (Literal) expr;
            if (lit.kind == Literal.Kind.INT || lit.kind == Literal.Kind.FLOAT) {
                return (Numeric) lit.value;
            }
            return null;
        }
        if (expr instanceof Unary) {
            Unary unary = (Unary) expr;
            if ("-".equals(unary.op)) {
                Numeric inner = toNumericLiteral(unary.operand);
                if (inner == null) return null;
                return Numeric.fromLong(0L).subtract(inner);
            }
            if ("+".equals(unary.op)) {
                return toNumericLiteral(unary.operand);
            }
        }
        return null;
    }

    public List<PatternHandler.PatternResult> extractVectorLinearRecurrencePatterns(For node) {
        List<PatternHandler.PatternResult> results = new ArrayList<PatternHandler.PatternResult>();
        if (node == null || node.body == null || node.body.statements == null) {
            return results;
        }

        List<Assign> assignments = collectVectorAssignments(node);
        if (assignments.size() < MIN_VECTOR_SEQUENCES || assignments.size() > MAX_VECTOR_SEQUENCES) {
            return results;
        }

        List<String> orderedTargets = new ArrayList<String>();
        List<Expr> targetExprs = new ArrayList<Expr>();
        List<LazyArray> targetArrays = new ArrayList<LazyArray>();
        Map<String, Integer> targetIndexByName = new LinkedHashMap<String, Integer>();

        for (Assign assignment : assignments) {
            IndexAccess leftAccess = (IndexAccess) assignment.left;
            Identifier targetId = (Identifier) leftAccess.array;
            String targetName = targetId.name;
            if (targetIndexByName.containsKey(targetName)) {
                return new ArrayList<PatternHandler.PatternResult>();
            }
            Object resolved = interpreter.visit(targetId);
            resolved = typeChecker.unwrap(resolved);
            if (!(resolved instanceof LazyArray)) {
                return new ArrayList<PatternHandler.PatternResult>();
            }
            orderedTargets.add(targetName);
            targetExprs.add(targetId);
            targetArrays.add((LazyArray) resolved);
            targetIndexByName.put(targetName, targetIndexByName.size());
        }

        long expectedSize = targetArrays.get(0).size();
        for (int i = 1; i < targetArrays.size(); i++) {
            if (targetArrays.get(i).size() != expectedSize) {
                return new ArrayList<PatternHandler.PatternResult>();
            }
        }

        int dimension = assignments.size();
        Numeric[][][] coeffByLag = new Numeric[dimension][MAX_SUPPORTED_LAG + 1][dimension];
        Numeric[] constants = new Numeric[dimension];
        for (int row = 0; row < dimension; row++) {
            constants[row] = Numeric.fromLong(0L);
            for (int lag = 0; lag <= MAX_SUPPORTED_LAG; lag++) {
                for (int col = 0; col < dimension; col++) {
                    coeffByLag[row][lag][col] = Numeric.fromLong(0L);
                }
            }
        }

        int maxLag = 0;
        for (int row = 0; row < assignments.size(); row++) {
            Assign assign = assignments.get(row);
            Numeric[] constantRef = new Numeric[]{Numeric.fromLong(0L)};
            if (!collectVectorLinearTerms(
                assign.right,
                targetIndexByName,
                node.iterator,
                coeffByLag[row],
                constantRef,
                Numeric.fromLong(1L))) {
                return new ArrayList<PatternHandler.PatternResult>();
            }
            constants[row] = constantRef[0];
        }

        for (int row = 0; row < dimension; row++) {
            boolean hasDependency = false;
            for (int lag = 1; lag <= MAX_SUPPORTED_LAG; lag++) {
                for (int col = 0; col < dimension; col++) {
                    if (!coeffByLag[row][lag][col].isZero()) {
                        hasDependency = true;
                        if (lag > maxLag) maxLag = lag;
                    }
                }
            }
            if (!hasDependency) {
                return new ArrayList<PatternHandler.PatternResult>();
            }
        }
        if (maxLag <= 0) {
            return new ArrayList<PatternHandler.PatternResult>();
        }

        long[] bounds = resolveLoopBounds(node);
        if (bounds == null) {
            return new ArrayList<PatternHandler.PatternResult>();
        }
        long min = bounds[0];
        long max = bounds[1];
        long recurrenceStart = min;
        if (recurrenceStart < maxLag) {
            recurrenceStart = maxLag;
        }
        if (recurrenceStart > max) {
            return new ArrayList<PatternHandler.PatternResult>();
        }

        long seedStart = recurrenceStart - maxLag;
        Numeric[][] seedValues = new Numeric[dimension][maxLag];
        for (int seq = 0; seq < dimension; seq++) {
            LazyArray arr = targetArrays.get(seq);
            for (int offset = 0; offset < maxLag; offset++) {
                long seedIndex = seedStart + offset;
                Object seedObj = arr.get(seedIndex);
                Numeric seedNum = Values.toNumeric(seedObj);
                if (seedNum == null) {
                    return new ArrayList<PatternHandler.PatternResult>();
                }
                seedValues[seq][offset] = seedNum;
            }
        }

        Numeric[][][] flatCoefficients = new Numeric[dimension][dimension * maxLag][1];
        for (int row = 0; row < dimension; row++) {
            for (int lag = 1; lag <= maxLag; lag++) {
                for (int col = 0; col < dimension; col++) {
                    int flatCol = ((lag - 1) * dimension) + col;
                    flatCoefficients[row][flatCol][0] = coeffByLag[row][lag][col];
                }
            }
        }

        AccumulationPattern accPattern = new AccumulationPattern(
            AccumulationPattern.AccumulationType.VEC,
            orderedTargets.toArray(new String[dimension]),
            dimension,
            maxLag,
            flatCoefficients,
            constants,
            seedValues,
            orderedTargets
        );

        for (Expr targetExpr : targetExprs) {
            results.add(new PatternHandler.PatternResult(
                PatternHandler.PatternType.VECTOR_RECURRENCE,
                accPattern,
                targetExpr
            ));
        }
        return results;
    }

    private boolean collectVectorLinearTerms(
        Expr expr,
        Map<String, Integer> targetIndexByName,
        String iterator,
        Numeric[][] coefficientsByLagAndSequence,
        Numeric[] constant,
        Numeric sign
    ) {
        if (expr == null) return false;

        if (expr instanceof BinaryOp) {
            BinaryOp bin = (BinaryOp) expr;
            if ("+".equals(bin.op)) {
                return collectVectorLinearTerms(bin.left, targetIndexByName, iterator, coefficientsByLagAndSequence, constant, sign) &&
                    collectVectorLinearTerms(bin.right, targetIndexByName, iterator, coefficientsByLagAndSequence, constant, sign);
            }
            if ("-".equals(bin.op)) {
                return collectVectorLinearTerms(bin.left, targetIndexByName, iterator, coefficientsByLagAndSequence, constant, sign) &&
                    collectVectorLinearTerms(bin.right, targetIndexByName, iterator, coefficientsByLagAndSequence, constant,
                        sign.multiply(Numeric.fromLong(-1L)));
            }
            if ("*".equals(bin.op)) {
                VectorTermRef ref = extractIndexedVectorTerm(bin.left, targetIndexByName, iterator);
                Numeric scalar = toNumericLiteral(bin.right);
                if (ref == null || scalar == null) {
                    ref = extractIndexedVectorTerm(bin.right, targetIndexByName, iterator);
                    scalar = toNumericLiteral(bin.left);
                }
                if (ref != null && scalar != null) {
                    Numeric delta = sign.multiply(scalar);
                    coefficientsByLagAndSequence[ref.lag][ref.sequenceIndex] =
                        coefficientsByLagAndSequence[ref.lag][ref.sequenceIndex].add(delta);
                    return true;
                }
                return false;
            }
            return false;
        }

        VectorTermRef ref = extractIndexedVectorTerm(expr, targetIndexByName, iterator);
        if (ref != null) {
            coefficientsByLagAndSequence[ref.lag][ref.sequenceIndex] =
                coefficientsByLagAndSequence[ref.lag][ref.sequenceIndex].add(sign);
            return true;
        }

        Numeric literal = toNumericLiteral(expr);
        if (literal != null) {
            constant[0] = constant[0].add(sign.multiply(literal));
            return true;
        }

        return false;
    }

    private static class VectorTermRef {
        final int lag;
        final int sequenceIndex;
        VectorTermRef(int lag, int sequenceIndex) {
            this.lag = lag;
            this.sequenceIndex = sequenceIndex;
        }
    }

    private VectorTermRef extractIndexedVectorTerm(
        Expr expr,
        Map<String, Integer> targetIndexByName,
        String iterator
    ) {
        if (!(expr instanceof IndexAccess)) {
            return null;
        }
        IndexAccess access = (IndexAccess) expr;
        if (!(access.array instanceof Identifier)) {
            return null;
        }
        String arrayName = ((Identifier) access.array).name;
        Integer sequenceIndex = targetIndexByName.get(arrayName);
        if (sequenceIndex == null) {
            return null;
        }
        int lag = extractLag(access.singleIndex(), iterator);
        if (lag <= 0 || lag > MAX_SUPPORTED_LAG) {
            return null;
        }
        return new VectorTermRef(lag, sequenceIndex.intValue());
    }

    private List<Assign> collectVectorAssignments(For node) {
        List<Assign> assignments = new ArrayList<Assign>();
        if (node == null || node.body == null || node.body.statements == null) {
            return assignments;
        }
        for (Stmt stmt : node.body.statements) {
            if (!(stmt instanceof Assign)) {
                return new ArrayList<Assign>();
            }
            Assign assign = (Assign) stmt;
            if (assign.isMulti() || assign.isDeclaration) {
                return new ArrayList<Assign>();
            }
            if (!(assign.left instanceof IndexAccess)) {
                return new ArrayList<Assign>();
            }
            IndexAccess access = (IndexAccess) assign.left;
            if (!(access.array instanceof Identifier) || !(access.singleIndex() instanceof Identifier)) {
                return new ArrayList<Assign>();
            }
            Identifier idx = (Identifier) access.singleIndex();
            if (!node.iterator.equals(idx.name)) {
                return new ArrayList<Assign>();
            }
            assignments.add(assign);
        }
        return assignments;
    }

    private int extractLag(Expr indexExpr, String iterator) {
        if (indexExpr instanceof BinaryOp) {
            BinaryOp bin = (BinaryOp) indexExpr;
            if ("-".equals(bin.op) && bin.left instanceof Identifier &&
                iterator.equals(((Identifier) bin.left).name)) {
                Numeric n = toNumericLiteral(bin.right);
                if (n == null) return -1;
                long lag = n.longValue();
                if (lag <= 0 || lag > Integer.MAX_VALUE) return -1;
                return (int) lag;
            }
        }
        return -1;
    }

    private long[] resolveLoopBounds(For node) {
        if (node == null) return null;
        if (node.range != null) {
            RangeLiteral range = node.range;
            try {
                Object startObj = interpreter.visit(range.start);
                Object endObj = interpreter.visit(range.end);
                long start = Values.toLongExact(startObj);
                long end = Values.toLongExact(endObj);
                return new long[]{Math.min(start, end), Math.max(start, end)};
            } catch (cod.vm.exception.EarlyFinException earlyFin) {
                throw earlyFin;
            } catch (BreakLoopException brk) {
                throw brk;
            } catch (Exception e) {
                return null;
            }
        }
        if (node.arraySource != null) {
            Object sourceObj = interpreter.visit(node.arraySource);
            sourceObj = typeChecker.unwrap(sourceObj);
            if (sourceObj instanceof LazyArray) {
                LazyArray sourceArr = (LazyArray) sourceObj;
                if (sourceArr.size() > 0) {
                    return new long[]{0L, sourceArr.size() - 1L};
                }
            } else if (sourceObj instanceof List) {
                List<?> list = (List<?>) sourceObj;
                if (!list.isEmpty()) {
                    return new long[]{0L, list.size() - 1L};
                }
            }
        }
        return null;
    }

    public List<PatternHandler.PatternResult> extractMultiArraySequencePatterns(For node) {
        List<PatternHandler.PatternResult> results = new ArrayList<PatternHandler.PatternResult>();
        if (node == null || node.body == null || node.body.statements == null) {
            return results;
        }

        List<Stmt> statements = node.body.statements;
        if (statements.size() < 2) {
            return results;
        }

        List<String> orderedTargets = new ArrayList<String>();
        List<Assign> orderedAssignments = new ArrayList<Assign>();

        for (Stmt stmt : statements) {
            if (!(stmt instanceof Assign)) {
                return new ArrayList<PatternHandler.PatternResult>();
            }

            Assign assign = (Assign) stmt;
            if (assign.isMulti() || assign.isDeclaration) {
                return new ArrayList<PatternHandler.PatternResult>();
            }
            if (!(assign.left instanceof IndexAccess)) {
                return new ArrayList<PatternHandler.PatternResult>();
            }

            IndexAccess indexAccess = (IndexAccess) assign.left;
            if (!(indexAccess.array instanceof Identifier) || !(indexAccess.singleIndex() instanceof Identifier)) {
                return new ArrayList<PatternHandler.PatternResult>();
            }

            Identifier index = (Identifier) indexAccess.singleIndex();
            if (!node.iterator.equals(index.name)) {
                return new ArrayList<PatternHandler.PatternResult>();
            }

            String targetName = ((Identifier) indexAccess.array).name;
            if (orderedTargets.contains(targetName)) {
                return new ArrayList<PatternHandler.PatternResult>();
            }

            orderedTargets.add(targetName);
            orderedAssignments.add(assign);
        }

        for (int i = 0; i < orderedAssignments.size(); i++) {
            Assign assign = orderedAssignments.get(i);
            IndexAccess indexAccess = (IndexAccess) assign.left;
            Identifier targetArray = (Identifier) indexAccess.array;

            Set<String> refs = new HashSet<String>();
            collectIndexedArrayRefs(assign.right, node.iterator, refs);

            for (String ref : refs) {
                int refIndex = orderedTargets.indexOf(ref);
                if (refIndex == -1 || refIndex > i) {
                    return new ArrayList<PatternHandler.PatternResult>();
                }
            }

            List<SequencePattern.Step> steps = new ArrayList<SequencePattern.Step>();
            steps.add(new SequencePattern.Step(null, assign.right));
            SequencePattern.Pattern pattern = new SequencePattern.Pattern(steps, targetArray, node.iterator);
            results.add(new PatternHandler.PatternResult(PatternHandler.PatternType.SEQUENCE, pattern, targetArray));
        }

        return results;
    }

    private void collectIndexedArrayRefs(Expr expr, String iterator, Set<String> refs) {
        if (expr == null || refs == null) {
            return;
        }

        if (expr instanceof IndexAccess) {
            IndexAccess access = (IndexAccess) expr;
            if (access.array instanceof Identifier && access.singleIndex() instanceof Identifier) {
                Identifier idx = (Identifier) access.singleIndex();
                if (iterator.equals(idx.name)) {
                    refs.add(((Identifier) access.array).name);
                }
            }
            collectIndexedArrayRefs(access.array, iterator, refs);
            for (Expr index : access.indices) collectIndexedArrayRefs(index, iterator, refs);
            return;
        }

        if (expr instanceof BinaryOp) {
            BinaryOp bin = (BinaryOp) expr;
            collectIndexedArrayRefs(bin.left, iterator, refs);
            collectIndexedArrayRefs(bin.right, iterator, refs);
            return;
        }

        if (expr instanceof Unary) {
            collectIndexedArrayRefs(((Unary) expr).operand, iterator, refs);
            return;
        }

        if (expr instanceof MethodCall) {
            MethodCall call = (MethodCall) expr;
            if (call.exprArgs != null) {
                for (Expr arg : call.exprArgs) {
                    collectIndexedArrayRefs(arg, iterator, refs);
                }
            }
            return;
        }

        if (expr instanceof TypeCast) {
            collectIndexedArrayRefs(((TypeCast) expr).expression, iterator, refs);
            return;
        }

        if (expr instanceof PropertyAccess) {
            PropertyAccess prop = (PropertyAccess) expr;
            collectIndexedArrayRefs(prop.left, iterator, refs);
            collectIndexedArrayRefs(prop.right, iterator, refs);
            return;
        }

        if (expr instanceof Tuple) {
            Tuple tuple = (Tuple) expr;
            if (tuple.elements != null) {
                for (Expr elem : tuple.elements) {
                    collectIndexedArrayRefs(elem, iterator, refs);
                }
            }
            return;
        }

        if (expr instanceof Array) {
            Array array = (Array) expr;
            if (array.elements != null) {
                for (Expr elem : array.elements) {
                    collectIndexedArrayRefs(elem, iterator, refs);
                }
            }
        }
    }

    public List<ConditionalPattern> extractConditionalPatterns(StmtIf ifStmt, String iterator) {
        try {
            return ConditionalPattern.extractAll(ifStmt, iterator);
        } catch (cod.vm.exception.EarlyFinException earlyFin) {
            throw earlyFin;
        } catch (BreakLoopException brk) {
            throw brk;
        } catch (Exception e) {
            DebugSystem.debug("OPTIMIZER", "Failed to extract conditional pattern: " + e.getMessage());
            return new ArrayList<ConditionalPattern>();
        }
    }
}