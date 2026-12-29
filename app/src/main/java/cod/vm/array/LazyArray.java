// LazyArray.java - Updated to use Evaluator directly
package cod.vm.array;

import cod.runtime.ArrayTracker;

import cod.runtime.Values;


import cod.runtime.Ranges;

import cod.compiler.ast.node.*;
import cod.error.InternalError;
import cod.error.ProgramError;
import cod.runtime.IndexFunction;
import cod.runtime.NodeEvaluator;
import cod.runtime.NumericFunction;
import cod.vm.types.TypeChecker;
import cod.value.Numeric;

import java.lang.ref.WeakReference;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

public class LazyArray implements cod.runtime.ArrayValue, cod.runtime.TrackedArray, cod.runtime.FormulaArray {

    private final RangeLiteral baseRange;
    private Map<Long, Object> cache;
    private boolean isMutable = false;

    private final String elementType;
    private final TypeChecker typeChecker;
    private final NodeEvaluator evaluator;

    private long[] unboxedIntCache;
    private double[] unboxedFloatCache;
    private static final int MAX_UNBOXED_SIZE = 10000000;
    private static final long INT_SENTINEL = Long.MIN_VALUE;

    private boolean convertToString = false;
    private String targetElementType = null;

    private Numeric cachedStart = null;
    private Numeric cachedEnd = null;
    private Numeric cachedStep = null;
    private Long cachedSize = null;

    private static final int RECENT_CACHE_SIZE = 64;
    private Object[] recentCache = new Object[RECENT_CACHE_SIZE];
    private long recentCacheStart = -1;
    private boolean recentCacheValid = false;

    private transient Long lastIndex = null;
    private transient Object lastValue = null;

    private List<IndexFunction> sequenceFormulas = new ArrayList<IndexFunction>();
    private List<cod.runtime.ConditionalFunction> conditionalFormulas = new ArrayList<cod.runtime.ConditionalFunction>();
    private List<NumericFunction> linearRecurrenceFormulas = new ArrayList<NumericFunction>();
    private List<NumericFunction> vectorRecurrenceFormulas = new ArrayList<NumericFunction>();
    
    private Map<Long, Object> computedCache = new HashMap<Long, Object>();
    
    private static final int PENDING_UPDATES_TREE_THRESHOLD = 100;
    private List<PendingRangeUpdate> pendingUpdates = new ArrayList<PendingRangeUpdate>();
    private NavigableMap<Long, List<PendingRangeUpdate>> pendingUpdatesByStart = null;
    private NavigableMap<Long, Long> pendingUpdateOrderPrefixByStart = null;
    private boolean pendingUpdateOrderPrefixDirty = false;
    private long nextPendingUpdateOrder = 0L;
    private boolean hasPendingUpdates = false;
    
    private Map<Long, List<Object>> outputCache = new HashMap<Long, List<Object>>();
    private boolean hasOutputs = false;
    
    private final int arrayId;
    private static final AtomicInteger nextArrayId = new AtomicInteger(1);
    private boolean tracked = false;

    // ----- PendingRangeUpdate using Ranges.RangeSpec -----
    private static class PendingRangeUpdate implements Comparable<PendingRangeUpdate> {
        final Ranges.RangeSpec range;
        final Object value;
        final long order;
        
        PendingRangeUpdate(Ranges.RangeSpec range, Object value, long order) {
            this.range = range;
            this.value = value;
            this.order = order;
        }
        
        boolean contains(long index) {
            return Ranges.contains(range.start, range.end, range.step, index);
        }
        
        @Override
        public int compareTo(PendingRangeUpdate other) {
            if (this.range.start == null || other.range.start == null) return 0;
            return this.range.start.compareTo(other.range.start);
        }
    }

    // ----- Constructors -----
    public LazyArray(RangeLiteral range, NodeEvaluator evaluator, TypeChecker typeChecker) {
        if (range == null) throw new InternalError("LazyArray constructed with null range");
        if (evaluator == null) throw new InternalError("LazyArray constructed with null evaluator");
        if (typeChecker == null) {
            throw new InternalError("LazyArray constructed with null typeChecker");
        }
        
        this.baseRange = range;
        this.evaluator = evaluator;
        this.typeChecker = typeChecker;
        this.arrayId = nextArrayId.getAndIncrement();
        this.tracked = false;
        this.elementType = determineElementType();
        this.cache = null;
        this.isMutable = false;
        clearRecentCache();

        Object rawStart = evaluator.evaluate(baseRange.start);
        Object rawEnd = evaluator.evaluate(baseRange.end);
        if (!Values.isNumericValue(rawStart) || !Values.isNumericValue(rawEnd)) {
            throw new ProgramError("Range bounds must be numeric");
        }
        this.cachedStart = Values.toNumeric(rawStart);
        this.cachedEnd = Values.toNumeric(rawEnd);
        validateRangeBound(cachedStart, "start");
        validateRangeBound(cachedEnd, "end");
        if (baseRange.step != null) {
            Object stepObj = evaluator.evaluate(baseRange.step);
            if (!Values.isNumericValue(stepObj)) throw new ProgramError("Step must be numeric");
            this.cachedStep = Values.toNumeric(stepObj);
        }
        if (ArrayTracker.getCurrentLoopId() != 0) {
            ArrayTracker.registerArray(this);
            this.tracked = true;
        }
    }

    public LazyArray(RangeLiteral range, NodeEvaluator evaluator, TypeChecker typeChecker, String targetType) {
        this(range, evaluator, typeChecker);
        if (targetType != null && targetType.startsWith("[") && targetType.endsWith("]")) {
            String expectedElementType = targetType.substring(1, targetType.length() - 1);
            if (expectedElementType.equals("text") && !this.elementType.equals("text")) {
                this.convertToString = true;
                this.targetElementType = expectedElementType;
                this.cachedSize = null;
                this.cachedStart = null;
                this.cachedEnd = null;
                this.cachedStep = null;
            }
        }
    }

