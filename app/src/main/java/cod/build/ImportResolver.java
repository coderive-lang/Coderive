// ImportResolver.java
package cod.build;

import cod.compiler.validation.ImportLookup;


import cod.compiler.ast.Factory;
import cod.compiler.ast.node.*;
import cod.compiler.lexer.MainLexer;
import cod.source.Token;
import cod.compiler.parser.MainParser;
import cod.compiler.ast.node.ImportSpec;
import cod.debug.DebugSystem;
import cod.error.InternalError;
import cod.error.ProgramError;
import cod.umgr.BuildState;
import cod.umgr.UnitManager;
import cod.umgr.index.UnitIndex;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

import cod.source.TokenType;
import static cod.source.TokenType.*;
import static cod.source.TokenType.Keyword.*;
import static cod.source.TokenType.Symbol.*;

public class ImportResolver implements ImportLookup {

    private static final int IMPORT_NAME_CACHE_LIMIT = 4096;
    private static final int TYPE_CACHE_LIMIT = 4096;
    private static final int INDEX_CACHE_LIMIT = 1024;
    private static final int LOADED_TYPES_CACHE_LIMIT = 4096;
    private static final int FILE_CACHE_LIMIT = 2048;
    private static final int FILE_METADATA_CACHE_LIMIT = 4096;
    private static final int MODULE_CACHE_LIMIT = 1024;

    private final Object policyLookupLock = new Object();

    private Map<String, Program> importedUnits = new HashMap<String, Program>();
    private Map<String, Program> loadedPrograms = new HashMap<String, Program>();
    private Map<String, Program> preloadedImports = new HashMap<String, Program>();
    private Set<String> registeredImports = new HashSet<String>();
    private List<String> methodImportSpecs = new ArrayList<String>();
    private Set<String> wildcardClassUnits = new HashSet<String>();
    private Map<String, String> explicitFieldImports = new HashMap<String, String>();
    private List<String> importPaths = new ArrayList<String>();

    private Map<String, Policy> importedPolicies = new ConcurrentHashMap<String, Policy>();
    private Map<String, String> policyToUnitMap = new HashMap<String, String>();

    private Map<String, String> importNameCache = createBoundedMap(IMPORT_NAME_CACHE_LIMIT);
    private Map<String, Type> typeCache = createBoundedMap(TYPE_CACHE_LIMIT);
    private Map<String, UnitIndex> indexCache = createBoundedMap(INDEX_CACHE_LIMIT);
    private Map<String, Type> loadedTypes = createBoundedMap(LOADED_TYPES_CACHE_LIMIT);
    private Map<String, CachedFileResult> fileCache = createBoundedMap(FILE_CACHE_LIMIT);
    private Map<String, FileMetadata> fileMetadataCache = createBoundedMap(FILE_METADATA_CACHE_LIMIT);

    private Map<String, Program> moduleCache = createBoundedMap(MODULE_CACHE_LIMIT);
    private Map<String, Long> moduleTimestamps = new HashMap<String, Long>();

    private int fileCacheHits = 0;
    private int fileCacheMisses = 0;
    private int metadataCacheHits = 0;
    private int metadataCacheMisses = 0;
    private int indexCacheHits = 0;
    private int indexCacheMisses = 0;
    private int bytecodeCacheHits = 0;
    private int bytecodeCacheMisses = 0;

    private String srcMainRoot;
    private String currentFileDirectory;
    private String projectRoot;
    private UnitManager unitManager;
    private String currentUnit;

    private static class CachedFileResult {
        final Program program;
        final long lastModified;

        CachedFileResult(Program program, long lastModified) {
            this.program = program;
            this.lastModified = lastModified;
        }

        boolean isValid(File file) {
            return file.exists() && file.lastModified() == lastModified;
        }
    }

    private static class FileMetadata {
        final boolean exists;
        final boolean isDirectory;
        final long lastModified;

        FileMetadata(boolean exists, boolean isDirectory, long lastModified) {
            this.exists = exists;
            this.isDirectory = isDirectory;
            this.lastModified = lastModified;
        }

        boolean isValid(File file) {
            return file.exists() == exists &&
                   file.isDirectory() == isDirectory &&
                   file.lastModified() == lastModified;
        }
    }

    public ImportResolver() {
        importPaths.add("src/main");
        DebugSystem.debug("IMPORTS", "Initialized with import paths: " + importPaths);
    }

    @SuppressWarnings("serial")
    private static <K, V> Map<K, V> createBoundedMap(final int maxSize) {
        return Collections.synchronizedMap(new LinkedHashMap<K, V>(maxSize + 1, 0.75f, true) {
            protected boolean removeEldestEntry(Map.Entry<K, V> eldest) {
                return size() > maxSize;
            }
        });
    }

    public void setCurrentUnit(String unit) {
        this.currentUnit = unit;
        DebugSystem.debug("IMPORTS", "Current unit set to: " + unit);
    }

    public String getCurrentUnit() {
        return currentUnit;
    }

    public void setCurrentFileDirectory(String filePath) {
        if (filePath == null || filePath.isEmpty()) {
            DebugSystem.debug("IMPORTS", "setCurrentFileDirectory called with null/empty path");
            return;
        }

        DebugSystem.debug("IMPORTS", "=== setCurrentFileDirectory CALLED ===");
        DebugSystem.debug("IMPORTS", "filePath: " + filePath);

        File file = new File(filePath);
        File parentDir = file.getAbsoluteFile().getParentFile();

        if (parentDir == null || !parentDir.exists()) {
            DebugSystem.debug("IMPORTS", "Parent directory does not exist for: " + filePath);
            return;
        }

        this.currentFileDirectory = parentDir.getAbsolutePath();
        DebugSystem.debug("IMPORTS", "Current file directory set to: " + currentFileDirectory);

        File searchDir = parentDir;
        this.srcMainRoot = null;

        while (searchDir != null) {
            if (searchDir.getName().equals("main") &&
                searchDir.getParentFile() != null &&
                searchDir.getParentFile().getName().equals("src")) {
                this.srcMainRoot = searchDir.getAbsolutePath();
                DebugSystem.debug("IMPORTS", "Found src/main/ root (directory itself): " + srcMainRoot);
                break;
            }

            File srcMain = new File(searchDir, "src/main");
            if (srcMain.exists() && srcMain.isDirectory()) {
                this.srcMainRoot = srcMain.getAbsolutePath();
                DebugSystem.debug("IMPORTS", "Found src/main/ at: " + srcMainRoot);
                break;
            }

            searchDir = searchDir.getParentFile();
        }

        if (srcMainRoot != null) {
            if (!importPaths.contains(srcMainRoot)) {
                importPaths.add(0, srcMainRoot);
                DebugSystem.debug("IMPORTS", "Added srcMainRoot to import paths: " + srcMainRoot);
            }

            this.projectRoot = getProjectRootFromSrcMain(srcMainRoot);
            if (this.projectRoot != null) {
                this.unitManager = new UnitManager(this.projectRoot);
                DebugSystem.debug("IMPORTS", "Initialized UnitManager with root: " + this.projectRoot);
            }
        } else {
            DebugSystem.debug("IMPORTS", "Could not find src/main/ structure, imports will be relative to: " + currentFileDirectory);
        }

        DebugSystem.debug("IMPORTS", "Final configuration - srcMainRoot: " + srcMainRoot +
                         ", currentFileDirectory: " + currentFileDirectory +
                         ", importPaths: " + importPaths);
    }

    private String getProjectRootFromSrcMain(String srcMainRoot) {
        if (srcMainRoot == null) {
            return null;
        }
        File srcMain = new File(srcMainRoot);
        File src = srcMain.getParentFile();
        if (src == null) {
            return null;
        }
        File projectRoot = src.getParentFile();
        return projectRoot != null ? projectRoot.getAbsolutePath() : null;
    }

    public String getCurrentFileDirectory() {
        return currentFileDirectory;
    }

    public String getSrcMainRoot() {
        return srcMainRoot;
    }

    public String getProjectRoot() {
        return projectRoot;
    }

