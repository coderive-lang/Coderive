package cod.umgr;

import cod.compiler.ast.node.*;
import cod.bytecode.Artifact;
import cod.umgr.cache.CacheManager;
import cod.umgr.codec.AstCodec;
import cod.umgr.codec.ArtifactCodec;
import cod.umgr.index.UnitIndex;
import cod.umgr.storage.ArtifactStorage;
import cod.debug.DebugSystem;
import cod.compiler.lexer.MainLexer;
import cod.source.Token;
import cod.compiler.parser.MainParser;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.io.FilenameFilter;

public class UnitManager {

    private static final String CONTAINER_COMPILED = BuildState.CONTAINER_COMPILED;
    private static final String CONTAINER_AST = BuildState.CONTAINER_AST;
    private static final String HOOK_ENTRY = BuildState.HOOK_ENTRY;
    private static final String EXT_COMPILED = BuildState.EXT_COMPILED;
    private static final String EXT_AST = BuildState.EXT_AST;

    private final String projectRoot;
    private final CacheManager cache;
    private final ArtifactStorage storage;
    private final Map<String, Program> moduleCache;
    private final Map<String, Long> moduleTimestamps;

    public UnitManager(String projectRoot) {
        if (projectRoot == null) {
            throw new IllegalArgumentException("Project root cannot be null");
        }
        this.projectRoot = projectRoot;
        this.cache = new CacheManager();
        this.storage = new ArtifactStorage(projectRoot);
        this.moduleCache = new HashMap<String, Program>();
        this.moduleTimestamps = new HashMap<String, Long>();
    }

    // ====================================================================
    // SAVE — single-class path (delegates to batch)
    // ====================================================================

    public void save(String unit, Type type, BuildState state, Artifact compiled) {
        if (unit == null || type == null || type.name == null) {
            return;
        }
        Map<Type, Artifact> batch = new LinkedHashMap<Type, Artifact>();
        batch.put(type, compiled);
        saveAll(unit, batch, state);
    }

    public void save(String unit, Type type, BuildState state) {
        save(unit, type, state, null);
    }

    // ====================================================================
    // SAVE — batch path (the one Main.compile should use)
    // ====================================================================