    public LazyArray(Object rangeObj, TypeChecker typeChecker) {
        if (rangeObj == null) throw new InternalError("LazyArray constructed with null range object");
        if (!(rangeObj instanceof Ranges.RangeSpec)) {
            throw new InternalError("LazyArray constructed with non-range object");
        }
        if (typeChecker == null) {
            throw new InternalError("LazyArray constructed with null typeChecker");
        }
        
        this.baseRange = null;
        this.evaluator = null;
        this.typeChecker = typeChecker;
        this.arrayId = nextArrayId.getAndIncrement();
        this.tracked = false;

        Ranges.RangeSpec spec = (Ranges.RangeSpec) rangeObj;
        this.cachedStart = spec.start;
        this.cachedEnd = spec.end;
        this.cachedStep = spec.step;
        this.elementType = determineElementTypeFromRange();
        this.cache = null;
        this.isMutable = false;
        clearRecentCache();
        
        if (ArrayTracker.getCurrentLoopId() != 0) {
            ArrayTracker.registerArray(this);
            this.tracked = true;
        }
    }

    public LazyArray(Object rangeObj, TypeChecker typeChecker, String targetType) {
        this(rangeObj, typeChecker);
        if (targetType != null && targetType.startsWith("[") && targetType.endsWith("]")) {
            String expectedElementType = targetType.substring(1, targetType.length() - 1);
            if (expectedElementType.equals("text") && !this.elementType.equals("text")) {
                this.convertToString = true;
                this.targetElementType = expectedElementType;
            }
        }
    }

    // ----- Getters -----
    public int getArrayId() { return arrayId; }
    public boolean isTracked() { return tracked; }
    public void enableTracking() { if (!tracked) { tracked = true; if (ArrayTracker.getCurrentLoopId() != 0) ArrayTracker.registerArray(this); } }
    public void disableTracking() { tracked = false; }
    public boolean isMutable() { return isMutable || (older != null && older.isMutable()); }

    // ----- Formulas that read this array -----
    private static final long MAX_FREEZE = 1000000L;

    private static final class Watcher {
        final LazyArray reader;
        final Long delta;
        final long lo;
        final long hi;

        Watcher(LazyArray reader, Long delta, long lo, long hi) {
            this.reader = reader;
            this.delta = delta;
            this.lo = lo;
            this.hi = hi;
        }
    }

    private List<Watcher> watchers;
    private boolean freezing;

    /** reader has a formula over [lo, hi] that reads this array; delta is null when any element may matter. */
    public void watch(LazyArray reader, Long delta, long lo, long hi) {
        if (watchers == null) watchers = new ArrayList<Watcher>();
        watchers.add(new Watcher(reader, delta, lo, hi));
    }

    /** Called before elements first, first + step, ... last change: readers compute what depends on them. */
    private void beforeWrite(long first, long last, long step) {
        if (watchers == null || freezing) return;
        for (Watcher w : new ArrayList<Watcher>(watchers)) {
            if (w.delta == null) {
                w.reader.freeze(w.lo, w.hi, 1);
                continue;
            }
            long d = w.delta.longValue();
            long low = Math.min(first, last) + d;
            long high = Math.max(first, last) + d;
            if (d > 0 && w.reader.feeds(this, new HashSet<LazyArray>())) {
                // A recurrence: everything after the written element depends on it.
                w.reader.freeze(Math.max(low, w.lo), w.hi, 1);
                continue;
            }
            long stride = Math.max(1L, Math.abs(step));
            if (low < w.lo) low += ((w.lo - low + stride - 1) / stride) * stride;
            w.reader.freeze(low, Math.min(high, w.hi), stride);
        }
    }

    /** Whether other reads this array, directly or through further formulas (a recurrence if circular). */
    private boolean feeds(LazyArray other, Set<LazyArray> seen) {
        if (this == other) return true;
        if (watchers == null || !seen.add(this)) return false;
        for (Watcher w : watchers) {
            if (w.reader.feeds(other, seen)) return true;
        }
        return false;
    }

    /** Stores the formula values of these elements, so later writes to the sources cannot change them. */
    private void freeze(long from, long to, long step) {
        to = Math.min(to, size() - 1);
        from = Math.max(from, 0L);
        if (from > to) return;
        if ((to - from) / step >= MAX_FREEZE) {
            throw new ProgramError("Cannot change an array that a lazy loop result still reads across more than "
                    + MAX_FREEZE + " elements; copy the result first");
        }
        boolean was = freezing;
        freezing = true;
        try {
            for (long i = from; i <= to; i += step) {
                set(i, get(i));
            }
        } finally {
            freezing = was;
        }
    }

    // ----- Layers: program order between formulas and earlier writes -----
    private static final int MAX_LAYERS = 16;
    /** The array as it was before the newest loop formula; elements that formula leaves alone come from here. */
    private LazyArray older;
    private int layers;

    private LazyArray(LazyArray src) {
        this.baseRange = src.baseRange;
        this.evaluator = src.evaluator;
        this.typeChecker = src.typeChecker;
        this.elementType = src.elementType;
        this.arrayId = src.arrayId;
        this.cachedStart = src.cachedStart;
        this.cachedEnd = src.cachedEnd;
        this.cachedStep = src.cachedStep;
        this.cachedSize = src.cachedSize;
    }

    /**
     * Whether a loop formula may go on top of the current contents. Not when an existing formula reads
     * this array (it would see the newer values), nor over a whole-array recurrence, nor past the depth limit.
     */
    public boolean canTakeFormula() {
        if (isUntouched()) return true;
        if (layers >= MAX_LAYERS || !linearRecurrenceFormulas.isEmpty() || !vectorRecurrenceFormulas.isEmpty()) {
            return false;
        }
        return watchers == null || !isReadByItsOwnSources();
    }

    private boolean isReadByItsOwnSources() {
        for (Watcher w : watchers) {
            if (w.reader.feeds(this, new HashSet<LazyArray>())) return true;
        }
        return false;
    }

    /** Call once before a loop attaches its formulas. Moves everything written so far into the older layer. */
    public void startLayer() {
        if (isUntouched()) return;
        LazyArray below = new LazyArray(this);
        below.older = older;
        below.cache = cache;
        below.isMutable = isMutable;
        below.unboxedIntCache = unboxedIntCache;
        below.unboxedFloatCache = unboxedFloatCache;
        below.sequenceFormulas = sequenceFormulas;
        below.conditionalFormulas = conditionalFormulas;
        below.computedCache = computedCache;
        below.pendingUpdates = pendingUpdates;
        below.pendingUpdatesByStart = pendingUpdatesByStart;
        below.pendingUpdateOrderPrefixByStart = pendingUpdateOrderPrefixByStart;
        below.pendingUpdateOrderPrefixDirty = pendingUpdateOrderPrefixDirty;
        below.nextPendingUpdateOrder = nextPendingUpdateOrder;
        below.hasPendingUpdates = hasPendingUpdates;

        older = below;
        layers++;
        cache = null;
        isMutable = false;
        unboxedIntCache = null;
        unboxedFloatCache = null;
        sequenceFormulas = new ArrayList<IndexFunction>();
        conditionalFormulas = new ArrayList<cod.runtime.ConditionalFunction>();
        computedCache = new HashMap<Long, Object>();
        pendingUpdates = new ArrayList<PendingRangeUpdate>();
        pendingUpdatesByStart = null;
        pendingUpdateOrderPrefixByStart = null;
        pendingUpdateOrderPrefixDirty = false;
        hasPendingUpdates = false;
        clearCache();
    }

