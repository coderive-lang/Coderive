// LiteralRegistry.java - Updated to use Evaluator directly
package cod.vm.registry;

import cod.runtime.Values;

import cod.error.ProgramError;
import cod.vm.context.ExecutionContext;
import cod.vm.context.Evaluator;
import cod.vm.types.TypeChecker;
import cod.vm.array.LazyArray;
import cod.runtime.Ranges;

import java.util.*;

public class LiteralRegistry {
    
    private final Map<String, PropertyHandler> propertyHandlers;
    private final Map<String, Set<Class<?>>> propertyTypes;
    private final Map<String, MethodHandler> methodHandlers;
    private final Map<String, Set<Class<?>>> methodTypes;
    private Evaluator interpreter;
    
    // ===== Property Names =====
    public static final String _SIZE = "size";
    public static final String _LENGTH = "length";
    public static final String _START = "start";
    public static final String _END = "end";
    public static final String _STEP = "step";
    
    // ===== Method Names =====
    public static final String _COLLECT = "collect";
    public static final String _MAP = "map";
    public static final String _FILTER = "filter";
    public static final String _REDUCE = "reduce";
    public static final String _SCAN = "scan";
    public static final String _ZIP = "zip";
    public static final String _HAS = "has";
    public static final String _FIND = "find";
    public static final String _FIND_LAST = "findLast";
    public static final String _REPLACE = "replace";
    public static final String _SPLIT = "split";
    public static final String _STARTS = "starts";
    public static final String _ENDS = "ends";
    public static final String _TRIM = "trim";
    public static final String _IS_EMPTY = "isEmpty";
    public static final String _IS_BLANK = "isBlank";
    public static final String _REPEAT = "repeat";
    public static final String _TO_UPPER = "toUpper";
    public static final String _TO_LOWER = "toLower";
    public static final String _IS_UPPER = "isUpper";
    
    public LiteralRegistry(Evaluator interpreter) {
        this.interpreter = interpreter;
        this.propertyHandlers = new HashMap<String, PropertyHandler>();
        this.propertyTypes = new HashMap<String, Set<Class<?>>>();
        this.methodHandlers = new HashMap<String, MethodHandler>();
        this.methodTypes = new HashMap<String, Set<Class<?>>>();
        registerBuiltInHandlers();
    }
    
    public void setInterpreter(Evaluator interpreter) {
        if (interpreter == null) throw new IllegalArgumentException("Cannot set null interpreter");
        this.interpreter = interpreter;
    }
    
