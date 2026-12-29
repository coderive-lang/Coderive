// Runner.java - Updated with VMEntry
package cod;

import cod.source.Token;

import cod.compiler.ast.node.*;
import cod.debug.DebugSystem;
import cod.vm.VMEntry;
import cod.build.ImportResolver;
import cod.umgr.UnitManager;
import cod.umgr.BuildState;
import cod.bytecode.Artifact;

import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.PrintStream;
import java.util.List;
import java.util.Map;

import cod.compiler.lexer.*;
import cod.compiler.parser.MainParser;
import cod.compiler.semantic.Linter;

public abstract class Runner {

    public static class RunnerConfig {
        public String inputFilename;
        public String outputFilename;
        public DebugSystem.Level debugLevel = DebugSystem.Level.INFO;
        public boolean enableLinting = false;
        
        public RunnerConfig(String inputFilename) {
            this.inputFilename = inputFilename;
        }
        
        public RunnerConfig withOutputFilename(String outputFilename) {
            this.outputFilename = outputFilename;
            return this;
        }
        
        public RunnerConfig withDebugLevel(DebugSystem.Level debugLevel) {
            this.debugLevel = debugLevel;
            return this;
        }
        
        public RunnerConfig withLinting(boolean enable) {
            this.enableLinting = enable;
            return this;
        }
    }

    public interface Configuration {
        void configure(RunnerConfig config);
    }

    protected static final String LOG_TAG = "RUNNER";

    public static void out(String s) {
        System.out.println(s);
    }

    public static void outE(String err) {
        if (DebugSystem.getLevel() != DebugSystem.Level.OFF && 
            DebugSystem.getLevel().getLevel() < DebugSystem.Level.INFO.getLevel()) {
            System.err.println(err);
        }
    }

    public static void out() {
        System.out.println();
    }

    public static void outE() {
        if (DebugSystem.getLevel() != DebugSystem.Level.OFF && 
            DebugSystem.getLevel().getLevel() < DebugSystem.Level.INFO.getLevel()) {
            System.err.println();
        }
    }

    public Program parse(String filename, VMEntry vmEntry) throws Exception {
        DebugSystem.debug(LOG_TAG, "Loading source file: " + filename);
        
        String sourceCode = new String(
            Files.readAllBytes(Paths.get(filename)), 
            StandardCharsets.UTF_8
        );
        
        DebugSystem.debug(LOG_TAG, "Source length: " + sourceCode.length() + " chars");
        
        DebugSystem.startTimer(DebugSystem.Level.INFO, "lexer");
        
        MainLexer lexer = new MainLexer(sourceCode);
        List<Token> tokens = lexer.tokenize();
        
        DebugSystem.stopTimer("lexer");
        
        DebugSystem.debug(LOG_TAG, "Tokenizing...");
        DebugSystem.debug(LOG_TAG, "Generated " + tokens.size() + " tokens");
        DebugSystem.debug(LOG_TAG, "Parsing...");
        
        DebugSystem.startTimer(DebugSystem.Level.INFO, "parser");
        
        MainParser parser = new MainParser(tokens, vmEntry);
        Program ast = parser.parseProgram();
        
        DebugSystem.stopTimer("parser");
        
        DebugSystem.debug(LOG_TAG, "Parsing completed successfully");
        
        return ast;
    }

    // ---------------------------------------------------------------------
    // Warm-up
    // ---------------------------------------------------------------------

    /** Default number of warm-up rounds; override with -Dcoderive.warmup.rounds or --warmup=N. */
    protected static final int DEFAULT_WARMUP_ROUNDS = 3;

    /** Small built-in program: loops, arithmetic, method calls, strings. Touches the hot paths. */
    private static final String WARMUP_SOURCE =
        "unit warmup\n\n"
      + "share class Warmup {\n"
      + "    share fib(n: int) :: value: int {\n"
      + "        if n == 0 { ~> (value: 0) }\n"
      + "        let a: int = 0\n"
      + "        let b: int = 1\n"
      + "        for i of 1 to n {\n"
      + "            let next = a + b\n"
      + "            a = b\n"
      + "            b = next\n"
      + "        }\n"
      + "        ~> (value: a)\n"
      + "    }\n\n"
      + "    share sumSquares(limit: int) :: value: int {\n"
      + "        let total: int = 0\n"
      + "        for i of 1 to limit {\n"
      + "            total = total + (i * i)\n"
      + "        }\n"
      + "        ~> (value: total)\n"
      + "    }\n\n"
      + "    share main() {\n"
      + "        let f = fib(40)\n"
      + "        let s = sumSquares(500)\n"
      + "        out(\"warmup \" + f + \" \" + s)\n"
      + "    }\n"
      + "}\n";

