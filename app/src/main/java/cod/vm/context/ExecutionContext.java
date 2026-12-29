package cod.vm.context;

import cod.runtime.LambdaClosure;

import cod.runtime.ObjectInstance;

import cod.compiler.ast.node.Type;
import cod.compiler.ast.node.Decl;
import cod.error.InternalError;
import cod.vm.types.TypeChecker;
import java.util.*;

public class ExecutionContext {
    
    public ObjectInstance objectInstance;
    public Type currentClass;
    public String currentMethodName;
    public LambdaClosure currentLambdaClosure;
    
    // Locals with scope stacking
    private List<Map<String, Object>> localsStack;
    private List<Map<String, String>> localTypesStack;
    private List<Map<String, Decl>> localMetadataStack;
    private List<Map<String, Boolean>> localImmutabilityStack;
    
    
    // Slot values (method return slots) - OPTIMIZED
    private Map<String, Object> slotValues;
    private Map<String, String> slotTypes;
    public Set<String> slotsInCurrentPath;
    
    // Slot access caches for O(1) lookups
    private Map<String, Integer> slotIndexMap;
    private List<String> slotNamesList;
    private List<Object> slotValuesList;
    private List<String> slotTypesList;
    
    // Fast path flags
    private boolean hasSlots = false;
    private boolean slotsOptimized = false;
    
    // ========== THREAD LOCAL CONTEXT ==========
    private static final ThreadLocal<ExecutionContext> currentContext = new ThreadLocal<ExecutionContext>();
    private static final ThreadLocal<Integer> unsafeCommitDepth = new ThreadLocal<Integer>() {
        @Override
        protected Integer initialValue() {
            return 0;
        }
    };
    
    // ========== OPTIMIZED LOOP CONTEXT ==========
    private boolean inOptimizedLoop = false;
    private List<Object> pendingOutputs = new ArrayList<Object>();
    private boolean unsafeExecutionContext = false;
    private IdentityHashMap<Object, Map<Long, Integer>> activeBorrowsByContainer;
    
    // ========== TYPE HANDLER ==========
    private final TypeChecker typeChecker;
    
    public static void setCurrentContext(ExecutionContext ctx) {
        currentContext.set(ctx);
    }
    
    public static ExecutionContext getCurrentContext() {
        return currentContext.get();
    }
    
    public Map<String, Object> getLocalsMap() {
        if (localsStack == null || localsStack.isEmpty()) {
            return new HashMap<String, Object>();
        }
        return localsStack.get(0);
    }
    
    public static void clearCurrentContext() {
        currentContext.remove();
    }

    public static void enterUnsafeCommitAllowance() {
        unsafeCommitDepth.set(unsafeCommitDepth.get() + 1);
    }

    public static void exitUnsafeCommitAllowance() {
        int current = unsafeCommitDepth.get();
        unsafeCommitDepth.set(current > 0 ? current - 1 : 0);
    }

    /** Clears any allowance left open by an aborted safe(...) call. */
    public static void resetUnsafeCommitAllowance() {
        unsafeCommitDepth.set(0);
    }

    public static boolean isUnsafeCommitAllowed() {
        return unsafeCommitDepth.get() > 0;
    }
    
    public void enterOptimizedLoop() {
        this.inOptimizedLoop = true;
        this.pendingOutputs.clear();
    }
    
    public void exitOptimizedLoop() {
        this.inOptimizedLoop = false;
        this.pendingOutputs.clear();
    }
    
    public boolean isInOptimizedLoop() {
        return inOptimizedLoop;
    }
    
    public void recordOptimizedOutput(Object value) {
        if (inOptimizedLoop) {
            pendingOutputs.add(value);
        }
    }
    
    public List<Object> flushPendingOutputs() {
        List<Object> outputs = new ArrayList<Object>(pendingOutputs);
        pendingOutputs.clear();
        return outputs;
    }

    public boolean isUnsafeExecutionContext() {
        return unsafeExecutionContext;
    }

    public void setUnsafeExecutionContext(boolean unsafeExecutionContext) {
        this.unsafeExecutionContext = unsafeExecutionContext;
    }
    