    private String getUnitPath(String unitName) {
        validateUnitName(unitName);

        String fallbackPath = buildUnitPath(srcMainRoot, unitName);
        if (fallbackPath == null) {
            fallbackPath = buildUnitPath("src/main", unitName);
        }

        if (fallbackPath != null) {
            File primaryDir = new File(fallbackPath);
            if (primaryDir.exists() && primaryDir.isDirectory()) {
                return fallbackPath;
            }
        }

        for (String basePath : importPaths) {
            if (basePath == null || basePath.isEmpty()) {
                continue;
            }
            String candidate = buildUnitPath(basePath, unitName);
            File dir = new File(candidate);
            if (dir.exists() && dir.isDirectory()) {
                return candidate;
            }
        }

        // Shared units such as std live beside the project's src/main, e.g. cod/std next to cod/demo/src/main.
        if (srcMainRoot != null) {
            File ancestor = new File(srcMainRoot).getParentFile();
            for (int depth = 0; ancestor != null && depth < 6; depth++, ancestor = ancestor.getParentFile()) {
                File dir = new File(ancestor, unitName.replace('.', '/'));
                if (dir.exists() && dir.isDirectory()) {
                    return dir.getPath();
                }
            }
        }

        return fallbackPath;
    }

    private static String buildUnitPath(String basePath, String unitName) {
        if (basePath == null || basePath.isEmpty()) {
            return null;
        }
        return new File(basePath, unitName.replace('.', '/')).getPath();
    }

    private void validateUnitName(String unitName) {
        if (unitName == null || unitName.isEmpty()) {
            throw new IllegalArgumentException("Unit name cannot be null/empty");
        }
    }

    private FileMetadata getFileMetadata(File file) {
        String path = file.getAbsolutePath();

        if (fileMetadataCache.containsKey(path)) {
            FileMetadata cached = fileMetadataCache.get(path);
            if (cached.isValid(file)) {
                metadataCacheHits++;
                return cached;
            } else {
                fileMetadataCache.remove(path);
            }
        }

        metadataCacheMisses++;

        boolean exists = file.exists();
        boolean isDirectory = exists && file.isDirectory();
        long lastModified = exists ? file.lastModified() : 0;

        FileMetadata metadata = new FileMetadata(exists, isDirectory, lastModified);
        fileMetadataCache.put(path, metadata);

        return metadata;
    }

    private Program loadImportFromFileCached(String filePath) throws Exception {
        if (filePath == null || filePath.isEmpty()) {
            throw new InternalError("loadImportFromFileCached called with null/empty path");
        }

        File file = new File(filePath);

        FileMetadata metadata = getFileMetadata(file);
        if (!metadata.exists) {
            return null;
        }
        if (!metadata.isDirectory) {
            if (fileCache.containsKey(filePath)) {
                CachedFileResult cached = fileCache.get(filePath);
                if (cached.isValid(file)) {
                    fileCacheHits++;
                    DebugSystem.debug("IMPORTS_CACHE", "File cache hit: " + filePath);
                    return cached.program;
                } else {
                    fileCache.remove(filePath);
                    DebugSystem.debug("IMPORTS_CACHE", "File cache stale: " + filePath);
                }
            }

            fileCacheMisses++;
            DebugSystem.debug("IMPORTS_CACHE", "File cache miss: " + filePath);

            Program program = loadImportFromFile(filePath);
            if (program != null) {
                fileCache.put(filePath, new CachedFileResult(program, metadata.lastModified));
            }
            return program;
        }

        return null;
    }

    private Program loadImportFromFile(String filePath) throws Exception {
        if (filePath == null || filePath.isEmpty()) {
            throw new InternalError("loadImportFromFile called with null/empty path");
        }

        File file = new File(filePath);
        if (!file.exists()) {
            return null;
        }
        if (!file.isFile()) {
            throw new ProgramError("Import path is not a file: " + filePath);
        }

        DebugSystem.debug("IMPORTS", "Loading import from file: " + filePath);

        try {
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

            DebugSystem.debug("IMPORTS", "File content length: " + content.length() + " characters");

            MainLexer lexer = new MainLexer(content.toString());
            List<Token> tokens = lexer.tokenize();

            DebugSystem.debug("IMPORTS", "Generated " + tokens.size() + " tokens");

            MainParser parser = new MainParser(tokens);
            Program program = parser.parseProgram();

            if (program == null) {
                throw new InternalError("Parser returned null program for: " + filePath);
            }

            DebugSystem.debug("IMPORTS", "Successfully parsed import file: " + filePath);
            return program;

        } catch (ProgramError e) {
            throw e;
        } catch (Exception e) {
            throw new InternalError("Failed to parse import file: " + filePath, e);
        }
    }

    public void registerImport(String importName) {
        if (importName == null || importName.isEmpty()) {
            throw new InternalError("registerImport called with null/empty importName");
        }

        if (importName.contains("(")) {
            if (!methodImportSpecs.contains(importName)) {
                methodImportSpecs.add(importName);
            }
            DebugSystem.debug("IMPORTS", "Registered method import spec: " + importName);
            return;
        }

        if (importName.endsWith(".**")) {
            DebugSystem.debug("IMPORTS", "Registered everything wildcard import: " + importName);
            return;
        }

        if (importName.endsWith(".*")) {
            String unitName = importName.substring(0, importName.length() - 2);
            wildcardClassUnits.add(unitName);
            DebugSystem.debug("IMPORTS", "Registered class wildcard import: " + importName);
            return;
        }

        if (!importName.contains(".")) {
            if (!registeredImports.contains(importName)) {
                registeredImports.add(importName);
                cacheImportName(importName);
            }
            DebugSystem.debug("IMPORTS", "Registered unit import: " + importName);
            return;
        }

        int lastDot = importName.lastIndexOf('.');
        if (lastDot > 0 && lastDot < importName.length() - 1) {
            String alias = importName.substring(lastDot + 1);
            explicitFieldImports.put(alias, importName);
        }

        if (!registeredImports.contains(importName)) {
            registeredImports.add(importName);
            cacheImportName(importName);
            DebugSystem.debug("IMPORTS", "Registered import (lazy): " + importName);
        }
    }

    private void cacheImportName(String importName) {
        String[] parts = importName.split("\\.");
        if (parts.length > 0) {
            String lastPart = parts[parts.length - 1];
            if (!importNameCache.containsKey(lastPart)) {
                importNameCache.put(lastPart, importName);
            }

            StringBuilder partial = new StringBuilder();
            for (int i = 0; i < parts.length; i++) {
                if (i > 0) partial.append(".");
                partial.append(parts[i]);
                String key = partial.toString();
                if (!importNameCache.containsKey(key)) {
                    importNameCache.put(key, importName);
                }
            }
        }
    }

    private String findMatchingImportCached(String calledImport) {
        if (importNameCache.containsKey(calledImport)) {
            String cached = importNameCache.get(calledImport);
            DebugSystem.debug("IMPORTS", "Cache hit for import: " + calledImport + " -> " + cached);
            return cached;
        }

        for (String loadedImport : loadedPrograms.keySet()) {
            if (loadedImport.endsWith("." + calledImport) || loadedImport.equals(calledImport)) {
                importNameCache.put(calledImport, loadedImport);
                return loadedImport;
            }
        }

        for (String registeredImport : registeredImports) {
            if (registeredImport.endsWith("." + calledImport) || registeredImport.equals(calledImport)) {
                importNameCache.put(calledImport, registeredImport);
                return registeredImport;
            }
        }

        return calledImport;
    }

    public ImportResult resolveImport(ImportSpec spec) throws Exception {
        if (spec == null) {
            throw new InternalError("resolveImport called with null spec");
        }

        switch (spec.type) {
            case RELATIVE:
                return resolveRelativeImport(spec);
            case CLASS:
                return resolveClassImport(spec);
            case METHOD:
                return resolveMethodImport(spec);
            case FIELD:
                return resolveFieldImport(spec);
            case MODULE_WILDCARD:
                return resolveModuleWildcard(spec);
            case NESTED:
                return resolveNestedImport(spec);
            default:
                throw new ProgramError("Unknown import type: " + spec.type);
        }
    }

    private ImportResult resolveRelativeImport(ImportSpec spec) throws Exception {
        if (spec == null) {
            throw new InternalError("resolveRelativeImport called with null spec");
        }

        String currentUnit = getCurrentUnit();
        if (currentUnit == null) {
            throw new ProgramError("Cannot resolve relative import: no current unit set");
        }

        String targetUnit = currentUnit;
        for (int i = 0; i < spec.level; i++) {
            int lastDot = targetUnit.lastIndexOf('.');
            if (lastDot == -1) {
                throw new ProgramError(
                    "Cannot go up " + spec.level + " levels from '" + currentUnit + "'. " +
                    "Maximum depth is " + countLevels(currentUnit) + " levels."
                );
            }
            targetUnit = targetUnit.substring(0, lastDot);
        }

        String relativePath = spec.relativePath;
        String fullPath = targetUnit + "." + relativePath;

        DebugSystem.debug("IMPORTS", "Resolving relative import: ^" + spec.level + " " + relativePath +
                         " -> " + fullPath + " (from " + currentUnit + ")");

        return resolveFullPath(fullPath);
    }