    /**
     * Save every (Type, Artifact) pair in a single container read/write cycle.
     * Updates the UnitIndex with source hashes so subsequent loads can validate.
     */
    public void saveAll(String unit, Map<Type, Artifact> batch, BuildState state) {
        if (unit == null || batch == null || batch.isEmpty()) {
            return;
        }
        if (state == null) {
            state = BuildState.COMPILED_ONLY;
        }

        long timestamp = System.currentTimeMillis();

        // 1. Load the index once, so we can record hashes for every class in the batch.
        UnitIndex index = loadIndex();
        if (index == null || !unit.equals(index.getUnit())) {
            index = new UnitIndex(unit);
        }

        // 2. Compute source hashes once per class (not per load).
        Map<String, String> sourceHashes = new HashMap<String, String>();
        for (Type type : batch.keySet()) {
            if (type == null || type.name == null) continue;
            sourceHashes.put(type.name, computeSourceHashFor(unit, type.name, index));
        }

        // 3. Prepare byte payloads for both containers.
        Map<String, byte[]> compiledEntries = state.includeCompiled()
            ? new LinkedHashMap<String, byte[]>() : null;
        Map<String, byte[]> astEntries = state.includeAst()
            ? new LinkedHashMap<String, byte[]>() : null;

        for (Map.Entry<Type, Artifact> e : batch.entrySet()) {
            Type type = e.getKey();
            Artifact compiled = e.getValue();
            if (type == null || type.name == null) continue;

            String sourceHash = sourceHashes.get(type.name);

            if (state.includeCompiled() && compiled != null) {
                byte[] data = encodeCompiled(unit, type, compiled, timestamp, sourceHash);
                if (data != null) {
                    compiledEntries.put(toEntryName(unit, type.name, EXT_COMPILED), data);
                    cache.putArtifact(unit, type.name, compiled);
                    cache.putType(unit, type.name, type);
                }
            }

            if (state.includeAst()) {
                byte[] data = encodeAst(type, sourceHash);
                if (data != null) {
                    astEntries.put(toEntryName(unit, type.name, EXT_AST), data);
                    cache.putType(unit, type.name, type);
                }
            }
        }

        // 4. Record hashes into the index (this replaces the old double-write).
        for (Map.Entry<String, String> e : sourceHashes.entrySet()) {
            String className = e.getKey();
            String fileName = index.getFile(className);
            if (fileName == null) {
                fileName = className + ".cod";
            }
            index.add(className, fileName, e.getValue());
        }

        // 5. Populate module entries.
        List<String> modules = getModulesInUnit(unit);
        for (String module : modules) {
            index.addModule(module, module + ".cod");
        }

        // 6. Write both containers — each one does exactly ONE read + ONE write.
        try {
            if (compiledEntries != null && !compiledEntries.isEmpty()) {
                storage.writeEntries(CONTAINER_COMPILED, compiledEntries);
                DebugSystem.debug("UNITMANAGER", "Batch-saved " + compiledEntries.size() +
                    " compiled entr(ies) for unit " + unit);
            }
            if (astEntries != null && !astEntries.isEmpty()) {
                storage.writeEntries(CONTAINER_AST, astEntries);
                DebugSystem.debug("UNITMANAGER", "Batch-saved " + astEntries.size() +
                    " AST entr(ies) for unit " + unit);
            }
        } catch (IOException ex) {
            DebugSystem.error("UNITMANAGER", "Failed to batch-save container: " + ex.getMessage());
        }

        // 7. Save the index (also one write). This is the ONLY place loadIndex-triggered
        //    mutations get persisted — no more accidental writes inside loadIndex().
        try {
            saveIndex(index);
        } catch (IOException ex) {
            DebugSystem.error("UNITMANAGER", "Failed to save index: " + ex.getMessage());
        }
    }

    private byte[] encodeCompiled(String unit, Type type, Artifact compiled,
                                   long timestamp, String sourceHash) {
        compiled.unitName = unit;
        compiled.className = type.name;
        compiled.timestamp = timestamp;
        compiled.typeSnapshot = null;
        compiled.sourceHash = sourceHash;

        try {
            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            DataOutputStream out = new DataOutputStream(baos);
            ArtifactCodec.writeArtifact(out, compiled);
            out.flush();
            byte[] data = baos.toByteArray();
            DebugSystem.debug("UNITMANAGER", "Encoded compiled: " + type.name +
                " (" + data.length + " bytes)");
            return data;
        } catch (IOException ex) {
            DebugSystem.error("UNITMANAGER", "Failed to encode compiled " +
                type.name + ": " + ex.getMessage());
            return null;
        }
    }

    private byte[] encodeAst(Type type, String sourceHash) {
        try {
            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            DataOutputStream out = new DataOutputStream(baos);
            AstCodec.writeAstWithHeader(out, type, sourceHash);
            out.flush();
            byte[] data = baos.toByteArray();
            DebugSystem.debug("UNITMANAGER", "Encoded AST: " + type.name +
                " (" + data.length + " bytes)");
            return data;
        } catch (IOException ex) {
            DebugSystem.error("UNITMANAGER", "Failed to encode AST " +
                type.name + ": " + ex.getMessage());
            return null;
        }
    }

    // ====================================================================
    // INDEX
    // ====================================================================

    /**
     * Persist the index. Call this explicitly after a batch (saveAll does it),
     * or from callers that only want to refresh module entries.
     */
    public void saveIndex(UnitIndex index) throws IOException {
        if (index == null) {
            throw new IllegalArgumentException("Index cannot be null");
        }

        String unit = index.getUnit();
        List<String> modules = getModulesInUnit(unit);
        for (String module : modules) {
            index.addModule(module, module + ".cod");
        }

        String content = index.serialize();
        byte[] data = content.getBytes("UTF-8");
        storage.writeEntry(CONTAINER_COMPILED, HOOK_ENTRY, data);
        DebugSystem.debug("UNITMANAGER", "Saved index for unit: " + unit +
                         " (classes: " + index.size() + ", modules: " + index.moduleCount() + ")");
    }