    public ExecutionContext(ObjectInstance obj, Map<String, Object> locals, 
                           Map<String, Object> slotValues, Map<String, String> slotTypes,
                           TypeChecker typeChecker) {
        if (typeChecker == null) {
            throw new InternalError("ExecutionContext constructed with null typeChecker");
        }
        
        this.objectInstance = obj;
        this.currentClass = null;
        this.currentMethodName = null;
        this.currentLambdaClosure = null;
        this.typeChecker = typeChecker;
        this.activeBorrowsByContainer = new IdentityHashMap<Object, Map<Long, Integer>>();
        
        this.localsStack = new ArrayList<Map<String, Object>>();
        this.localTypesStack = new ArrayList<Map<String, String>>();
        this.localMetadataStack = new ArrayList<Map<String, Decl>>();
        this.localImmutabilityStack = new ArrayList<Map<String, Boolean>>();
        
        Map<String, Object> initialLocals = new HashMap<String, Object>();
        if (locals != null) {
            initialLocals.putAll(locals);
        }
        this.localsStack.add(initialLocals);
        
        Map<String, String> initialTypes = new HashMap<String, String>();
        this.localTypesStack.add(initialTypes);
        
        Map<String, Decl> initialMetadata = new HashMap<String, Decl>();
        this.localMetadataStack.add(initialMetadata);
        
        Map<String, Boolean> initialImmutability = new HashMap<String, Boolean>();
        this.localImmutabilityStack.add(initialImmutability);
        
        this.slotValues = slotValues != null ? slotValues : new HashMap<String, Object>();
        this.slotTypes = slotTypes != null ? slotTypes : new HashMap<String, String>();
        this.slotsInCurrentPath = new HashSet<String>();
        
        optimizeSlotAccess();
        registerInitialBorrowState(initialLocals);
    }
    
    public TypeChecker getTypeChecker() {
        return typeChecker;
    }
    
    private void optimizeSlotAccess() {
        if (slotValues == null || slotValues.isEmpty()) {
            this.hasSlots = false;
            this.slotsOptimized = false;
            return;
        }
        
        int size = slotValues.size();
        this.slotIndexMap = new HashMap<String, Integer>(size);
        this.slotNamesList = new ArrayList<String>(size);
        this.slotValuesList = new ArrayList<Object>(size);
        this.slotTypesList = new ArrayList<String>(size);
        
        int index = 0;
        for (Map.Entry<String, Object> entry : slotValues.entrySet()) {
            String name = entry.getKey();
            slotIndexMap.put(name, index);
            slotNamesList.add(name);
            slotValuesList.add(entry.getValue());
            slotTypesList.add(slotTypes.get(name));
            index++;
        }
        
        this.hasSlots = true;
        this.slotsOptimized = true;
    }
    
    public Object getSlotValue(String slotName) {
        if (slotName == null) throw new InternalError("getSlotValue called with null slotName");
        
        if (slotsOptimized && slotIndexMap.containsKey(slotName)) {
            int index = slotIndexMap.get(slotName);
            return slotValuesList.get(index);
        }
        return slotValues.get(slotName);
    }
    
    public void setSlotValue(String slotName, Object value) {
        if (slotName == null) throw new InternalError("setSlotValue called with null slotName");
        
        Object previous = slotValues.put(slotName, value);
        replaceTrackedValue(previous, value);
        
        if (slotsOptimized && slotIndexMap.containsKey(slotName)) {
            int index = slotIndexMap.get(slotName);
            slotValuesList.set(index, value);
        }
    }
    
    public String getSlotType(String slotName) {
        if (slotName == null) throw new InternalError("getSlotType called with null slotName");
        
        if (slotsOptimized && slotIndexMap.containsKey(slotName)) {
            int index = slotIndexMap.get(slotName);
            return slotTypesList.get(index);
        }
        return slotTypes.get(slotName);
    }
    
    public boolean hasSlot(String slotName) {
        if (slotName == null) return false;
        if (slotsOptimized) return slotIndexMap.containsKey(slotName);
        return slotValues.containsKey(slotName);
    }
    
    public String getSlotName(int index) {
        if (!slotsOptimized || index < 0 || index >= slotNamesList.size()) return null;
        return slotNamesList.get(index);
    }
    
    public int getSlotCount() {
        if (slotsOptimized) return slotNamesList.size();
        return slotValues != null ? slotValues.size() : 0;
    }
    