    private void registerBuiltInHandlers() {
        define(_SIZE, 
            new PropertyHandler() {
                @Override
                public Object handle(Object literal, ExecutionContext ctx) {
                    if (literal instanceof Ranges.RangeSpec) {
                        return ((Ranges.RangeSpec) literal).size();
                    } else if (literal instanceof LazyArray) {
                        return handleArraySize((LazyArray) literal);
                    } else if (literal instanceof List) {
                        return ((List<?>) literal).size();
                    }
                    throw new ProgramError("Unsupported type for .size");
                }
            },
            Ranges.RangeSpec.class, LazyArray.class, List.class
        );

        define(_LENGTH,
            new PropertyHandler() {
                @Override
                public Object handle(Object literal, ExecutionContext ctx) {
                    return handleStringLength(literal);
                }
            },
            String.class
        );
        
        define(_START,
            new PropertyHandler() {
                @Override
                public Object handle(Object literal, ExecutionContext ctx) {
                    if (literal instanceof Ranges.RangeSpec) {
                        return ((Ranges.RangeSpec) literal).start;
                    }
                    throw new ProgramError(".start is only supported on ranges");
                }
            },
            Ranges.RangeSpec.class
        );
        
        define(_END,
            new PropertyHandler() {
                @Override
                public Object handle(Object literal, ExecutionContext ctx) {
                    if (literal instanceof Ranges.RangeSpec) {
                        return ((Ranges.RangeSpec) literal).end;
                    }
                    throw new ProgramError(".end is only supported on ranges");
                }
            },
            Ranges.RangeSpec.class
        );
        
        define(_STEP,
            new PropertyHandler() {
                @Override
                public Object handle(Object literal, ExecutionContext ctx) {
                    if (literal instanceof Ranges.RangeSpec) {
                        return ((Ranges.RangeSpec) literal).step;
                    }
                    throw new ProgramError(".step is only supported on ranges");
                }
            },
            Ranges.RangeSpec.class
        );
        
        define(_COLLECT,
            new MethodHandler() {
                @Override
                public Object handle(Object literal, List<Object> arguments, ExecutionContext ctx) {
                    requireArgCount(_COLLECT, arguments, 0);
                    if (literal instanceof Ranges.RangeSpec) {
                        return new LazyArray(literal, ctx.getTypeChecker());
                    }
                    if (literal instanceof LazyArray) return literal;
                    if (literal instanceof List) return literal;
                    throw new ProgramError("collect() is only supported on ranges, LazyArrays, and Lists, got: " + 
                        (literal != null ? literal.getClass().getSimpleName() : "null"));
                }
            },
            Ranges.RangeSpec.class, LazyArray.class, List.class
        );
        
        define(_MAP,
            new MethodHandler() {
                @Override
                public Object handle(Object literal, List<Object> arguments, ExecutionContext ctx) {
                    return handleArrayMap(liftRange(literal, ctx), arguments, ctx);
                }
            },
            Ranges.RangeSpec.class, LazyArray.class, List.class
        );
        
        define(_FILTER,
            new MethodHandler() {
                @Override
                public Object handle(Object literal, List<Object> arguments, ExecutionContext ctx) {
                    return handleArrayFilter(liftRange(literal, ctx), arguments, ctx);
                }
            },
            Ranges.RangeSpec.class, LazyArray.class, List.class
        );
        
        define(_REDUCE,
            new MethodHandler() {
                @Override
                public Object handle(Object literal, List<Object> arguments, ExecutionContext ctx) {
                    return handleArrayReduce(liftRange(literal, ctx), arguments, ctx);
                }
            },
            Ranges.RangeSpec.class, LazyArray.class, List.class
        );

        define(_SCAN,
            new MethodHandler() {
                @Override
                public Object handle(Object literal, List<Object> arguments, ExecutionContext ctx) {
                    return handleArrayScan(liftRange(literal, ctx), arguments);
                }
            },
            Ranges.RangeSpec.class, LazyArray.class, List.class
        );

        define(_ZIP,
            new MethodHandler() {
                @Override
                public Object handle(Object literal, List<Object> arguments, ExecutionContext ctx) {
                    return handleArrayZip(liftRange(literal, ctx), arguments, ctx);
                }
            },
            Ranges.RangeSpec.class, LazyArray.class, List.class
        );

        define(_HAS,
            new MethodHandler() {
                @Override
                public Object handle(Object literal, List<Object> arguments, ExecutionContext ctx) {
                    return handleStringHas(literal, arguments);
                }
            },
            String.class
        );

        define(_FIND,
            new MethodHandler() {
                @Override
                public Object handle(Object literal, List<Object> arguments, ExecutionContext ctx) {
                    return handleStringFind(literal, arguments);
                }
            },
            String.class
        );

        define(_FIND_LAST,
            new MethodHandler() {
                @Override
                public Object handle(Object literal, List<Object> arguments, ExecutionContext ctx) {
                    return handleStringFindLast(literal, arguments);
                }
            },
            String.class
        );

        define(_REPLACE,
            new MethodHandler() {
                @Override
                public Object handle(Object literal, List<Object> arguments, ExecutionContext ctx) {
                    return handleStringReplace(literal, arguments);
                }
            },
            String.class
        );

        define(_SPLIT,
            new MethodHandler() {
                @Override
                public Object handle(Object literal, List<Object> arguments, ExecutionContext ctx) {
                    return handleStringSplit(literal, arguments);
                }
            },
            String.class
        );

        define(_STARTS,
            new MethodHandler() {
                @Override
                public Object handle(Object literal, List<Object> arguments, ExecutionContext ctx) {
                    return handleStringStarts(literal, arguments);
                }
            },
            String.class
        );

        define(_ENDS,
            new MethodHandler() {
                @Override
                public Object handle(Object literal, List<Object> arguments, ExecutionContext ctx) {
                    return handleStringEnds(literal, arguments);
                }
            },
            String.class
        );

        define(_TRIM,
            new MethodHandler() {
                @Override
                public Object handle(Object literal, List<Object> arguments, ExecutionContext ctx) {
                    return handleStringTrim(literal, arguments);
                }
            },
            String.class
        );

        define(_IS_EMPTY,
            new MethodHandler() {
                @Override
                public Object handle(Object literal, List<Object> arguments, ExecutionContext ctx) {
                    return handleIsEmpty(literal, arguments);
                }
            },
            String.class, LazyArray.class, List.class
        );

        define(_IS_BLANK,
            new MethodHandler() {
                @Override
                public Object handle(Object literal, List<Object> arguments, ExecutionContext ctx) {
                    return handleStringIsBlank(literal, arguments);
                }
            },
            String.class
        );

        define(_REPEAT,
            new MethodHandler() {
                @Override
                public Object handle(Object literal, List<Object> arguments, ExecutionContext ctx) {
                    return handleStringRepeat(literal, arguments);
                }
            },
            String.class
        );

        define(_TO_UPPER,
            new MethodHandler() {
                @Override
                public Object handle(Object literal, List<Object> arguments, ExecutionContext ctx) {
                    return handleStringToUpper(literal, arguments);
                }
            },
            String.class
        );

        define(_TO_LOWER,
            new MethodHandler() {
                @Override
                public Object handle(Object literal, List<Object> arguments, ExecutionContext ctx) {
                    return handleStringToLower(literal, arguments);
                }
            },
            String.class
        );

        define(_IS_UPPER,
            new MethodHandler() {
                @Override
                public Object handle(Object literal, List<Object> arguments, ExecutionContext ctx) {
                    return handleStringIsUpper(literal, arguments);
                }
            },
            String.class
        );
    }
    