    /** No element written and no formula attached. */
    public boolean isUntouched() {
        return older == null && !isMutable && !hasPendingUpdates
                && sequenceFormulas.isEmpty() && conditionalFormulas.isEmpty()
                && linearRecurrenceFormulas.isEmpty() && vectorRecurrenceFormulas.isEmpty();
    }

    /** True while element i is still the number i, so looping over the values equals looping over positions. */
    public boolean isIdentity() {
        return older == null && !isMutable && !convertToString && !hasPendingUpdates
                && sequenceFormulas.isEmpty() && conditionalFormulas.isEmpty()
                && linearRecurrenceFormulas.isEmpty() && vectorRecurrenceFormulas.isEmpty()
                && cachedStart != null && cachedEnd != null
                && cachedStart.compareTo(Numeric.ZERO) == 0 && cachedEnd.compareTo(Numeric.ZERO) >= 0
                && (cachedStep == null || cachedStep.compareTo(Numeric.ONE) == 0);
    }
    public int getCacheSize() { return cache != null ? cache.size() : 0; }
    public boolean hasPendingUpdates() { return hasPendingUpdates; }
    public int getPendingUpdateCount() { return pendingUpdates.size(); }
    public String getElementType() { return elementType; }
    public boolean needsConversion() { return convertToString; }
    public String getTargetElementType() { return targetElementType; }

    public void coerceTargetType(String newType) {
        if (newType == null) return;
        
        if (newType.endsWith("[]")) {
            String elementType = newType.substring(0, newType.length() - 2).trim();
            this.targetElementType = elementType;
            if ("text".equals(elementType) || "string".equals(elementType)) {
                this.convertToString = true;
            } else {
                this.convertToString = false;
            }
        } else {
            this.targetElementType = newType;
            if ("text".equals(newType) || "string".equals(newType)) {
                this.convertToString = true;
            } else {
                this.convertToString = false;
            }
        }
        
        invalidateSize();
        clearCache();
    }

    // ----- Internal helpers -----
    private String determineElementType() {
        Object start = evaluator.evaluate(baseRange.start);
        Object end = evaluator.evaluate(baseRange.end);
        String startType = typeChecker.getConcreteType(start);
        String endType = typeChecker.getConcreteType(end);
        if (startType.equals(endType)) return startType;
        if ((startType.equals("int") || startType.equals("float")) &&
            (endType.equals("int") || endType.equals("float"))) return "float";
        return "text";
    }

    private String determineElementTypeFromRange() {
        if (cachedStart == null || cachedEnd == null) return "int";
        boolean startIsInt = cachedStart.fitsInLimbs(1) && (cachedStart.getWords()[0] & 0x7FFFFFFFFFFFFFFFL) < Long.MAX_VALUE;
        boolean endIsInt = cachedEnd.fitsInLimbs(1) && (cachedEnd.getWords()[0] & 0x7FFFFFFFFFFFFFFFL) < Long.MAX_VALUE;
        if (startIsInt && endIsInt) return "int";
        return "float";
    }

    private void validateRangeBound(Numeric bound, String boundName) {
        if (!typeChecker.validateType(elementType, bound)) {
            throw new ProgramError("Range bound type mismatch: expected " + elementType);
        }
    }

    private void invalidateSize() { cachedSize = null; }

    // ----- Size -----
    public long size() {
        if (cachedSize == null) {
            Numeric step = getStep();
            if (step == null) {
                step = Numeric.ONE;
            }
            cachedSize = Ranges.size(getStart(), getEnd(), step);
        }
        return cachedSize;
    }

    // ----- Cache management -----
    private void clearRecentCache() {
        recentCacheValid = false;
        recentCacheStart = -1;
        for (int i = 0; i < RECENT_CACHE_SIZE; i++) {
            recentCache[i] = null;
        }
    }

    private void updateRecentCache(long index, Object value) {
        if (!recentCacheValid || index < recentCacheStart || index >= recentCacheStart + RECENT_CACHE_SIZE) {
            recentCacheStart = Math.max(0, index - RECENT_CACHE_SIZE / 2);
            recentCacheValid = true;
            for (int i = 0; i < RECENT_CACHE_SIZE; i++) {
                recentCache[i] = null;
            }
        }
        if (index >= recentCacheStart && index < recentCacheStart + RECENT_CACHE_SIZE) {
            recentCache[(int)(index - recentCacheStart)] = value;
        }
    }

    private Object getFromRecentCache(long index) {
        if (!recentCacheValid) return null;
        if (index >= recentCacheStart && index < recentCacheStart + RECENT_CACHE_SIZE) {
            return recentCache[(int)(index - recentCacheStart)];
        }
        return null;
    }

    private void invalidateRecentCache(long index) {
        if (!recentCacheValid) return;
        if (index >= recentCacheStart && index < recentCacheStart + RECENT_CACHE_SIZE) {
            recentCache[(int)(index - recentCacheStart)] = null;
        }
    }

