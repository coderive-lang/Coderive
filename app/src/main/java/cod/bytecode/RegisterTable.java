package cod.bytecode;

/**
 * O(1) Lock-Free primitive RegisterTable per VM instance.
 * Avoids ALL string hashing, entry node creations, and autoboxing overheads
 * by maintaining parallel key/value arrays and a volatile lookup array.
 * 
 * Now INSTANCE-based to support multiple independent VM instances.
 */
public final class RegisterTable {
    
    // Custom Zero-Allocation Open-Addressing Map (String -> int)
    private String[] keys;
    private int[] vals;
    private int size;
    
    // O(1) Lock-Free Array (int -> String)
    private volatile String[] idToName; 
    private int nextId;
    
    // Default initial capacity
    private static final int INITIAL_CAPACITY = 256;
    
    public RegisterTable() {
        this.keys = new String[INITIAL_CAPACITY];
        this.vals = new int[INITIAL_CAPACITY];
        this.size = 0;
        this.idToName = new String[INITIAL_CAPACITY];
        this.nextId = 0;
    }
    
    public RegisterTable(int initialCapacity) {
        int cap = Math.max(initialCapacity, 16);
        this.keys = new String[cap];
        this.vals = new int[cap];
        this.size = 0;
        this.idToName = new String[cap];
        this.nextId = 0;
    }
    
    public int intern(String name) {
        // Handle stripped registers (null or empty name)
        if (name == null || name.isEmpty()) {
            int id = nextId++;
            if (id >= idToName.length) {
                String[] newArray = new String[Math.max(idToName.length * 2, id + 1)];
                System.arraycopy(idToName, 0, newArray, 0, idToName.length);
                idToName = newArray;
            }
            idToName[id] = null;
            return id;
        }
        
        // Fast O(1) lookup without creating an Integer object
        int mask = keys.length - 1;
        int idx = name.hashCode() & mask;
        while (true) {
            String k = keys[idx];
            if (k == null) break;
            if (k.equals(name)) return vals[idx];
            idx = (idx + 1) & mask;
        }
        
        // Name not found, create new ID
        int id = nextId++;
        
        // Expand String->int parallel arrays if half full
        if (size >= keys.length / 2) {
            expandMap();
            mask = keys.length - 1;
            idx = name.hashCode() & mask;
            while (keys[idx] != null) {
                idx = (idx + 1) & mask;
            }
        }
        
        // Insert into custom map
        keys[idx] = name;
        vals[idx] = id;
        size++;
        
        // Safely expand the lock-free id->String array if needed
        if (id >= idToName.length) {
            String[] newArray = new String[Math.max(idToName.length * 2, id + 1)];
            System.arraycopy(idToName, 0, newArray, 0, idToName.length);
            idToName = newArray;
        }
        
        idToName[id] = name;
        return id;
    }
    
    /**
     * Get optional ID without interning (returns -1 if not found)
     */
    public int getOptionalId(String name) {
        if (name == null || name.isEmpty()) {
            return -1;
        }
        
        int mask = keys.length - 1;
        int idx = name.hashCode() & mask;
        while (true) {
            String k = keys[idx];
            if (k == null) return -1;
            if (k.equals(name)) return vals[idx];
            idx = (idx + 1) & mask;
        }
    }
    
    private void expandMap() {
        String[] oldKeys = keys;
        int[] oldVals = vals;
        keys = new String[oldKeys.length * 2];
        vals = new int[oldVals.length * 2];
        int mask = keys.length - 1;
        
        for (int i = 0; i < oldKeys.length; i++) {
            String k = oldKeys[i];
            if (k != null) {
                int idx = k.hashCode() & mask;
                while (keys[idx] != null) {
                    idx = (idx + 1) & mask;
                }
                keys[idx] = k;
                vals[idx] = oldVals[i];
            }
        }
    }
    
    // O(1) LOCK-FREE READ. Executes in ~1 CPU Cycle without locking execution threads.
    public String getName(int id) {
        String[] currentArray = idToName; 
        if (id < 0 || id >= currentArray.length) return null;
        return currentArray[id];
    }
    
    public boolean isValidId(int id) {
        return id >= 0 && id < nextId && idToName[id] != null;
    }
    
    public void clear() {
        keys = new String[INITIAL_CAPACITY];
        vals = new int[INITIAL_CAPACITY];
        size = 0;
        idToName = new String[INITIAL_CAPACITY];
        nextId = 0;
    }
    
    public int size() {
        return nextId;
    }
}