// ArrayHandler.java - Full file without HandlerBase
package cod.vm.handler;

import cod.runtime.Values;

import cod.compiler.ast.node.*;
import cod.vm.types.TypeChecker;
import cod.error.InternalError;
import cod.error.ProgramError;
import cod.vm.context.Evaluator;
import cod.vm.exception.BreakLoopException;
import cod.vm.exception.SkipIterationException;
import cod.value.Numeric;
import cod.vm.array.LazyArray;
import cod.runtime.Ranges;
import cod.runtime.RangeException;
import cod.vm.context.ExecutionContext;

import java.util.ArrayList;
import java.util.List;

public class ArrayHandler {
    
    private static final class LoopVariableBinding {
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

    private final Evaluator interpreter;
    private final TypeChecker typeChecker;
    private final ExpressionHandler exprHandler;
    private final ContextHandler contextHandler;

    public ArrayHandler(Evaluator interpreter, TypeChecker typeChecker,
                        ExpressionHandler exprHandler,
                        ContextHandler contextHandler) {
        if (interpreter == null) {
            throw new InternalError("ArrayHandler constructed with null interpreter");
        }
        if (typeChecker == null) {
            throw new InternalError("ArrayHandler constructed with null typeChecker");
        }
        if (exprHandler == null) {
            throw new InternalError("ArrayHandler constructed with null exprHandler");
        }
        if (contextHandler == null) {
            throw new InternalError("ArrayHandler constructed with null contextHandler");
        }
        this.interpreter = interpreter;
        this.typeChecker = typeChecker;
        this.exprHandler = exprHandler;
        this.contextHandler = contextHandler;
    }

    public Object executeForLoopNormally(For node) {
        if (node == null) {
            throw new InternalError("executeForLoopNormally called with null node");
        }

        ExecutionContext ctx = interpreter.getCurrentContext();
        String iter = node.iterator;

        try {
            if (node.range != null) {
                return executeRangeLoop(ctx, node, iter);
            } else if (node.arraySource != null) {
                Object arrayObj = interpreter.visit(node.arraySource);
                arrayObj = typeChecker.unwrap(arrayObj);
                return executeArrayLoop(ctx, node, iter, arrayObj);
            }
            throw new ProgramError("Invalid for loop");
        } catch (ProgramError e) {
            throw e;
        } catch (cod.vm.exception.EarlyFinException earlyFin) {
            throw earlyFin;
        } catch (BreakLoopException brk) {
            throw brk;
        } catch (Exception e) {
            throw new InternalError("Normal loop execution failed", e);
        }
    }

    private Object executeRangeLoop(ExecutionContext ctx, For node, String iter) {
        Object rangeObj = interpreter.visit(node.range);
        if (rangeObj instanceof Ranges.RangeSpec) {
            return executeRangeLoopWithRange(ctx, node, iter, (Ranges.RangeSpec) rangeObj);
        }
        throw new ProgramError("Invalid range in for loop: expected RangeSpec");
    }

    private Object executeRangeLoopWithRange(ExecutionContext ctx, For node, String iter, Ranges.RangeSpec rangeSpec) {
        try {
            Numeric start = rangeSpec.start;
            Numeric end = rangeSpec.end;
            Numeric step = rangeSpec.step;
            
            if (step.isZero()) {
                throw new RangeException("Loop step cannot be zero.");
            }

            LoopVariableBinding loopBinding = resolveLoopVariableBinding(ctx, iter);
            
            Long startLong = tryFastLongValue(start);
            Long endLong = tryFastLongValue(end);
            Long stepLong = tryFastLongValue(step);
            
            if (startLong != null && endLong != null && stepLong != null
                && canUsePrimitiveAdditiveLoop(startLong.longValue(), endLong.longValue(), stepLong.longValue())) {
                return executeAdditiveLoopPrimitive(
                    ctx, node, startLong.longValue(), endLong.longValue(), stepLong.longValue(), loopBinding);
            }

            return executeAdditiveLoop(ctx, node, start, end, step, loopBinding);
        } catch (ProgramError e) {
            throw e;
        } catch (cod.vm.exception.EarlyFinException earlyFin) {
            throw earlyFin;
        } catch (BreakLoopException brk) {
            throw brk;
        } catch (Exception e) {
            throw new InternalError("Range loop execution failed", e);
        }
    }