    /**
     * Load the index. PURE — never writes. If module entries are missing,
     * they will be repopulated the next time {@link #saveAll} or
     * {@link #saveIndex} runs. This fixes the loadIndex→saveIndex cascade
     * that previously triggered a full container rewrite on every save().
     */
    public UnitIndex loadIndex() {
        try {
            byte[] data = storage.readEntry(CONTAINER_COMPILED, HOOK_ENTRY);
            if (data == null) {
                DebugSystem.debug("UNITMANAGER", "No index found");
                return null;
            }
            String content = new String(data, "UTF-8");
            return UnitIndex.deserialize(content);
        } catch (IOException ex) {
            DebugSystem.error("UNITMANAGER", "Failed to load index: " + ex.getMessage());
            return null;
        }
    }

    // ====================================================================
    // LOAD
    // ====================================================================

    public Type load(String unit, String className, BuildState state) {
        if (unit == null || className == null) {
            return null;
        }
        if (state == null) {
            state = BuildState.COMPILED_ONLY;
        }

        Type cached = cache.getType(unit, className);
        if (cached != null) {
            DebugSystem.debug("UNITMANAGER", "Type cache hit: " + className);
            return cached;
        }

        DebugSystem.debug("UNITMANAGER", "Type cache miss: " + className);

        if (state.includeCompiled()) {
            Artifact artifact = loadArtifact(unit, className);
            if (artifact != null && artifact.typeSnapshot != null) {
                Type type = artifact.typeSnapshot;
                cache.putType(unit, className, type);
                return type;
            }
        }

        if (state.includeAst()) {
            Type type = loadAst(unit, className);
            if (type != null) {
                cache.putType(unit, className, type);
                return type;
            }
        }

        DebugSystem.debug("UNITMANAGER", "Type not found in any container");
        return null;
    }

    public Artifact loadArtifact(String unit, String className) {
        String entryName = toEntryName(unit, className, EXT_COMPILED);

        // Cache hit fast path
        Artifact cachedArtifact = cache.getArtifact(unit, className);
        if (cachedArtifact != null) {
            return cachedArtifact;
        }

        try {
            // Reject before decode if the source hash changed.
            UnitIndex index = loadIndex();
            String expectedHash = index != null ? index.getSourceHash(className) : null;
            if (expectedHash != null) {
                String actualHash = computeSourceHashFor(unit, className, index);
                if (actualHash != null && !expectedHash.equals(actualHash)) {
                    DebugSystem.debug("UNITMANAGER",
                        "Artifact source hash mismatch for " + className +
                        " (stale cache, will be regenerated)");
                    return null;
                }
            }

            byte[] data = storage.readEntry(CONTAINER_COMPILED, entryName);
            if (data == null) {
                DebugSystem.debug("UNITMANAGER", "Artifact not found: " + entryName);
                return null;
            }

            ByteArrayInputStream bais = new ByteArrayInputStream(data);
            DataInputStream in = new DataInputStream(bais);
            Artifact artifact = ArtifactCodec.readArtifact(in);

            if (artifact != null) {
                artifact.unitName = unit;
                artifact.className = className;

                cache.putArtifact(unit, className, artifact);
                if (artifact.typeSnapshot != null) {
                    cache.putType(unit, className, artifact.typeSnapshot);
                }

                DebugSystem.debug("UNITMANAGER", "Loaded artifact: " + entryName);
            }
            return artifact;
        } catch (IOException ex) {
            DebugSystem.error("UNITMANAGER", "Failed to load artifact: " + ex.getMessage());
            return null;
        }
    }