    private int countLevels(String unit) {
        if (unit == null || unit.isEmpty()) {
            return 0;
        }
        int count = 1;
        for (int i = 0; i < unit.length(); i++) {
            if (unit.charAt(i) == '.') {
                count++;
            }
        }
        return count;
    }

    private ImportResult resolveFullPath(String fullPath) throws Exception {
        if (fullPath == null || fullPath.isEmpty()) {
            throw new ProgramError("Cannot resolve empty path");
        }

        DebugSystem.debug("IMPORTS", "Resolving full path: " + fullPath);

        if (fullPath.endsWith(".*")) {
            String prefix = fullPath.substring(0, fullPath.length() - 2);
            int lastDot = prefix.lastIndexOf('.');
            if (lastDot == -1) {
                throw new ProgramError("Invalid wildcard path: " + fullPath);
            }
            String unit = prefix.substring(0, lastDot);
            String module = prefix.substring(lastDot + 1);

            Program program = loadModule(unit, module);
            if (program == null) {
                throw new ProgramError("Module not found: " + unit + "." + module);
            }

            List<Type> allTypes = new ArrayList<Type>();
            if (program.unit != null && program.unit.types != null) {
                allTypes.addAll(program.unit.types);
            }

            return ImportResult.moduleWildcardResult(allTypes, program, null);
        }

        if (fullPath.contains("(")) {
            int parenStart = fullPath.indexOf('(');
            if (parenStart == -1) {
                throw new ProgramError("Invalid function path: " + fullPath);
            }
            String beforeParen = fullPath.substring(0, parenStart);
            String paramsStr = fullPath.substring(parenStart + 1, fullPath.length() - 1);

            List<String> paramTypes = new ArrayList<String>();
            if (!paramsStr.isEmpty()) {
                for (String p : paramsStr.split(",")) {
                    String trimmed = p.trim();
                    if (!trimmed.isEmpty()) {
                        paramTypes.add(trimmed);
                    }
                }
            }

            int lastDot = beforeParen.lastIndexOf('.');
            if (lastDot == -1) {
                throw new ProgramError("Invalid function path: " + fullPath);
            }
            String prefix = beforeParen.substring(0, lastDot);
            String funcName = beforeParen.substring(lastDot + 1);

            String[] parts = prefix.split("\\.");
            if (parts.length < 2) {
                throw new ProgramError("Invalid function path: " + fullPath);
            }

            if (parts.length >= 3 && !parts[parts.length - 1].isEmpty() &&
                Character.isUpperCase(parts[parts.length - 1].charAt(0))) {
                String unit = parts[0];
                String module = parts[1];
                String className = parts[parts.length - 1];

                Program program = loadModule(unit, module);
                if (program == null) {
                    throw new ProgramError("Module not found: " + unit + "." + module);
                }

                Type classType = findClassInProgram(program, className);
                if (classType == null) {
                    throw new ProgramError("Class not found: " + className);
                }

                for (Method method : classType.methods) {
                    if (method.methodName.equals(funcName) &&
                        matchesParameters(method.parameters, paramTypes)) {
                        return ImportResult.methodResult(method, null);
                    }
                }

                throw new ProgramError("Method not found: " + className + "." + funcName + "()");
            } else {
                String unit = parts[0];
                String module = parts[1];

                Method method = findMethodInStaticModule(unit + "." + module, funcName);
                if (method != null) {
                    return ImportResult.methodResult(method, null);
                }

                throw new ProgramError("Function not found: " + funcName + "()");
            }
        }

        int lastDot = fullPath.lastIndexOf('.');
        if (lastDot == -1) {
            throw new ProgramError("Invalid path: " + fullPath);
        }

        String prefix = fullPath.substring(0, lastDot);
        String item = fullPath.substring(lastDot + 1);

        String[] parts = prefix.split("\\.");
        if (parts.length < 2) {
            throw new ProgramError("Invalid path: " + fullPath);
        }

        if (!item.isEmpty() && Character.isUpperCase(item.charAt(0))) {
            String unit = parts[0];
            String module = parts[1];

            Program program = loadModule(unit, module);
            if (program == null) {
                throw new ProgramError("Module not found: " + unit + "." + module);
            }

            Type classType = findClassInProgram(program, item);
            if (classType == null) {
                throw new ProgramError("Class not found: " + item);
            }

            // ENFORCE VISIBILITY: Only share classes are importable
            if (classType.visibility != Keyword.SHARE) {
                String desc = classType.visibility == Keyword.LOCAL ? "local (file-private)" : "unit-private (default)";
                throw new ProgramError(
                    "Cannot import '" + item + "' from '" + unit + "." + module + "'.\n" +
                    "The class is " + desc + " and not marked as 'share'."
                );
            }

            return ImportResult.classResult(classType, null);
        } else {
            String unit = parts[0];
            String module = parts[1];

            if (parts.length >= 3 && !parts[parts.length - 1].isEmpty() &&
                Character.isUpperCase(parts[parts.length - 1].charAt(0))) {
                String className = parts[parts.length - 1];

                Program program = loadModule(unit, module);
                if (program == null) {
                    throw new ProgramError("Module not found: " + unit + "." + module);
                }

                Type classType = findClassInProgram(program, className);
                if (classType == null) {
                    throw new ProgramError("Class not found: " + className);
                }

                for (Decl field : classType.fields) {
                    if (field.kind == Decl.Kind.FIELD && field.name.equals(item)) {
                        // ENFORCE VISIBILITY: Only share fields are importable
                        if (field.visibility != Keyword.SHARE) {
                            String desc = field.visibility == Keyword.LOCAL ? "local (class-private)" : "file-private (default)";
                            throw new ProgramError(
                                "Cannot import field '" + item + "' from '" + className + "'.\n" +
                                "The field is " + desc + " and not marked as 'share'."
                            );
                        }
                        return ImportResult.fieldResult(field, null);
                    }
                }

                throw new ProgramError("Field not found: " + className + "." + item);
            } else {
                Type staticType = loadStaticModuleType(unit + "." + module);
                if (staticType == null) {
                    throw new ProgramError("Module not found: " + unit + "." + module);
                }

                for (Decl field : staticType.fields) {
                    if (field.kind == Decl.Kind.FIELD && field.name.equals(item)) {
                        // ENFORCE VISIBILITY: Only share fields are importable
                        if (field.visibility != Keyword.SHARE) {
                            String desc = field.visibility == Keyword.LOCAL ? "local (file-private)" : "unit-private (default)";
                            throw new ProgramError(
                                "Cannot import field '" + item + "' from '" + unit + "." + module + "'.\n" +
                                "The field is " + desc + " and not marked as 'share'."
                            );
                        }
                        return ImportResult.fieldResult(field, null);
                    }
                }

                throw new ProgramError("Field not found: " + item);
            }
        }
    }

    private ImportResult resolveClassImport(ImportSpec spec) throws Exception {
        if (spec.isModuleGroupWildcard()) {
            return resolveModuleGroupWildcard(spec);
        }

        Program program = loadModule(spec.unit, spec.module);
        if (program == null) {
            throw new ProgramError("Module not found: " + spec.unit + "." + spec.module);
        }

        Type foundType = null;
        if (program.unit != null && program.unit.types != null) {
            for (Type type : program.unit.types) {
                if (type.name.equals(spec.itemName)) {
                    foundType = type;
                    break;
                }
            }
        }

        if (foundType == null) {
            throw new ProgramError("Class '" + spec.itemName + "' not found in module '" +
                                   spec.unit + "." + spec.module + "'");
        }

        // ENFORCE VISIBILITY: Only share classes are importable
        if (foundType.visibility != Keyword.SHARE) {
            String desc = foundType.visibility == Keyword.LOCAL ? "local (file-private)" : "unit-private (default)";
            throw new ProgramError(
                "Cannot import '" + spec.itemName + "' from '" + spec.unit + "." + spec.module + "'.\n" +
                "The class is " + desc + " and not marked as 'share'."
            );
        }

        return ImportResult.classResult(foundType, spec);
    }