    public Object executeAdditiveLoop(
        ExecutionContext ctx,
        For node,
        Numeric start,
        Numeric end,
        Numeric step,
        LoopVariableBinding loopBinding) {
        try {
            Numeric current = start;
            boolean increasing = step.isPositive();
            while (shouldContinueAdditive(current, end, step, increasing)) {
                try {
                    executeIteration(ctx, node, current, start, loopBinding);
                } catch (BreakLoopException e) {
                    if (!e.endsLoop(node.iterator)) throw e;
                    break;
                }
                current = current.add(step);
            }
            return null;
        } catch (ProgramError e) {
            throw e;
        } catch (cod.vm.exception.EarlyFinException earlyFin) {
            throw earlyFin;
        } catch (BreakLoopException brk) {
            throw brk;
        } catch (Exception e) {
            throw new InternalError("Additive loop execution failed", e);
        }
    }

    public Object executeAdditiveLoopPrimitive(
        ExecutionContext ctx,
        For node,
        long start,
        long end,
        long step,
        LoopVariableBinding loopBinding) {
        try {
            long current = start;
            if (step > 0L) {
                while (current <= end) {
                    try {
                        executePrimitiveIteration(ctx, node, current, loopBinding);
                    } catch (BreakLoopException e) {
                        if (!e.endsLoop(node.iterator)) throw e;
                        break;
                    }
                    if (current == end) {
                        break;
                    }
                    long next = current + step;
                    if (next < current) {
                        break;
                    }
                    current = next;
                }
            } else {
                while (current >= end) {
                    try {
                        executePrimitiveIteration(ctx, node, current, loopBinding);
                    } catch (BreakLoopException e) {
                        if (!e.endsLoop(node.iterator)) throw e;
                        break;
                    }
                    if (current == end) {
                        break;
                    }
                    long next = current + step;
                    if (next > current) {
                        break;
                    }
                    current = next;
                }
            }
            return null;
        } catch (ProgramError e) {
            throw e;
        } catch (cod.vm.exception.EarlyFinException earlyFin) {
            throw earlyFin;
        } catch (BreakLoopException brk) {
            throw brk;
        } catch (Exception e) {
            throw new InternalError("Primitive additive loop execution failed", e);
        }
    }

