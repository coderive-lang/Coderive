// TypeChecker.java - Clean version without tuple hacks
package cod.vm.types;

import cod.runtime.Values;

import cod.compiler.ast.node.*;
import cod.error.InternalError;
import cod.error.ProgramError;
import cod.value.Numeric;
import cod.runtime.ArrayValue;
import cod.runtime.Ranges;

import java.util.*;

public class TypeChecker {

    // Type enforcement (assignment mismatch errors) is optional. Runtime type masks are always computed.
    private static volatile boolean enforcing = true;

    public static boolean isEnforcing() { return enforcing; }

    public static void setEnforcing(boolean on) { enforcing = on; }

    public static final int TID_NONE   = 0;
    public static final int TID_INT    = 1;
    public static final int TID_FLOAT  = 2;
    public static final int TID_TEXT   = 3;
    public static final int TID_BOOL   = 4;
    public static final int TID_TYPE   = 5;
    public static final int TID_ARRAY  = 6;
    public static final int TID_OBJECT = 7;
    public static final int TID_FUNC   = 8;
    public static final int TID_RANGE  = 9;

    public static final int MASK_NONE   = 1 << TID_NONE;
    public static final int MASK_INT    = 1 << TID_INT;
    public static final int MASK_FLOAT  = 1 << TID_FLOAT;
    public static final int MASK_TEXT   = 1 << TID_TEXT;
    public static final int MASK_BOOL   = 1 << TID_BOOL;
    public static final int MASK_TYPE   = 1 << TID_TYPE;
    public static final int MASK_ARRAY  = 1 << TID_ARRAY;
    public static final int MASK_OBJECT = 1 << TID_OBJECT;
    public static final int MASK_FUNC   = 1 << TID_FUNC;
    public static final int MASK_RANGE  = 1 << TID_RANGE;

    public static final int MASK_NUMERIC = MASK_INT | MASK_FLOAT;
    public static final int MASK_PRIMITIVE = MASK_INT | MASK_FLOAT | MASK_TEXT | MASK_BOOL | MASK_NONE;
    public static final int MASK_ANY = 0x7FFFFFFF;

    private static final Map<String, Integer> signatureCache = new HashMap<String, Integer>();

    public static class Value {
        public final Object value;
        public final int concreteMask;
        public final int declaredMask;

        public Value(Object value, int concreteMask, int declaredMask) {
            this.value = value;
            this.concreteMask = concreteMask;
            this.declaredMask = declaredMask;
        }

        public boolean matches(int expectedMask) {
            return (this.concreteMask & expectedMask) != 0;
        }

        public boolean matchesDeclared() {
            return (this.concreteMask & this.declaredMask) != 0;
        }

        public boolean isTypeValue() {
            return (this.concreteMask & MASK_TYPE) != 0;
        }

        public static Value createTypeValue(int typeMask) {
            return new Value(maskToTypeString(typeMask), MASK_TYPE, MASK_TYPE);
        }

        public String toString() {
            return String.valueOf(this.value);
        }

        public int hashCode() {
            int result = 31 + this.concreteMask;
            result = 31 * result + this.declaredMask;
            result = 31 * result + (this.value == null ? 0 : this.value.hashCode());
            return result;
        }

        public boolean equals(Object obj) {
            if (this == obj) return true;
            if (obj == null) return false;
            if (getClass() != obj.getClass()) return false;
            Value other = (Value) obj;
            if (this.concreteMask != other.concreteMask) return false;
            if (this.declaredMask != other.declaredMask) return false;
            if (this.value == null) {
                if (other.value != null) return false;
            } else if (!this.value.equals(other.value)) return false;
            return true;
        }
    }

    public static class PointerValue {
        public final Object container;
        public final long index;
        public final int pointedMask;

        public PointerValue(Object container, long index, int pointedMask) {
            this.container = container;
            this.index = index;
            this.pointedMask = pointedMask;
        }

        public String toString() {
            return "&" + maskToTypeString(this.pointedMask) + "@" + this.index;
        }
    }

    public static class TypeConstraintValue {
        public final Set<String> allowedTypes;
        public final int mask;
        public String actualType;