    // ----- Get / Set -----
    public Object get(long index) {
        if (index < 0) {
            long size = size();
            index = Ranges.wrapNegativeIndex(index, size);
        }
        checkBounds(index);
        
        if (unboxedIntCache != null && index < unboxedIntCache.length) {
            long val = unboxedIntCache[(int) index];
            if (val != INT_SENTINEL) {
                if (tracked) ArrayTracker.recordArrayAccess(this);
                return maybeConvert(Numeric.fromLong(val));
            }
        }
        if (unboxedFloatCache != null && index < unboxedFloatCache.length) {
            double val = unboxedFloatCache[(int) index];
            if (!Double.isNaN(val)) {
                if (tracked) ArrayTracker.recordArrayAccess(this);
                return maybeConvert(Numeric.fromDouble(val));
            }
        }

        if (tracked) ArrayTracker.recordArrayAccess(this);
        
        Object recent = getFromRecentCache(index);
        if (recent != null) {
            if (tracked) ArrayTracker.recordCacheHit(this);
            lastIndex = index;
            lastValue = recent;
            return maybeConvert(recent);
        }
        
        if (tracked) ArrayTracker.recordCacheMiss(this);
        
        applyPendingUpdatesForIndex(index);

        if (lastIndex != null && lastIndex == index) {
            Object val = maybeConvert(lastValue);
            updateRecentCache(index, val);
            return val;
        }

        if (isMutable && cache != null && cache.containsKey(index)) {
            Object val = cache.get(index);
            lastIndex = index;
            lastValue = val;
            updateRecentCache(index, val);
            return maybeConvert(val);
        }

        if (computedCache != null && computedCache.containsKey(index)) {
            Object cached = computedCache.get(index);
            lastIndex = index;
            lastValue = cached;
            updateRecentCache(index, cached);
            return maybeConvert(cached);
        }

        Object sequenceResult = evaluateSequenceFormulas(index);
        if (sequenceResult != null) {
            if (computedCache == null) computedCache = new HashMap<Long, Object>();
            computedCache.put(index, sequenceResult);
            lastIndex = index;
            lastValue = sequenceResult;
            updateRecentCache(index, sequenceResult);
            return maybeConvert(sequenceResult);
        }

        Object conditionalResult = evaluateConditionalFormulas(index);
        if (conditionalResult != null) {
            if (computedCache == null) computedCache = new HashMap<Long, Object>();
            computedCache.put(index, conditionalResult);
            lastIndex = index;
            lastValue = conditionalResult;
            updateRecentCache(index, conditionalResult);
            return maybeConvert(conditionalResult);
        }
        
        Object vectorRecurrenceResult = evaluateVectorRecurrenceFormulas(index);
        if (vectorRecurrenceResult != null) {
            lastIndex = index;
            lastValue = vectorRecurrenceResult;
            updateRecentCache(index, vectorRecurrenceResult);
            return maybeConvert(vectorRecurrenceResult);
        }

        Object recurrenceResult = evaluateLinearRecurrenceFormulas(index);
        if (recurrenceResult != null) {
            lastIndex = index;
            lastValue = recurrenceResult;
            updateRecentCache(index, recurrenceResult);
            return maybeConvert(recurrenceResult);
        }

        Object result;
        if (older != null) {
            result = older.get(index);
        } else {
            Numeric start = getStart();
            Numeric step = getStep();
            if (step == null) step = Numeric.ONE;
            result = Ranges.valueAt(start, step, index);
        }
        lastIndex = index;
        lastValue = result;
        updateRecentCache(index, result);
        return maybeConvert(result);
    }

    public Object get(long index, boolean withConversion) {
        Object value = get(index);
        if (withConversion && convertToString) return convertToString(value);
        return value;
    }

    public Object peekMaterialized(long index) {
        if (index < 0) {
            long size = size();
            index = Ranges.wrapNegativeIndex(index, size);
        }
        checkBounds(index);
        if (isMutable && cache != null && cache.containsKey(index)) return cache.get(index);
        if (computedCache != null && computedCache.containsKey(index)) return computedCache.get(index);
        if (older != null && !hasPendingUpdates && sequenceFormulas.isEmpty() && conditionalFormulas.isEmpty()) {
            return older.peekMaterialized(index);
        }
        return null;
    }

    private Object convertToString(Object value) { return Values.asString(value); }

    private Object maybeConvert(Object value) {
        if (convertToString) return convertToString(value);
        return value;
    }

    public void set(long index, Object value) {
        if (index < 0) {
            long size = size();
            index = Ranges.wrapNegativeIndex(index, size);
        }
        checkBounds(index);
        beforeWrite(index, index, 1);
        if (tracked) ArrayTracker.recordArrayModification(this);
        String expectedType = (targetElementType != null) ? targetElementType : elementType;
        if ("text".equals(expectedType) && !(value instanceof String)) {
            if (convertToString) value = String.valueOf(value);
            else if (TypeChecker.isEnforcing()) throw new ProgramError("Type mismatch: cannot assign " + typeChecker.getConcreteType(value) + " to array of type text[]");
        } else if (!"text".equals(expectedType) && TypeChecker.isEnforcing() && !typeChecker.validateType(expectedType, value)) {
            throw new ProgramError("Type mismatch: cannot assign " + typeChecker.getConcreteType(value) + " to array of type " + expectedType + "[]");
        }

        if (!isMutable) becomeMutable();
        if (unboxedIntCache != null && index < unboxedIntCache.length) {
            // The long[] storage holds only exact integers that fit a long and are not the unset
            // marker. A value that does not fit (a stacked number past 2^63, or a fraction) would be
            // truncated or read back as "unset", so the array moves to ordinary boxed storage.
            long exact = 0L;
            boolean fits;
            try {
                exact = Values.toNumeric(value).longValueExact();
                fits = exact != INT_SENTINEL;
            } catch (ArithmeticException notExact) {
                fits = false;
            }
            if (fits) {
                unboxedIntCache[(int) index] = exact;
                invalidateRecentCache(index);
                if (computedCache != null) computedCache.remove(index);
                invalidateSize();
                lastIndex = null; lastValue = null;
                return;
            }
            demoteUnboxedStorage();
        }
        if (unboxedFloatCache != null && index < unboxedFloatCache.length) {
            double d = Values.toDouble(value);
            if (!Double.isNaN(d)) {
                unboxedFloatCache[(int) index] = d;
                invalidateRecentCache(index);
                if (computedCache != null) computedCache.remove(index);
                invalidateSize();
                lastIndex = null; lastValue = null;
                return;
            }
            demoteUnboxedStorage();
        }
        lastIndex = null; lastValue = null;
        invalidateRecentCache(index);
        if (computedCache != null) computedCache.remove(index);
        invalidateSize();
        if (cache == null) cache = new HashMap<Long, Object>();
        cache.put(index, value);
    }

    private void checkBounds(long index) {
        if (index < 0) throw new ProgramError("Negative index: " + index);
        long size = size();
        if (index >= size) throw new ProgramError("Index: " + index + ", Size: " + size);
    }