    public void define(String propertyName, PropertyHandler handler, Class<?>... types) {
        propertyHandlers.put(propertyName, handler);
        Set<Class<?>> typeSet = new HashSet<Class<?>>();
        for (Class<?> type : types) typeSet.add(type);
        propertyTypes.put(propertyName, typeSet);
    }
    
    public void define(String methodName, MethodHandler handler, Class<?>... types) {
        methodHandlers.put(methodName, handler);
        Set<Class<?>> typeSet = new HashSet<Class<?>>();
        for (Class<?> type : types) typeSet.add(type);
        methodTypes.put(methodName, typeSet);
    }
    
    public boolean hasProperty(Object literal, String propertyName) {
        if (literal == null || propertyName == null) return false;
        Set<Class<?>> types = propertyTypes.get(propertyName);
        if (types == null) return false;
        for (Class<?> type : types) {
            if (type.isAssignableFrom(literal.getClass())) return true;
        }
        return false;
    }
    
    public boolean hasMethod(Object literal, String methodName) {
        if (literal == null || methodName == null) return false;
        Set<Class<?>> types = methodTypes.get(methodName);
        if (types == null) return false;
        for (Class<?> type : types) {
            if (type.isAssignableFrom(literal.getClass())) return true;
        }
        return false;
    }
    
    public Object handleProperty(Object literal, String propertyName, ExecutionContext ctx) {
        if (literal == null) throw new ProgramError("Cannot access property '" + propertyName + "' on null");
        if (interpreter == null) throw new ProgramError("LiteralRegistry not properly initialized - missing interpreter");
        if (!hasProperty(literal, propertyName)) {
            throw new ProgramError("Property '" + propertyName + "' not supported by " + literal.getClass().getSimpleName());
        }
        PropertyHandler handler = propertyHandlers.get(propertyName);
        if (handler == null) throw new ProgramError("No handler defined for property: " + propertyName);
        return handler.handle(literal, ctx);
    }
    
    public Object handleMethod(Object literal, String methodName, List<Object> arguments, ExecutionContext ctx) {
        if (literal == null) throw new ProgramError("Cannot call method '" + methodName + "' on null");
        if (interpreter == null) throw new ProgramError("LiteralRegistry not properly initialized - missing interpreter");
        if (!hasMethod(literal, methodName)) {
            throw new ProgramError("Method '" + methodName + "' not supported by " + literal.getClass().getSimpleName());
        }
        MethodHandler handler = methodHandlers.get(methodName);
        if (handler == null) throw new ProgramError("No handler defined for method: " + methodName);
        return handler.handle(literal, arguments, ctx);
    }
    
    private Object handleArraySize(LazyArray array) {
        if (array.hasPendingUpdates()) array.commitUpdates();
        long size = array.size();
        return (size <= Integer.MAX_VALUE) ? (int) size : size;
    }
    
    private Object handleStringLength(Object literal) {
        if (!(literal instanceof String)) throw new ProgramError("length is only supported on text values");
        return ((String) literal).length();
    }

    private String asText(Object value) { return Values.asString(value); }

    private void requireArgCount(String method, List<Object> arguments, int expected) {
        int actual = arguments == null ? 0 : arguments.size();
        if (actual != expected) throw new ProgramError(method + " expects " + expected + " argument(s), got " + actual);
    }

    private String requireStringTarget(Object literal, String method) {
        if (!(literal instanceof String)) throw new ProgramError(method + " is only supported on text values");
        return (String) literal;
    }