    public void markSlotAssigned(String slotName) {
        if (slotName == null) return;
        slotsInCurrentPath.add(slotName);
    }
    
    public boolean allSlotsAssigned() {
        if (!hasSlots) return false;
        if (slotsInCurrentPath.isEmpty()) return false;
        
        if (slotsOptimized) {
            return slotsInCurrentPath.size() >= slotNamesList.size();
        }
        
        for (String slotName : slotValues.keySet()) {
            if (!slotsInCurrentPath.contains(slotName)) {
                return false;
            }
        }
        return true;
    }
    
    public Map<String, Object> getSlotValues() { return slotValues; }
    public Map<String, String> getSlotTypes() { return slotTypes; }
    
    public void pushScope() {
        localsStack.add(new HashMap<String, Object>());
        localTypesStack.add(new HashMap<String, String>());
        localMetadataStack.add(new HashMap<String, Decl>());
        localImmutabilityStack.add(new HashMap<String, Boolean>());
    }
    
    public void popScope() {
        if (localsStack.size() > 1) {
            Map<String, Object> removedScope = localsStack.remove(localsStack.size() - 1);
            for (Object value : removedScope.values()) {
                unregisterBorrowsFromValue(value);
            }
            localTypesStack.remove(localTypesStack.size() - 1);
            localMetadataStack.remove(localMetadataStack.size() - 1);
            localImmutabilityStack.remove(localImmutabilityStack.size() - 1);
        }
    }
    
    public int getScopeDepth() {
        return localsStack.size();
    }
    
    public Map<String, Object> getScope(int depth) {
        if (depth < 0 || depth >= localsStack.size()) return null;
        return localsStack.get(depth);
    }
    
    public List<Map<String, Object>> getLocalsStack() { return localsStack; }
    public List<Map<String, String>> getLocalTypesStack() { return localTypesStack; }
    public List<Map<String, Decl>> getLocalMetadataStack() { return localMetadataStack; }
    public List<Map<String, Boolean>> getLocalImmutabilityStack() { return localImmutabilityStack; }

    // ========== IMMUTABILITY ==========
    
    public void setVariableImmutability(String name, boolean immutable) {
        if (name == null) throw new InternalError("setVariableImmutability called with null name");
        
        for (int i = localImmutabilityStack.size() - 1; i >= 0; i--) {
            Map<String, Boolean> scope = localImmutabilityStack.get(i);
            if (scope.containsKey(name)) {
                scope.put(name, immutable);
                return;
            }
        }
        
        Map<String, Boolean> currentScope = localImmutabilityStack.get(localImmutabilityStack.size() - 1);
        currentScope.put(name, immutable);
        
    }
    
    public boolean isVariableImmutable(String name) {
        if (name == null) return false;
        
        // The innermost scope that declares the name decides. Scope stacks are shallow, so walking them
        // beats rebuilding a merged copy of every scope each time a scope is pushed or popped.
        for (int i = localImmutabilityStack.size() - 1; i >= 0; i--) {
            Map<String, Boolean> scope = localImmutabilityStack.get(i);
            if (scope == null) continue;
            Boolean val = scope.get(name);
            if (val != null || scope.containsKey(name)) return val != null && val.booleanValue();
        }
        return false;
    }

    // ========== OPTIMIZED VARIABLE LOOKUP ==========
    public Object getVariable(String name) {
        if (name == null) return null;
        
        for (int i = localsStack.size() - 1; i >= 0; i--) {
            Map<String, Object> scope = localsStack.get(i);
            Object value = scope.get(name);
            if (value != null || scope.containsKey(name)) return value;
        }
        return null;
    }
    
    public Decl getVariableMetadata(String name) {
        if (name == null) return null;
        
        for (int i = localMetadataStack.size() - 1; i >= 0; i--) {
            Map<String, Decl> scope = localMetadataStack.get(i);
            if (scope == null) continue;
            Decl meta = scope.get(name);
            if (meta != null || scope.containsKey(name)) return meta;
        }
        return null;
    }
    