        public TypeConstraintValue(Set<String> allowedTypes) {
            this.allowedTypes = Collections.unmodifiableSet(allowedTypes);
            this.mask = computeMask(allowedTypes);
            this.actualType = null;
        }

        private static int computeMask(Set<String> types) {
            int mask = 0;
            for (String type : types) {
                mask |= TypeChecker.parseTypeMask(type);
            }
            return mask;
        }

        public boolean allows(String typeName) {
            return allowedTypes.contains(typeName);
        }

        public boolean allows(int typeMask) {
            return (typeMask & mask) == typeMask;
        }

        public void setActualType(String typeName) {
            if (!allows(typeName)) {
                throw new ProgramError(
                        "Type '" + typeName + "' not allowed in type constraint. " +
                        "Allowed types: " + allowedTypes
                );
            }
            this.actualType = typeName;
        }

        @Override
        public String toString() {
            return "TypeConstraint{" + allowedTypes + "}";
        }
    }

    public static int parseTypeMask(String typeSig) {
        if (typeSig == null) return MASK_ANY;

        Integer cached = signatureCache.get(typeSig);
        if (cached != null) {
            return cached.intValue();
        }

        int mask = parseTypeMaskSlow(typeSig);
        signatureCache.put(typeSig, Integer.valueOf(mask));
        return mask;
    }

    private static int parseTypeMaskSlow(String typeSig) {
        if (typeSig.indexOf('|') >= 0) {
            int mask = 0;
            String[] parts = typeSig.split("\\|");
            for (int i = 0; i < parts.length; i++) {
                mask |= parseSingleTypeMask(parts[i].trim());
            }
            return mask;
        }
        return parseSingleTypeMask(typeSig.trim());
    }

    private static int parseSingleTypeMask(String type) {
        if ("none".equals(type)) return MASK_NONE;
        if ("int".equals(type)) return MASK_INT;
        if ("float".equals(type)) return MASK_FLOAT;
        if ("text".equals(type)) return MASK_TEXT;
        if ("bool".equals(type)) return MASK_BOOL;
        if ("type".equals(type)) return MASK_TYPE;
        if ("range".equals(type)) return MASK_RANGE;
        if ("[]".equals(type)) return MASK_ARRAY;
        if (type.startsWith("[") && type.endsWith("]")) return MASK_ARRAY;
        if (type.endsWith("[]")) return MASK_ARRAY;
        if (type.matches(".*\\[\\d+\\]")) return MASK_ARRAY;
        if (type.startsWith("*")) return MASK_OBJECT;
        return MASK_OBJECT;
    }

    public static String maskToTypeString(int mask) {
        if (mask == MASK_NONE) return "none";
        if (mask == MASK_INT) return "int";
        if (mask == MASK_FLOAT) return "float";
        if (mask == MASK_TEXT) return "text";
        if (mask == MASK_BOOL) return "bool";
        if (mask == MASK_TYPE) return "type";
        if (mask == MASK_RANGE) return "range";
        if (mask == MASK_ARRAY) return "[]";
        if (mask == MASK_OBJECT) return "object";
        if (mask == MASK_FUNC) return "func";
        if (mask == MASK_NUMERIC) return "int|float";

        StringBuilder sb = new StringBuilder();
        if ((mask & MASK_INT) != 0) { if (sb.length() > 0) sb.append("|"); sb.append("int"); }
        if ((mask & MASK_FLOAT) != 0) { if (sb.length() > 0) sb.append("|"); sb.append("float"); }
        if ((mask & MASK_TEXT) != 0) { if (sb.length() > 0) sb.append("|"); sb.append("text"); }
        if ((mask & MASK_BOOL) != 0) { if (sb.length() > 0) sb.append("|"); sb.append("bool"); }
        if ((mask & MASK_NONE) != 0) { if (sb.length() > 0) sb.append("|"); sb.append("none"); }
        if ((mask & MASK_TYPE) != 0) { if (sb.length() > 0) sb.append("|"); sb.append("type"); }
        if ((mask & MASK_RANGE) != 0) { if (sb.length() > 0) sb.append("|"); sb.append("range"); }
        if ((mask & MASK_ARRAY) != 0) { if (sb.length() > 0) sb.append("|"); sb.append("[]"); }
        return sb.length() > 0 ? sb.toString() : "any";
    }