    // ----- Range views -----
    public List<Object> getRange(Object range) {
        if (range == null) throw new InternalError("getRange called with null range");
        if (!(range instanceof Ranges.RangeSpec)) throw new ProgramError("Invalid range spec");
        return new LazyRangeView((Ranges.RangeSpec) range);
    }

    public List<Object> getMultiRange(Object multiRange) {
        if (!(multiRange instanceof List)) throw new ProgramError("Multi-range must be a list");
        List<?> list = (List<?>) multiRange;
        List<Ranges.RangeSpec> specs = new ArrayList<Ranges.RangeSpec>();
        for (Object item : list) {
            if (!(item instanceof Ranges.RangeSpec)) throw new ProgramError("Multi-range contains non-range");
            specs.add((Ranges.RangeSpec) item);
        }
        return new LazyMultiRangeView(specs);
    }

        public void setRange(Object range, Object value) {
        if (range == null) throw new InternalError("setRange called with null range");
        if (!(range instanceof Ranges.RangeSpec)) throw new ProgramError("Invalid range spec");
        Ranges.RangeSpec r = (Ranges.RangeSpec) range;
        if (watchers != null) {
            long first = r.start.longValue();
            long last = r.end.longValue();
            if (first < 0) first = Ranges.wrapNegativeIndex(first, size());
            if (last < 0) last = Ranges.wrapNegativeIndex(last, size());
            beforeWrite(first, last, r.step.longValue());
        }
        if (tracked) {
            ArrayTracker.recordArrayModification(this);
            ArrayTracker.recordPendingUpdates(this, (int) r.size());
        }
        String expectedType = (targetElementType != null) ? targetElementType : elementType;
        if ("text".equals(expectedType) && !(value instanceof String)) {
            if (convertToString) value = String.valueOf(value);
            else if (TypeChecker.isEnforcing()) throw new ProgramError("Type mismatch: cannot assign " + typeChecker.getConcreteType(value) + " to array of type text[]");
        } else if (!"text".equals(expectedType) && TypeChecker.isEnforcing() && !typeChecker.validateType(expectedType, value)) {
            throw new ProgramError("Type mismatch: cannot assign " + typeChecker.getConcreteType(value) + " to array of type " + expectedType + "[]");
        }
        dropWritten(r);
        clearRecentCache();
        registerPendingUpdate(new PendingRangeUpdate(r, value, nextPendingUpdateOrder++));
        if (!isMutable) becomeMutable();
        lastIndex = null; lastValue = null;
        invalidateSize();
        if (computedCache != null && !computedCache.isEmpty()) {
            long rangeSize = r.size();
            if (rangeSize > 100 || computedCache.size() < rangeSize / 10) {
                computedCache.clear();
                clearRecentCache();
            } else {
                long[] prog = new long[2];
                if (Ranges.smallIntegerProgression(r.start, r.step, rangeSize, prog)) {
                    for (long i = 0; i < rangeSize; i++) {
                        long idx = prog[0] + prog[1] * i;
                        computedCache.remove(idx);
                        invalidateRecentCache(idx);
                    }
                } else {
                    for (long i = 0; i < rangeSize; i++) {
                        Numeric val = Ranges.valueAt(r.start, r.step, i);
                        long idx;
                        try {
                            idx = val.longValueExact();
                        } catch (ArithmeticException e) {
                            idx = i;
                        }
                        computedCache.remove(idx);
                        invalidateRecentCache(idx);
                    }
                }
            }
        }
    }

    public void setMultiRange(Object multiRange, Object value) {
        if (!(multiRange instanceof List)) throw new ProgramError("Multi-range must be a list");
        List<?> list = (List<?>) multiRange;
        if (tracked) {
            ArrayTracker.recordArrayModification(this);
            int total = 0;
            for (Object item : list) {
                if (item instanceof Ranges.RangeSpec) total += ((Ranges.RangeSpec) item).size();
            }
            ArrayTracker.recordPendingUpdates(this, total);
        }
        String expectedType = (targetElementType != null) ? targetElementType : elementType;
        if ("text".equals(expectedType) && !(value instanceof String)) {
            if (convertToString) value = String.valueOf(value);
            else if (TypeChecker.isEnforcing()) throw new ProgramError("Type mismatch: cannot assign " + typeChecker.getConcreteType(value) + " to array of type text[]");
        } else if (!"text".equals(expectedType) && TypeChecker.isEnforcing() && !typeChecker.validateType(expectedType, value)) {
            throw new ProgramError("Type mismatch: cannot assign " + typeChecker.getConcreteType(value) + " to array of type " + expectedType + "[]");
        }
        for (Object item : list) {
            if (!(item instanceof Ranges.RangeSpec)) throw new ProgramError("Multi-range contains non-range");
            dropWritten((Ranges.RangeSpec) item);
            registerPendingUpdate(new PendingRangeUpdate((Ranges.RangeSpec) item, value, nextPendingUpdateOrder++));
        }
        if (!isMutable) becomeMutable();
        lastIndex = null; lastValue = null;
        invalidateSize();
        if (computedCache != null) { computedCache.clear(); clearRecentCache(); }
    }


    // ----- Pending updates -----
    private void applyPendingUpdatesForIndex(long index) {
        if (!hasPendingUpdates || pendingUpdates.isEmpty()) return;
        PendingRangeUpdate resolved = resolvePendingUpdateForIndex(index);
        if (resolved == null) return;
        if (cache != null && cache.containsKey(index)) return;
        if (cache == null) cache = new HashMap<Long, Object>();
        cache.put(index, resolved.value);
        invalidateRecentCache(index);
    }

    private void registerPendingUpdate(PendingRangeUpdate update) {
        pendingUpdates.add(update);
        hasPendingUpdates = true;
        if (pendingUpdatesByStart != null) {
            addPendingUpdateToTree(update);
            return;
        }
        if (pendingUpdates.size() >= PENDING_UPDATES_TREE_THRESHOLD) {
            convertPendingUpdatesToTreeIndex();
        }
    }

    private void addPendingUpdateToTree(PendingRangeUpdate update) {
        if (pendingUpdatesByStart == null) pendingUpdatesByStart = new TreeMap<Long, List<PendingRangeUpdate>>();
        long start = update.range.start.longValue();
        List<PendingRangeUpdate> list = pendingUpdatesByStart.get(start);
        if (list == null) { list = new ArrayList<PendingRangeUpdate>(); pendingUpdatesByStart.put(start, list); }
        list.add(update);
        pendingUpdateOrderPrefixDirty = true;
    }