    private ImportResult resolveModuleGroupWildcard(ImportSpec spec) throws Exception {
        String fullPath = spec.fullPath;
        int bracketStart = fullPath.indexOf('[');
        int bracketEnd = fullPath.indexOf(']');
        String modulesStr = fullPath.substring(bracketStart + 1, bracketEnd);
        List<String> modules = new ArrayList<String>();
        for (String m : modulesStr.split(",")) {
            String trimmed = m.trim();
            if (!trimmed.isEmpty()) {
                modules.add(trimmed);
            }
        }

        List<Type> allTypes = new ArrayList<Type>();
        Program combinedProgram = new Program();
        combinedProgram.unit = new Unit();
        combinedProgram.unit.name = spec.unit;
        combinedProgram.unit.types = new ArrayList<Type>();

        for (String module : modules) {
            Program program = loadModule(spec.unit, module);
            if (program != null && program.unit != null && program.unit.types != null) {
                // ENFORCE VISIBILITY: Only include share classes
                for (Type type : program.unit.types) {
                    if (type.visibility == Keyword.SHARE) {
                        allTypes.add(type);
                        combinedProgram.unit.types.add(type);
                    }
                }
            }
        }

        if (allTypes.isEmpty()) {
            throw new ProgramError("No importable (share) classes found in: " + spec.unit + ".[" + modulesStr + "]");
        }

        return ImportResult.moduleWildcardResult(allTypes, combinedProgram, spec);
    }

    private ImportResult resolveMethodImport(ImportSpec spec) throws Exception {
        Program program = loadModule(spec.unit, spec.module);
        if (program == null) {
            throw new ProgramError("Module not found: " + spec.unit + "." + spec.module);
        }

        Method foundMethod = null;
        String methodName = spec.itemName;
        List<String> paramTypes = spec.paramTypes;

        if (spec.className != null) {
            Type classType = findClassInProgram(program, spec.className);
            if (classType != null && classType.methods != null) {
                for (Method method : classType.methods) {
                    if (method.methodName.equals(methodName) &&
                        matchesParameters(method.parameters, paramTypes)) {
                        // ENFORCE VISIBILITY: Only share methods are importable
                        if (method.visibility == Keyword.SHARE ||
                            (method.visibility == null && classType.visibility == Keyword.SHARE)) {
                            foundMethod = method;
                            break;
                        }
                    }
                }
            }
        }

        if (foundMethod == null && program.unit != null && program.unit.types != null) {
            for (Type type : program.unit.types) {
                if (type.name.equals("__StaticModule__") || type.name.equals("__Module__")) {
                    if (type.methods != null) {
                        for (Method method : type.methods) {
                            if (method.methodName.equals(methodName) &&
                                matchesParameters(method.parameters, paramTypes)) {
                                // ENFORCE VISIBILITY: Only share methods are importable
                                if (method.visibility == Keyword.SHARE ||
                                    (method.visibility == null && type.visibility == Keyword.SHARE)) {
                                    foundMethod = method;
                                    break;
                                }
                            }
                        }
                    }
                }
            }
        }

        if (foundMethod == null) {
            throw new ProgramError("Method '" + spec.getDisplayName() + "' not found in module '" +
                                   spec.unit + "." + spec.module + "'");
        }

        // ENFORCE VISIBILITY: Double-check the method is share
        if (foundMethod.visibility != Keyword.SHARE) {
            String desc = foundMethod.visibility == Keyword.LOCAL ? "local (file-private)" : "unit-private (default)";
            throw new ProgramError(
                "Cannot import method '" + foundMethod.methodName + "'.\n" +
                "It is " + desc + " and not marked as 'share'."
            );
        }

        return ImportResult.methodResult(foundMethod, spec);
    }

    private ImportResult resolveFieldImport(ImportSpec spec) throws Exception {
        Program program = loadModule(spec.unit, spec.module);
        if (program == null) {
            throw new ProgramError("Module not found: " + spec.unit + "." + spec.module);
        }

        Decl foundField = null;
        String fieldName = spec.itemName;

        if (spec.className != null) {
            Type classType = findClassInProgram(program, spec.className);
            if (classType != null && classType.fields != null) {
                for (Decl field : classType.fields) {
                    if (field.kind == Decl.Kind.FIELD && field.name.equals(fieldName)) {
                        // ENFORCE VISIBILITY: Only share fields are importable
                        if (field.visibility == Keyword.SHARE ||
                            (field.visibility == null && classType.visibility == Keyword.SHARE)) {
                            foundField = field;
                            break;
                        }
                    }
                }
            }
        }

        if (foundField == null && program.unit != null && program.unit.types != null) {
            for (Type type : program.unit.types) {
                if (type.name.equals("__StaticModule__") || type.name.equals("__Module__")) {
                    if (type.fields != null) {
                        for (Decl field : type.fields) {
                            if (field.kind == Decl.Kind.FIELD && field.name.equals(fieldName)) {
                                // ENFORCE VISIBILITY: Only share fields are importable
                                if (field.visibility == Keyword.SHARE ||
                                    (field.visibility == null && type.visibility == Keyword.SHARE)) {
                                    foundField = field;
                                    break;
                                }
                            }
                        }
                    }
                }
            }
        }

        if (foundField == null) {
            throw new ProgramError("Field '" + spec.getDisplayName() + "' not found in module '" +
                                   spec.unit + "." + spec.module + "'");
        }

        // ENFORCE VISIBILITY: Double-check the field is share
        if (foundField.visibility != Keyword.SHARE) {
            String desc = foundField.visibility == Keyword.LOCAL ? "local (file-private)" : "unit-private (default)";
            throw new ProgramError(
                "Cannot import field '" + foundField.name + "'.\n" +
                "It is " + desc + " and not marked as 'share'."
            );
        }

        return ImportResult.fieldResult(foundField, spec);
    }

    private ImportResult resolveModuleWildcard(ImportSpec spec) throws Exception {
        if (spec.isModuleGroupWildcard()) {
            return resolveModuleGroupWildcard(spec);
        }

        Program program = loadModule(spec.unit, spec.module);
        if (program == null) {
            throw new ProgramError("Module not found: " + spec.unit + "." + spec.module);
        }

        List<Type> allTypes = new ArrayList<Type>();
        if (program.unit != null && program.unit.types != null) {
            for (Type type : program.unit.types) {
                // ENFORCE VISIBILITY: Only include share classes
                if (type.visibility == Keyword.SHARE) {
                    allTypes.add(type);
                }
            }
        }

        return ImportResult.moduleWildcardResult(allTypes, program, spec);
    }

    private ImportResult resolveNestedImport(ImportSpec spec) throws Exception {
        List<ImportResult> results = new ArrayList<ImportResult>();

        if (spec.children != null) {
            for (ImportSpec child : spec.children) {
                results.add(resolveImport(child));
            }
        }

        return ImportResult.nestedResult(results, spec);
    }

    private Program loadModule(String unit, String module) throws Exception {
        String cacheKey = unit + "/" + module;

        if (moduleCache.containsKey(cacheKey)) {
            Long cachedTime = moduleTimestamps.get(cacheKey);
            String unitPath = getUnitPath(unit);
            if (unitPath != null) {
                File moduleFile = new File(unitPath + "/" + module + ".cod");
                if (cachedTime != null && moduleFile.exists() && moduleFile.lastModified() == cachedTime) {
                    DebugSystem.debug("IMPORTS", "Module cache hit: " + cacheKey);
                    return moduleCache.get(cacheKey);
                } else {
                    moduleCache.remove(cacheKey);
                    moduleTimestamps.remove(cacheKey);
                }
            }
        }

        String unitPath = getUnitPath(unit);
        if (unitPath == null) {
            DebugSystem.debug("IMPORTS", "Unit path not found: " + unit);
            return null;
        }

        String filePath = unitPath + "/" + module + ".cod";

        DebugSystem.debug("IMPORTS", "Loading module: " + filePath);

        Program program = loadImportFromFileCached(filePath);
        if (program == null) {
            return null;
        }

        if (program.unit == null || !unit.equals(program.unit.name)) {
            DebugSystem.warn("IMPORTS", "Unit mismatch: expected " + unit +
                             ", got " + (program.unit != null ? program.unit.name : "null"));
            return null;
        }

        moduleCache.put(cacheKey, program);
        File file = new File(filePath);
        if (file.exists()) {
            moduleTimestamps.put(cacheKey, file.lastModified());
        }

        return program;
    }

    private Type findClassInProgram(Program program, String className) {
        if (program == null || program.unit == null || program.unit.types == null) {
            return null;
        }
        for (Type type : program.unit.types) {
            if (type.name.equals(className)) {
                return type;
            }
        }
        return null;
    }