    private boolean isBuiltinTypeName(String str) {
        return "int".equals(str) || "float".equals(str) || "text".equals(str)
            || "bool".equals(str) || "type".equals(str) || "range".equals(str)
            || isUnsafeNumericType(str);
    }

    public int getConcreteMask(Object value) {
        if (value == null) return MASK_NONE;

        if (value instanceof Value) {
            return ((Value) value).concreteMask;
        }

        if (value instanceof Literal) {
            Literal lit = (Literal) value;
            switch (lit.kind) {
                case INT:   return MASK_INT;
                case FLOAT: return MASK_FLOAT;
                case BOOL:  return MASK_BOOL;
                case TEXT:  return MASK_TEXT;
                case NONE:  return MASK_NONE;
                default:    return MASK_OBJECT;
            }
        }

        if (value instanceof Ranges.RangeSpec) return MASK_RANGE;

        if (value instanceof Integer || value instanceof Long || 
            value instanceof Byte || value instanceof Short) {
            return MASK_INT;
        }

        if (value instanceof Float || value instanceof Double) {
            return MASK_FLOAT;
        }

        if (value instanceof Numeric) {
            Numeric num = (Numeric) value;
            if (num.getScale() != 0) {
                return MASK_FLOAT;
            }
            return MASK_INT;
        }

        if (value instanceof String) {
            // A plain string is text. Only an exact builtin type name is a type; a string such as
            // "[1, 2]" or "a|b" is data, not a type literal.
            String str = (String) value;
            if (isBuiltinTypeName(str)) {
                return MASK_TYPE;
            }
            return MASK_TEXT;
        }

        if (value instanceof Boolean) return MASK_BOOL;
        if (value instanceof List || value instanceof cod.runtime.ArrayValue) return MASK_ARRAY;
        if (value instanceof PointerValue) return MASK_OBJECT;
        if (value instanceof cod.runtime.ObjectValue) return MASK_OBJECT;

        return MASK_OBJECT;
    }

    public String getConcreteType(Object value) {
        return maskToTypeString(getConcreteMask(value));
    }

    public boolean validateType(int expectedMask, Object value) {
        if (expectedMask == MASK_ANY) return true;
        int actualMask = getConcreteMask(value);
        return (actualMask & expectedMask) != 0;
    }

    public boolean validateType(String typeSig, Object value) {
        if (typeSig == null) return true;
        int expectedMask = parseTypeMask(typeSig);
        return validateType(expectedMask, value);
    }

    public boolean isNoneValue(Object obj) {
        if (obj == null) return true;
        if (obj instanceof Literal && ((Literal) obj).kind == Literal.Kind.NONE) return true;
        if (obj instanceof Value) {
            return ((Value) obj).value == null || isNoneValue(((Value) obj).value);
        }
        return false;
    }

    public Object unwrap(Object obj) {
        if (obj instanceof Value) {
            return ((Value) obj).value;
        }
        if (obj instanceof Literal) {
            Literal lit = (Literal) obj;
            if (lit.kind == Literal.Kind.NONE) {
                return null;
            }
            return lit.value;
        }
        return obj;
    }

    public boolean isValidTypeName(String typeName) {
        if (typeName == null) return false;

        if ("int".equals(typeName) || "float".equals(typeName) ||
            "text".equals(typeName) || "bool".equals(typeName) ||
            "type".equals(typeName) || "none".equals(typeName) ||
            "range".equals(typeName)) {
            return true;
        }

        if (isUnsafeNumericType(typeName)) return true;
        if (typeName.endsWith("[]") || isSizedArrayType(typeName)) return true;
        if (isPointerType(typeName)) return true;
        if (typeName.matches("[A-Za-z_][A-Za-z0-9_]*")) return true;

        return false;
    }

