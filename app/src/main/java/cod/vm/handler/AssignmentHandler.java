// AssignmentHandler.java - Complete file without HandlerBase
// NO RUNTIME TYPE CHECKING - The parser/type checker validates types at compile time
package cod.vm.handler;

import cod.compiler.ast.node.*;
import cod.vm.types.TypeChecker;
import cod.error.InternalError;
import cod.error.ProgramError;
import cod.vm.context.Evaluator;
import cod.vm.context.RuntimeServices;
import cod.vm.context.ConstructorAccess;
import cod.vm.array.LazyArray;
import cod.runtime.Ranges;
import cod.vm.context.ExecutionContext;

import java.util.*;

public class AssignmentHandler {
    
    private static final String BORROW_MUTATION_VIOLATION =
        "Borrow checker violation: cannot mutate index %d while it is currently borrowed by an active pointer";

    private final Evaluator interpreter;
    private final TypeChecker typeChecker;
    private final RuntimeServices vmEntry;
    private final ExpressionHandler exprHandler;
    
    public AssignmentHandler(TypeChecker typeChecker, RuntimeServices vmEntry, 
                            ExpressionHandler exprHandler, Evaluator interpreter) {
        if (typeChecker == null) {
            throw new InternalError("AssignmentHandler constructed with null typeChecker");
        }
        if (vmEntry == null) {
            throw new InternalError("AssignmentHandler constructed with null vmEntry");
        }
        if (exprHandler == null) {
            throw new InternalError("AssignmentHandler constructed with null exprHandler");
        }
        if (interpreter == null) {
            throw new InternalError("AssignmentHandler constructed with null interpreter");
        }
        this.typeChecker = typeChecker;
        this.vmEntry = vmEntry;
        this.exprHandler = exprHandler;
        this.interpreter = interpreter;
    }
    
    public void ensureNoPatterns(Object value) {
        if (value == null) return;
        Object unwrapped = typeChecker.unwrap(value);
        if (unwrapped instanceof ExpressionHandler.PatternValue) {
            throw new ProgramError("Pattern inside assignment is invalid. Value OR '|' is only valid in comparison contexts.");
        }
        if (unwrapped instanceof List) {
            for (Object item : (List<?>) unwrapped) {
                ensureNoPatterns(item);
            }
        }
    }

    // === Core Assignment Logic ===
    
    public Object handleAssignment(Assign node, ExecutionContext ctx) {
        if (node == null) {
            throw new InternalError("handleAssignment called with null node");
        }
        if (ctx == null) {
            throw new InternalError("handleAssignment called with null context");
        }
        
        try {
            if (node.isMulti() || (node.leftExprs != null && node.leftExprs.size() > 1)) {
                return handleMultiAssignment(node, ctx);
            }
            
            Object newValue = interpreter.visit(node.right);
            ensureNoPatterns(newValue);
            
            if (node.left instanceof IndexAccess) {
                return handleIndexAssignment((IndexAccess) node.left, newValue, ctx);
            } else if (node.left instanceof Expr) {
                return handleVariableAssignment((Expr) node.left, newValue, ctx);
            }
            
            throw new ProgramError("Invalid assignment target");
        } catch (ProgramError e) {
            throw e;
        } catch (Exception e) {
            throw new InternalError("Assignment failed", e);
        }
    }
    