    private void convertPendingUpdatesToTreeIndex() {
        pendingUpdatesByStart = new TreeMap<Long, List<PendingRangeUpdate>>();
        for (PendingRangeUpdate u : pendingUpdates) addPendingUpdateToTree(u);
    }

    private void rebuildPendingUpdateOrderPrefix() {
        if (pendingUpdatesByStart == null) { pendingUpdateOrderPrefixByStart = null; pendingUpdateOrderPrefixDirty = false; return; }
        pendingUpdateOrderPrefixByStart = new TreeMap<Long, Long>();
        long runningMax = Long.MIN_VALUE;
        for (Map.Entry<Long, List<PendingRangeUpdate>> entry : pendingUpdatesByStart.entrySet()) {
            long bucketMax = Long.MIN_VALUE;
            for (PendingRangeUpdate u : entry.getValue()) if (u.order > bucketMax) bucketMax = u.order;
            if (bucketMax > runningMax) runningMax = bucketMax;
            pendingUpdateOrderPrefixByStart.put(entry.getKey(), runningMax);
        }
        pendingUpdateOrderPrefixDirty = false;
    }

    private PendingRangeUpdate resolvePendingUpdateForIndex(long index) {
        if (pendingUpdatesByStart == null) {
            for (int i = pendingUpdates.size() - 1; i >= 0; i--) {
                PendingRangeUpdate u = pendingUpdates.get(i);
                if (u.contains(index)) return u;
            }
            return null;
        }
        if (pendingUpdateOrderPrefixDirty || pendingUpdateOrderPrefixByStart == null) {
            rebuildPendingUpdateOrderPrefix();
        }
        PendingRangeUpdate winner = null;
        NavigableMap<Long, List<PendingRangeUpdate>> candidates = pendingUpdatesByStart.headMap(index, true);
        for (Map.Entry<Long, List<PendingRangeUpdate>> entry : candidates.descendingMap().entrySet()) {
            List<PendingRangeUpdate> list = entry.getValue();
            for (int i = list.size() - 1; i >= 0; i--) {
                PendingRangeUpdate candidate = list.get(i);
                if (winner != null && candidate.order <= winner.order) break;
                if (!candidate.contains(index)) continue;
                if (winner == null || candidate.order > winner.order) winner = candidate;
            }
            if (winner != null && pendingUpdateOrderPrefixByStart != null) {
                Long remainingMax = pendingUpdateOrderPrefixByStart.get(entry.getKey());
                if (remainingMax != null && winner.order >= remainingMax) break;
            }
        }
        return winner;
    }

    /**
     * A stored element is always newer than every pending range write: a new range write removes the
     * elements it covers, so lookups and commits can let stored elements win.
     */
    private void dropWritten(Ranges.RangeSpec r) {
        if (unboxedIntCache == null && unboxedFloatCache == null && (cache == null || cache.isEmpty())) return;
        long rangeSize = r.size();
        long stored = unboxedIntCache != null ? unboxedIntCache.length
                : unboxedFloatCache != null ? unboxedFloatCache.length : 0;
        for (long i = 0; i < stored; i++) {
            if (!Ranges.contains(r.start, r.end, r.step, i)) continue;
            if (unboxedIntCache != null) unboxedIntCache[(int) i] = INT_SENTINEL;
            else unboxedFloatCache[(int) i] = Double.NaN;
            invalidateRecentCache(i);
        }
        if (cache == null || cache.isEmpty()) return;
        if (rangeSize < cache.size()) {
            for (long i = 0; i < rangeSize; i++) {
                long idx = rangeIndex(r, i);
                cache.remove(Long.valueOf(idx));
                invalidateRecentCache(idx);
            }
        } else {
            for (Iterator<Long> keys = cache.keySet().iterator(); keys.hasNext();) {
                long idx = keys.next().longValue();
                if (Ranges.contains(r.start, r.end, r.step, idx)) {
                    keys.remove();
                    invalidateRecentCache(idx);
                }
            }
        }
    }

    private static long rangeIndex(Ranges.RangeSpec r, long i) {
        Numeric val = Ranges.valueAt(r.start, r.step, i);
        try {
            return val.longValueExact();
        } catch (ArithmeticException e) {
            return i;
        }
    }

    public void commitUpdates() {
        if (!hasPendingUpdates || pendingUpdates.isEmpty()) return;
        if (cache == null) cache = new HashMap<Long, Object>();
        // Newest first; an element already stored is newer than the range being applied.
        for (int u = pendingUpdates.size() - 1; u >= 0; u--) {
            PendingRangeUpdate update = pendingUpdates.get(u);
            long size = update.range.size();
            for (long i = 0; i < size; i++) {
                long idx = rangeIndex(update.range, i);
                if (unboxedIntCache != null && idx >= 0 && idx < unboxedIntCache.length
                        && unboxedIntCache[(int) idx] != INT_SENTINEL) continue;
                if (unboxedFloatCache != null && idx >= 0 && idx < unboxedFloatCache.length
                        && !Double.isNaN(unboxedFloatCache[(int) idx])) continue;
                Long key = Long.valueOf(idx);
                if (cache.containsKey(key)) continue;
                cache.put(key, update.value);
                if (computedCache != null) computedCache.remove(key);
                invalidateRecentCache(idx);
            }
        }
        invalidateSize();
        pendingUpdates.clear();
        pendingUpdatesByStart = null;
        pendingUpdateOrderPrefixByStart = null;
        pendingUpdateOrderPrefixDirty = false;
        hasPendingUpdates = false;
    }

    // ----- Formulas -----
    public void addSequenceFormula(IndexFunction formula) {
        if (watchers != null) beforeWrite(0, size() - 1, 1);
        if (formula == null) throw new InternalError("null SequenceFormula");
        if (tracked) ArrayTracker.recordFormulaApplication(this);
        sequenceFormulas.add(formula);
        clearCache();
    }

    public void addConditionalFormula(cod.runtime.ConditionalFunction formula) {
        if (watchers != null) beforeWrite(0, size() - 1, 1);
        if (formula == null) throw new InternalError("null ConditionalFormula");
        if (tracked) ArrayTracker.recordFormulaApplication(this);
        if (conditionalFormulas.isEmpty()) conditionalFormulas.add(formula);
        else {
            int last = conditionalFormulas.size() - 1;
            conditionalFormulas.set(last, formula.composeOver(conditionalFormulas.get(last)));
        }
        clearCache();
    }