    private boolean matchesParameters(List<Decl> params, List<String> types) {
        if (params == null || params.isEmpty()) {
            return types == null || types.isEmpty();
        }
        if (types == null) {
            return params.isEmpty();
        }
        if (params.size() != types.size()) {
            return false;
        }
        for (int i = 0; i < params.size(); i++) {
            String paramType = params.get(i).type;
            String expectedType = types.get(i);
            if (paramType == null) {
                if (expectedType != null) {
                    return false;
                }
            } else if (!paramType.equals(expectedType)) {
                return false;
            }
        }
        return true;
    }

    public void clearModuleCache() {
        moduleCache.clear();
        moduleTimestamps.clear();
        DebugSystem.debug("IMPORTS_CACHE", "Module cache cleared");
    }

    public void clearCache() {
        importNameCache.clear();
        typeCache.clear();
        indexCache.clear();
        fileCache.clear();
        fileMetadataCache.clear();
        loadedTypes.clear();
        explicitFieldImports.clear();
        methodImportSpecs.clear();
        wildcardClassUnits.clear();
        clearModuleCache();
        if (unitManager != null) {
            unitManager.clearAllCache();
        }
        fileCacheHits = 0;
        fileCacheMisses = 0;
        metadataCacheHits = 0;
        metadataCacheMisses = 0;
        indexCacheHits = 0;
        indexCacheMisses = 0;
        bytecodeCacheHits = 0;
        bytecodeCacheMisses = 0;
        DebugSystem.debug("IMPORTS_CACHE", "All caches cleared");
    }

    public Type findType(String qualifiedTypeName) {
        Type found = findTypeInternal(qualifiedTypeName);
        // A qualified name "unit.Class" names the unit the class lives in.
        if (found != null && found.unitName == null && qualifiedTypeName.lastIndexOf('.') > 0) {
            found.unitName = qualifiedTypeName.substring(0, qualifiedTypeName.lastIndexOf('.'));
        }
        return found;
    }

    private Type findTypeInternal(String qualifiedTypeName) {
        if (qualifiedTypeName == null || qualifiedTypeName.isEmpty()) {
            throw new InternalError("findType called with null/empty name");
        }

        DebugSystem.debug("IMPORTS", "findType called for: " + qualifiedTypeName);

        if (typeCache.containsKey(qualifiedTypeName)) {
            DebugSystem.debug("IMPORTS", "Type cache hit: " + qualifiedTypeName);
            Type cached = typeCache.get(qualifiedTypeName);
            // ENFORCE VISIBILITY: Only share types are importable
            if (cached != null && cached.visibility != Keyword.SHARE) {
                String desc = cached.visibility == Keyword.LOCAL ? "local (file-private)" : "unit-private (default)";
                throw new ProgramError(
                    "Cannot import '" + qualifiedTypeName + "'.\n" +
                    "It is " + desc + " and not marked as 'share'."
                );
            }
            return cached;
        }

        int lastDot = qualifiedTypeName.lastIndexOf('.');
        if (lastDot == -1) {
            DebugSystem.debug("IMPORTS", "Simple type name, searching all imports");
            Type found = findTypeByName(qualifiedTypeName);
            if (found == null) {
                throw new ProgramError("Type not found: " + qualifiedTypeName);
            }
            typeCache.put(qualifiedTypeName, found);
            return found;
        }

        String typeName = qualifiedTypeName.substring(lastDot + 1);
        String importPart = qualifiedTypeName.substring(0, lastDot);

        DebugSystem.debug("IMPORTS", "Import part: '" + importPart + "', type: '" + typeName + "'");

        String actualImportName = qualifiedTypeName;
        if (typeName.isEmpty() || !Character.isUpperCase(typeName.charAt(0))) {
            actualImportName = findMatchingImportCached(importPart);
        }

        DebugSystem.debug("IMPORTS", "Final import to resolve: '" + actualImportName + "', type: '" + typeName + "'");

        if (!loadedTypes.containsKey(actualImportName)) {
            DebugSystem.debug("IMPORTS", "Import not loaded, trying to resolve: " + actualImportName);
            try {
                Type type = resolveImport(actualImportName);
                if (type == null) {
                    throw new ProgramError("Failed to resolve import: " + actualImportName);
                }
                // ENFORCE VISIBILITY: Only share types are importable
                if (type.visibility != Keyword.SHARE) {
                    String desc = type.visibility == Keyword.LOCAL ? "local (file-private)" : "unit-private (default)";
                    throw new ProgramError(
                        "Cannot import '" + actualImportName + "'.\n" +
                        "It is " + desc + " and not marked as 'share'."
                    );
                }
                loadedTypes.put(actualImportName, type);
            } catch (ProgramError e) {
                throw e;
            } catch (Exception e) {
                throw new InternalError("Unexpected error resolving import: " + actualImportName, e);
            }
        }

        Type result = loadedTypes.get(actualImportName);
        // ENFORCE VISIBILITY: Only share types are importable
        if (result != null && result.visibility != Keyword.SHARE) {
            String desc = result.visibility == Keyword.LOCAL ? "local (file-private)" : "unit-private (default)";
            throw new ProgramError(
                "Cannot import '" + actualImportName + "'.\n" +
                "It is " + desc + " and not marked as 'share'."
            );
        }
        return result;
    }

    private Type findTypeByName(String typeName) {
        if (typeCache.containsKey(typeName)) {
            Type cached = typeCache.get(typeName);
            if (cached != null && cached.visibility != Keyword.SHARE) {
                String desc = cached.visibility == Keyword.LOCAL ? "local (file-private)" : "unit-private (default)";
                throw new ProgramError(
                    "Cannot import '" + typeName + "'.\n" +
                    "It is " + desc + " and not marked as 'share'."
                );
            }
            return cached;
        }

        for (Map.Entry<String, Type> entry : loadedTypes.entrySet()) {
            Type type = entry.getValue();
            if (type != null && type.name.equals(typeName)) {
                if (type.visibility == Keyword.SHARE) {
                    typeCache.put(typeName, type);
                    return type;
                }
            }
        }

        for (String importName : registeredImports) {
            if (importName.endsWith("." + typeName)) {
                try {
                    Type type = resolveImport(importName);
                    if (type != null && type.visibility == Keyword.SHARE) {
                        typeCache.put(typeName, type);
                        return type;
                    }
                } catch (Exception e) {
                    DebugSystem.debug("IMPORTS", "Failed to load " + importName + " while searching for " + typeName);
                }
            }
        }

        for (String unitName : wildcardClassUnits) {
            try {
                Type type = resolveImport(unitName + "." + typeName);
                if (type != null && type.visibility == Keyword.SHARE) {
                    typeCache.put(typeName, type);
                    return type;
                }
            } catch (Exception e) {
            }
        }

        return null;
    }

    public Method findMethod(String qualifiedMethodName) {
        return findMethod(qualifiedMethodName, null);
    }

    /** findType, but a missing class is null rather than an error (callers try several scopes). */
    private Type tryFindType(String name) {
        try {
            return findType(name);
        } catch (ProgramError e) {
            return null;
        }
    }

    /**
     * Resolves a qualified method. The class is looked up through this program's imports first,
     * then in the caller's own unit, so sibling classes of a library unit resolve from inside it.
     */
    public Method findMethod(String qualifiedMethodName, String callerUnit) {
        if (qualifiedMethodName == null || qualifiedMethodName.isEmpty()) {
            throw new InternalError("findMethod called with null/empty name");
        }

        DebugSystem.debug("IMPORTS", "findMethod called for: " + qualifiedMethodName);

        int lastDot = qualifiedMethodName.lastIndexOf('.');
        if (lastDot == -1) {
            Method methodBySpec = findMethodFromSpecs(qualifiedMethodName);
            if (methodBySpec != null) {
                return methodBySpec;
            }
            return null;
        }

        String methodName = qualifiedMethodName.substring(lastDot + 1);
        String calledImport = qualifiedMethodName.substring(0, lastDot);

        DebugSystem.debug("IMPORTS", "Called import part: '" + calledImport + "', method: '" + methodName + "'");

        String actualImportName = findMatchingImportCached(calledImport);

        DebugSystem.debug("IMPORTS", "Final import to resolve: '" + actualImportName + "', method: '" + methodName + "'");

        Type type = null;
        try {
            type = tryFindType(actualImportName);
            if (type == null && callerUnit != null) {
                type = tryFindType(callerUnit + "." + calledImport);
            }
            if (type != null) {
                DebugSystem.debug("IMPORTS", "Searching for method '" + methodName + "' in type: " + type.name);
                for (Method method : type.methods) {
                    DebugSystem.debug("IMPORTS", "    Checking method: " + method.methodName);
                    if (method.methodName.equals(methodName)) {
                        // ENFORCE VISIBILITY: Only share methods are importable
                        if (method.visibility == Keyword.SHARE) {
                            DebugSystem.debug("IMPORTS", "    *** FOUND METHOD: " + method.methodName + " ***");
                            return method;
                        }
                    }
                }
            }
        } catch (ProgramError ignoreTypeError) {
        }

        Method moduleMethod = findMethodInStaticModule(actualImportName, methodName);
        if (moduleMethod != null && moduleMethod.visibility == Keyword.SHARE) {
            return moduleMethod;
        }

        throw new ProgramError("Method not found: '" + qualifiedMethodName + "'\n" +
                               "Available methods in import '" + actualImportName + "': " +
                               getMethodNames(type));
    }