    public void setVariable(String name, Object value) {
        if (name == null) throw new InternalError("setVariable called with null name");
        
        // Check immutability
        if (isVariableImmutable(name)) {
            throw new InternalError("Cannot reassign immutable variable: " + name);
        }
        
        for (int i = localsStack.size() - 1; i >= 0; i--) {
            Map<String, Object> scope = localsStack.get(i);
            if (scope.containsKey(name)) {
                Object previous = scope.put(name, value);
                replaceTrackedValue(previous, value);
                
                // FAST PATH: Update cache directly instead of dirtying it
                return;
            }
        }
        
        Map<String, Object> currentScope = localsStack.get(localsStack.size() - 1);
        Object previous = currentScope.put(name, value);
        replaceTrackedValue(previous, value);
        
        // FAST PATH: Update cache directly
    }
    
    public void setVariableMetadata(String name, Decl metadata) {
        if (name == null) throw new InternalError("setVariableMetadata called with null name");
        
        for (int i = localMetadataStack.size() - 1; i >= 0; i--) {
            Map<String, Decl> scope = localMetadataStack.get(i);
            if (scope.containsKey(name)) {
                scope.put(name, metadata);
                return;
            }
        }
        
        Map<String, Decl> currentScope = localMetadataStack.get(localMetadataStack.size() - 1);
        currentScope.put(name, metadata);
        
    }

    public int resolveVariableScopeIndex(String name) {
        if (name == null) return -1;
        for (int i = localsStack.size() - 1; i >= 0; i--) {
            Map<String, Object> scope = localsStack.get(i);
            if (scope.containsKey(name)) {
                return i;
            }
        }
        return localsStack.size() - 1;
    }

    public int resolveVariableTypeScopeIndex(String name) {
        if (name == null) return -1;
        for (int i = localTypesStack.size() - 1; i >= 0; i--) {
            Map<String, String> scope = localTypesStack.get(i);
            if (scope.containsKey(name)) {
                return i;
            }
        }
        return localTypesStack.size() - 1;
    }

    public String getVariableTypeAtScope(int scopeIndex, String name) {
        if (name == null || scopeIndex < 0 || scopeIndex >= localTypesStack.size()) return null;
        return localTypesStack.get(scopeIndex).get(name);
    }

    public void setVariableAtScope(int scopeIndex, String name, Object value) {
        if (name == null) throw new InternalError("setVariableAtScope called with null name");
        
        // Check immutability
        if (isVariableImmutable(name)) {
            throw new InternalError("Cannot reassign immutable variable: " + name);
        }
        
        if (scopeIndex < 0 || scopeIndex >= localsStack.size()) {
            setVariable(name, value);
            return;
        }
        
        Map<String, Object> scope = localsStack.get(scopeIndex);
        Object previous = scope.put(name, value);
        replaceTrackedValue(previous, value);
    }

    public void setVariableTypeAtScope(int scopeIndex, String name, String type) {
        if (name == null) throw new InternalError("setVariableTypeAtScope called with null name");
        if (scopeIndex < 0 || scopeIndex >= localTypesStack.size()) {
            setVariableType(name, type);
            return;
        }
        localTypesStack.get(scopeIndex).put(name, type);
    }
    
    public String getVariableType(String name) {
        if (name == null) return null;
        for (int i = localTypesStack.size() - 1; i >= 0; i--) {
            Map<String, String> scope = localTypesStack.get(i);
            if (scope.containsKey(name)) {
                return scope.get(name);
            }
        }
        return null;
    }
    
    public void setVariableType(String name, String type) {
        if (name == null) throw new InternalError("setVariableType called with null name");
        Map<String, String> currentScope = localTypesStack.get(localTypesStack.size() - 1);
        currentScope.put(name, type);
    }
    
    public Map<String, Object> locals() {
        Map<String, Object> all = new HashMap<String, Object>();
        for (Map<String, Object> scope : localsStack) {
            all.putAll(scope);
        }
        return all;
    }

    public Object removeVariable(String name) {
        if (name == null) return null;
        
        for (int i = localsStack.size() - 1; i >= 0; i--) {
            Map<String, Object> scope = localsStack.get(i);
            if (scope.containsKey(name)) {
                Object removed = scope.remove(name);
                unregisterBorrowsFromValue(removed);
                return removed;
            }
        }
        return null;
    }