    private Object handleMultiAssignment(Assign node, ExecutionContext ctx) {
        List<Object> values = new ArrayList<Object>();
        
        if (node.leftExprs.size() > 1 && node.rightExprs.size() == 1) {
            Object value = interpreter.visit(node.rightExprs.get(0));
            ensureNoPatterns(value);
            value = typeChecker.unwrap(value);
            
            if (value instanceof Map) {
                Map<?, ?> map = (Map<?, ?>) value;
                if (map.size() < node.leftExprs.size()) {
                    throw new ProgramError("Not enough values to unpack. Expected " + node.leftExprs.size() + ", got " + map.size());
                }
                values.addAll(map.values());
            } else if (value instanceof List) {
                List<?> list = (List<?>) value;
                if (list.size() < node.leftExprs.size()) {
                    throw new ProgramError("Not enough values to unpack. Expected " + node.leftExprs.size() + ", got " + list.size());
                }
                values.addAll(list);
            } else if (value instanceof LazyArray) {
                LazyArray arr = (LazyArray) value;
                if (arr.size() < node.leftExprs.size()) {
                    throw new ProgramError("Not enough values to unpack. Expected " + node.leftExprs.size() + ", got " + arr.size());
                }
                for (int i = 0; i < node.leftExprs.size(); i++) {
                    values.add(arr.get(i));
                }
            } else {
                throw new ProgramError("Cannot unpack single value of type " + typeChecker.getConcreteType(value) + " into multiple variables");
            }
        } else {
            if (node.leftExprs.size() != node.rightExprs.size()) {
                throw new ProgramError(
                    "Multi-assignment count mismatch: " + 
                    node.leftExprs.size() + " variables, " + 
                    node.rightExprs.size() + " values"
                );
            }
            
            for (Expr expr : node.rightExprs) {
                Object val = interpreter.visit(expr);
                ensureNoPatterns(val);
                values.add(val);
            }
        }
        
        for (int i = 0; i < node.leftExprs.size(); i++) {
            Expr left = node.leftExprs.get(i);
            Object value = values.get(i);
            
            if (left instanceof Identifier) {
                Identifier id = (Identifier) left;
                String varName = id.name;
                
                if (node.isDeclaration) {
                    boolean exists = false;
                    for (int j = 0; j < ctx.getScopeDepth(); j++) {
                        Map<String, Object> scope = ctx.getLocalsStack().get(j);
                        if (scope.containsKey(varName)) {
                            exists = true;
                            break;
                        }
                    }
                    
                    if (exists) {
                        throw new ProgramError("Variable '" + varName + "' already declared");
                    }
                    
                    boolean mutable = false;
                    if (node.mutableFlags != null && i < node.mutableFlags.size()) {
                        mutable = node.mutableFlags.get(i);
                    }
                    
                    Decl decl = Decl.var(varName, null, null);
                    decl.mutable = mutable;
                    decl.immutable = !mutable;
                    ctx.setVariable(varName, value);
                    ctx.setVariableMetadata(varName, decl);
                    ctx.setVariableImmutability(varName, !mutable);
                    ctx.setVariableType(varName, null);
                } else {
                    assignToVariableScoped(varName, value, ctx);
                }
            } else if (left instanceof IndexAccess) {
                if (node.isDeclaration) {
                    throw new ProgramError("Cannot declare index access");
                }
                handleIndexAssignment((IndexAccess) left, value, ctx);
            } else if (left instanceof PropertyAccess) {
                if (node.isDeclaration) {
                    throw new ProgramError("Cannot declare property access");
                }
                handleVariableAssignment((Expr) left, value, ctx);
            } else {
                throw new ProgramError("Invalid multi-assignment target: " + 
                    (left != null ? left.getClass().getSimpleName() : "null"));
            }
        }
        
        return values;
    }
    
    public Object handleSlotAssignment(SlotAssignment node, ExecutionContext ctx) {
        if (node == null) {
            throw new InternalError("handleSlotAssignment called with null node");
        }
        if (ctx == null) {
            throw new InternalError("handleSlotAssignment called with null context");
        }
        
        try {
            Object lastValue = null;
            
            for (int i = 0; i < node.values.size(); i++) {
                Expr valueExpr = node.values.get(i);
                Object value = interpreter.visit(valueExpr);
                ensureNoPatterns(value);
                
                Decl slot = node.slots.get(i);
                lastValue = assignToSlot(slot, value, ctx, i);
            }
            
            return lastValue;
        } catch (ProgramError e) {
            throw e;
        } catch (Exception e) {
            throw new InternalError("Slot assignment failed", e);
        }
    }
    
