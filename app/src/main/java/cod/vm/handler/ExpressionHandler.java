// ExpressionHandler.java - Full file without HandlerBase
package cod.vm.handler;

import cod.runtime.Values;

import cod.compiler.ast.node.*;
import cod.vm.types.TypeChecker;
import cod.error.InternalError;
import cod.error.ProgramError;
import cod.vm.context.Evaluator;
import cod.vm.context.ExecutionContext;
import cod.vm.array.LazyArray;
import cod.runtime.Ranges;
import cod.vm.types.ArrayMath;

import java.util.*;

public class ExpressionHandler {

    public static class PatternValue {
        public final Object left;
        public final Object right;
        public PatternValue(Object left, Object right) {
            this.left = left;
            this.right = right;
        }
    }

    private final Evaluator interpreter;
    private final TypeChecker typeChecker;

    public ExpressionHandler(TypeChecker typeChecker, Evaluator interpreter) {
        if (typeChecker == null) {
            throw new InternalError("ExpressionHandler constructed with null typeChecker");
        }
        if (interpreter == null) {
            throw new InternalError("ExpressionHandler constructed with null interpreter");
        }
        this.typeChecker = typeChecker;
        this.interpreter = interpreter;
    }

    // === Core Expression Evaluation ===
    
    public Object handleBinaryOp(BinaryOp node, ExecutionContext ctx) {
        if (node == null) {
            throw new InternalError("handleBinaryOp called with null node");
        }
        if (ctx == null) {
            throw new InternalError("handleBinaryOp called with null context");
        }
        
        try {
            Object left = interpreter.visit(node.left);
            Object right = interpreter.visit(node.right);
            Object result = null;

            switch (node.op) {
                case "|": // Pattern Matching OR
                    result = new PatternValue(left, right);
                    break;

                case "+":
                case "+=":
                    if (typeChecker.unwrap(left) instanceof TypeChecker.PointerValue
                        || typeChecker.unwrap(right) instanceof TypeChecker.PointerValue) {
                        return handlePointerArithmetic(left, right, true, ctx);
                    }
                    if (typeChecker.unwrap(left) instanceof cod.value.NoneValue
                        || typeChecker.unwrap(right) instanceof cod.value.NoneValue) {
                        if (Values.isString(left) || Values.isString(right)) {
                            throw new ProgramError("Cannot concatenate 'none' with text");
                        }
                        throw new ProgramError("Cannot use 'none' in arithmetic");
                    }
                    if (Values.isString(left) || Values.isString(right)) {
                        Object unwrappedLeft = typeChecker.unwrap(left);
                        Object unwrappedRight = typeChecker.unwrap(right);
                        
                        if (unwrappedLeft instanceof LazyArray) {
                            LazyArray arr = (LazyArray) unwrappedLeft;
                            if (arr.hasPendingUpdates()) {
                                arr.commitUpdates();
                            }
                        }
                        
                        if (unwrappedRight instanceof LazyArray) {
                            LazyArray arr = (LazyArray) unwrappedRight;
                            if (arr.hasPendingUpdates()) {
                                arr.commitUpdates();
                            }
                        }
                        
                        result = Values.asString(unwrappedLeft) + Values.asString(unwrappedRight);
                    } else if (ArrayMath.isArrayLike(typeChecker.unwrap(left))
                        || ArrayMath.isArrayLike(typeChecker.unwrap(right))) {
                        result = ArrayMath.apply('+', left, right);
                    } else {
                        result = Values.add(left, right);
                    }
                    break;

                case "*":
                case "*=":
                    if (ArrayMath.isArrayLike(typeChecker.unwrap(left))
                        || ArrayMath.isArrayLike(typeChecker.unwrap(right))) {
                        result = ArrayMath.apply('*', left, right);
                    } else {
                        result = Values.multiply(left, right);
                    }
                    break;

                case "-":
                case "-=":
                    if (typeChecker.unwrap(left) instanceof TypeChecker.PointerValue
                        || typeChecker.unwrap(right) instanceof TypeChecker.PointerValue) {
                        return handlePointerArithmetic(left, right, false, ctx);
                    }
                    if (ArrayMath.isArrayLike(typeChecker.unwrap(left))
                        || ArrayMath.isArrayLike(typeChecker.unwrap(right))) {
                        result = ArrayMath.apply('-', left, right);
                    } else {
                        result = Values.subtract(left, right);
                    }
                    break;

                case "/":
                case "/=":
                    if (ArrayMath.isArrayLike(typeChecker.unwrap(left))
                        || ArrayMath.isArrayLike(typeChecker.unwrap(right))) {
                        result = ArrayMath.apply('/', left, right);
                    } else {
                        result = Values.divide(left, right);
                    }
                    break;

                case "%":
                    result = Values.modulus(left, right);
                    break;

                case ">":
                    result = compareValues(left, right) > 0;
                    break;

                case "<":
                    result = compareValues(left, right) < 0;
                    break;

                case ">=":
                    result = compareValues(left, right) >= 0;
                    break;

                case "<=":
                    result = compareValues(left, right) <= 0;
                    break;

                case "=":
                    result = right;
                    break;

                case "==":
                    result = evaluatePatternEquality(left, right);
                    break;

                case "!=":
                    result = !evaluatePatternEquality(left, right);
                    break;
                    
                case "is": {
                    return handleIsOperator(left, right);
                }

                default:
                    throw new ProgramError("Unknown operator: " + node.op);
            }
            return result;
        } catch (ProgramError e) {
            throw e;
        } catch (Exception e) {
            throw new InternalError("Binary operation failed: " + node.op, e);
        }
    }