    public boolean removeVariableFromAllScopes(String name) {
        if (name == null) return false;
        
        boolean found = false;
        for (int i = localsStack.size() - 1; i >= 0; i--) {
            Map<String, Object> scope = localsStack.get(i);
            if (scope.containsKey(name)) {
                Object removed = scope.remove(name);
                unregisterBorrowsFromValue(removed);
                found = true;
            }
        }
        return found;
    }
    
    public ExecutionContext copyWithVariable(String name, Object value, String type) {
        Map<String, Object> newLocals = locals();
        newLocals.put(name, value);
        
        Map<String, String> newTypes = new HashMap<String, String>();
        for (Map<String, String> scope : localTypesStack) {
            newTypes.putAll(scope);
        }
        if (type != null) {
            newTypes.put(name, type);
        }
        
        return new ExecutionContext(objectInstance, newLocals, slotValues, slotTypes, typeChecker);
    }

    public void setObjectField(String fieldName, Object value) {
        if (fieldName == null) throw new InternalError("setObjectField called with null fieldName");
        if (objectInstance == null || objectInstance.fields == null) {
            throw new InternalError("setObjectField called outside object context");
        }
        Object previous = objectInstance.fields.put(fieldName, value);
        replaceTrackedValue(previous, value);
    }

    public boolean hasActiveBorrow(Object container, long index) {
        if (container == null) return false;
        Map<Long, Integer> countsByIndex = activeBorrowsByContainer.get(container);
        if (countsByIndex == null) return false;
        Integer count = countsByIndex.get(index);
        return count != null && count > 0;
    }

    public void trackValueReplacement(Object oldValue, Object newValue) {
        replaceTrackedValue(oldValue, newValue);
    }
    
    public void rebuildSlotOptimization() {
        this.slotsOptimized = false;
        this.slotIndexMap = null;
        this.slotNamesList = null;
        this.slotValuesList = null;
        this.slotTypesList = null;
        optimizeSlotAccess();
    }

    private void registerInitialBorrowState(Map<String, Object> initialLocals) {
        if (initialLocals != null) {
            for (Object value : initialLocals.values()) registerBorrowsFromValue(value);
        }
        if (slotValues != null) {
            for (Object value : slotValues.values()) registerBorrowsFromValue(value);
        }
        if (objectInstance != null && objectInstance.fields != null) {
            for (Object value : objectInstance.fields.values()) registerBorrowsFromValue(value);
        }
    }

    private void replaceTrackedValue(Object oldValue, Object newValue) {
        unregisterBorrowsFromValue(oldValue);
        registerBorrowsFromValue(newValue);
    }

    private void registerBorrowsFromValue(Object value) {
        collectBorrowsRecursive(value, 1);
    }

    private void unregisterBorrowsFromValue(Object value) {
        collectBorrowsRecursive(value, -1);
    }

    @SuppressWarnings("unchecked")
    private void collectBorrowsRecursive(Object value, int delta) {
        if (value == null) return;
        Object unwrapped = typeChecker.unwrap(value);
        if (unwrapped == null) return;

        if (unwrapped instanceof TypeChecker.PointerValue) {
            TypeChecker.PointerValue pointer = (TypeChecker.PointerValue) unwrapped;
            updateBorrowCount(pointer.container, pointer.index, delta);
            return;
        }

        if (unwrapped instanceof List) {
            List<Object> list = (List<Object>) unwrapped;
            
            // FAST PATH: LazyArrays strictly map math formulas and never contain pointers.
            if (list instanceof cod.runtime.FormulaArray) {
                return;
            }
            
            // STANDARD SCAN: Iterate normal arrays/lists to strictly enforce correctness.
            for (Object element : list) {
                collectBorrowsRecursive(element, delta);
            }
        }
    }

    private void updateBorrowCount(Object container, long index, int delta) {
        if (container == null || delta == 0) return;

        Map<Long, Integer> countsByIndex = activeBorrowsByContainer.get(container);
        if (countsByIndex == null) {
            if (delta < 0) return;
            countsByIndex = new HashMap<Long, Integer>();
            activeBorrowsByContainer.put(container, countsByIndex);
        }

        Integer current = countsByIndex.get(index);
        int next = (current != null ? current : 0) + delta;
        if (next > 0) {
            countsByIndex.put(index, next);
        } else {
            countsByIndex.remove(index);
            if (countsByIndex.isEmpty()) {
                activeBorrowsByContainer.remove(container);
            }
        }
    }
}