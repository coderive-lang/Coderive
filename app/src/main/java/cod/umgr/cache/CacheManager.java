package cod.umgr.cache;

import cod.bytecode.Artifact;
import cod.compiler.ast.node.Type;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Single cache manager for all artifact types.
 * Clean separation: caches are just in-memory storage.
 * No serialization logic here - only storage and retrieval.
 *
 * BOUNDED: both type and artifact caches evict LRU entries once their
 * total size exceeds {@link #MAX_ENTRIES}. This prevents pinning of
 * old ASTs (which reference their entire parent Unit) in long-running
 * processes like the REPL or a server.
 *
 * Java 7 compatible.
 */
public final class CacheManager {
    
    private static final int MAX_ENTRIES = 4096;
    
    private final Map<String, Type> typeCache;
    private final Map<String, Artifact> artifactCache;
    
    private final AtomicInteger typeHits = new AtomicInteger();
    private final AtomicInteger typeMisses = new AtomicInteger();
    private final AtomicInteger artifactHits = new AtomicInteger();
    private final AtomicInteger artifactMisses = new AtomicInteger();
    
    private final Object typeLock = new Object();
    private final Object artifactLock = new Object();
    
    public CacheManager() {
        // Access-ordered LinkedHashMap gives us LRU semantics for free.
        this.typeCache = new LinkedHashMap<String, Type>(16, 0.75f, true) {
            private static final long serialVersionUID = 1L;
            @Override
            protected boolean removeEldestEntry(Map.Entry<String, Type> eldest) {
                return size() > MAX_ENTRIES;
            }
        };
        this.artifactCache = new LinkedHashMap<String, Artifact>(16, 0.75f, true) {
            private static final long serialVersionUID = 1L;
            @Override
            protected boolean removeEldestEntry(Map.Entry<String, Artifact> eldest) {
                return size() > MAX_ENTRIES;
            }
        };
    }
    
    private static String key(String unit, String className) {
        return unit + "/" + className;
    }
    
    // ========== TYPE CACHE ==========
    
    public Type getType(String unit, String className) {
        String k = key(unit, className);
        synchronized (typeLock) {
            Type type = typeCache.get(k);
            if (type != null) {
                typeHits.incrementAndGet();
                return type;
            }
        }
        typeMisses.incrementAndGet();
        return null;
    }
    
    public void putType(String unit, String className, Type type) {
        if (type == null) return;
        String k = key(unit, className);
        synchronized (typeLock) {
            typeCache.put(k, type);
        }
    }
    
    public void removeType(String unit, String className) {
        String k = key(unit, className);
        synchronized (typeLock) {
            typeCache.remove(k);
        }
    }
    
    public void clearTypeCache() {
        synchronized (typeLock) {
            typeCache.clear();
        }
        typeHits.set(0);
        typeMisses.set(0);
    }
    
    // ========== ARTIFACT CACHE ==========
    
    public Artifact getArtifact(String unit, String className) {
        String k = key(unit, className);
        synchronized (artifactLock) {
            Artifact artifact = artifactCache.get(k);
            if (artifact != null) {
                artifactHits.incrementAndGet();
                return artifact;
            }
        }
        artifactMisses.incrementAndGet();
        return null;
    }
    
    public void putArtifact(String unit, String className, Artifact artifact) {
        if (artifact == null) return;
        String k = key(unit, className);
        synchronized (artifactLock) {
            artifactCache.put(k, artifact);
        }
    }
    
    public void removeArtifact(String unit, String className) {
        String k = key(unit, className);
        synchronized (artifactLock) {
            artifactCache.remove(k);
        }
    }
    
    public void clearArtifactCache() {
        synchronized (artifactLock) {
            artifactCache.clear();
        }
        artifactHits.set(0);
        artifactMisses.set(0);
    }
    
    public void clearAll() {
        clearTypeCache();
        clearArtifactCache();
    }
    
    // ========== STATS ==========
    
    public int getTypeHits() { return typeHits.get(); }
    public int getTypeMisses() { return typeMisses.get(); }
    public int getArtifactHits() { return artifactHits.get(); }
    public int getArtifactMisses() { return artifactMisses.get(); }
    
    public double getTypeHitRate() {
        int hits = typeHits.get();
        int total = hits + typeMisses.get();
        return total == 0 ? 0.0 : (double) hits / total;
    }
    
    public double getArtifactHitRate() {
        int hits = artifactHits.get();
        int total = hits + artifactMisses.get();
        return total == 0 ? 0.0 : (double) hits / total;
    }
    
    public Map<String, Object> getStats() {
        Map<String, Object> stats = new LinkedHashMap<String, Object>();
        int typeEntries;
        synchronized (typeLock) { typeEntries = typeCache.size(); }
        int artifactEntries;
        synchronized (artifactLock) { artifactEntries = artifactCache.size(); }
        
        stats.put("typeCacheEntries", typeEntries);
        stats.put("typeCacheMax", MAX_ENTRIES);
        stats.put("typeHits", typeHits.get());
        stats.put("typeMisses", typeMisses.get());
        stats.put("typeHitRate", getTypeHitRate());
        stats.put("artifactCacheEntries", artifactEntries);
        stats.put("artifactCacheMax", MAX_ENTRIES);
        stats.put("artifactHits", artifactHits.get());
        stats.put("artifactMisses", artifactMisses.get());
        stats.put("artifactHitRate", getArtifactHitRate());
        return stats;
    }
}