    private int compareValues(Object left, Object right) {
        if (left == right) return 0;
        if (typeChecker.unwrap(left) instanceof cod.value.NoneValue
            || typeChecker.unwrap(right) instanceof cod.value.NoneValue) {
            throw new ProgramError("Cannot order 'none' with '<', '<=', '>' or '>='");
        }
        if (left == null) return -1;
        if (right == null) return 1;

        // Route strings to standard Java String comparison
        if (Values.isString(left) && Values.isString(right)) {
            return Values.asString(left).compareTo(Values.asString(right));
        }

        // Route numbers to Numeric comparison
        if (Values.isNumericValue(left) && Values.isNumericValue(right)) {
            return Values.compare(left, right);
        }

        // Fallback for identical objects
        if (left instanceof Comparable && left.getClass().isInstance(right)) {
            @SuppressWarnings("unchecked")
            Comparable<Object> compLeft = (Comparable<Object>) left;
            return compLeft.compareTo(right);
        }

        return Values.asString(left).compareTo(Values.asString(right));
    }

    private boolean evaluatePatternEquality(Object left, Object right) {
        left = typeChecker.unwrap(left);
        right = typeChecker.unwrap(right);
        
        if (right instanceof PatternValue) {
            PatternValue pat = (PatternValue) right;
            return evaluatePatternEquality(left, pat.left) || evaluatePatternEquality(left, pat.right);
        }
        if (left instanceof PatternValue) {
            PatternValue pat = (PatternValue) left;
            return evaluatePatternEquality(pat.left, right) || evaluatePatternEquality(pat.right, right);
        }
        
        if ((left instanceof List || left instanceof LazyArray) && 
            (right instanceof List || right instanceof LazyArray)) {
            
            int leftSize = getArraySize(left);
            int rightSize = getArraySize(right);
            if (leftSize != rightSize) return false;
            
            for (int i = 0; i < leftSize; i++) {
                if (!evaluatePatternEquality(getArrayElement(left, i), getArrayElement(right, i))) {
                    return false;
                }
            }
            return true;
        }
        
        // Fast path for exact object matches
        if (left == right || (left != null && left.equals(right))) {
            return true;
        }

        // Route Strings
        if (Values.isString(left) && Values.isString(right)) {
            return Values.asString(left).equals(Values.asString(right));
        }

        // Route Numbers
        if (Values.isNumericValue(left) && Values.isNumericValue(right)) {
            return Values.areEqual(left, right);
        }

        return false;
    }

    private int getArraySize(Object arr) {
        if (arr instanceof List) {
            return ((List<?>) arr).size();
        }
        if (arr instanceof LazyArray) {
            long size = ((LazyArray) arr).size();
            return size <= Integer.MAX_VALUE ? (int) size : Integer.MAX_VALUE;
        }
        return 0;
    }

    private Object getArrayElement(Object arr, int index) {
        if (arr instanceof List) {
            return ((List<?>) arr).get(index);
        }
        if (arr instanceof LazyArray) {
            return ((LazyArray) arr).get((long) index);
        }
        return null;
    }
    