    private String getMethodNames(Type type) {
        if (type == null || type.methods == null || type.methods.isEmpty()) {
            return "none";
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < type.methods.size(); i++) {
            if (i > 0) {
                sb.append(", ");
            }
            sb.append(type.methods.get(i).methodName);
        }
        return sb.toString();
    }

    public Decl findField(String qualifiedFieldName) {
        if (qualifiedFieldName == null || qualifiedFieldName.isEmpty()) {
            return null;
        }

        String fullName = qualifiedFieldName;
        if (explicitFieldImports.containsKey(qualifiedFieldName)) {
            fullName = explicitFieldImports.get(qualifiedFieldName);
        }

        int lastDot = fullName.lastIndexOf('.');
        if (lastDot == -1) {
            return null;
        }

        if (lastDot <= 0 || lastDot >= fullName.length() - 1) {
            return null;
        }

        String unitName = fullName.substring(0, lastDot);
        String fieldName = fullName.substring(lastDot + 1);

        Type staticType = loadStaticModuleType(unitName);
        if (staticType != null && staticType.fields != null) {
            for (Decl field : staticType.fields) {
                if (field.kind == Decl.Kind.FIELD && fieldName.equals(field.name)) {
                    // ENFORCE VISIBILITY: Only share fields are importable
                    if (field.visibility == Keyword.SHARE) {
                        return field;
                    }
                }
            }
        }

        return null;
    }

    private Method findMethodFromSpecs(String methodName) {
        for (String spec : methodImportSpecs) {
            int open = spec.indexOf('(');
            int close = spec.lastIndexOf(')');
            if (open <= 0 || close <= open) {
                continue;
            }

            String head = spec.substring(0, open);
            int lastDot = head.lastIndexOf('.');
            if (lastDot <= 0 || lastDot >= head.length() - 1) {
                continue;
            }

            String unitName = head.substring(0, lastDot);
            String methodNameSpec = head.substring(lastDot + 1);

            if (methodNameSpec.equals(methodName)) {
                Method method = findMethodInStaticModule(unitName, methodName);
                if (method != null && method.visibility == Keyword.SHARE) {
                    return method;
                }
            }
        }

        return null;
    }

    private Method findMethodInStaticModule(String unitName, String methodName) {
        Type staticType = loadStaticModuleType(unitName);
        if (staticType == null || staticType.methods == null) {
            return null;
        }

        for (Method method : staticType.methods) {
            if (methodName.equals(method.methodName)) {
                return method;
            }
        }

        return null;
    }

    private Type loadStaticModuleType(String unitName) {
        if (unitName == null || unitName.isEmpty()) {
            return null;
        }

        Program program = loadedPrograms.get(unitName);
        if (program == null) {
            program = loadStaticModuleProgram(unitName);
            if (program != null) {
                loadedPrograms.put(unitName, program);
            }
        }

        if (program == null || program.unit == null || program.unit.types == null) {
            return null;
        }

        for (Type type : program.unit.types) {
            if ("__StaticModule__".equals(type.name)) {
                return type;
            }
        }

        return null;
    }

    private Program loadStaticModuleProgram(String unitName) {
        validateUnitName(unitName);
        String dirPath = unitName.replace('.', '/');
        List<String> pathsToTry = new ArrayList<String>();

        if (srcMainRoot != null) {
            pathsToTry.add(srcMainRoot + "/" + dirPath + ".cod");
        }

        if (currentFileDirectory != null &&
            (srcMainRoot == null || !currentFileDirectory.equals(srcMainRoot))) {
            pathsToTry.add(currentFileDirectory + "/" + dirPath + ".cod");
        }

        for (String basePath : importPaths) {
            if (basePath == null || basePath.isEmpty()) {
                continue;
            }
            if (srcMainRoot != null && basePath.equals(srcMainRoot)) {
                continue;
            }
            pathsToTry.add(basePath + "/" + dirPath + ".cod");
        }

        pathsToTry.add(dirPath + ".cod");

        for (String path : pathsToTry) {
            try {
                Program program = loadImportFromFileCached(path);
                if (program != null) {
                    if (program.unit == null || !unitName.equals(program.unit.name)) {
                        continue;
                    }
                    return program;
                }
            } catch (Exception e) {
            }
        }

        return null;
    }

    public void preloadImport(String qualifiedName, Program program) {
        if (qualifiedName == null || qualifiedName.isEmpty()) {
            throw new InternalError("preloadImport called with null/empty qualifiedName");
        }
        if (program == null) {
            throw new InternalError("preloadImport called with null program");
        }

        importedUnits.put(qualifiedName, program);
        loadedPrograms.put(qualifiedName, program);
        preloadedImports.put(qualifiedName, program);

        cacheImportName(qualifiedName);

        DebugSystem.debug("IMPORTS", "Pre-loaded import into resolver: " + qualifiedName);

        if (program.unit != null && program.unit.policies != null) {
            for (Policy policy : program.unit.policies) {
                String qualifiedPolicyName = program.unit.name + "." + policy.name;
                registerPolicy(qualifiedPolicyName, policy);
                policyToUnitMap.put(policy.name, program.unit.name);
            }
        }

        if (program.unit != null && program.unit.types != null) {
            for (Type type : program.unit.types) {
                String qualifiedTypeName = program.unit.name + "." + type.name;
                // Only cache share types
                if (type.visibility == Keyword.SHARE) {
                    typeCache.put(qualifiedTypeName, type);
                    typeCache.put(type.name, type);
                    loadedTypes.put(qualifiedTypeName, type);
                }

                if (unitManager != null) {
                    unitManager.save(program.unit.name, type, BuildState.COMPILED_ONLY);
                }
            }
        }

        if (program.unit != null && program.unit.name != null) {
            String unitName = program.unit.name;
            UnitIndex index = new UnitIndex(unitName);
            for (Type type : program.unit.types) {
                String fileName = type.name + ".cod";
                index.add(type.name, fileName);
            }
            if (!index.isEmpty()) {
                try {
                    unitManager.saveIndex(index);
                    indexCache.put(unitName, index);
                } catch (IOException e) {
                    DebugSystem.debug("IMPORTS", "Failed to save index for: " + unitName);
                }
            }
        }
    }