    public void addLinearRecurrenceFormula(NumericFunction formula) {
        if (formula == null) throw new InternalError("null AccumulationFormula");
        if (tracked) ArrayTracker.recordFormulaApplication(this);
        linearRecurrenceFormulas.add(formula);
        clearCache();
    }

    public void addVectorRecurrenceFormula(NumericFunction formula, int sequenceIndex) {
        if (formula == null) throw new InternalError("null AccumulationFormula");
        if (sequenceIndex < 0) throw new ProgramError("Invalid vector recurrence sequence index: " + sequenceIndex);
        if (tracked) ArrayTracker.recordFormulaApplication(this);
        vectorRecurrenceFormulas.add(formula);
        clearCache();
    }

    public void clearCache() {
        if (computedCache != null) computedCache.clear();
        clearRecentCache();
        lastIndex = null; lastValue = null;
        invalidateSize();
    }

    private int sequenceEvalDepth = 0;
    private static final long WARMUP_STRIDE = 64;

    private Object evaluateSequenceFormulas(long index) {
        if (sequenceFormulas.isEmpty()) return null;
        sequenceEvalDepth++;
        try {
            try {
                return evaluateSequenceFormulasOnce(index);
            } catch (StackOverflowError deep) {
                // Only the outermost evaluation recovers; inner ones unwind to it.
                if (sequenceEvalDepth > 1) throw deep;
            }
            // A recurrence reached back too far to recurse. Fill the cache upward in short
            // strides from the nearest known element, so each step recurses only a little.
            long base = index;
            while (base > 0 && !(computedCache != null && computedCache.containsKey(Long.valueOf(base)))) {
                base -= WARMUP_STRIDE;
            }
            if (base < 0) base = 0;
            for (long j = base; j < index; j += WARMUP_STRIDE) {
                if (computedCache != null && computedCache.containsKey(Long.valueOf(j))) continue;
                try {
                    evaluateSequenceFormulasOnce(j);
                } catch (StackOverflowError ignored) {
                    // an uncovered index is evaluated on demand below
                }
            }
            return evaluateSequenceFormulasOnce(index);
        } finally {
            sequenceEvalDepth--;
        }
    }

    private Object evaluateSequenceFormulasOnce(long index) {
        for (int i = sequenceFormulas.size() - 1; i >= 0; i--) {
            IndexFunction f = sequenceFormulas.get(i);
            if (f.contains(index)) {
                try {
                    Object result = f.apply(index);
                    if (computedCache == null) computedCache = new HashMap<Long, Object>();
                    computedCache.put(index, result);
                    return result;
                } catch (Exception e) { throw new InternalError("Sequence formula failed", e); }
            }
        }
        return null;
    }

    private Object evaluateConditionalFormulas(long index) {
        if (conditionalFormulas.isEmpty()) return null;
        for (int i = conditionalFormulas.size() - 1; i >= 0; i--) {
            cod.runtime.ConditionalFunction f = conditionalFormulas.get(i);
            if (f.contains(index)) {
                try {
                    Object result = f.apply(index);
                    if (result != null) {
                        if (computedCache == null) computedCache = new HashMap<Long, Object>();
                        computedCache.put(index, result);
                    }
                    return result;
                } catch (Exception e) { throw new InternalError("Conditional formula failed", e); }
            }
        }
        return null;
    }

    private Object evaluateLinearRecurrenceFormulas(long index) {
        if (linearRecurrenceFormulas.isEmpty()) return null;
        int last = linearRecurrenceFormulas.size() - 1;
        if (last >= 0) {
            NumericFunction f = linearRecurrenceFormulas.get(last);
            try {
                Numeric result = f.apply(Numeric.fromLong(index));
                if (computedCache == null) computedCache = new HashMap<Long, Object>();
                computedCache.put(index, result);
                return result;
            } catch (Exception e) { throw new InternalError("Linear recurrence failed", e); }
        }
        return null;
    }

    private Object evaluateVectorRecurrenceFormulas(long index) {
        if (vectorRecurrenceFormulas.isEmpty()) return null;
        int last = vectorRecurrenceFormulas.size() - 1;
        if (last >= 0) {
            NumericFunction f = vectorRecurrenceFormulas.get(last);
            try {
                Numeric result = f.apply(Numeric.fromLong(index));
                if (computedCache == null) computedCache = new HashMap<Long, Object>();
                computedCache.put(index, result);
                return result;
            } catch (Exception e) { throw new InternalError("Vector recurrence failed", e); }
        }
        return null;
    }

    // ----- Output tracking -----
    public void recordOutput(long index, Object value) {
        List<Object> outputs = outputCache.get(index);
        if (outputs == null) { outputs = new ArrayList<Object>(); outputCache.put(index, outputs); }
        outputs.add(value);
        hasOutputs = true;
    }

    public List<Object> getOutputs(long index) { return outputCache.get(index); }
    public boolean hasOutputs() { return hasOutputs; }
    public void clearOutputs() { outputCache.clear(); hasOutputs = false; }

    public Object getWithOutputs(long index, List<Object> outputsOut) {
        Object value = get(index);
        if (hasOutputs && outputCache.containsKey(index)) {
            List<Object> recorded = outputCache.get(index);
            if (recorded != null) outputsOut.addAll(recorded);
        }
        return value;
    }

    public List<Object> toList() {
        commitUpdates();
        List<Object> result = new ArrayList<Object>();
        long size = size();
        for (long i = 0; i < size; i++) result.add(get(i));
        return result;
    }

    public void discardUpdates() {
        pendingUpdates.clear();
        pendingUpdatesByStart = null;
        pendingUpdateOrderPrefixByStart = null;
        pendingUpdateOrderPrefixDirty = false;
        hasPendingUpdates = false;
    }

    /** Moves every written element of the unboxed long[]/double[] storage into the boxed cache. */
    private void demoteUnboxedStorage() {
        if (cache == null) cache = new HashMap<Long, Object>();
        if (unboxedIntCache != null) {
            for (int i = 0; i < unboxedIntCache.length; i++) {
                if (unboxedIntCache[i] != INT_SENTINEL) {
                    cache.put(Long.valueOf(i), Numeric.fromLong(unboxedIntCache[i]));
                }
            }
            unboxedIntCache = null;
        }
        if (unboxedFloatCache != null) {
            for (int i = 0; i < unboxedFloatCache.length; i++) {
                if (!Double.isNaN(unboxedFloatCache[i])) {
                    cache.put(Long.valueOf(i), Numeric.fromDouble(unboxedFloatCache[i]));
                }
            }
            unboxedFloatCache = null;
        }
        clearRecentCache();
        lastIndex = null;
        lastValue = null;
    }