    /** Rounds from --warmup=N / --no-warmup in args, else the config value, else the default. */
    protected int resolveWarmupRounds(String[] args) {
        int rounds = DEFAULT_WARMUP_ROUNDS;
        String fromConfig = cod.config.CoderiveConfig.get("warmup.rounds");
        if (fromConfig != null) {
            try { rounds = Integer.parseInt(fromConfig.trim()); } catch (NumberFormatException ignored) { }
        }
        if (args != null) {
            for (int i = 0; i < args.length; i++) {
                String a = args[i];
                if ("--no-warmup".equals(a)) {
                    return 0;
                }
                if (a != null && a.startsWith("--warmup=")) {
                    try { rounds = Integer.parseInt(a.substring("--warmup=".length()).trim()); }
                    catch (NumberFormatException ignored) { }
                }
            }
        }
        return rounds < 0 ? 0 : rounds;
    }

    /**
     * Runs a small built-in program through lexer, parser, linter and both the AST and the
     * compiled interpreter, {@code rounds} times, so class loading and JIT compilation are
     * done before the real .cod file runs and its timings are not skewed.
     *
     * Output, errors and logs are discarded, stdin is empty, and a temp file is used, so the
     * user's own .cod file is never run twice and no side effects reach the project folder.
     * A failing warm-up never fails the test: it is only logged at debug level.
     */
    protected void warmUp(int rounds) {
        if (rounds <= 0) return;

        PrintStream oldOut = System.out;
        PrintStream oldErr = System.err;
        InputStream oldIn = System.in;
        DebugSystem.Level oldLevel = DebugSystem.getLevel();
        File dir = null;
        File file = null;
        long start = System.nanoTime();
        int completed = 0;

        PrintStream sink = new PrintStream(new OutputStream() {
            @Override public void write(int b) { }
            @Override public void write(byte[] b, int off, int len) { }
        });

        try {
            // A private temp project folder: the compiled cache is written here, not into the project.
            dir = Files.createTempDirectory("coderive_warmup_").toFile();
            file = new File(dir, "Warmup.cod");
            Files.write(file.toPath(), WARMUP_SOURCE.getBytes(StandardCharsets.UTF_8));
            String path = file.getAbsolutePath();

            System.setOut(sink);
            System.setErr(sink);
            System.setIn(new ByteArrayInputStream(new byte[0]));
            DebugSystem.setLevel(DebugSystem.Level.OFF);

            for (int round = 0; round < rounds; round++) {
                // AST interpreter
                try {
                    VMEntry entry = new VMEntry(VMEntry.AST);
                    entry.setFilePath(path);
                    Program ast = parse(path, entry);
                    if (ast != null) {
                        new Linter().lint(ast);
                        entry.setCurrentProgram(ast);
                        entry.run(ast);
                        completed++;
                    }
                } catch (Throwable t) {
                    // Ignore: warm-up is best effort.
                }

                // Compiled bytecode VM
                try {
                    VMEntry entry = new VMEntry(VMEntry.COMPILED);
                    entry.setFilePath(path);
                    Program ast = parse(path, entry);
                    if (ast != null && ast.unit != null) {
                        new Linter().lint(ast);
                        entry.setCurrentProgram(ast);
                        Type mainType = findMainType(ast);
                        if (mainType != null) {
                            UnitManager manager = new UnitManager(dir.getAbsolutePath());
                            compileToBytecode(ast, manager, false);
                            Artifact artifact = manager.loadArtifact(ast.unit.name, mainType.name);
                            if (artifact != null) {
                                entry.run(ast, artifact);
                                completed++;
                            }
                        }
                    }
                } catch (Throwable t) {
                    // Ignore: warm-up is best effort.
                }
            }
        } catch (Throwable t) {
            // Could not even set up (e.g. no temp dir): skip warm-up.
        } finally {
            System.setOut(oldOut);
            System.setErr(oldErr);
            System.setIn(oldIn);
            DebugSystem.setLevel(oldLevel);
            sink.close();
            deleteRecursively(dir);
        }

        double ms = (System.nanoTime() - start) / 1000000.0;
        DebugSystem.info(LOG_TAG, String.format("Warm-up: %d run(s) over %d round(s) in %.1f ms",
            completed, rounds, ms));
    }

    private static void deleteRecursively(File f) {
        if (f == null) return;
        File[] children = f.listFiles();
        if (children != null) {
            for (int i = 0; i < children.length; i++) deleteRecursively(children[i]);
        }
        f.delete();
    }