    public TypeConstraintValue createTypeConstraint(Set<String> allowedTypes) {
        return new TypeConstraintValue(allowedTypes);
    }

    public boolean isTypeConstraint(Object value) {
        return value instanceof TypeConstraintValue;
    }

    public boolean isTypeLiteral(String str) {
        if (str == null) return false;
        if ("int".equals(str) || "float".equals(str) || "text".equals(str) ||
            "bool".equals(str) || "type".equals(str) || "none".equals(str) ||
            "range".equals(str)) {
            return true;
        }
        if (isPointerType(str)) return true;
        if (isSizedArrayType(str)) return true;
        if (isUnsafeNumericType(str)) return true;
        if ("[]".equals(str)) return true;
        if (str.startsWith("[") || str.indexOf('|') >= 0) return true;
        return false;
    }

    public Object processTypeLiteral(String typeLiteral) {
        if ("none".equals(typeLiteral)) {
            return Literal.none();
        }
        return Value.createTypeValue(parseTypeMask(typeLiteral));
    }

    public boolean isPointerType(String type) {
        return type != null && type.startsWith("*") && type.length() > 1;
    }

    public boolean isSizedArrayType(String type) {
        if (type == null) return false;
        int l = type.lastIndexOf('[');
        int r = type.lastIndexOf(']');
        if (l <= 0 || r != type.length() - 1) return false;
        String sizePart = type.substring(l + 1, r).trim();
        if (sizePart.isEmpty()) return false;
        for (int i = 0; i < sizePart.length(); i++) {
            if (!Character.isDigit(sizePart.charAt(i))) return false;
        }
        return true;
    }

    public String getSizedArrayElementType(String type) {
        if (!isSizedArrayType(type)) return null;
        return type.substring(0, type.lastIndexOf('['));
    }