    private Object assignToSlot(Decl slot, Object value, ExecutionContext ctx, int position) {
        String slotName = slot != null ? slot.name : null;
        String targetSlot = slotName;
        
        if (targetSlot == null || targetSlot.isEmpty() || "_".equals(targetSlot)) {
            if (position < ctx.getSlotCount()) {
                targetSlot = ctx.getSlotName(position);
            } else {
                throw new ProgramError("Too many positional slot assignments. Expected at most " + 
                    ctx.getSlotCount() + ", got " + (position + 1));
            }
        }
        
        try {
            if (ctx.hasSlot(targetSlot)) {
                ctx.setSlotValue(targetSlot, value);
                ctx.markSlotAssigned(targetSlot);
                return value;
            }
            throw new ProgramError("Assignment to slot '" + targetSlot + "' failed: slot not declared");
        } catch (ProgramError e) {
            throw e;
        } catch (Exception e) {
            throw new InternalError("Slot assignment failed for: " + targetSlot, e);
        }
    }
    
    @SuppressWarnings("unchecked")
    private Object handleIndexAssignment(IndexAccess indexAccess, Object newValue, ExecutionContext ctx) {
        try {
            Object arrayObj = interpreter.visit(indexAccess.array);
            arrayObj = typeChecker.unwrap(arrayObj);
            Object indexObj = ArrayHandler.evaluateIndex(interpreter, indexAccess);
            indexObj = typeChecker.unwrap(indexObj);
            
            if (indexObj instanceof List) {
                List<?> list = (List<?>) indexObj;
                if (!list.isEmpty() && list.get(0) instanceof Ranges.RangeSpec) {
                    return assignMultiRange(arrayObj, indexObj, newValue);
                }
                return assignTupleIndex(arrayObj, list, newValue);
            }
            
            if (indexObj instanceof Ranges.RangeSpec) {
                return assignRange(arrayObj, indexObj, newValue);
            }
            
            if (arrayObj instanceof Ranges.RangeSpec) {
                Ranges.RangeSpec spec = (Ranges.RangeSpec) arrayObj;
                long index = exprHandler.toLongIndex(indexObj);
                if (index < 0 || index >= spec.size()) {
                    throw new ProgramError("Index out of bounds: " + index + " for range of size " + spec.size());
                }
                spec.set(index, newValue);
                return newValue;
            }

            if (arrayObj instanceof LazyArray) {
                LazyArray natural = (LazyArray) arrayObj;
                long index = exprHandler.toLongIndex(indexObj);
                ensureNoActiveBorrow(arrayObj, index, ctx);
                Object previous = natural.peekMaterialized(index);
                natural.set(index, newValue);
                ctx.trackValueReplacement(previous, newValue);
                return newValue;
            }
            
            if (arrayObj instanceof List) {
                int intIndex = exprHandler.toIntIndex(indexObj);
                List<Object> list = (List<Object>) arrayObj;
                intIndex = writeIndexFor(intIndex, list.size());
                ensureNoActiveBorrow(arrayObj, intIndex, ctx);
                Object previous = setOrAppend(list, intIndex, newValue);
                ctx.trackValueReplacement(previous, newValue);
                return newValue;
            }
            
            throw new ProgramError("Invalid array assignment target: " +
                (arrayObj != null ? arrayObj.getClass().getSimpleName() : "null"));
        } catch (ProgramError e) {
            throw e;
        } catch (Exception e) {
            throw new InternalError("Index assignment failed", e);
        }
    }