    public void executeIteration(
        ExecutionContext ctx,
        For node,
        Numeric current,
        Object startObj,
        LoopVariableBinding loopBinding) {
        try {
            Object currentValue = convertToAppropriateType(current, startObj);
            writeLoopVariable(ctx, loopBinding, currentValue);
            if (!loopBinding.typeInitialized) {
                String inferredType = (current.fitsInLimbs(1) &&
                    (current.getWords()[0] & 0x7FFFFFFFFFFFFFFFL) < Long.MAX_VALUE)
                    ? "int" : "float";
                ctx.setVariableTypeAtScope(loopBinding.typeScopeIndex, loopBinding.name, inferredType);
                loopBinding.typeInitialized = true;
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

    public void executePrimitiveIteration(
        ExecutionContext ctx,
        For node,
        long current,
        LoopVariableBinding loopBinding) {
        try {
            Object currentValue = (current >= Integer.MIN_VALUE && current <= Integer.MAX_VALUE)
                ? Integer.valueOf((int) current)
                : Long.valueOf(current);
            writeLoopVariable(ctx, loopBinding, currentValue);
            if (!loopBinding.typeInitialized) {
                ctx.setVariableTypeAtScope(loopBinding.typeScopeIndex, loopBinding.name, "int");
                loopBinding.typeInitialized = true;
            }
            executeLoopBody(ctx, node);
        } catch (BreakLoopException e) {
            throw e;
        } catch (ProgramError e) {
            throw e;
        } catch (cod.vm.exception.EarlyFinException earlyFin) {
            throw earlyFin;
        } catch (Exception e) {
            throw new InternalError("Primitive loop iteration failed", e);
        }
    }

    /** The characters of a text value, each as a one-character text. */
    static List<Object> characters(String text) {
        List<Object> result = new java.util.ArrayList<Object>(text.length());
        for (int i = 0; i < text.length(); i++) {
            result.add(String.valueOf(text.charAt(i)));
        }
        return result;
    }

    @SuppressWarnings("unchecked")
    public Object executeArrayLoop(
        ExecutionContext ctx, For node, String iter, Object arrayObj) {
        try {
            LoopVariableBinding binding = resolveLoopVariableBinding(ctx, iter);
            if (arrayObj instanceof String) {
                arrayObj = characters((String) arrayObj);
            }
            if (arrayObj instanceof LazyArray) {
                LazyArray natural = (LazyArray) arrayObj;
                long size = natural.size();
                for (long i = 0; i < size; i++) {
                    Object currentValue = natural.get(i);
                    writeLoopVariable(ctx, binding, currentValue);
                    try {
                        executeLoopBody(ctx, node);
                    } catch (BreakLoopException e) {
                        if (!e.endsLoop(node.iterator)) throw e;
                        break;
                    }
                }
            } else if (arrayObj instanceof List) {
                List<Object> list = (List<Object>) arrayObj;
                for (Object currentValue : list) {
                    writeLoopVariable(ctx, binding, currentValue);
                    try {
                        executeLoopBody(ctx, node);
                    } catch (BreakLoopException e) {
                        if (!e.endsLoop(node.iterator)) throw e;
                        break;
                    }
                }
            } else {
                throw new ProgramError("Cannot iterate over: " +
                    (arrayObj != null ? arrayObj.getClass().getSimpleName() : "null"));
            }
            return null;
        } catch (ProgramError e) {
            throw e;
        } catch (cod.vm.exception.EarlyFinException earlyFin) {
            throw earlyFin;
        } catch (BreakLoopException brk) {
            throw brk;
        } catch (Exception e) {
            throw new InternalError("Array loop execution failed", e);
        }
    }

    public void executeLoopBody(ExecutionContext ctx, For node) {
        try {
            for (Stmt s : node.body.statements) {
                try {
                    interpreter.visit(s);
                } catch (SkipIterationException e) {
                    break;
                } catch (BreakLoopException e) {
                    throw e;
                }

                if (!ctx.slotsInCurrentPath.isEmpty()
                    && interpreter.shouldReturnEarly(ctx.getSlotValues(), ctx.slotsInCurrentPath)) return;
            }
        } catch (BreakLoopException e) {
            throw e;
        } catch (ProgramError e) {
            throw e;
        } catch (cod.vm.exception.EarlyFinException earlyFin) {
            throw earlyFin;
        } catch (Exception e) {
            throw new InternalError("Loop body execution failed", e);
        }
    }

    // ========== INDEX ACCESS ==========
    @SuppressWarnings("unchecked")
    public Object visitIndexAccess(IndexAccess node) {
        if (node == null) {
            throw new InternalError("visit(IndexAccess) called with null node");
        }

        try {
            Object arrayObj = interpreter.visit(node.array);
            arrayObj = typeChecker.unwrap(arrayObj);

            if (arrayObj instanceof LazyArray) {
                LazyArray natural = (LazyArray) arrayObj;
                if (natural.hasPendingUpdates()) {
                    natural.commitUpdates();
                }
            }

            Object indexObj = evaluateIndex(interpreter, node);
            indexObj = typeChecker.unwrap(indexObj);

            // ========== HANDLE MULTI-RANGE INDEX ==========
            if (indexObj instanceof List) {
                List<?> list = (List<?>) indexObj;
                if (list.isEmpty()) {
                    return new ArrayList<Object>();
                }
                if (list.get(0) instanceof Ranges.RangeSpec) {
                    @SuppressWarnings("unchecked")
                    List<Ranges.RangeSpec> multi = (List<Ranges.RangeSpec>) list;
                    return applyMultiRangeIndex(arrayObj, multi);
                }
                return applyTupleIndices(arrayObj, list);
            }

            // ========== HANDLE SINGLE RANGE INDEX ==========
            if (indexObj instanceof Ranges.RangeSpec) {
                if (arrayObj instanceof String) {
                    return applyStringRangeIndex((String) arrayObj, (Ranges.RangeSpec) indexObj);
                }
                return applyRangeIndex(arrayObj, (Ranges.RangeSpec) indexObj);
            }

            // ========== HANDLE STRING INDEX ==========
            if (arrayObj instanceof String) {
                String text = (String) arrayObj;
                int index = exprHandler.toIntIndex(indexObj);
                index = (int) Ranges.wrapNegativeIndex(index, text.length());
                if (index < 0 || index >= text.length()) {
                    throw new ProgramError(
                        "Index out of bounds: " + index + " for text of length " + text.length());
                }
                return String.valueOf(text.charAt(index));
            }

            // ========== HANDLE RANGE-BACKED ARRAY INDEX ==========
            if (arrayObj instanceof Ranges.RangeSpec) {
                Ranges.RangeSpec spec = (Ranges.RangeSpec) arrayObj;
                long index = Values.toLongExact(indexObj);
                index = Ranges.wrapNegativeIndex(index, spec.size());
                if (index < 0 || index >= spec.size()) {
                    throw new ProgramError(
                        "Index out of bounds: " + index + " for range of size " + spec.size());
                }
                if (spec.mutations != null && spec.mutations.containsKey(Long.valueOf(index))) {
                    return spec.mutations.get(Long.valueOf(index));
                }
                return spec.get(index);
            }

            // ========== HANDLE LAZY ARRAY INDEX ==========
            if (arrayObj instanceof LazyArray) {
                LazyArray natural = (LazyArray) arrayObj;
                long index = Values.toLongExact(indexObj);
                if (natural.needsConversion()) {
                    return natural.get(index, true);
                }
                return natural.get(index);
            }

            // ========== HANDLE LIST INDEX ==========
            if (arrayObj instanceof List) {
                List<Object> list = (List<Object>) arrayObj;
                int index = exprHandler.toIntIndex(indexObj);
                index = (int) Ranges.wrapNegativeIndex(index, list.size());
                if (index < 0 || index >= list.size()) {
                    throw new ProgramError(
                        "Index out of bounds: " + index + " for array of size " + list.size());
                }
                return list.get(index);
            }

            throw new ProgramError(
                "Invalid array access: expected LazyArray or List, got "
                    + (arrayObj != null ? arrayObj.getClass().getSimpleName() : "null"));
        } catch (ProgramError e) {
            throw e;
        } catch (cod.vm.exception.EarlyFinException earlyFin) {
            throw earlyFin;
        } catch (BreakLoopException brk) {
            throw brk;
        } catch (Exception e) {
            throw new InternalError("Index access failed", e);
        }
    }

    public Object visitRangeIndex(RangeIndex node) {
        if (node == null) {
            throw new InternalError("visit(RangeIndex) called with null node");
        }

        try {
            Object step = node.step != null ? interpreter.visit(node.step) : null;
            Object start = interpreter.visit(node.start);
            Object end = interpreter.visit(node.end);
            Numeric startNum = Values.toNumeric(start);
            Numeric endNum = Values.toNumeric(end);
            Numeric stepNum = (step != null) ? Values.toNumeric(step) : null;
            stepNum = Ranges.resolveStep(startNum, endNum, stepNum);
            return new Ranges.RangeSpec(startNum, endNum, stepNum);
        } catch (ProgramError e) {
            throw e;
        } catch (cod.vm.exception.EarlyFinException earlyFin) {
            throw earlyFin;
        } catch (BreakLoopException brk) {
            throw brk;
        } catch (Exception e) {
            throw new InternalError("Range index creation failed", e);
        }
    }

    /** A single index keeps its own value; several become a list of values. */
    public static Object evaluateIndex(Evaluator evaluator, IndexAccess access) {
        Expr single = access.singleIndex();
        if (single != null) return evaluator.visit(single);
        List<Object> values = new ArrayList<Object>();
        for (Expr index : access.indices) {
            values.add(evaluator.visit(index));
        }
        return values;
    }

    // ========== Range application methods ==========
    public Object applyRangeIndex(Object array, Ranges.RangeSpec range) {
        if (array instanceof LazyArray) {
            return ((LazyArray) array).getRange(range);
        } else if (array instanceof List) {
            return getListRange((List<Object>) array, range);
        }
        throw new ProgramError("Cannot apply range index to " +
            (array != null ? array.getClass().getSimpleName() : "null"));
    }

    public Object applyMultiRangeIndex(Object array, List<Ranges.RangeSpec> multiRange) {
        if (multiRange == null || multiRange.isEmpty()) {
            return new ArrayList<Object>();
        }
        if (array instanceof String) {
            StringBuilder joined = new StringBuilder();
            for (Ranges.RangeSpec range : multiRange) {
                joined.append(applyStringRangeIndex((String) array, range));
            }
            return joined.toString();
        }
        if (array instanceof LazyArray) {
            return ((LazyArray) array).getMultiRange(multiRange);
        } else if (array instanceof List) {
            return getListMultiRange((List<Object>) array, multiRange);
        }
        throw new ProgramError("Cannot apply multi-range index to " +
            (array != null ? array.getClass().getSimpleName() : "null"));
    }

    public Object applyTupleIndices(Object array, List<?> indices) {
        Object current = array;
        for (Object rawIndex : indices) {
            Object indexObj = typeChecker.unwrap(rawIndex);
            
            if (indexObj instanceof Ranges.RangeSpec) {
                current = applyRangeIndex(current, (Ranges.RangeSpec) indexObj);
                continue;
            }
            
            if (indexObj instanceof List) {
                List<?> list = (List<?>) indexObj;
                if (list.isEmpty()) {
                    return new ArrayList<Object>();
                }
                if (list.get(0) instanceof Ranges.RangeSpec) {
                    @SuppressWarnings("unchecked")
                    List<Ranges.RangeSpec> multi = (List<Ranges.RangeSpec>) list;
                    current = applyMultiRangeIndex(current, multi);
                    continue;
                }
                current = applyTupleIndices(current, list);
                continue;
            }
            
            if (current instanceof LazyArray) {
                LazyArray natural = (LazyArray) current;
                long idx = Values.toLongExact(indexObj);
                current = natural.needsConversion() ? natural.get(idx, true) : natural.get(idx);
                continue;
            }
            if (current instanceof Ranges.RangeSpec) {
                Ranges.RangeSpec spec = (Ranges.RangeSpec) current;
                long idx = Ranges.wrapNegativeIndex(Values.toLongExact(indexObj), spec.size());
                if (idx < 0 || idx >= spec.size()) {
                    throw new ProgramError("Index out of bounds: " + idx + " for range of size " + spec.size());
                }
                current = spec.get(idx);
                continue;
            }
            if (current instanceof List) {
                List<Object> list = (List<Object>) current;
                int idx = Values.toIntExact(indexObj);
                idx = (int) Ranges.wrapNegativeIndex(idx, list.size());
                if (idx < 0 || idx >= list.size()) {
                    throw new ProgramError("Index out of bounds: " + idx + " for array of size " + list.size());
                }
                current = list.get(idx);
                continue;
            }
            throw new ProgramError("Invalid array access during multidimensional indexing: expected LazyArray or List, got "
                + (current != null ? current.getClass().getSimpleName() : "null"));
        }
        return current;
    }

    // ========== List range extraction ==========
    public List<Object> getListRange(List<Object> list, Ranges.RangeSpec range) {
        try {
            long start = range.start.longValue();
            long end = range.end.longValue();
            long step = range.step.longValue();
            start = Ranges.wrapNegativeIndex(start, list.size());
            end = Ranges.wrapNegativeIndex(end, list.size());
            List<Object> result = new ArrayList<Object>();
            if (step > 0) {
                for (long i = start; i <= end && i < list.size(); i += step) {
                    result.add(list.get((int) i));
                }
            } else if (step < 0) {
                for (long i = start; i >= end && i >= 0; i += step) {
                    result.add(list.get((int) i));
                }
            } else {
                throw new RangeException("Step cannot be zero");
            }
            return result;
        } catch (ProgramError e) {
            throw e;
        } catch (cod.vm.exception.EarlyFinException earlyFin) {
            throw earlyFin;
        } catch (BreakLoopException brk) {
            throw brk;
        } catch (Exception e) {
            throw new InternalError("List range extraction failed", e);
        }
    }

    public List<Object> getListMultiRange(List<Object> list, List<Ranges.RangeSpec> multiRange) {
        try {
            List<Object> result = new ArrayList<Object>();
            for (Ranges.RangeSpec range : multiRange) {
                result.addAll(getListRange(list, range));
            }
            return result;
        } catch (ProgramError e) {
            throw e;
        } catch (cod.vm.exception.EarlyFinException earlyFin) {
            throw earlyFin;
        } catch (BreakLoopException brk) {
            throw brk;
        } catch (Exception e) {
            throw new InternalError("List multi-range extraction failed", e);
        }
    }

    // ========== String range indexing ==========
    public String applyStringRangeIndex(String text, Ranges.RangeSpec range) {
        try {
            long start = range.start.longValue();
            long end = range.end.longValue();
            long step = range.step.longValue();
            int length = text.length();
            start = Ranges.wrapNegativeIndex(start, length);
            end = Ranges.wrapNegativeIndex(end, length);
            if (start < 0 || start >= length) {
                throw new ProgramError("Range start out of bounds: " + start);
            }
            if (end < 0 || end >= length) {
                throw new ProgramError("Range end out of bounds: " + end);
            }
            if (step == 0) {
                throw new RangeException("Step cannot be zero");
            }
            StringBuilder result = new StringBuilder();
            if (step > 0) {
                for (long i = start; i <= end; i += step) {
                    result.append(text.charAt((int) i));
                }
            } else {
                for (long i = start; i >= end; i += step) {
                    result.append(text.charAt((int) i));
                }
            }
            return result.toString();
        } catch (ProgramError e) {
            throw e;
        } catch (cod.vm.exception.EarlyFinException earlyFin) {
            throw earlyFin;
        } catch (BreakLoopException brk) {
            throw brk;
        } catch (Exception e) {
            throw new InternalError("String range extraction failed", e);
        }
    }

    // ========== Helpers ==========
    private boolean shouldContinueAdditive(
        Numeric current, Numeric end, Numeric step, boolean increasing) {
        return increasing ? current.compareTo(end) <= 0 : current.compareTo(end) >= 0;
    }

    private Long tryFastLongValue(Object value) {
        Object unwrapped = typeChecker.unwrap(value);
        if (unwrapped instanceof Number) {
            return Long.valueOf(((Number) unwrapped).longValue());
        }
        if (unwrapped instanceof Numeric) {
            try {
                return Long.valueOf(((Numeric) unwrapped).longValue());
            } catch (ArithmeticException ignored) {
                return null;
            }
        }
        return null;
    }

    private boolean canUsePrimitiveAdditiveLoop(long start, long end, long step) {
        if (step == 0L) return false;
        if (step == Long.MIN_VALUE) return false;
        if (step > 0L && start > end) return false;
        if (step < 0L && start < end) return false;
        return true;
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

    private Object convertToAppropriateType(Numeric value, Object original) {
        if ((original instanceof Integer || original instanceof Long) && value.fitsInLimbs(1)) {
            try {
                return (int) value.longValue();
            } catch (ArithmeticException e) {
                return value.longValue();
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
}