    public Object handleUnaryOp(Unary node, ExecutionContext ctx) {
        if (node == null) {
            throw new InternalError("handleUnaryOp called with null node");
        }
        if (ctx == null) {
            throw new InternalError("handleUnaryOp called with null context");
        }
        
        try {
            if ("&".equals(node.op)) {
                ensureUnsafeContext(ctx, "Address-of operator '&'");
                if (!(node.operand instanceof IndexAccess)) {
                    throw new ProgramError("Address-of operator '&' requires an index expression like '&buffer[0]'");
                }
                return createPointerFromIndexAccess((IndexAccess) node.operand, ctx);
            }

            Object operand = interpreter.visit(node.operand);

            switch (node.op) {
                case "-":
                    return Values.negate(operand);
                case "+":
                    return operand;
                case "!":
                    return !Values.isTruthy(operand);
                case "*":
                    ensureUnsafeContext(ctx, "Pointer dereference '*'");
                    return dereferencePointer(operand);
                default:
                    throw new ProgramError("Unknown unary operator: " + node.op);
            }
        } catch (ProgramError e) {
            throw e;
        } catch (Exception e) {
            throw new InternalError("Unary operation failed: " + node.op, e);
        }
    }

    private void ensureUnsafeContext(ExecutionContext ctx, String featureName) {
        boolean unsafe = ctx.isUnsafeExecutionContext()
            || (ctx.currentClass != null && ctx.currentClass.isUnsafe);
        if (!unsafe) {
            throw new ProgramError(featureName + " is only available inside unsafe class/method contexts");
        }
    }

    private TypeChecker.PointerValue createPointerFromIndexAccess(IndexAccess access, ExecutionContext ctx) {
        Object container = interpreter.visit(access.array);
        container = typeChecker.unwrap(container);
        Object indexObj = ArrayHandler.evaluateIndex(interpreter, access);
        indexObj = typeChecker.unwrap(indexObj);

        if (container instanceof LazyArray) {
            long idx = Values.toLongExact(indexObj);
            LazyArray arr = (LazyArray) container;
            if (idx < 0 || idx >= arr.size()) {
                throw new ProgramError("Pointer address index out of bounds: " + idx);
            }
            int pointedMask = typeChecker.getConcreteMask(arr.get(idx));
            return new TypeChecker.PointerValue(arr, idx, pointedMask);
        }

        if (container instanceof List) {
            long idx = Values.toLongExact(indexObj);
            List<?> list = (List<?>) container;
            if (idx < 0 || idx >= list.size()) {
                throw new ProgramError("Pointer address index out of bounds: " + idx);
            }
            Object pointedValue = list.get((int) idx);
            int pointedMask = typeChecker.getConcreteMask(pointedValue);
            return new TypeChecker.PointerValue(list, idx, pointedMask);
        }

        throw new ProgramError("Address-of operator '&' only supports array/list index targets");
    }

    private Object dereferencePointer(Object pointerObj) {
        Object unwrapped = typeChecker.unwrap(pointerObj);
        if (!(unwrapped instanceof TypeChecker.PointerValue)) {
            throw new ProgramError("Dereference '*' expects a pointer value");
        }
        TypeChecker.PointerValue pointer = (TypeChecker.PointerValue) unwrapped;
        if (pointer.container instanceof LazyArray) {
            return ((LazyArray) pointer.container).get(pointer.index);
        }
        if (pointer.container instanceof List) {
            List<?> list = (List<?>) pointer.container;
            int idx = (int) pointer.index;
            if (idx < 0 || idx >= list.size()) {
                throw new ProgramError("Pointer dereference out of bounds: " + idx);
            }
            return list.get(idx);
        }
        throw new ProgramError("Unsupported pointer target");
    }

    private Object handlePointerArithmetic(Object left, Object right, boolean addition, ExecutionContext ctx) {
        ensureUnsafeContext(ctx, "Pointer arithmetic");
        Object leftUnwrapped = typeChecker.unwrap(left);
        Object rightUnwrapped = typeChecker.unwrap(right);

        TypeChecker.PointerValue pointer;
        long offset;

        if (leftUnwrapped instanceof TypeChecker.PointerValue && !(rightUnwrapped instanceof TypeChecker.PointerValue)) {
            pointer = (TypeChecker.PointerValue) leftUnwrapped;
            offset = Values.toLongExact(rightUnwrapped);
        } else if (rightUnwrapped instanceof TypeChecker.PointerValue && !(leftUnwrapped instanceof TypeChecker.PointerValue) && addition) {
            pointer = (TypeChecker.PointerValue) rightUnwrapped;
            offset = Values.toLongExact(leftUnwrapped);
        } else {
            throw new ProgramError("Pointer arithmetic expects pointer +/- integer");
        }

        long nextIndex = addition ? pointer.index + offset : pointer.index - offset;
        if (pointer.container instanceof LazyArray) {
            LazyArray arr = (LazyArray) pointer.container;
            if (nextIndex < 0 || nextIndex >= arr.size()) {
                throw new ProgramError("Pointer arithmetic out of bounds: " + nextIndex);
            }
        } else if (pointer.container instanceof List) {
            int size = ((List<?>) pointer.container).size();
            if (nextIndex < 0 || nextIndex >= size) {
                throw new ProgramError("Pointer arithmetic out of bounds: " + nextIndex);
            }
        }
        return new TypeChecker.PointerValue(pointer.container, nextIndex, pointer.pointedMask);
    }
    