    @SuppressWarnings("unchecked")
    private Object assignTupleIndex(Object arrayObj, List<?> tupleIndices, Object newValue) {
        if (tupleIndices == null || tupleIndices.isEmpty()) {
            throw new ProgramError("Invalid multidimensional assignment: empty index tuple");
        }
        
        Object current = arrayObj;
        for (int i = 0; i < tupleIndices.size() - 1; i++) {
            Object idxObj = typeChecker.unwrap(tupleIndices.get(i));
            
            if (idxObj instanceof Ranges.RangeSpec) {
                current = extractRange(current, idxObj);
                continue;
            }
            if (idxObj instanceof List) {
                List<?> list = (List<?>) idxObj;
                if (!list.isEmpty() && list.get(0) instanceof Ranges.RangeSpec) {
                    current = extractMultiRange(current, idxObj);
                    continue;
                }
            }
            if (current instanceof LazyArray) {
                LazyArray natural = (LazyArray) current;
                long idx = exprHandler.toLongIndex(idxObj);
                current = natural.get(idx);
                continue;
            }
            if (current instanceof Ranges.RangeSpec) {
                Ranges.RangeSpec spec = (Ranges.RangeSpec) current;
                long idx = Ranges.wrapNegativeIndex(exprHandler.toLongIndex(idxObj), spec.size());
                if (idx < 0 || idx >= spec.size()) {
                    throw new ProgramError("Index out of bounds: " + idx + " for range of size " + spec.size());
                }
                current = spec.get(idx);
                continue;
            }
            if (current instanceof List) {
                List<Object> list = (List<Object>) current;
                int idx = exprHandler.toIntIndex(idxObj);
                idx = (int) Ranges.wrapNegativeIndex(idx, list.size());
                if (idx < 0 || idx >= list.size()) {
                    throw new ProgramError("Index out of bounds: " + idx + " for array of size " + list.size());
                }
                current = list.get(idx);
                continue;
            }
            throw new ProgramError("Invalid multidimensional assignment path: expected LazyArray or List, got "
                + (current != null ? current.getClass().getSimpleName() : "null"));
        }
        
        Object lastIdxObj = typeChecker.unwrap(tupleIndices.get(tupleIndices.size() - 1));
        
        if (lastIdxObj instanceof Ranges.RangeSpec) {
            return assignRange(current, lastIdxObj, newValue);
        }
        if (lastIdxObj instanceof List) {
            List<?> list = (List<?>) lastIdxObj;
            if (!list.isEmpty() && list.get(0) instanceof Ranges.RangeSpec) {
                return assignMultiRange(current, lastIdxObj, newValue);
            }
        }
        if (current instanceof LazyArray) {
            LazyArray natural = (LazyArray) current;
            long idx = exprHandler.toLongIndex(lastIdxObj);
            natural.set(idx, newValue);
            return newValue;
        }
        if (current instanceof Ranges.RangeSpec) {
            Ranges.RangeSpec spec = (Ranges.RangeSpec) current;
            long idx = Ranges.wrapNegativeIndex(exprHandler.toLongIndex(lastIdxObj), spec.size());
            if (idx < 0 || idx >= spec.size()) {
                throw new ProgramError("Index out of bounds: " + idx + " for range of size " + spec.size());
            }
            spec.set(idx, newValue);
            return newValue;
        }
        if (current instanceof List) {
            List<Object> list = (List<Object>) current;
            int idx = writeIndexFor(exprHandler.toIntIndex(lastIdxObj), list.size());
            setOrAppend(list, idx, newValue);
            return newValue;
        }
        
        throw new ProgramError("Invalid array assignment target in multidimensional assignment: " +
            (current != null ? current.getClass().getSimpleName() : "null"));
    }

    @SuppressWarnings("unchecked")
    private Object extractRange(Object array, Object range) {
        if (!(range instanceof Ranges.RangeSpec)) {
            throw new ProgramError("Expected Ranges.RangeSpec for range extraction");
        }
        Ranges.RangeSpec spec = (Ranges.RangeSpec) range;
        
        if (array instanceof LazyArray) {
            return ((LazyArray) array).getRange(spec);
        }
        if (array instanceof List) {
            List<Object> list = (List<Object>) array;
            List<Object> result = new ArrayList<Object>();
            long start = spec.start.longValue();
            long end = spec.end.longValue();
            long step = spec.step.longValue();
            start = Ranges.wrapNegativeIndex(start, list.size());
            end = Ranges.wrapNegativeIndex(end, list.size());
            
            if (start < 0 || start >= list.size()) {
                throw new ProgramError("Range start index out of bounds: " + start + " for array of size " + list.size());
            }
            if (end < 0 || end >= list.size()) {
                throw new ProgramError("Range end index out of bounds: " + end + " for array of size " + list.size());
            }
            if (step > 0) {
                for (long i = start; i <= end && i < list.size(); i += step) {
                    result.add(list.get((int) i));
                }
            } else if (step < 0) {
                for (long i = start; i >= end && i >= 0; i += step) {
                    result.add(list.get((int) i));
                }
            } else {
                throw new ProgramError("Range step cannot be zero");
            }
            return result;
        }
        throw new ProgramError("Cannot apply range index during multidimensional assignment to " +
            (array != null ? array.getClass().getSimpleName() : "null"));
    }