    private Object handleStringHas(Object literal, List<Object> arguments) {
        requireArgCount(_HAS, arguments, 1);
        String target = requireStringTarget(literal, _HAS);
        return target.contains(asText(arguments.get(0)));
    }

    private Object handleStringFind(Object literal, List<Object> arguments) {
        requireArgCount(_FIND, arguments, 1);
        String target = requireStringTarget(literal, _FIND);
        return target.indexOf(asText(arguments.get(0)));
    }

    private Object handleStringFindLast(Object literal, List<Object> arguments) {
        requireArgCount(_FIND_LAST, arguments, 1);
        String target = requireStringTarget(literal, _FIND_LAST);
        return target.lastIndexOf(asText(arguments.get(0)));
    }

    private Object handleStringReplace(Object literal, List<Object> arguments) {
        requireArgCount(_REPLACE, arguments, 2);
        String target = requireStringTarget(literal, _REPLACE);
        return target.replace(asText(arguments.get(0)), asText(arguments.get(1)));
    }

    private Object handleStringSplit(Object literal, List<Object> arguments) {
        requireArgCount(_SPLIT, arguments, 1);
        String target = requireStringTarget(literal, _SPLIT);
        String delimiter = asText(arguments.get(0));
        List<Object> result = new ArrayList<Object>();
        if (delimiter.length() == 0) {
            for (int i = 0; i < target.length(); i++) {
                result.add(String.valueOf(target.charAt(i)));
            }
            return result;
        }

        int from = 0;
        while (true) {
            int at = target.indexOf(delimiter, from);
            if (at < 0) {
                result.add(target.substring(from));
                break;
            }
            result.add(target.substring(from, at));
            from = at + delimiter.length();
        }
        return result;
    }

    private Object handleStringStarts(Object literal, List<Object> arguments) {
        requireArgCount(_STARTS, arguments, 1);
        String target = requireStringTarget(literal, _STARTS);
        return target.startsWith(asText(arguments.get(0)));
    }

    private Object handleStringEnds(Object literal, List<Object> arguments) {
        requireArgCount(_ENDS, arguments, 1);
        String target = requireStringTarget(literal, _ENDS);
        return target.endsWith(asText(arguments.get(0)));
    }

    private Object handleStringTrim(Object literal, List<Object> arguments) {
        requireArgCount(_TRIM, arguments, 0);
        String target = requireStringTarget(literal, _TRIM);
        return target.trim();
    }

    @SuppressWarnings("unchecked")
    private Object handleIsEmpty(Object literal, List<Object> arguments) {
        requireArgCount(_IS_EMPTY, arguments, 0);
        if (literal instanceof String) return ((String) literal).isEmpty();
        LazyArray naturalArray = asLazyArray(literal);
        if (naturalArray != null) return naturalArray.size() == 0L;
        if (literal instanceof List) return ((List<Object>) literal).isEmpty();
        throw new ProgramError("isEmpty is not supported on " + literal.getClass().getSimpleName());
    }

    private Object handleStringIsBlank(Object literal, List<Object> arguments) {
        requireArgCount(_IS_BLANK, arguments, 0);
        String target = requireStringTarget(literal, _IS_BLANK);
        for (int i = 0; i < target.length(); i++) {
            if (!Character.isWhitespace(target.charAt(i))) return false;
        }
        return true;
    }

    private Object handleStringRepeat(Object literal, List<Object> arguments) {
        requireArgCount(_REPEAT, arguments, 1);
        String target = requireStringTarget(literal, _REPEAT);
        long count = Values.toLong(arguments.get(0));
        if (count < 0) throw new ProgramError("repeat expects a non-negative count, got " + count);
        if (count == 0) return "";
        if (count > Integer.MAX_VALUE) throw new ProgramError("repeat count is too large: " + count);
        long unitLength = target.length();
        if (unitLength != 0 && count > Long.MAX_VALUE / unitLength) {
            throw new ProgramError("repeat result is too large");
        }
        long expectedLength = unitLength * count;
        if (expectedLength > Integer.MAX_VALUE) throw new ProgramError("repeat result is too large");
        StringBuilder sb = new StringBuilder((int) expectedLength);
        for (int i = 0; i < (int) count; i++) {
            sb.append(target);
        }
        return sb.toString();
    }

    private Object handleStringToUpper(Object literal, List<Object> arguments) {
        requireArgCount(_TO_UPPER, arguments, 0);
        String target = requireStringTarget(literal, _TO_UPPER);
        return target.toUpperCase();
    }

    private Object handleStringToLower(Object literal, List<Object> arguments) {
        requireArgCount(_TO_LOWER, arguments, 0);
        String target = requireStringTarget(literal, _TO_LOWER);
        return target.toLowerCase();
    }