    protected void configureDebugSystem(DebugSystem.Level level) {
        DebugSystem.setLevel(level);
        DebugSystem.setShowTimestamp(!DebugSystem.isBenchmarkMode());
        if (!DebugSystem.isBenchmarkMode()) {
            DebugSystem.info(LOG_TAG, "DebugSystem configured to level: " + level);
        }
    }

    protected String extractFilenameFromArgs(String[] args, String defaultFilename) {
        for (String arg : args) {
            if (!arg.startsWith("--") && !arg.equals("-o")) {
                DebugSystem.debug(LOG_TAG, "Extracted filename from args: " + arg);
                return arg;
            }
        }
        DebugSystem.debug(LOG_TAG, "Using default filename: " + defaultFilename);
        return defaultFilename;
    }

    protected RunnerConfig processArgs(String[] args, String defaultInputFilename, Configuration configCallback) {
        DebugSystem.debug(LOG_TAG, "Processing command line args, count: " + args.length);
        RunnerConfig config = new RunnerConfig(defaultInputFilename);
        
        for (int i = 0; i < args.length; i++) {
            String arg = args[i];
            if ("--debug".equals(arg)) {
                config.debugLevel = DebugSystem.Level.DEBUG;
                DebugSystem.debug(LOG_TAG, "Set debug level to DEBUG");
            } else if ("--trace".equals(arg)) {
                config.debugLevel = DebugSystem.Level.TRACE;
                DebugSystem.trace(LOG_TAG, "Set debug level to TRACE");
            } else if ("--lint".equals(arg)) {
                config.enableLinting = true;
                DebugSystem.debug(LOG_TAG, "Linting enabled");
            } else if ("-o".equals(arg)) {
                if (i + 1 < args.length) {
                    config.outputFilename = args[i + 1];
                    i++;
                    DebugSystem.debug(LOG_TAG, "Set output filename: " + config.outputFilename);
                } else {
                    outE("Error: -o option requires an output filename.");
                    DebugSystem.error(LOG_TAG, "-o option missing filename");
                }
            }
        }
        
        if (config.inputFilename == null) {
            config.inputFilename = extractFilenameFromArgs(args, defaultInputFilename);
        }
        
        if (configCallback != null) {
            configCallback.configure(config);
        }
        
        DebugSystem.debug(LOG_TAG, "Config: input=" + config.inputFilename + 
            ", output=" + config.outputFilename + ", level=" + config.debugLevel +
            ", linting=" + config.enableLinting);
        
        return config;
    }

    protected RunnerConfig processArgs(String[] args, String defaultInputFilename) {
        return processArgs(args, defaultInputFilename, null);
    }

    protected String generateFallbackName(String filePath) {
        if (filePath == null || filePath.isEmpty()) {
            return "Script_Unknown";
        }
        return "Script_" + Integer.toHexString(filePath.hashCode());
    }