    public Object handleTypeCast(TypeCast node, ExecutionContext ctx) {
        if (node == null) {
            throw new InternalError("handleTypeCast called with null node");
        }
        if (ctx == null) {
            throw new InternalError("handleTypeCast called with null context");
        }
        
        try {
            Object val = interpreter.visit(node.expression);
            if (!typeChecker.validateType(node.targetType, val)) {
                return typeChecker.convertType(val, node.targetType);
            }
            return val;
        } catch (ProgramError e) {
            throw e;
        } catch (Exception e) {
            throw new InternalError("Type cast failed to " + node.targetType, e);
        }
    }
    
    public Object handleBooleanChain(BooleanChain node, ExecutionContext ctx) {
        if (node == null) {
            throw new InternalError("handleBooleanChain called with null node");
        }
        if (ctx == null) {
            throw new InternalError("handleBooleanChain called with null context");
        }
        
        try {
            boolean isAll = node.isAll;

            for (Expr expr : node.expressions) {
                Object result = interpreter.visit(expr);
                result = typeChecker.unwrap(result);
                boolean isTruthy = Values.isTruthy(result);

                if (isAll) {
                    if (!isTruthy) return false;
                } else {
                    if (isTruthy) return true;
                }
            }

            return isAll;
        } catch (ProgramError e) {
            throw e;
        } catch (Exception e) {
            throw new InternalError("Boolean chain evaluation failed", e);
        }
    }
    
    public Object handleChainedComparison(ChainedComparison node, ExecutionContext ctx) {
        if (node == null) {
            throw new InternalError("handleChainedComparison called with null node");
        }
        if (ctx == null) {
            throw new InternalError("handleChainedComparison called with null context");
        }
        
        try {
            List<Object> values = new ArrayList<Object>();
            for (Expr expr : node.expressions) {
                Object value = interpreter.visit(expr);
                values.add(typeChecker.unwrap(value));
            }
            
            for (int i = 0; i < node.operators.size(); i++) {
                String op = node.operators.get(i);
                Object left = values.get(i);
                Object right = values.get(i + 1);
                
                boolean comparisonResult;
                
                switch (op) {
                    case "==":
                        comparisonResult = evaluatePatternEquality(left, right);
                        break;
                    case "!=":
                        comparisonResult = !evaluatePatternEquality(left, right);
                        break;
                    case ">":
                        comparisonResult = compareValues(left, right) > 0;
                        break;
                    case "<":
                        comparisonResult = compareValues(left, right) < 0;
                        break;
                    case ">=":
                        comparisonResult = compareValues(left, right) >= 0;
                        break;
                    case "<=":
                        comparisonResult = compareValues(left, right) <= 0;
                        break;
                    default:
                        throw new ProgramError("Unknown comparison operator in chain: " + op);
                }
                
                if (!comparisonResult) {
                    return false;
                }
            }
            
            return true;
        } catch (ProgramError e) {
            throw e;
        } catch (Exception e) {
            throw new InternalError("Chained comparison evaluation failed", e);
        }
    }
    
    // === FAST IS OPERATOR (BITMASK) ===
    
