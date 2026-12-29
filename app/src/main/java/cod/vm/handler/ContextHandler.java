// ContextHandler.java - Full file without HandlerBase
package cod.vm.handler;

import cod.compiler.ast.node.*;
import cod.error.InternalError;
import cod.error.ProgramError;
import cod.vm.array.LazyArray;
import cod.vm.context.RuntimeServices;
import cod.vm.context.ExecutionContext;
import java.util.List;
import java.util.Map;

public class ContextHandler {
    
    private final RuntimeServices vmEntry;
    private Type internalRangeSpecType;
    private Type internalMultiRangeSpecType;

    public ContextHandler(RuntimeServices vmEntry) {
        if (vmEntry == null) {
            throw new InternalError("ContextHandler constructed with null vmEntry");
        }
        this.vmEntry = vmEntry;
    }

    public Object createNoneValue() {
        return Literal.none();
    }

    public RangeLiteral getRangeFromArray(LazyArray arr) {
        try {
            java.lang.reflect.Field rangeField = LazyArray.class.getDeclaredField("baseRange");
            rangeField.setAccessible(true);
            return (RangeLiteral) rangeField.get(arr);
        } catch (Exception e) {
            return null;
        }
    }

    public Type resolveInternalRangeSpecType() {
        if (internalRangeSpecType != null) {
            return internalRangeSpecType;
        }
        try {
            Type type = vmEntry.getImportResolver().resolveImport("internal.range.RangeSpec");
            if (type == null) {
                throw new ProgramError("Unable to load internal.range.RangeSpec");
            }
            internalRangeSpecType = type;
            return type;
        } catch (ProgramError e) {
            throw e;
        } catch (Exception e) {
            throw new InternalError("Failed loading internal.range.RangeSpec", e);
        }
    }

    public Type resolveInternalMultiRangeSpecType() {
        if (internalMultiRangeSpecType != null) {
            return internalMultiRangeSpecType;
        }
        try {
            Type type = vmEntry.getImportResolver().resolveImport("internal.range.MultiRangeSpec");
            if (type == null) {
                throw new ProgramError("Unable to load internal.range.MultiRangeSpec");
            }
            internalMultiRangeSpecType = type;
            return type;
        } catch (ProgramError e) {
            throw e;
        } catch (Exception e) {
            throw new InternalError("Failed loading internal.range.MultiRangeSpec", e);
        }
    }

    public boolean isVariableDeclaredInAnyScope(ExecutionContext ctx, String name) {
        if (ctx == null || name == null) return false;
        List<Map<String, Object>> localsStack = ctx.getLocalsStack();
        if (localsStack == null) return false;
        for (int i = localsStack.size() - 1; i >= 0; i--) {
            Map<String, Object> scope = localsStack.get(i);
            if (scope != null && scope.containsKey(name)) {
                return true;
            }
        }
        return false;
    }
}