    private Object handleStringIsUpper(Object literal, List<Object> arguments) {
        requireArgCount(_IS_UPPER, arguments, 0);
        String target = requireStringTarget(literal, _IS_UPPER);
        boolean seenLetter = false;
        for (int i = 0; i < target.length(); i++) {
            char ch = target.charAt(i);
            if (Character.isLetter(ch)) {
                seenLetter = true;
                if (!Character.isUpperCase(ch)) return false;
            }
        }
        return seenLetter;
    }

    @SuppressWarnings("unchecked")
    private List<Object> asConcreteList(Object literal) {
        if (literal instanceof List) return (List<Object>) literal;
        throw new ProgramError("Expected list literal target");
    }

    /** A raw range is lifted to a lazy array so map/filter/zip stay lazy over it. */
    private Object liftRange(Object literal, ExecutionContext ctx) {
        if (literal instanceof Ranges.RangeSpec) {
            Ranges.RangeSpec spec = (Ranges.RangeSpec) literal;
            LazyArray lifted = new LazyArray(spec, ctx.getTypeChecker());
            // Carry over values written into the range; unwritten indices stay computed.
            if (spec.mutations != null) {
                for (Map.Entry<Long, Object> e : spec.mutations.entrySet()) {
                    lifted.set(e.getKey().longValue(), e.getValue());
                }
            }
            return lifted;
        }
        return literal;
    }

    private LazyArray asLazyArray(Object literal) {
        if (literal instanceof LazyArray) {
            LazyArray arr = (LazyArray) literal;
            if (arr.hasPendingUpdates()) arr.commitUpdates();
            return arr;
        }
        return null;
    }
    
    private Object invokeArrayCallback(Object callbackObj, String methodName, ExecutionContext ctx, Object... args) {
        List<Object> callbackArgs = new ArrayList<Object>();
        if (args != null) {
            for (Object arg : args) callbackArgs.add(arg);
        }
        return interpreter.invokeLambda(callbackObj, callbackArgs, ctx, methodName);
    }
    
    private Object handleArrayMap(Object literal, List<Object> arguments, final ExecutionContext ctx) {
        if (arguments == null || arguments.isEmpty()) {
            throw new ProgramError("map expects a callback or (operator, operand)");
        }
        final LazyLazyArrayMapView sourceMapView = literal instanceof LazyLazyArrayMapView
            ? (LazyLazyArrayMapView) literal : null;
        final LazyArray naturalArray = asLazyArray(literal);
        List<Object> source = naturalArray == null ? asConcreteList(literal) : null;
        
        if (looksLikeOperatorMap(arguments)) {
            final String op = String.valueOf(arguments.get(0));
            final Object operand = arguments.get(1);
            final TypeChecker typeHandler = ctx.getTypeChecker();
            if (sourceMapView != null) {
                return sourceMapView.compose(new LazyArrayMapper() {
                    @Override public Object map(long index, Object value) {
                        return applyOperator(typeHandler, value, op, operand);
                    }
                });
            }
            if (naturalArray != null) {
                return new LazyLazyArrayMapView(naturalArray, new LazyArrayMapper() {
                    @Override public Object map(long index, Object value) {
                        return applyOperator(typeHandler, value, op, operand);
                    }
                });
            }
            List<Object> result = new ArrayList<Object>(source.size());
            for (int i = 0; i < source.size(); i++) {
                result.add(applyOperator(typeHandler, source.get(i), op, operand));
            }
            return result;
        }
        
        if (arguments.size() != 1) {
            throw new ProgramError("map callback mode expects exactly one argument");
        }
        final Object callback = arguments.get(0);
        if (sourceMapView != null) {
            return sourceMapView.compose(new LazyArrayMapper() {
                @Override public Object map(long index, Object value) {
                    return invokeArrayCallback(callback, _MAP, ctx, value, Integer.valueOf((int) index));
                }
            });
        }
        if (naturalArray != null) {
            return new LazyLazyArrayMapView(naturalArray, new LazyArrayMapper() {
                @Override public Object map(long index, Object value) {
                    return invokeArrayCallback(callback, _MAP, ctx, value, Integer.valueOf((int) index));
                }
            });
        }
        List<Object> result = new ArrayList<Object>(source.size());
        for (int i = 0; i < source.size(); i++) {
            result.add(invokeArrayCallback(callback, _MAP, ctx, source.get(i), Integer.valueOf(i)));
        }
        return result;
    }
    