    public Type loadAst(String unit, String className) {
        String entryName = toEntryName(unit, className, EXT_AST);

        Type cachedType = cache.getType(unit, className);
        if (cachedType != null) {
            return cachedType;
        }

        try {
            UnitIndex index = loadIndex();
            String expectedHash = index != null ? index.getSourceHash(className) : null;
            if (expectedHash != null) {
                String actualHash = computeSourceHashFor(unit, className, index);
                if (actualHash != null && !expectedHash.equals(actualHash)) {
                    DebugSystem.debug("UNITMANAGER",
                        "AST source hash mismatch for " + className +
                        " (stale cache, will be regenerated)");
                    return null;
                }
            }

            byte[] data = storage.readEntry(CONTAINER_AST, entryName);
            if (data == null) {
                DebugSystem.debug("UNITMANAGER", "AST not found: " + entryName);
                return null;
            }

            // Pass the stored hash so AstCodec's header check is meaningful
            // across process restarts (previously it only checked against
            // a fresh disk re-read, which nothing compared to the stored hash).
            String headerHash = expectedHash;
            if (headerHash == null) {
                headerHash = computeSourceHashFor(unit, className, index);
            }

            ByteArrayInputStream bais = new ByteArrayInputStream(data);
            DataInputStream in = new DataInputStream(bais);

            Object[] result = AstCodec.readAstWithHeader(in, headerHash);
            if (result == null) {
                DebugSystem.debug("UNITMANAGER", "AST hash mismatch for: " + className);
                return null;
            }

            Type type = (Type) result[0];
            if (type != null) {
                cache.putType(unit, className, type);
                DebugSystem.debug("UNITMANAGER", "Loaded AST: " + entryName);
            }
            return type;
        } catch (IOException ex) {
            DebugSystem.error("UNITMANAGER", "Failed to load AST: " + ex.getMessage());
            return null;
        }
    }

    // ====================================================================
    // MODULE MANAGEMENT (unchanged)
    // ====================================================================

    public Program loadModule(String unit, String module) {
        String key = unit + "/" + module;

        if (moduleCache.containsKey(key)) {
            String unitPath = getUnitPath(unit);
            if (unitPath != null) {
                File moduleFile = new File(unitPath + "/" + module + ".cod");
                Long cachedTime = moduleTimestamps.get(key);
                if (cachedTime != null && moduleFile.exists() && moduleFile.lastModified() == cachedTime) {
                    DebugSystem.debug("UNITMANAGER", "Module cache hit: " + key);
                    return moduleCache.get(key);
                } else {
                    moduleCache.remove(key);
                    moduleTimestamps.remove(key);
                }
            }
        }

        try {
            String unitPath = getUnitPath(unit);
            if (unitPath == null) {
                DebugSystem.debug("UNITMANAGER", "Unit path not found: " + unit);
                return null;
            }

            String filePath = unitPath + "/" + module + ".cod";
            File file = new File(filePath);

            if (!file.exists()) {
                DebugSystem.debug("UNITMANAGER", "Module file not found: " + filePath);
                return null;
            }

            String sourceCode = readFileToString(file);
            MainLexer lexer = new MainLexer(sourceCode);
            List<Token> tokens = lexer.tokenize();
            MainParser parser = new MainParser(tokens);
            Program program = parser.parseProgram();

            if (program != null && program.unit != null && unit.equals(program.unit.name)) {
                moduleCache.put(key, program);
                moduleTimestamps.put(key, file.lastModified());
                DebugSystem.debug("UNITMANAGER", "Loaded module: " + key);
                return program;
            }
        } catch (Exception ex) {
            DebugSystem.error("UNITMANAGER", "Failed to load module: " + key + " - " + ex.getMessage());
        }

        return null;
    }

    public List<String> getModulesInUnit(String unit) {
        List<String> modules = new ArrayList<String>();
        String unitPath = getUnitPath(unit);
        if (unitPath == null) {
            return modules;
        }

        File dir = new File(unitPath);
        if (!dir.exists() || !dir.isDirectory()) {
            return modules;
        }

        File[] files = dir.listFiles(new FilenameFilter() {
            public boolean accept(File d, String name) {
                return name.endsWith(".cod");
            }
        });

        if (files != null) {
            for (File file : files) {
                String name = file.getName();
                modules.add(name.substring(0, name.length() - 4));
            }
        }

        return modules;
    }