    private void becomeMutable() {
        if (isMutable) return;
        isMutable = true;
        long sz = size();
        if (sz > 0 && sz <= MAX_UNBOXED_SIZE && !convertToString) {
            if ("int".equals(elementType) || "i64".equals(elementType)) {
                unboxedIntCache = new long[(int) sz];
                Arrays.fill(unboxedIntCache, INT_SENTINEL);
                return;
            } else if ("float".equals(elementType) || "f64".equals(elementType)) {
                unboxedFloatCache = new double[(int) sz];
                Arrays.fill(unboxedFloatCache, Double.NaN);
                return;
            }
        }
        if (cache == null) cache = new HashMap<Long, Object>();
    }

    private Numeric getStart() {
        if (cachedStart == null) {
            if (baseRange != null) {
                Object startObj = evaluator.evaluate(baseRange.start);
                cachedStart = Values.toNumeric(startObj);
            }
            if (cachedStart == null) cachedStart = Numeric.zero(1);
        }
        return cachedStart;
    }

    private Numeric getEnd() {
        if (cachedEnd == null) {
            if (baseRange != null) {
                Object endObj = evaluator.evaluate(baseRange.end);
                cachedEnd = Values.toNumeric(endObj);
            }
            if (cachedEnd == null) cachedEnd = Numeric.zero(1);
        }
        return cachedEnd;
    }

    private Numeric getStep() {
        if (cachedStep != null) return cachedStep;
        if (baseRange != null && baseRange.step != null) {
            Object stepObj = evaluator.evaluate(baseRange.step);
            cachedStep = Values.toNumeric(stepObj);
            if (cachedStep == null) cachedStep = Numeric.one(1);
        } else if (cachedStep == null) {
            Numeric start = getStart();
            Numeric end = getEnd();
            cachedStep = (start.compareTo(end) <= 0) ? Numeric.one(1) : Numeric.minusOne(1);
        }
        return cachedStep;
    }

    // ----- Inner views -----
    private class LazyRangeView extends AbstractList<Object> {
        private final WeakReference<LazyArray> parentRef;
        private final Ranges.RangeSpec range;
        private final long size;
        
        LazyRangeView(Ranges.RangeSpec spec) {
            this.parentRef = new WeakReference<LazyArray>(LazyArray.this);
            long arraySize = LazyArray.this.size();
            long adjStart = Ranges.wrapNegativeIndex(spec.start.longValue(), arraySize);
            long adjEnd = Ranges.wrapNegativeIndex(spec.end.longValue(), arraySize);
            if (adjStart < 0 || adjStart >= arraySize) throw new ProgramError("Start out of bounds");
            if (adjEnd < 0 || adjEnd >= arraySize) throw new ProgramError("End out of bounds");
            this.range = new Ranges.RangeSpec(Numeric.fromLong(adjStart), Numeric.fromLong(adjEnd), spec.step);
            this.size = this.range.size();
        }

        @Override public Object get(int index) {
            if (index < 0 || index >= size) throw new IndexOutOfBoundsException();
            LazyArray parent = parentRef.get();
            if (parent == null) throw new ProgramError("Array garbage collected");
            Numeric val = Ranges.valueAt(range.start, range.step, index);
            long actual;
            try {
                actual = val.longValueExact();
            } catch (ArithmeticException e) {
                throw new ProgramError("Non-integer index in array access: " + val);
            }
            return parent.get(actual);
        }
        @Override public int size() { return (int) size; }
        @Override public Iterator<Object> iterator() { return new LazyRangeIterator(); }
        private class LazyRangeIterator implements Iterator<Object> {
            int cur = 0;
            @Override public boolean hasNext() { return cur < size; }
            @Override public Object next() { if (!hasNext()) throw new NoSuchElementException(); return get(cur++); }
            @Override public void remove() { throw new UnsupportedOperationException(); }
        }
    }

    private class LazyMultiRangeView extends AbstractList<Object> {
        private final List<LazyRangeView> views;
        private final int totalSize;
        private final int[] offsets;
        
        LazyMultiRangeView(List<Ranges.RangeSpec> specs) {
            this.views = new ArrayList<LazyRangeView>();
            int total = 0;
            for (Ranges.RangeSpec spec : specs) {
                LazyRangeView view = new LazyRangeView(spec);
                views.add(view);
                total += view.size();
            }
            this.totalSize = total;
            this.offsets = new int[views.size()];
            int off = 0;
            for (int i = 0; i < views.size(); i++) { offsets[i] = off; off += views.get(i).size(); }
        }
        @Override public Object get(int index) {
            if (index < 0 || index >= totalSize) throw new IndexOutOfBoundsException();
            int i = 0;
            while (i < offsets.length && index >= offsets[i] + views.get(i).size()) i++;
            if (i >= offsets.length) throw new IndexOutOfBoundsException();
            return views.get(i).get(index - offsets[i]);
        }
        @Override public int size() { return totalSize; }
        @Override public Iterator<Object> iterator() { return new LazyMultiRangeIterator(); }
        private class LazyMultiRangeIterator implements Iterator<Object> {
            int curView = 0, curOffset = 0;
            @Override public boolean hasNext() { return curView < views.size() && curOffset < views.get(curView).size(); }
            @Override public Object next() {
                if (!hasNext()) throw new NoSuchElementException();
                Object val = views.get(curView).get(curOffset++);
                if (curOffset >= views.get(curView).size()) { curView++; curOffset = 0; }
                return val;
            }
            @Override public void remove() { throw new UnsupportedOperationException(); }
        }
    }

    @Override
    public String toString() {
        try {
            return "LazyArray[id=" + arrayId + ", size=" + size() + ", type=" + elementType +
                   (convertToString ? ", converting to " + targetElementType : "") +
                   (isMutable() ? ", mutable" : ", immutable") +
                   (hasPendingUpdates ? ", pending=" + pendingUpdates.size() : "") +
                   ", cache=" + (cache != null ? cache.size() : 0) +
                   "]";
        } catch (Exception e) { return "LazyArray[id=" + arrayId + ", error]"; }
    }
}