    private Object handleArrayFilter(Object literal, List<Object> arguments, final ExecutionContext ctx) {
        if (arguments == null || arguments.isEmpty()) {
            throw new ProgramError("filter expects a callback or (operator, operand)");
        }
        final LazyLazyArrayFilterView sourceFilterView = literal instanceof LazyLazyArrayFilterView
            ? (LazyLazyArrayFilterView) literal : null;
        final LazyArray naturalArray = asLazyArray(literal);
        List<Object> source = naturalArray == null ? asConcreteList(literal) : null;
        
        if (looksLikeOperatorFilter(arguments)) {
            final String op = String.valueOf(arguments.get(0));
            final Object operand = arguments.get(1);
            final TypeChecker typeHandler = ctx.getTypeChecker();
            if (sourceFilterView != null) {
                return sourceFilterView.compose(new LazyArrayPredicate() {
                    @Override public boolean test(long index, Object value) {
                        Object comparison = compareWithOperator(typeHandler, value, op, operand);
                        return Values.isTruthy(comparison);
                    }
                });
            }
            if (naturalArray != null) {
                return new LazyLazyArrayFilterView(naturalArray, new LazyArrayPredicate() {
                    @Override public boolean test(long index, Object value) {
                        Object comparison = compareWithOperator(typeHandler, value, op, operand);
                        return Values.isTruthy(comparison);
                    }
                });
            }
            List<Object> result = new ArrayList<Object>();
            for (int i = 0; i < source.size(); i++) {
                Object value = source.get(i);
                Object comparison = compareWithOperator(typeHandler, value, op, operand);
                if (Values.isTruthy(comparison)) result.add(value);
            }
            return result;
        }
        
        if (arguments.size() != 1) {
            throw new ProgramError("filter callback mode expects exactly one argument");
        }
        final Object callback = arguments.get(0);
        if (naturalArray != null) {
            return new LazyLazyArrayFilterView(naturalArray, new LazyArrayPredicate() {
                @Override public boolean test(long index, Object value) {
                    Object keep = invokeArrayCallback(callback, _FILTER, ctx, value, Integer.valueOf((int) index));
                    return Values.isTruthy(keep);
                }
            });
        }
        List<Object> result = new ArrayList<Object>();
        for (int i = 0; i < source.size(); i++) {
            Object value = source.get(i);
            Object keep = invokeArrayCallback(callback, _FILTER, ctx, value, Integer.valueOf(i));
            if (Values.isTruthy(keep)) result.add(value);
        }
        return result;
    }
    
    private Object handleArrayReduce(Object literal, List<Object> arguments, ExecutionContext ctx) {
        if (arguments == null || arguments.isEmpty() || arguments.size() > 2) {
            throw new ProgramError("reduce expects callback/op and optional initial value");
        }
        LazyArray naturalArray = asLazyArray(literal);
        List<Object> source = naturalArray == null ? asConcreteList(literal) : null;
        long sourceSizeLong = naturalArray != null ? naturalArray.size() : source.size();
        if (sourceSizeLong > Integer.MAX_VALUE) {
            throw new ProgramError("Reduce operation cannot process arrays larger than Integer.MAX_VALUE");
        }
        int sourceSize = (int) sourceSizeLong;
        if (sourceSize == 0 && arguments.size() < 2) {
            throw new ProgramError("reduce on empty array requires an initial value");
        }
        
        if (isOperatorReduce(arguments.get(0))) {
            String op = String.valueOf(arguments.get(0));
            Object accumulator;
            int startIndex;
            if (arguments.size() == 2) {
                accumulator = arguments.get(1);
                startIndex = 0;
            } else {
                accumulator = naturalArray != null ? naturalArray.get(0L) : source.get(0);
                startIndex = 1;
            }
            TypeChecker typeHandler = ctx.getTypeChecker();
            for (int i = startIndex; i < sourceSize; i++) {
                Object next = naturalArray != null ? naturalArray.get((long) i) : source.get(i);
                accumulator = applyOperator(typeHandler, accumulator, op, next);
            }
            return accumulator;
        }
        
        Object accumulator;
        int startIndex;
        if (arguments.size() == 2) {
            accumulator = arguments.get(1);
            startIndex = 0;
        } else {
            accumulator = naturalArray != null ? naturalArray.get(0L) : source.get(0);
            startIndex = 1;
        }
        
        for (int i = startIndex; i < sourceSize; i++) {
            Object value = naturalArray != null ? naturalArray.get((long) i) : source.get(i);
            accumulator = invokeArrayCallback(arguments.get(0), _REDUCE, ctx, accumulator, value, Integer.valueOf(i));
        }
        return accumulator;
    }