    protected String sanitizeIdentifier(String name, String filePath) {
        if (name == null || name.trim().isEmpty()) {
            return generateFallbackName(filePath);
        }
        
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);
            if (i == 0) {
                if (Character.isLetter(c) || c == '_') {
                    sb.append(c);
                } else {
                    sb.append('_');
                    if (Character.isLetterOrDigit(c)) sb.append(c);
                }
            } else {
                if (Character.isLetterOrDigit(c) || c == '_') {
                    sb.append(c);
                } else {
                    sb.append('_');
                }
            }
        }
        
        String result = sb.toString();
        
        if (result.isEmpty() || result.replace("_", "").isEmpty()) {
            return generateFallbackName(filePath);
        }
        
        return result;
    }

    protected String unitToPath(String unitName) {
        if (unitName == null) return "";
        return unitName.replace('.', '/');
    }

    /**
     * Try to load and execute a cached compiled artifact using VMEntry.
     */
    protected boolean tryCacheHit(String filePath, UnitManager unitManager, 
                                   VMEntry vmEntry, String unitName, String className) {
        DebugSystem.info(LOG_TAG, "=== tryCacheHit START ===");
        DebugSystem.info(LOG_TAG, "filePath: " + filePath);
        DebugSystem.info(LOG_TAG, "unitManager: " + (unitManager != null ? "present" : "null"));
        DebugSystem.info(LOG_TAG, "unitName: " + unitName);
        DebugSystem.info(LOG_TAG, "className: " + className);
        
        if (unitManager == null || filePath == null || unitName == null || className == null) {
            DebugSystem.warn(LOG_TAG, "tryCacheHit failed: missing required parameters");
            return false;
        }
        
        DebugSystem.info(LOG_TAG, "Cache lookup: unit='" + unitName + "', class='" + className + "'");
        
        Artifact artifact = unitManager.loadArtifact(unitName, className);
        DebugSystem.info(LOG_TAG, "artifact: " + (artifact != null ? "present" : "null"));
        
        if (artifact == null) {
            DebugSystem.debug(LOG_TAG, "No cached compiled artifact found for " + unitName + "." + className);
            return false;
        }
        
        DebugSystem.info(LOG_TAG, "Artifact details - functions: " + 
            (artifact.functions != null ? artifact.functions.size() : 0));
        
        DebugSystem.info(LOG_TAG, "CACHE HIT - Executing from bytecode!");
        
        // Execute purely from bytecode, AST (program) is not needed!
        vmEntry.run(null, artifact);
        
        DebugSystem.info(LOG_TAG, "=== tryCacheHit END ===");
        return true;
    }


    protected String extractUnitNameFromPath(String filePath) {
        if (filePath == null) return null;
        
        String normalized = filePath.replace('\\', '/');
        int srcMainIndex = normalized.indexOf("/src/main/");
        if (srcMainIndex == -1) {
            srcMainIndex = normalized.indexOf("/src/test/");
        }
        if (srcMainIndex == -1) {
            return null;
        }
        
        int start = srcMainIndex + 10;
        int lastSlash = normalized.lastIndexOf('/');
        
        if (lastSlash <= start) {
            return null;
        }
        
        String unitPath = normalized.substring(start, lastSlash);
        return unitPath.replace('/', '.');
    }

    public abstract void run(String[] args) throws Exception;

    protected UnitManager initializeUnitManager(VMEntry vmEntry) {
        DebugSystem.info(LOG_TAG, "=== initializeUnitManager START ===");
        
        ImportResolver resolver = vmEntry.getImportResolver();
        String srcMainRoot = resolver.getSrcMainRoot();
        DebugSystem.info(LOG_TAG, "srcMainRoot: " + srcMainRoot);
        
        if (srcMainRoot == null) {
            DebugSystem.debug(LOG_TAG, "No src/main root found");
            return null;
        }
        
        String projectRoot = getProjectRootFromSrcMain(srcMainRoot);
        DebugSystem.info(LOG_TAG, "projectRoot: " + projectRoot);
        
        if (projectRoot == null) {
            DebugSystem.debug(LOG_TAG, "No project root found");
            return null;
        }
        
        UnitManager manager = new UnitManager(projectRoot);
        DebugSystem.debug(LOG_TAG, "UnitManager initialized with root: " + projectRoot);
        DebugSystem.info(LOG_TAG, "=== initializeUnitManager END ===");
        return manager;
    }

    protected String getProjectRootFromSrcMain(String srcMainRoot) {
        if (srcMainRoot == null) return null;
        File srcMain = new File(srcMainRoot);
        File src = srcMain.getParentFile();
        if (src == null) return null;
        File projectRoot = src.getParentFile();
        return projectRoot != null ? projectRoot.getAbsolutePath() : null;
    }

    /**
     * Update the UnitIndex for the parsed program.
     * Now uses the pure (non-saving) UnitManager.loadIndex(), and saves the
     * index exactly ONCE at the end — no more per-class saveIndex cascade
     * that triggered a full container rewrite for every class.
     */
    protected void generateUnitIndexes(Program ast, VMEntry vmEntry) {
        if (ast == null || ast.unit == null) {
            DebugSystem.debug("INDEX", "No program or artifact, skipping index generation");
            return;
        }
        
        DebugSystem.debug("INDEX", "=== Progressive index generation ===");
        
        ImportResolver resolver = vmEntry.getImportResolver();
        String srcMainRoot = resolver.getSrcMainRoot();
        
        if (srcMainRoot == null) {
            DebugSystem.debug("INDEX", "No src/main root found, skipping index generation");
            return;
        }
        
        String projectRoot = getProjectRootFromSrcMain(srcMainRoot);
        if (projectRoot == null) {
            DebugSystem.debug("INDEX", "No project root found, skipping index generation");
            return;
        }
        
        UnitManager manager = new UnitManager(projectRoot);
        String unitName = ast.unit.name;
        
        if (unitName != null && !unitName.equals("default")) {
            // Pure load — no more accidental saveIndex side effects inside loadIndex().
            cod.umgr.index.UnitIndex index = manager.loadIndex();
            if (index == null || !unitName.equals(index.getUnit())) {
                index = new cod.umgr.index.UnitIndex(unitName);
            }
            
            String currentFileName = getCurrentFileName(vmEntry);
            if (currentFileName != null) {
                for (Type type : ast.unit.types) {
                    String sourceHash = null;
                    File sourceFile = new File(vmEntry.getCurrentFilePath());
                    if (sourceFile.exists()) {
                        try {
                            sourceHash = cod.umgr.SourceHash.compute(sourceFile);
                        } catch (Exception e) {
                            // Hash is optional; a null hash is acceptable.
                        }
                    }
                    // Hash is now actually persisted by UnitIndex.add(...).
                    index.add(type.name, currentFileName, sourceHash);
                }
                index.markParsed(currentFileName);
                
                // Save ONCE after all classes from this file are indexed.
                try {
                    manager.saveIndex(index);
                    DebugSystem.debug("INDEX", "Updated index for unit: " + unitName + 
                                     " with " + index.size() + " classes from " + currentFileName);
                } catch (Exception e) {
                    DebugSystem.debug("INDEX", "Failed to save index: " + e.getMessage());
                }
            }
        }
        
        DebugSystem.debug("INDEX", "=== UnitIndex generation complete (progressive) ===");
    }

    protected String getCurrentFileName(VMEntry vmEntry) {
        String filePath = vmEntry.getCurrentFilePath();
        if (filePath != null) {
            return new File(filePath).getName();
        }
        return null;
    }

    protected void clearUnitIndexCaches(VMEntry vmEntry) {
        if (vmEntry != null && vmEntry.getImportResolver() != null) {
            vmEntry.getImportResolver().clearCache();
            DebugSystem.debug("INDEX", "Cleared import resolver caches");
        }
    }

    protected Type findMainType(Program ast) {
        if (ast == null || ast.unit == null || ast.unit.types == null) return null;
        for (Type type : ast.unit.types) {
            if (type == null || type.methods == null) continue;
            for (Method method : type.methods) {
                if (method != null && "main".equals(method.methodName)
                    && (method.parameters == null || method.parameters.isEmpty())) {
                    DebugSystem.info(LOG_TAG, "Found main type: " + type.name + " with main method");
                    return type;
                }
            }
        }
        Type fallback = !ast.unit.types.isEmpty() ? ast.unit.types.get(0) : null;
        DebugSystem.info(LOG_TAG, "No explicit main method found, using fallback type: " + 
            (fallback != null ? fallback.name : "null"));
        return fallback;
    }

    /**
     * Compile the whole unit's types to bytecode.
     * Now batches every (Type, Artifact) pair and calls UnitManager.saveAll()
     * ONCE — this turns a container rewrite loop from O(N²) into O(N).
     *
     * Debug message reflects the ACTUAL on-disk layout: a single ZIP container
     * (project.codc) with entries inside it (unitPath/Class.codb).
     */
    protected void compileToBytecode(Program ast, UnitManager unitManager, boolean releaseMode) {
        if (ast == null || ast.unit == null || unitManager == null) {
            return;
        }
        
        String unitName = ast.unit.name;
        if (unitName == null || unitName.equals("default")) {
            return;
        }
        
        int compiled = 0;
        cod.compiler.Compiler compiler = new cod.compiler.Compiler(releaseMode);
        
        Map<Type, Artifact> batch = new java.util.LinkedHashMap<Type, Artifact>();
        
        for (Type type : ast.unit.types) {
            try {
                compiler.setKnownTypes(ast.unit.types);
                Artifact artifact = compiler.compile(unitName, type);
                if (artifact != null) {
                    batch.put(type, artifact);
                    compiled++;
                    String unitPath = unitToPath(unitName);
                    DebugSystem.debug(LOG_TAG, "Compiled bytecode: " + type.name + 
                        " → " + BuildState.CONTAINER_COMPILED + "::" +
                        unitPath + "/" + type.name + BuildState.EXT_COMPILED);
                }
            } catch (Exception e) {
                DebugSystem.warn(LOG_TAG, "Failed to compile " + type.name + ": " + e.getMessage());
            }
        }
        
        if (!batch.isEmpty()) {
            unitManager.saveAll(unitName, batch, BuildState.COMPILED_ONLY);
        }
        
        if (compiled > 0) {
            DebugSystem.info(LOG_TAG, "Compiled " + compiled + " class(es) to bytecode");
            if (releaseMode) {
                DebugSystem.info(LOG_TAG, "Release mode: Packer enabled for smaller artifacts");
            }
        }
    }
}