    @SuppressWarnings("unchecked")
    private Object extractMultiRange(Object array, Object multiRange) {
        if (!(multiRange instanceof List)) {
            throw new ProgramError("Expected List for multi-range extraction");
        }
        List<?> list = (List<?>) multiRange;
        if (list.isEmpty()) {
            return new ArrayList<Object>();
        }
        if (!(list.get(0) instanceof Ranges.RangeSpec)) {
            throw new ProgramError("Multi-range must contain Ranges.RangeSpec");
        }
        List<Ranges.RangeSpec> rangeList = (List<Ranges.RangeSpec>) list;
        
        if (array instanceof LazyArray) {
            return ((LazyArray) array).getMultiRange(rangeList);
        }
        if (array instanceof List) {
            List<Object> targetList = (List<Object>) array;
            List<Object> result = new ArrayList<Object>();
            for (Ranges.RangeSpec range : rangeList) {
                Object sub = extractRange(targetList, range);
                if (sub instanceof List) {
                    result.addAll((List<Object>) sub);
                }
            }
            return result;
        }
        throw new ProgramError("Cannot apply multi-range index during multidimensional assignment to " +
            (array != null ? array.getClass().getSimpleName() : "null"));
    }

    private void ensureNoActiveBorrow(Object container, long index, ExecutionContext ctx) {
        if (!isBorrowCheckerActive(ctx)) {
            return;
        }
        if (ctx.hasActiveBorrow(container, index)) {
            throwBorrowMutationViolation(index);
        }
    }

    private void throwBorrowMutationViolation(long index) {
        throw new ProgramError(String.format(BORROW_MUTATION_VIOLATION, index));
    }

    private boolean isBorrowCheckerActive(ExecutionContext ctx) {
        return ctx != null && (ctx.isUnsafeExecutionContext() || (ctx.currentClass != null && ctx.currentClass.isUnsafe));
    }

    private Object handleVariableAssignment(Expr target, Object newValue, ExecutionContext ctx) {
        try {
            if (target instanceof PropertyAccess) {
                PropertyAccess prop = (PropertyAccess) target;
                
                if (prop.left instanceof This) {
                    if (prop.right instanceof Identifier) {
                        Identifier right = (Identifier) prop.right;
                        return assignToField(right.name, newValue, ctx);
                    }
                } else if (prop.left instanceof Super) {
                    if (prop.right instanceof Identifier) {
                        Identifier right = (Identifier) prop.right;
                        return assignToSuperField(right.name, newValue, ctx);
                    }
                } else if (prop.right instanceof Identifier) {
                    Object owner = typeChecker.unwrap(interpreter.visit(prop.left));
                    if (owner instanceof cod.runtime.ObjectInstance) {
                        vmEntry.getConstructorResolver().writeField(
                            (cod.runtime.ObjectInstance) owner, ((Identifier) prop.right).name, newValue, ctx);
                        return newValue;
                    }
                }
                
                throw new ProgramError("Invalid property assignment target");
            }
            
            if (target instanceof Identifier) {
                Identifier id = (Identifier) target;
                return assignToVariableScoped(id.name, newValue, ctx);
            }
            
            throw new ProgramError("Invalid assignment target: " + 
                (target != null ? target.getClass().getSimpleName() : "null"));
        } catch (ProgramError e) {
            throw e;
        } catch (Exception e) {
            throw new InternalError("Variable assignment failed", e);
        }
    }
    