    private Object handleArrayScan(Object literal, List<Object> arguments) {
        requireArgCount(_SCAN, arguments, 0);
        LazyArray naturalArray = asLazyArray(literal);
        if (naturalArray != null) {
            return new LazyLazyArrayMapView(naturalArray, new LazyArrayMapper() {
                @Override public Object map(long index, Object value) {
                    return value;
                }
            });
        }
        return asConcreteList(literal);
    }

    private Object handleArrayZip(Object literal, List<Object> arguments, ExecutionContext ctx) {
        if (arguments == null || arguments.size() < 1 || arguments.size() > 2) {
            throw new ProgramError("zip expects (list or LazyArray) or (list or LazyArray, callback)");
        }
        ArrayZipSource left = toZipSource(literal);
        ArrayZipSource right = toZipSource(arguments.get(0));
        final Object callback = arguments.size() == 2 ? arguments.get(1) : null;
        return new LazyArrayZipView(left, right, callback, ctx);
    }

    private interface LazyArrayMapper { Object map(long index, Object value); }
    private interface LazyArrayPredicate { boolean test(long index, Object value); }
    private interface ArrayZipSource { long size(); Object get(long index); }

    private ArrayZipSource toZipSource(Object obj) {
        LazyArray natural = asLazyArray(obj);
        if (natural != null) return new LazyArrayZipSource(natural);
        if (obj instanceof LazyLazyArrayMapView) return new LazyMapZipSource((LazyLazyArrayMapView) obj);
        if (obj instanceof LazyLazyArrayFilterView) return new LazyFilterZipSource((LazyLazyArrayFilterView) obj);
        if (obj instanceof List) return new ListZipSource(asConcreteList(obj));
        throw new ProgramError("zip expects list or LazyArray as source");
    }

    private static final class LazyArrayZipSource implements ArrayZipSource {
        private final LazyArray source;
        LazyArrayZipSource(LazyArray source) { this.source = source; }
        @Override public long size() { return source.size(); }
        @Override public Object get(long index) { return source.get(index); }
    }

    private static final class ListZipSource implements ArrayZipSource {
        private final List<Object> source;
        ListZipSource(List<Object> source) { this.source = source; }
        @Override public long size() { return source.size(); }
        @Override public Object get(long index) { return source.get((int) index); }
    }

    private static final class LazyMapZipSource implements ArrayZipSource {
        private final LazyLazyArrayMapView source;
        LazyMapZipSource(LazyLazyArrayMapView source) { this.source = source; }
        @Override public long size() { return source.size(); }
        @Override public Object get(long index) { return source.get((int) index); }
    }

    private static final class LazyFilterZipSource implements ArrayZipSource {
        private final LazyLazyArrayFilterView source;
        LazyFilterZipSource(LazyLazyArrayFilterView source) { this.source = source; }
        @Override public long size() { return source.size(); }
        @Override public Object get(long index) { return source.get((int) index); }
    }

    private static final class LazyLazyArrayMapView extends AbstractList<Object> implements cod.runtime.FormulaArray {
        private final LazyArray source;
        private final LazyArrayMapper mapper;
        private final int size;
        LazyLazyArrayMapView(LazyArray source, LazyArrayMapper mapper) {
            this.source = source; this.mapper = mapper;
            long sourceSize = source.size();
            if (sourceSize > Integer.MAX_VALUE) throw new ProgramError("Mapped array size exceeds Integer.MAX_VALUE");
            this.size = (int) sourceSize;
        }
        LazyLazyArrayMapView compose(final LazyArrayMapper nextMapper) {
            return new LazyLazyArrayMapView(source, new LazyArrayMapper() {
                @Override public Object map(long index, Object value) {
                    return nextMapper.map(index, mapper.map(index, value));
                }
            });
        }
        @Override public Object get(int index) {
            if (index < 0 || index >= size) throw new ProgramError("Index: " + index + ", Size: " + size);
            return mapper.map(index, source.get(index));
        }
        @Override public int size() { return size; }
    }