    public Policy findPolicy(String qualifiedPolicyName) {
        if (qualifiedPolicyName == null || qualifiedPolicyName.isEmpty()) {
            throw new InternalError("findPolicy called with null/empty name");
        }

        DebugSystem.debug("POLICY", "findPolicy called for: " + qualifiedPolicyName);

        Policy cached = importedPolicies.get(qualifiedPolicyName);
        if (cached != null) {
            DebugSystem.debug("POLICY", "Policy already loaded: " + qualifiedPolicyName);
            // ENFORCE VISIBILITY: Only share policies are importable
            if (cached.visibility != Keyword.SHARE) {
                String desc = cached.visibility == Keyword.LOCAL ? "local (file-private)" : "unit-private (default)";
                throw new ProgramError(
                    "Cannot import policy '" + qualifiedPolicyName + "'.\n" +
                    "It is " + desc + " and not marked as 'share'."
                );
            }
            return cached;
        }

        synchronized (policyLookupLock) {
            cached = importedPolicies.get(qualifiedPolicyName);
            if (cached != null) {
                DebugSystem.debug("POLICY", "Policy already loaded (post-lock): " + qualifiedPolicyName);
                if (cached.visibility != Keyword.SHARE) {
                    String desc = cached.visibility == Keyword.LOCAL ? "local (file-private)" : "unit-private (default)";
                    throw new ProgramError(
                        "Cannot import policy '" + qualifiedPolicyName + "'.\n" +
                        "It is " + desc + " and not marked as 'share'."
                    );
                }
                return cached;
            }

            int lastDot = qualifiedPolicyName.lastIndexOf('.');
            String policyName;
            String importName;

            if (lastDot == -1) {
                policyName = qualifiedPolicyName;
                importName = qualifiedPolicyName;
            } else {
                policyName = qualifiedPolicyName.substring(lastDot + 1);
                importName = qualifiedPolicyName.substring(0, lastDot);
            }

            DebugSystem.debug("POLICY", "Import part: '" + importName + "', policy: '" + policyName + "'");

            String actualImportName = findMatchingImportCached(importName);

            if (!loadedPrograms.containsKey(actualImportName)) {
                try {
                    DebugSystem.debug("POLICY", "Import not loaded, attempting to load: " + actualImportName);
                    Program program = resolveImportAsProgram(actualImportName);
                    if (program == null) {
                        throw new ProgramError("Failed to load import: " + actualImportName);
                    }
                } catch (ProgramError e) {
                    throw e;
                } catch (Exception e) {
                    throw new InternalError("Unexpected error loading import: " + actualImportName, e);
                }
            }

            Program program = loadedPrograms.get(actualImportName);
            if (program != null && program.unit != null && program.unit.policies != null) {
                for (Policy policy : program.unit.policies) {
                    if (policy.name.equals(policyName)) {
                        DebugSystem.debug("POLICY", "Found policy: " + policy.name);
                        // ENFORCE VISIBILITY: Only share policies are importable
                        if (policy.visibility != Keyword.SHARE) {
                            String desc = policy.visibility == Keyword.LOCAL ? "local (file-private)" : "unit-private (default)";
                            throw new ProgramError(
                                "Cannot import policy '" + policyName + "' from '" + actualImportName + "'.\n" +
                                "It is " + desc + " and not marked as 'share'."
                            );
                        }
                        importedPolicies.put(qualifiedPolicyName, policy);
                        policyToUnitMap.put(policyName, program.unit.name);
                        return policy;
                    }
                }
            }

            throw new ProgramError("Policy not found: '" + qualifiedPolicyName + "'\n" +
                                   "Available policies in import '" + actualImportName + "': " +
                                   getPolicyNames(program));
        }
    }

    private String getPolicyNames(Program program) {
        if (program == null || program.unit == null || program.unit.policies == null) {
            return "none";
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < program.unit.policies.size(); i++) {
            if (i > 0) {
                sb.append(", ");
            }
            sb.append(program.unit.policies.get(i).name);
        }
        return sb.toString();
    }

    public void registerPolicy(String qualifiedName, Policy policy) {
        if (qualifiedName == null || qualifiedName.isEmpty()) {
            throw new InternalError("registerPolicy called with null/empty qualifiedName");
        }
        if (policy == null) {
            throw new InternalError("registerPolicy called with null policy");
        }

        importedPolicies.put(qualifiedName, policy);
        DebugSystem.debug("POLICY", "Registered policy: " + qualifiedName);

        if (!importedPolicies.containsKey(policy.name)) {
            importedPolicies.put(policy.name, policy);
        }
    }

    public String getPolicyUnit(String policyName) {
        return policyToUnitMap.get(policyName);
    }

    public Set<String> getRegisteredPolicies() {
        return importedPolicies.keySet();
    }

    public Type resolveImport(String importName) throws Exception {
        if (importName == null || importName.isEmpty()) {
            throw new InternalError("resolveImport called with null/empty importName");
        }

        DebugSystem.debug("IMPORTS", "=== RESOLVING IMPORT PROGRESSIVELY: " + importName + " ===");

        if (loadedTypes.containsKey(importName)) {
            DebugSystem.debug("IMPORTS", "Type already loaded: " + importName);
            Type result = loadedTypes.get(importName);
            if (result != null && result.visibility != Keyword.SHARE) {
                String desc = result.visibility == Keyword.LOCAL ? "local (file-private)" : "unit-private (default)";
                throw new ProgramError(
                    "Cannot import '" + importName + "'.\n" +
                    "It is " + desc + " and not marked as 'share'."
                );
            }
            return result;
        }

        int lastDot = importName.lastIndexOf('.');
        if (lastDot <= 0 || lastDot >= importName.length() - 1) {
            throw new ProgramError("Invalid import format: '" + importName + "'");
        }

        String unitName = importName.substring(0, lastDot);
        String className = importName.substring(lastDot + 1);

        DebugSystem.debug("IMPORTS", "Unit: " + unitName + ", Class: " + className);

        if (unitManager != null) {
            Type cachedType = unitManager.load(unitName, className, BuildState.COMPILED_ONLY);
            if (cachedType != null && cachedType.visibility == Keyword.SHARE) {
                bytecodeCacheHits++;
                DebugSystem.debug("IMPORTS", "Bytecode cache hit for: " + importName);
                loadedTypes.put(importName, cachedType);
                loadedTypes.put(className, cachedType);
                return cachedType;
            }
            bytecodeCacheMisses++;
            DebugSystem.debug("IMPORTS", "Bytecode cache miss for: " + importName);
        }

        UnitIndex index = loadUnitIndex(unitName);
        String fileName = null;

        if (index != null && !index.isEmpty()) {
            fileName = index.getFile(className);
            DebugSystem.debug("IMPORTS", "UnitIndex suggests file: " + fileName);
            indexCacheHits++;
        } else {
            indexCacheMisses++;
        }

        if (fileName == null) {
            String unitPath = getUnitPath(unitName);
            if (unitPath != null) {
                File dir = new File(unitPath);
                if (dir.exists() && dir.isDirectory()) {
                    File[] files = dir.listFiles(new FilenameFilter() {
                        public boolean accept(File d, String name) {
                            return name.endsWith(".cod");
                        }
                    });

                    if (files != null) {
                        for (File file : files) {
                            String baseName = file.getName().replace(".cod", "");
                            if (baseName.equals(className)) {
                                fileName = file.getName();
                                break;
                            }
                        }

                        if (fileName == null) {
                            for (File file : files) {
                                List<String> classesInFile = extractClassNamesFast(file);
                                if (classesInFile.contains(className)) {
                                    fileName = file.getName();
                                    if (index == null) {
                                        index = new UnitIndex(unitName);
                                    }
                                    for (String cls : classesInFile) {
                                        index.add(cls, fileName);
                                    }
                                    if (unitManager != null) {
                                        try {
                                            unitManager.saveIndex(index);
                                        } catch (IOException e) {
                                            DebugSystem.debug("IMPORTS", "Failed to save index: " + e.getMessage());
                                        }
                                    }
                                    indexCache.put(unitName, index);
                                    break;
                                }
                            }
                        }
                    }
                }
            }
        }

        if (fileName == null) {
            throw new ProgramError("Class '" + className + "' not found in unit '" + unitName + "'");
        }

        String filePath = getUnitPath(unitName) + "/" + fileName;
        Program program = loadImportFromFileCached(filePath);

        if (program != null && program.unit != null) {
            for (Type type : program.unit.types) {
                String qualifiedName = program.unit.name + "." + type.name;
                // Only cache share types
                if (type.visibility == Keyword.SHARE) {
                    loadedTypes.put(qualifiedName, type);
                    loadedTypes.put(type.name, type);
                }

                if (unitManager != null) {
                    unitManager.save(program.unit.name, type, BuildState.COMPILED_ONLY);
                }
            }
        }

        Type result = loadedTypes.get(importName);
        if (result == null) {
            throw new ProgramError("Type not found after parsing: " + importName);
        }

        // ENFORCE VISIBILITY: Only share types are importable
        if (result.visibility != Keyword.SHARE) {
            String desc = result.visibility == Keyword.LOCAL ? "local (file-private)" : "unit-private (default)";
            throw new ProgramError(
                "Cannot import '" + importName + "'.\n" +
                "It is " + desc + " and not marked as 'share'."
            );
        }

        return result;
    }

    private UnitIndex loadUnitIndex(String unitName) {
        if (indexCache.containsKey(unitName)) {
            return indexCache.get(unitName);
        }

        if (unitManager != null) {
            UnitIndex index = unitManager.loadIndex();
            if (index != null && unitName.equals(index.getUnit())) {
                indexCache.put(unitName, index);
                return index;
            }
        }

        return null;
    }