    public int getSizedArrayLength(String type) {
        if (!isSizedArrayType(type)) return -1;
        String sizePart = type.substring(type.lastIndexOf('[') + 1, type.length() - 1).trim();
        try {
            return Integer.parseInt(sizePart);
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    public boolean isUnsafeNumericType(String type) {
        if (type == null) return false;
        if ("i8".equals(type) || "i16".equals(type) || "i32".equals(type) || "i64".equals(type)) return true;
        if ("u8".equals(type) || "u16".equals(type) || "u32".equals(type) || "u64".equals(type)) return true;
        if ("f32".equals(type) || "f64".equals(type)) return true;
        return false;
    }

    public Object wrapUnionType(Object value, String declaredType) {
        int declaredMask = parseTypeMask(declaredType);
        if (declaredMask != MASK_PRIMITIVE && Integer.bitCount(declaredMask) > 1) {
            int concreteMask = getConcreteMask(value);
            return new Value(value, concreteMask, declaredMask);
        }
        return value;
    }

    public Object normalizeForDeclaredType(String declaredType, Object value) {
        if (declaredType == null) return value;
        if (!isUnsafeNumericType(declaredType)) return value;
        Object converted = convertType(value, declaredType);
        int mask = parseTypeMask(declaredType);
        return new Value(converted, mask, mask);
    }

    // ========== DELEGATED NUMERIC METHODS ==========

    public boolean isTruthy(Object value) {
        return Values.isTruthy(value);
    }

    public Object addNumbers(Object a, Object b) {
        if (Values.isArray(a) || Values.isArray(b)) {
            return applyArrayOperation(a, b, "+");
        }
        if (Values.isString(a) || Values.isString(b)) {
            return Values.asString(a) + Values.asString(b);
        }
        return Values.add(a, b);
    }

    public Object subtractNumbers(Object a, Object b) {
        if (Values.isArray(a) || Values.isArray(b)) {
            return applyArrayOperation(a, b, "-");
        }
        return Values.subtract(a, b);
    }

    public Object multiplyNumbers(Object a, Object b) {
        if (Values.isArray(a) || Values.isArray(b)) {
            return applyArrayOperation(a, b, "*");
        }
        if (Values.isString(a) && Values.isNumericValue(b)) {
            return multiplyString(a, b);
        }
        if (Values.isString(b) && Values.isNumericValue(a)) {
            return multiplyString(a, b);
        }
        return Values.multiply(a, b);
    }

    public Object divideNumbers(Object a, Object b) {
        if (Values.isArray(a) || Values.isArray(b)) {
            return applyArrayOperation(a, b, "/");
        }
        return Values.divide(a, b);
    }

    public Object modulusNumbers(Object a, Object b) {
        if (Values.isArray(a) || Values.isArray(b)) {
            throw new ProgramError("Cannot use modulus '%' on arrays");
        }
        return Values.modulus(a, b);
    }

    public Object negateNumber(Object a) {
        if (Values.isArray(a)) {
            throw new ProgramError("Cannot negate an array");
        }
        return Values.negate(a);
    }

    public int compare(Object a, Object b) {
        return Values.compare(a, b);
    }

    public boolean areEqual(Object a, Object b) {
        return Values.areEqual(a, b);
    }

    public Numeric toNumeric(Object value) {
        return Values.toNumeric(value);
    }

    private Object multiplyString(Object a, Object b) {
        String str = Values.asString(a);
        long repeat = Values.toLong(b);

        if (repeat < 0) throw new ProgramError("Cannot repeat string negative times");
        if (repeat == 0) return "";
        if (repeat > Integer.MAX_VALUE) throw new ProgramError("Repeat count too large");

        StringBuilder sb = new StringBuilder(str.length() * (int) repeat);
        for (int i = 0; i < repeat; i++) sb.append(str);
        return sb.toString();
    }

    // ========== ARRAY OPERATIONS ==========

    private boolean isArray(Object obj) {
        return obj instanceof List || obj instanceof cod.runtime.ArrayValue;
    }

    private Object applyArrayOperation(Object a, Object b, String op) {
        boolean aIsArray = isArray(a);
        boolean bIsArray = isArray(b);

        if (aIsArray && bIsArray) return applyArrayArrayOperation(a, b, op);
        if (aIsArray) return applyArrayScalarOperation(a, b, op);
        if (bIsArray) return applyArrayScalarOperation(b, a, op);
        throw new InternalError("Invalid array operation state");
    }

    private Object applyArrayArrayOperation(Object a, Object b, String op) {
        int sizeA = getArraySize(a);
        int sizeB = getArraySize(b);
        int resultSize;

        if (sizeA == sizeB) resultSize = sizeA;
        else if (sizeA == 1) resultSize = sizeB;
        else if (sizeB == 1) resultSize = sizeA;
        else throw new ProgramError("Arrays not broadcast-compatible for '" + op + "'");

        int opCode = getArrayOpCode(op);
        List<Object> result = new ArrayList<Object>(resultSize);

        for (int i = 0; i < resultSize; i++) {
            Object elemA = getArrayElement(a, sizeA == 1 ? 0 : i);
            Object elemB = getArrayElement(b, sizeB == 1 ? 0 : i);
            if (isArray(elemA) || isArray(elemB)) {
                result.add(applyArrayOperation(elemA, elemB, op));
            } else {
                result.add(applyScalarOpCode(elemA, elemB, opCode));
            }
        }
        return result;
    }

    private Object applyArrayScalarOperation(Object array, Object scalar, String op) {
        int size = getArraySize(array);
        int opCode = getArrayOpCode(op);

        if (array instanceof ArrayValue) {
            ArrayValue natural = (ArrayValue) array;
            if (!natural.isMutable() && !natural.hasPendingUpdates() && size <= 8192) {
                return new LazyArrayScalarResult(natural, scalar, op, opCode, size);
            }
        }

        List<Object> result = new ArrayList<Object>(size);
        for (int i = 0; i < size; i++) {
            Object elem = getArrayElement(array, i);
            if (isArray(elem)) {
                result.add(applyArrayOperation(elem, scalar, op));
            } else {
                result.add(applyScalarOpCode(elem, scalar, opCode));
            }
        }
        return result;
    }

    private int getArraySize(Object obj) {
        if (obj instanceof List<?>) return ((List<?>) obj).size();
        if (obj instanceof cod.runtime.ArrayValue) {
            long size = ((cod.runtime.ArrayValue) obj).size();
            if (size > Integer.MAX_VALUE) throw new ProgramError("Array too large");
            return (int) size;
        }
        throw new InternalError("Cannot get array size");
    }

    private Object getArrayElement(Object obj, int index) {
        if (obj instanceof List<?>) return ((List<?>) obj).get(index);
        if (obj instanceof cod.runtime.ArrayValue) return ((cod.runtime.ArrayValue) obj).get(index);
        throw new InternalError("Cannot get array element");
    }

    private int getArrayOpCode(String op) {
        if ("+".equals(op)) return 1;
        if ("-".equals(op)) return 2;
        if ("*".equals(op)) return 3;
        if ("/".equals(op)) return 4;
        throw new InternalError("Unknown array op: " + op);
    }

    private Object applyScalarOpCode(Object a, Object b, int opCode) {
        switch (opCode) {
            case 1: return addNumbers(a, b);
            case 2: return subtractNumbers(a, b);
            case 3: return multiplyNumbers(a, b);
            case 4: return divideNumbers(a, b);
            default: throw new InternalError("Unknown op code");
        }
    }

    private final class LazyArrayScalarResult extends AbstractList<Object> implements RandomAccess {
        private final ArrayValue source;
        private final Object scalar;
        private final String op;
        private final int opCode;
        private final int size;
        private final Object[] cache;

        private LazyArrayScalarResult(ArrayValue source, Object scalar, String op, int opCode, int size) {
            this.source = source;
            this.scalar = scalar;
            this.op = op;
            this.opCode = opCode;
            this.size = size;
            this.cache = new Object[size];
        }

        public Object get(int index) {
            if (index < 0 || index >= this.size) throw new IndexOutOfBoundsException();
            Object cached = this.cache[index];
            if (cached != null) return cached;

            Object elem = this.source.get(index);
            Object computed = isArray(elem) ?
                applyArrayOperation(elem, this.scalar, this.op) :
                applyScalarOpCode(elem, this.scalar, this.opCode);
            this.cache[index] = computed;
            return computed;
        }

        public int size() {
            return this.size;
        }
    }

    public Object convertType(Object value, String targetType) {
        value = unwrap(value);

        if (value instanceof ArrayValue) {
            ArrayValue arr = (ArrayValue) value;
            if (arr.hasPendingUpdates()) arr.commitUpdates();
        }

        int targetMask = parseTypeMask(targetType);

        if (targetMask == MASK_TYPE) {
            if (value instanceof Value && ((Value) value).isTypeValue()) return value;
            if (value instanceof String && isTypeLiteral((String) value)) {
                return Value.createTypeValue(parseTypeMask((String) value));
            }
            if (value instanceof Literal) {
                Literal lit = (Literal) value;
                if (lit.kind == Literal.Kind.TEXT) {
                    String str = lit.getTextValue();
                    if (isTypeLiteral(str)) {
                        return Value.createTypeValue(parseTypeMask(str));
                    }
                }
            }
            throw new ProgramError("Cannot convert to type");
        }

        if (targetMask == MASK_NONE) return Literal.none();

        if (isUnsafeNumericType(targetType)) return convertUnsafeNumeric(value, targetType);

        if (isPointerType(targetType)) {
            if (value instanceof PointerValue) {
                PointerValue ptr = (PointerValue) value;
                int expected = parseTypeMask(targetType.substring(1));
                if (ptr.pointedMask == expected) return ptr;
            }
            throw new ProgramError("Cannot convert to pointer type: " + targetType);
        }

        if (value instanceof Literal) {
            Literal lit = (Literal) value;
            switch (lit.kind) {
                case INT:
                    Numeric num = (Numeric) lit.value;
                    if (targetMask == MASK_INT) return num.longValue();
                    if (targetMask == MASK_FLOAT) return num;
                    if (targetMask == MASK_TEXT) return num.toString();
                    break;
                case FLOAT:
                    Numeric num2 = (Numeric) lit.value;
                    if (targetMask == MASK_INT) return num2.longValue();
                    if (targetMask == MASK_FLOAT) return num2;
                    if (targetMask == MASK_TEXT) return num2.toString();
                    break;
                case BOOL:
                    boolean b = lit.getBoolValue();
                    if (targetMask == MASK_BOOL) return b;
                    if (targetMask == MASK_INT) return b ? 1 : 0;
                    if (targetMask == MASK_FLOAT) return b ? Numeric.one(1) : Numeric.zero(1);
                    if (targetMask == MASK_TEXT) return String.valueOf(b);
                    break;
                case TEXT:
                    String s = lit.getTextValue();
                    if (targetMask == MASK_TEXT) return s;
                    if (targetMask == MASK_INT) {
                        try { return Integer.parseInt(s); }
                        catch (NumberFormatException e) { throw new ProgramError("Cannot convert text to int"); }
                    }
                    if (targetMask == MASK_FLOAT) {
                        try { return Numeric.valueOf(s); }
                        catch (NumberFormatException e) { throw new ProgramError("Cannot convert text to float"); }
                    }
                    if (targetMask == MASK_BOOL) {
                        String lower = s.toLowerCase().trim();
                        if ("true".equals(lower)) return true;
                        if ("false".equals(lower)) return false;
                        throw new ProgramError("Cannot convert text to bool");
                    }
                    break;
                case NONE:
                    if (targetMask == MASK_NONE) return null;
                    throw new ProgramError("Cannot convert none to " + targetType);
                default:
                    break;
            }
        }

        if (value instanceof Numeric) {
            Numeric num = (Numeric) value;
            if (targetMask == MASK_INT) return num.longValue();
            if (targetMask == MASK_FLOAT) return num;
            if (targetMask == MASK_TEXT) return num.toString();
        }

        if (value instanceof Boolean) {
            boolean b = (Boolean) value;
            if (targetMask == MASK_BOOL) return b;
            if (targetMask == MASK_INT) return b ? 1 : 0;
            if (targetMask == MASK_FLOAT) return b ? Numeric.one(1) : Numeric.zero(1);
            if (targetMask == MASK_TEXT) return String.valueOf(b);
        }

        if (value instanceof String) {
            String s = (String) value;
            if (targetMask == MASK_TEXT) return s;
            if (targetMask == MASK_INT) {
                try { return Integer.parseInt(s); }
                catch (NumberFormatException e) { throw new ProgramError("Cannot convert text to int"); }
            }
            if (targetMask == MASK_FLOAT) {
                try { return Numeric.valueOf(s); }
                catch (NumberFormatException e) { throw new ProgramError("Cannot convert text to float"); }
            }
            if (targetMask == MASK_BOOL) {
                String lower = s.toLowerCase().trim();
                if ("true".equals(lower)) return true;
                if ("false".equals(lower)) return false;
                throw new ProgramError("Cannot convert text to bool");
            }
        }

        if (targetMask == MASK_INT) return (int) Values.toLong(value);
        if (targetMask == MASK_FLOAT) return Values.toNumeric(value);
        if (targetMask == MASK_TEXT) return String.valueOf(value);
        if (targetMask == MASK_BOOL) return Values.toDouble(value) != 0.0;

        throw new ProgramError("Cannot convert to: " + targetType);
    }

    private Object convertUnsafeNumeric(Object value, String targetType) {
        double d = Values.toDouble(value);
        if ("f32".equals(targetType)) return Numeric.fromDouble((float) d);
        if ("f64".equals(targetType)) return Numeric.fromDouble(d);

        long l = Values.toLong(value);
        if ("i8".equals(targetType)) return (byte) l;
        if ("i16".equals(targetType)) return (short) l;
        if ("i32".equals(targetType)) return (int) l;
        if ("i64".equals(targetType)) return l;
        if ("u8".equals(targetType)) return (byte) l;
        if ("u16".equals(targetType)) return (short) l;
        if ("u32".equals(targetType)) return (int) l;
        if ("u64".equals(targetType)) return l;

        throw new ProgramError("Unknown unsafe numeric type: " + targetType);
    }
}