    private static final class LazyLazyArrayFilterView extends AbstractList<Object> implements cod.runtime.FormulaArray {
        private final LazyArray source;
        private final LazyArrayPredicate predicate;
        private final List<Long> acceptedSourceIndices;
        private long scanned;
        private final long sourceSize;
        private boolean fullyScanned;
        LazyLazyArrayFilterView(LazyArray source, LazyArrayPredicate predicate) {
            this.source = source; this.predicate = predicate;
            this.acceptedSourceIndices = new ArrayList<Long>();
            this.scanned = 0L;
            this.sourceSize = source.size();
            this.fullyScanned = false;
        }
        LazyLazyArrayFilterView compose(final LazyArrayPredicate nextPredicate) {
            return new LazyLazyArrayFilterView(source, new LazyArrayPredicate() {
                @Override public boolean test(long index, Object value) {
                    return predicate.test(index, value) && nextPredicate.test(index, value);
                }
            });
        }
        @Override public Object get(int index) {
            if (index < 0) throw new ProgramError("Negative index: " + index);
            ensureAcceptedIndex(index);
            if (index >= acceptedSourceIndices.size()) {
                throw new ProgramError("Index: " + index + ", Size: " + acceptedSourceIndices.size());
            }
            return source.get(acceptedSourceIndices.get(index));
        }
        @Override public int size() { scanToEnd(); return acceptedSourceIndices.size(); }
        private void ensureAcceptedIndex(int index) {
            while (!fullyScanned && acceptedSourceIndices.size() <= index) scanNext();
        }
        private void scanToEnd() { while (!fullyScanned) scanNext(); }
        private void scanNext() {
            if (fullyScanned) return;
            if (scanned >= sourceSize) { fullyScanned = true; return; }
            if (predicate.test(scanned, source.get(scanned))) {
                acceptedSourceIndices.add(Long.valueOf(scanned));
            }
            scanned++;
            if (scanned >= sourceSize) fullyScanned = true;
        }
    }

    private final class LazyArrayZipView extends AbstractList<Object> implements cod.runtime.FormulaArray {
        private final ArrayZipSource left;
        private final ArrayZipSource right;
        private final Object callback;
        private final ExecutionContext ctx;
        private final int size;
        LazyArrayZipView(ArrayZipSource left, ArrayZipSource right, Object callback, ExecutionContext ctx) {
            this.left = left; this.right = right; this.callback = callback; this.ctx = ctx;
            long zippedSize = Math.min(left.size(), right.size());
            if (zippedSize > Integer.MAX_VALUE) throw new ProgramError("Zipped array size exceeds Integer.MAX_VALUE");
            this.size = (int) zippedSize;
        }
        @Override public Object get(int index) {
            if (index < 0 || index >= size) throw new ProgramError("Index: " + index + ", Size: " + size);
            long idx = (long) index;
            Object leftValue = left.get(idx);
            Object rightValue = right.get(idx);
            if (callback != null) {
                return invokeArrayCallback(callback, _ZIP, ctx, leftValue, rightValue, index);
            }
            return Arrays.asList(leftValue, rightValue);
        }
        @Override public int size() { return size; }
    }

    private boolean looksLikeOperatorMap(List<Object> arguments) {
        return arguments.size() == 2 && isOperatorReduce(arguments.get(0));
    }
    
    private boolean looksLikeOperatorFilter(List<Object> arguments) {
        if (arguments.size() != 2) return false;
        String op = String.valueOf(arguments.get(0));
        return "==".equals(op) || "!=".equals(op) || ">".equals(op) || "<".equals(op) || ">=".equals(op) || "<=".equals(op);
    }
    
    private boolean isOperatorReduce(Object opObj) {
        String op = String.valueOf(opObj);
        return "+".equals(op) || "-".equals(op) || "*".equals(op) || "/".equals(op);
    }
    
    private Object applyOperator(TypeChecker typeHandler, Object left, String op, Object right) {
        if ("+".equals(op)) return Values.add(left, right);
        if ("-".equals(op)) return Values.subtract(left, right);
        if ("*".equals(op)) return Values.multiply(left, right);
        if ("/".equals(op)) return Values.divide(left, right);
        throw new ProgramError("Unsupported operator for array method: " + op);
    }
    
    private Object compareWithOperator(TypeChecker typeHandler, Object left, String op, Object right) {
        int cmp = Values.compare(left, right);
        if ("==".equals(op)) return cmp == 0;
        if ("!=".equals(op)) return cmp != 0;
        if (">".equals(op)) return cmp > 0;
        if ("<".equals(op)) return cmp < 0;
        if (">=".equals(op)) return cmp >= 0;
        if ("<=".equals(op)) return cmp <= 0;
        throw new ProgramError("Unsupported comparison operator for filter: " + op);
    }
    
    public void clear() {
        propertyHandlers.clear();
        propertyTypes.clear();
        methodHandlers.clear();
        methodTypes.clear();
    }

    public interface PropertyHandler { Object handle(Object literal, ExecutionContext ctx); }
    public interface MethodHandler { Object handle(Object literal, List<Object> arguments, ExecutionContext ctx); }
}