    public Program resolveImportAsProgram(String importName) throws Exception {
        if (importName == null || importName.isEmpty()) {
            throw new InternalError("resolveImportAsProgram called with null/empty importName");
        }

        if (loadedPrograms.containsKey(importName)) {
            return loadedPrograms.get(importName);
        }

        if (preloadedImports.containsKey(importName)) {
            Program program = preloadedImports.get(importName);
            if (program != null) {
                loadedPrograms.put(importName, program);
                importedUnits.put(importName, program);
                cacheImportName(importName);
                registerPolicies(program, importName);
                return program;
            }
        }

        Type type = resolveImport(importName);
        if (type != null) {
            Program program = Factory.createProgram();
            program.unit = Factory.createUnit("default", null);
            program.unit.types.add(type);
            loadedPrograms.put(importName, program);
            return program;
        }

        return null;
    }

    private void registerPolicies(Program program, String importName) {
        if (program == null || program.unit == null) {
            throw new InternalError("registerPolicies called with null program/unit");
        }

        if (program.unit.policies != null) {
            for (Policy policy : program.unit.policies) {
                String qualifiedName = program.unit.name + "." + policy.name;
                // Only register share policies
                if (policy.visibility == Keyword.SHARE) {
                    registerPolicy(qualifiedName, policy);
                    policyToUnitMap.put(policy.name, program.unit.name);
                    DebugSystem.debug("IMPORTS", "Registered policy from import: " + qualifiedName);
                }
            }
        }
    }

    private List<String> extractClassNamesFast(File file) {
        List<String> classNames = new ArrayList<String>();
        try {
            String content = readFileToString(file);
            MainLexer lexer = new MainLexer(content);
            List<Token> tokens = lexer.tokenize();

            for (int i = 0; i < tokens.size(); i++) {
                Token t = tokens.get(i);
                if (t.isKeyword(SHARE) || t.isKeyword(LOCAL)) {
                    i++;
                    while (i < tokens.size() && tokens.get(i).type == TokenType.WS) {
                        i++;
                    }
                    if (i < tokens.size() && tokens.get(i).type == TokenType.ID) {
                        String possibleClass = tokens.get(i).getText();
                        if (!possibleClass.isEmpty() && Character.isUpperCase(possibleClass.charAt(0))) {
                            int j = i + 1;
                            while (j < tokens.size() && tokens.get(j).type == TokenType.WS) {
                                j++;
                            }
                            if (j < tokens.size() && tokens.get(j).isSymbol(LBRACE)) {
                                classNames.add(possibleClass);
                            }
                        }
                    }
                }
            }
        } catch (Exception e) {
            String fileName = file.getName();
            if (fileName.endsWith(".cod")) {
                classNames.add(fileName.substring(0, fileName.length() - 4));
            }
        }
        return classNames;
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

    public Map<String, Program> getLoadedPrograms() {
        return loadedPrograms;
    }

    public Map<String, Type> getLoadedTypes() {
        return loadedTypes;
    }

    public Set<String> getLoadedImports() {
        return importedUnits.keySet();
    }

    public Set<String> getRegisteredImports() {
        return new HashSet<String>(registeredImports);
    }

    public UnitManager getUnitManager() {
        return unitManager;
    }

    public Map<String, Object> getCacheStats() {
        Map<String, Object> stats = new HashMap<String, Object>();
        stats.put("importNameCache", importNameCache.size());
        stats.put("typeCache", typeCache.size());
        stats.put("indexCache", indexCache.size());
        stats.put("fileCache", fileCache.size());
        stats.put("fileMetadataCache", fileMetadataCache.size());
        stats.put("loadedTypes", loadedTypes.size());
        stats.put("moduleCache", moduleCache.size());
        stats.put("moduleTimestamps", moduleTimestamps.size());
        stats.put("fileCacheHits", fileCacheHits);
        stats.put("fileCacheMisses", fileCacheMisses);
        stats.put("metadataCacheHits", metadataCacheHits);
        stats.put("metadataCacheMisses", metadataCacheMisses);
        stats.put("indexCacheHits", indexCacheHits);
        stats.put("indexCacheMisses", indexCacheMisses);
        stats.put("bytecodeCacheHits", bytecodeCacheHits);
        stats.put("bytecodeCacheMisses", bytecodeCacheMisses);
        if (unitManager != null) {
            stats.put("unitManagerStats", unitManager.getCacheStats());
        }

        int totalHits = fileCacheHits + metadataCacheHits + indexCacheHits + bytecodeCacheHits;
        int totalMisses = fileCacheMisses + metadataCacheMisses + indexCacheMisses + bytecodeCacheMisses;
        int total = totalHits + totalMisses;
        double hitRate = total == 0 ? 0.0 : (double) totalHits / total * 100;
        stats.put("cacheHitRate", String.format("%.1f%%", hitRate));

        return stats;
    }

    public void debugImportStatus() {
        DebugSystem.debug("IMPORTS", "=== IMPORT RESOLVER STATUS ===");
        DebugSystem.debug("IMPORTS", "Import paths: " + importPaths);
        DebugSystem.debug("IMPORTS", "Loaded imports: " + importedUnits.keySet());
        DebugSystem.debug("IMPORTS", "Loaded types: " + loadedTypes.keySet());
        DebugSystem.debug("IMPORTS", "Registered imports (lazy): " + registeredImports);
        DebugSystem.debug("IMPORTS", "Registered policies: " + getRegisteredPolicies());
        DebugSystem.debug("IMPORTS", "Import name cache size: " + importNameCache.size());
        DebugSystem.debug("IMPORTS", "Type cache size: " + typeCache.size());
        DebugSystem.debug("IMPORTS", "UnitIndex cache size: " + indexCache.size());
        DebugSystem.debug("IMPORTS", "File cache size: " + fileCache.size());
        DebugSystem.debug("IMPORTS", "File metadata cache size: " + fileMetadataCache.size());
        DebugSystem.debug("IMPORTS", "Module cache size: " + moduleCache.size());
        if (unitManager != null) {
            DebugSystem.debug("IMPORTS", "UnitManager stats: " + unitManager.getCacheStats());
        }

        Map<String, Object> stats = getCacheStats();
        DebugSystem.debug("IMPORTS", "File cache hits: " + stats.get("fileCacheHits"));
        DebugSystem.debug("IMPORTS", "File cache misses: " + stats.get("fileCacheMisses"));
        DebugSystem.debug("IMPORTS", "Metadata cache hits: " + stats.get("metadataCacheHits"));
        DebugSystem.debug("IMPORTS", "Metadata cache misses: " + stats.get("metadataCacheMisses"));
        DebugSystem.debug("IMPORTS", "UnitIndex cache hits: " + stats.get("indexCacheHits"));
        DebugSystem.debug("IMPORTS", "UnitIndex cache misses: " + stats.get("indexCacheMisses"));
        DebugSystem.debug("IMPORTS", "Bytecode cache hits: " + stats.get("bytecodeCacheHits"));
        DebugSystem.debug("IMPORTS", "Bytecode cache misses: " + stats.get("bytecodeCacheMisses"));
        DebugSystem.debug("IMPORTS", "Cache hit rate: " + stats.get("cacheHitRate"));
        DebugSystem.debug("IMPORTS", "Loaded types: " + stats.get("loadedTypes"));

        for (Map.Entry<String, Type> entry : loadedTypes.entrySet()) {
            String typeName = entry.getKey();
            Type type = entry.getValue();
            DebugSystem.debug("IMPORTS", "Type: " + typeName);
            if (type != null && type.methods != null) {
                DebugSystem.debug("IMPORTS", "  Methods: " + type.methods.size());
                for (Method method : type.methods) {
                    DebugSystem.debug("IMPORTS", "    Method: " + method.methodName);
                }
            }
        }

        for (Map.Entry<String, Program> entry : importedUnits.entrySet()) {
            String unitName = entry.getKey();
            Program program = entry.getValue();
            DebugSystem.debug("IMPORTS", "Unit: " + unitName);
            if (program != null && program.unit != null) {
                if (program.unit.policies != null && !program.unit.policies.isEmpty()) {
                    DebugSystem.debug("IMPORTS", "  Policies:");
                    for (Policy policy : program.unit.policies) {
                        DebugSystem.debug("IMPORTS", "    " + policy.name +
                                        (policy.composedPolicies != null && !policy.composedPolicies.isEmpty() ?
                                         " with " + policy.composedPolicies : ""));
                    }
                }
                if (program.unit.types != null) {
                    for (Type type : program.unit.types) {
                        DebugSystem.debug("IMPORTS", "  Type: " + type.name);
                        for (Method method : type.methods) {
                            DebugSystem.debug("IMPORTS", "    Method: " + method.methodName +
                                            " (params: " + method.parameters.size() + ")");
                        }
                    }
                }
            }
        }
        DebugSystem.debug("IMPORTS", "=== END IMPORT STATUS ===");
    }
}