        public Object assignToVariableScoped(String varName, Object newValue, ExecutionContext ctx) {
        // Look up metadata to enforce coercion on reassignment
        Decl varMeta = ctx.getVariableMetadata(varName);
        if (newValue instanceof LazyArray && varMeta != null && varMeta.type != null) {
            ((LazyArray) newValue).coerceTargetType(varMeta.type);
        }

        for (int i = ctx.getScopeDepth() - 1; i >= 0; i--) {
            Map<String, Object> scope = ctx.getLocalsStack().get(i);
            if (scope.containsKey(varName)) {
                return updateVariableInScope(varName, newValue, scope, i, ctx);
            }
        }
        
        if (ctx.objectInstance != null && ctx.objectInstance.type != null) {
            // Look for the declaration, not the value: an unassigned field holds null.
            Decl field = findFieldInHierarchy(ctx.objectInstance.type, varName, ctx);
            if (field != null) {
                if (!field.mutable) {
                    throw new ProgramError(
                        "Cannot reassign immutable field '" + varName + "'. " +
                        "Declare field with 'let' to make it mutable."
                    );
                }
                ctx.setObjectField(varName, newValue);
                return newValue;
            }
        }
        
        if (interpreter.assignTopLevel(varName, newValue, ctx)) {
            return newValue;
        }
        
        throw new ProgramError("Variable '" + varName + "' not declared. Declare it first using 'let' or 'fin'.");
    }

    
    private Decl findFieldInHierarchy(Type type, String fieldName, ExecutionContext ctx) {
        Type current = type;
        ConstructorAccess resolver = vmEntry.getConstructorResolver();
        while (current != null) {
            if (current.fields != null) {
                for (Decl field : current.fields) {
                    if (field != null && field.name != null && field.name.equals(fieldName)) {
                        return field;
                    }
                }
            }
            current = resolver.findParentType(current, ctx);
        }
        return null;
    }
    
    private Object updateVariableInScope(String varName, Object newValue, 
                                       Map<String, Object> scope, int scopeIndex, 
                                       ExecutionContext ctx) {
        try {
            Decl varMeta = ctx.getVariableMetadata(varName);
            if (varMeta != null && !varMeta.mutable) {
                throw new ProgramError(
                    "Cannot reassign immutable variable '" + varName + "'. " +
                    "Declare with 'let' to make it mutable."
                );
            }
            
            ctx.setVariable(varName, newValue);
            return newValue;
        } catch (ProgramError e) {
            throw e;
        } catch (Exception e) {
            throw new InternalError("Variable update failed for: " + varName, e);
        }
    }
    
    private Object assignToField(String fieldName, Object newValue, ExecutionContext ctx) {
        try {
            Decl field = findFieldInHierarchy(ctx.objectInstance.type, fieldName, ctx);
            if (field != null) {
                if (!field.mutable) {
                    throw new ProgramError(
                        "Cannot reassign immutable field '" + fieldName + "'. " +
                        "Declare field with 'let' to make it mutable."
                    );
                }
                ctx.setObjectField(fieldName, newValue);
                return newValue;
            } else {
                throw new ProgramError("Cannot assign to undefined field via this: " + fieldName);
            }
        } catch (ProgramError e) {
            throw e;
        } catch (Exception e) {
            throw new InternalError("Field assignment failed for: " + fieldName, e);
        }
    }
    
    private Object assignToSuperField(String fieldName, Object newValue, ExecutionContext ctx) {
        try {
            if (ctx.objectInstance == null || ctx.objectInstance.type == null) {
                throw new ProgramError("Cannot assign to 'super." + fieldName + "' outside of object context");
            }
            
            if (ctx.objectInstance.type.extendName == null) {
                throw new ProgramError("Cannot assign to 'super." + fieldName + "' - no parent class");
            }
            
            ConstructorAccess resolver = vmEntry.getConstructorResolver();
            Type parentType = resolver.findParentType(ctx.objectInstance.type, ctx);
            
            if (parentType == null) {
                throw new ProgramError("Parent class not found for 'super." + fieldName + "'");
            }
            
            Decl field = findFieldInHierarchy(parentType, fieldName, ctx);
            if (field != null) {
                if (!field.mutable) {
                    throw new ProgramError(
                        "Cannot reassign immutable field '" + fieldName + "' in parent. " +
                        "Declare field with 'let' to make it mutable."
                    );
                }
                ctx.setObjectField(fieldName, newValue);
                return newValue;
            }
            throw new ProgramError("Cannot assign to undefined field via super: " + fieldName);
        } catch (ProgramError e) {
            throw e;
        } catch (Exception e) {
            throw new InternalError("Super field assignment failed for: " + fieldName, e);
        }
    }