    public Map<String, Program> loadAllModulesInUnit(String unit) {
        Map<String, Program> modules = new LinkedHashMap<String, Program>();
        List<String> moduleNames = getModulesInUnit(unit);

        for (String module : moduleNames) {
            Program program = loadModule(unit, module);
            if (program != null) {
                modules.put(module, program);
            }
        }

        return modules;
    }

    private String getUnitPath(String unitName) {
        String unitPath = unitName.replace('.', '/');
        File dir = new File(projectRoot + "/src/main/" + unitPath);
        if (dir.exists() && dir.isDirectory()) {
            return dir.getAbsolutePath();
        }
        return null;
    }

    private String readFileToString(File file) throws IOException {
        StringBuilder content = new StringBuilder();
        BufferedReader reader = null;
        try {
            reader = new BufferedReader(new InputStreamReader(new FileInputStream(file), StandardCharsets.UTF_8));
            String line;
            while ((line = reader.readLine()) != null) {
                content.append(line).append("\n");
            }
        } finally {
            if (reader != null) {
                try { reader.close(); } catch (IOException ignored) {}
            }
        }
        return content.toString();
    }

    public void clearCache(String unit, String className) {
        cache.removeType(unit, className);
        cache.removeArtifact(unit, className);
        DebugSystem.debug("UNITMANAGER", "Cleared cache for: " + unit + "." + className);
    }

    public void clearAllCache() {
        cache.clearAll();
        moduleCache.clear();
        moduleTimestamps.clear();
        DebugSystem.debug("UNITMANAGER", "Cleared all caches");
    }

    public Map<String, Object> getCacheStats() {
        Map<String, Object> stats = cache.getStats();
        stats.put("moduleCache", moduleCache.size());
        stats.put("moduleTimestamps", moduleTimestamps.size());
        return stats;
    }

    public String getProjectRoot() {
        return projectRoot;
    }

    private String toEntryName(String unit, String className, String extension) {
        return unit.replace('.', '/') + "/" + className + extension;
    }

    /**
     * Hash a class's source file. Uses the index's file mapping when present,
     * falling back to "<class>.cod". Always returns the current hash — callers
     * compare against the stored hash to decide if the cache is stale.
     */
    private String computeSourceHashFor(String unit, String className, UnitIndex index) {
        String fileName = index != null ? index.getFile(className) : null;
        if (fileName == null) {
            fileName = className + ".cod";
        }
        String unitPath = unit.replace('.', '/');
        File sourceFile = new File(projectRoot + "/src/main/" + unitPath + "/" + fileName);
        if (!sourceFile.exists()) {
            return null;
        }
        try {
            return SourceHash.compute(sourceFile);
        } catch (IOException ex) {
            DebugSystem.debug("UNITMANAGER", "Failed to compute hash: " + ex.getMessage());
            return null;
        }
    }

    public void preloadUnit(String unit) {
        String prefix = unit.replace('.', '/') + "/";
        try {
            for (Map.Entry<String, byte[]> entry : storage.readAllEntries(CONTAINER_COMPILED).entrySet()) {
                String name = entry.getKey();
                if (name.startsWith(prefix) && name.endsWith(EXT_COMPILED)) {
                    String className = name.substring(name.lastIndexOf('/') + 1);
                    className = className.substring(0, className.length() - EXT_COMPILED.length());
                    try {
                        ByteArrayInputStream bais = new ByteArrayInputStream(entry.getValue());
                        DataInputStream in = new DataInputStream(bais);
                        Artifact artifact = ArtifactCodec.readArtifact(in);
                        if (artifact != null) {
                            artifact.unitName = unit;
                            artifact.className = className;
                            cache.putArtifact(unit, className, artifact);
                            if (artifact.typeSnapshot != null) {
                                cache.putType(unit, className, artifact.typeSnapshot);
                            }
                        }
                    } catch (IOException ignored) {
                    }
                }
            }
        } catch (IOException ignored) {
        }
    }
}