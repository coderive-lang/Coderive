package cod.vm.types;

import cod.value.NoneValue;
import cod.runtime.Values;

/**
 * The `x is T` test for compiled mode. Mirrors ExpressionHandler.handleIsOperator for the cases
 * a compiled program can produce: a type-name text, a union or list text, a type value, or none.
 */
public final class IsTest {
    private IsTest() {}

    public static boolean test(Object left, Object right) {
        TypeChecker tc = new TypeChecker();
        if (left instanceof TypeChecker.Value) {
            left = ((TypeChecker.Value) left).value;
        }
        if (right instanceof TypeChecker.Value) {
            TypeChecker.Value tv = (TypeChecker.Value) right;
            if (tv.isTypeValue()) {
                return (tc.getConcreteMask(left) & tv.declaredMask) != 0;
            }
            right = tv.value;
        }
        if (right instanceof NoneValue || "none".equals(right)) {
            return left instanceof NoneValue;
        }
        if (right instanceof String) {
            String typeStr = (String) right;
            if (tc.isTypeLiteral(typeStr)
                    || typeStr.startsWith("[") || typeStr.startsWith("(") || typeStr.contains("|")) {
                int expected = TypeChecker.parseTypeMask(typeStr);
                return (tc.getConcreteMask(left) & expected) != 0;
            }
        }
        return Values.areEqual(left, right);
    }
}