    private Object handleIsOperator(Object leftValue, Object rightValue) {
        leftValue = typeChecker.unwrap(leftValue);
        rightValue = typeChecker.unwrap(rightValue);
        
        // `x is none`: true exactly when the left side is the none value (docs/none-and-returns.md).
        if (rightValue instanceof cod.value.NoneValue) {
            return leftValue instanceof cod.value.NoneValue;
        }

        // FAST PATH 1: Right is precomputed integer mask
        if (rightValue instanceof Integer) {
            int expected = ((Integer) rightValue).intValue();
            int actual = typeChecker.getConcreteMask(leftValue);
            return (actual & expected) != 0;
        }
        
        // FAST PATH 2: Right is TypeChecker.Value (type value)
        if (rightValue instanceof TypeChecker.Value) {
            TypeChecker.Value tv = (TypeChecker.Value) rightValue;
            if (tv.isTypeValue()) {
                int actual = typeChecker.getConcreteMask(leftValue);
                return (actual & tv.declaredMask) != 0;
            }
        }
        
        // FAST PATH 3: Right is type literal string
        if (rightValue instanceof String) {
            String typeStr = (String) rightValue;
            if (typeChecker.isTypeLiteral(typeStr)) {
                int expected = TypeChecker.parseTypeMask(typeStr);
                int actual = typeChecker.getConcreteMask(leftValue);
                return (actual & expected) != 0;
            }
            if (typeStr.startsWith("[") || typeStr.startsWith("(") || typeStr.contains("|")) {
                int expected = TypeChecker.parseTypeMask(typeStr);
                int actual = typeChecker.getConcreteMask(leftValue);
                return (actual & expected) != 0;
            }
        }
        
        // FAST PATH 4: Right is Literal with TEXT kind
        if (rightValue instanceof Literal) {
            Literal lit = (Literal) rightValue;
            if (lit.kind == Literal.Kind.TEXT) {
                String typeStr = lit.getTextValue();
                if (typeChecker.isTypeLiteral(typeStr)) {
                    int expected = TypeChecker.parseTypeMask(typeStr);
                    int actual = typeChecker.getConcreteMask(leftValue);
                    return (actual & expected) != 0;
                }
                if (typeStr.startsWith("[") || typeStr.startsWith("(") || typeStr.contains("|")) {
                    int expected = TypeChecker.parseTypeMask(typeStr);
                    int actual = typeChecker.getConcreteMask(leftValue);
                    return (actual & expected) != 0;
                }
            }
        }
        
        // General value equality
        return Values.areEqual(leftValue, rightValue);
    }
    
    // === Type/Value Conversion ===
    
    public long toLong(Object obj) {
        return Values.toLongExact(obj);
    }
    
    public long toLongIndex(Object indexObj) {
        if (indexObj == null) {
            throw new ProgramError("Array index cannot be null");
        }

        try {
            if (indexObj instanceof Ranges.RangeSpec) {
                throw new ProgramError("Cannot use range as index for single element access");
            }
            
            if (indexObj instanceof List) {
                List<?> list = (List<?>) indexObj;
                if (!list.isEmpty() && list.get(0) instanceof Ranges.RangeSpec) {
                    throw new ProgramError("Cannot use multi-range as index for single element access");
                }
            }

            return Values.toLongExact(indexObj);
        } catch (ProgramError e) {
            throw e;
        } catch (Exception e) {
            throw new InternalError("Index conversion failed", e);
        }
    }
    
    public int toIntIndex(Object indexObj) {
        if (indexObj == null) {
            throw new ProgramError("Array index cannot be null");
        }
        
        try {
            if (indexObj instanceof Ranges.RangeSpec) {
                throw new ProgramError("Cannot use range as index for single element access");
            }
            
            if (indexObj instanceof List) {
                List<?> list = (List<?>) indexObj;
                if (!list.isEmpty() && list.get(0) instanceof Ranges.RangeSpec) {
                    throw new ProgramError("Cannot use multi-range as index for single element access");
                }
            }

            long val = Values.toLongExact(indexObj);
            if (val > Integer.MAX_VALUE || val < Integer.MIN_VALUE) {
                throw new ProgramError("Index out of range for integer array: " + val);
            }
            return (int) val;
        } catch (ProgramError e) {
            throw e;
        } catch (Exception e) {
            throw new InternalError("Int index conversion failed", e);
        }
    }
    
    public long calculateStep(Object range) {
        if (range == null) {
            throw new InternalError("calculateStep called with null range");
        }
        
        if (!(range instanceof Ranges.RangeSpec)) {
            throw new ProgramError("calculateStep called with non-range object: " + 
                (range != null ? range.getClass().getSimpleName() : "null"));
        }
        
        Ranges.RangeSpec spec = (Ranges.RangeSpec) range;
        try {
            long step = spec.step.longValue();
            if (step != 0) return step;
            long start = spec.start.longValue();
            long end = spec.end.longValue();
            if (start == end) return 1L;
            return (start < end) ? 1L : -1L;
        } catch (ArithmeticException e) {
            throw new InternalError("Step calculation failed", e);
        }
    }
}