    // === Range/Multi-Range Assignment Methods ===
    
    @SuppressWarnings("unchecked")
    private Object assignRange(Object array, Object range, Object value) {
        if (!(range instanceof Ranges.RangeSpec)) {
            throw new ProgramError("Expected Ranges.RangeSpec for range assignment");
        }
        Ranges.RangeSpec spec = (Ranges.RangeSpec) range;
        
        try {
            if (array instanceof LazyArray) {
                LazyArray natural = (LazyArray) array;
                natural.setRange(spec, value);
                return value;
            } else if (array instanceof List) {
                List<Object> list = (List<Object>) array;
                setListRange(list, spec, value);
                return value;
            }
            throw new ProgramError("Cannot assign range to " + 
                (array != null ? array.getClass().getSimpleName() : "null"));
        } catch (ProgramError e) {
            throw e;
        } catch (Exception e) {
            throw new InternalError("Range assignment failed", e);
        }
    }
    
    @SuppressWarnings("unchecked")
    private Object assignMultiRange(Object array, Object multiRange, Object value) {
        if (!(multiRange instanceof List)) {
            throw new ProgramError("Expected List for multi-range assignment");
        }
        List<?> list = (List<?>) multiRange;
        if (list.isEmpty()) {
            return value;
        }
        if (!(list.get(0) instanceof Ranges.RangeSpec)) {
            throw new ProgramError("Multi-range must contain Ranges.RangeSpec");
        }
        List<Ranges.RangeSpec> rangeList = (List<Ranges.RangeSpec>) list;
        
        try {
            if (array instanceof LazyArray) {
                LazyArray natural = (LazyArray) array;
                natural.setMultiRange(rangeList, value);
                return value;
            } else if (array instanceof List) {
                List<Object> targetList = (List<Object>) array;
                setListMultiRange(targetList, rangeList, value);
                return value;
            }
            throw new ProgramError("Cannot assign multi-range to " + 
                (array != null ? array.getClass().getSimpleName() : "null"));
        } catch (ProgramError e) {
            throw e;
        } catch (Exception e) {
            throw new InternalError("Multi-range assignment failed", e);
        }
    }
    
    private void setListRange(List<Object> list, Ranges.RangeSpec range, Object value) {
        try {
            long start = range.start.longValue();
            long end = range.end.longValue();
            long step = range.step.longValue();
            
            start = Ranges.wrapNegativeIndex(start, list.size());
            end = Ranges.wrapNegativeIndex(end, list.size());
            
            if (step > 0) {
                for (long i = start; i <= end && i < list.size(); i += step) {
                    list.set((int) i, value);
                }
            } else if (step < 0) {
                for (long i = start; i >= end && i >= 0; i += step) {
                    list.set((int) i, value);
                }
            } else {
                throw new InternalError("Step cannot be zero - should have been caught earlier");
            }
        } catch (ProgramError e) {
            throw e;
        } catch (Exception e) {
            throw new InternalError("List range assignment failed", e);
        }
    }
    
    private void setListMultiRange(List<Object> list, List<Ranges.RangeSpec> multiRange, Object value) {
        try {
            for (Ranges.RangeSpec range : multiRange) {
                setListRange(list, range, value);
            }
        } catch (ProgramError e) {
            throw e;
        } catch (Exception e) {
            throw new InternalError("List multi-range assignment failed", e);
        }
    }

  /** Writes address the list directly: a non-negative index at or past the end appends; negative wraps. */
  private static int writeIndexFor(int index, int size) {
    if (index >= 0) return index;
    int wrapped = (int) Ranges.wrapNegativeIndex(index, size);
    if (wrapped < 0) {
      throw new ProgramError("Index out of bounds: " + index + " for array of size " + size);
    }
    return wrapped;
  }

  private static Object setOrAppend(List<Object> list, int index, Object value) {
    while (list.size() < index) list.add(null);
    if (index == list.size()) {
      list.add(value);
      return null;
    }
    return list.set(index, value);
  }
}
