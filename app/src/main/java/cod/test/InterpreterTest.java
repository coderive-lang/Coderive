// InterpreterTest.java - Updated with VMEntry
package cod.test;

import cod.compiler.ast.node.*;
import cod.debug.DebugSystem;
import cod.vm.VMEntry;
import cod.compiler.semantic.Linter;
import cod.umgr.UnitManager;
import cod.umgr.index.UnitIndex;
import cod.bytecode.Artifact;
import cod.Runner;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;

public class InterpreterTest extends Runner {

    private static final boolean ENABLE_COMPILED_MODE = false;
    
    private final String TEST_FILE = "lazyloop/LazyLoop";
    // Working directory of this test: .../Programming-Language/Coderive/demo
    private final String demoRoot = cod.config.CoderiveConfig.require("demo.root");
    private final String definedFilePath =
        "src/main/test/" + TEST_FILE + ".cod";
    private final String consoleRelativePath =
        "src/main/test/" + TEST_FILE + ".cod";
    private final String NAME = "TEST";
    private final DebugSystem.Level level = DebugSystem.Level.INFO;

    private final VMEntry vmEntry;
    private UnitManager unitManager;
    private boolean releaseMode = false;

    public InterpreterTest() {
        this.vmEntry = new VMEntry(VMEntry.COMPILED);
        DebugSystem.info(NAME + LOG_TAG, "InterpreterTest constructor: Created new VMEntry instance");
    }

    @Override
    public void run(String[] args) throws Exception {
        BufferedReader reader = null;
        try {
            reader = new BufferedReader(new InputStreamReader(System.in));
            
            for (String arg : args) {
                if ("--release".equals(arg) || "-r".equals(arg)) {
                    releaseMode = true;
                    DebugSystem.info(NAME + LOG_TAG, "Release mode enabled - Packer will compress artifacts");
                    break;
                }
                if ("--ast".equals(arg)) {
                    vmEntry.setExecutionMode(VMEntry.AST);
                    DebugSystem.info(NAME + LOG_TAG, "Switched to AST interpreter mode");
                    break;
                }
                if ("--compiled".equals(arg)) {
                    vmEntry.setExecutionMode(VMEntry.COMPILED);
                    DebugSystem.info(NAME + LOG_TAG, "Switched to compiled bytecode mode");
                    break;
                }
            }
            
            String inputFilename = getInputFilename(args, reader);
            validateSourceFilePath(inputFilename);
            
            RunnerConfig config = processArgs(args, inputFilename, new Configuration() {
                @Override
                public void configure(RunnerConfig config) {
                    config.withDebugLevel(level);
                    config.withLinting(true);
                }
            });
            configureDebugSystem(config.debugLevel);
            
            // Warm up the lexer, parser, linter and interpreters before the real run.
            warmUp(resolveWarmupRounds(args));
            
            DebugSystem.info(NAME + LOG_TAG, "Starting execution...\nInput file: " + config.inputFilename);
            DebugSystem.info(NAME + LOG_TAG, "Release mode: " + releaseMode);
            DebugSystem.info(NAME + LOG_TAG, "Linting: ENABLED (default for tests)");
            DebugSystem.info(NAME + LOG_TAG, "Execution mode: " + 
                (vmEntry.isASTMode() ? "AST" : "COMPILED"));
            DebugSystem.startTimer("exec");
            
            vmEntry.setFilePath(config.inputFilename);
            DebugSystem.info(NAME + LOG_TAG, "VMEntry file path set to: " + config.inputFilename);
            
            if (ENABLE_COMPILED_MODE && vmEntry.isCompiledMode()) {
                this.unitManager = initializeUnitManager(vmEntry);
                DebugSystem.info(NAME + LOG_TAG, "UnitManager initialized: " + (unitManager != null ? "yes" : "no"));
            } else {
                this.unitManager = null;
                DebugSystem.info(NAME + LOG_TAG, "Compiled mode disabled - skipping UnitManager initialization");
            }
            
            if (ENABLE_COMPILED_MODE && vmEntry.isCompiledMode() && unitManager != null) {
                DebugSystem.info(NAME + LOG_TAG, "Attempting cache check...");
                DebugSystem.startTimer("vm_execution");
                
                File file = new File(config.inputFilename);
                String fileName = file.getName();
                String rawName = fileName.substring(0, fileName.length() - 4);
                String className = sanitizeIdentifier(rawName, config.inputFilename);
                String unitName = extractUnitNameFromPath(config.inputFilename);
                
                if (unitName != null) {
                    boolean cacheHit = tryCacheHit(config.inputFilename, unitManager, vmEntry, unitName, className);
                    if (cacheHit) {
                        double vmDuration = DebugSystem.stopTimer("vm_execution");
                        DebugSystem.info(NAME + LOG_TAG, String.format("VM Execution completed in %.3f ms", vmDuration));
                        System.out.println("\n-----------------------------");
                        System.out.println("Execution completed! Duration: " + DebugSystem.stopTimer("exec") + "ms");
                        return;
                    }
                }
                
                DebugSystem.info(NAME + LOG_TAG, "Cache check failed, will parse and compile");
                DebugSystem.stopTimer("vm_execution");
            } else {
                DebugSystem.info(NAME + LOG_TAG, "CACHE MISS - Will parse and compile (compiled mode disabled or cache not available)");
            }
            
            DebugSystem.startTimer("parsing");
            Program ast = parse(config.inputFilename, vmEntry);
            DebugSystem.stopTimer("parsing");
            
            if (ast == null) {
                throw new RuntimeException("Parsing failed, AST is null.");
            }
            
            DebugSystem.info(NAME + LOG_TAG, "AST parsed successfully. Unit name: " + 
                (ast.unit != null ? ast.unit.name : "null"));
            
            boolean lintingCompleted = performLinting(ast);
            flushStreams();
            
            if (lintingCompleted) {
                executeWithManualInterpreter(ast);
            } else {
                DebugSystem.error(NAME + LOG_TAG, "Linting did not complete successfully.");
                throw new RuntimeException("Linting phase failed to complete");
            }
            
            System.out.println("\n-----------------------------");
            System.out.println("Execution completed! Duration: " + DebugSystem.stopTimer("exec") + "ms");
        } finally {
        }
    }

    private void validateSourceFilePath(String filePath) {
        String normalized = filePath.replace('\\', '/');
        if (!normalized.contains("/src/main/")) {
            DebugSystem.warn(NAME + LOG_TAG, "Source file not under src/main/: " + filePath);
        }
    }

    private String getInputFilename(String[] args, BufferedReader reader) throws IOException {
        for (int i = 0; i < args.length; i++) {
            String arg = args[i];
            if (!arg.startsWith("-") && !arg.equals("-o") && !"--release".equals(arg) && !"-r".equals(arg) 
                && !"--ast".equals(arg) && !"--compiled".equals(arg)) {
                DebugSystem.info(NAME + LOG_TAG, "Using filename from args: " + arg);
                return arg;
            }
        }
        
        String defaultFilename = new File(demoRoot, definedFilePath).getPath();
        String consoleFilename = new File(demoRoot, consoleRelativePath).getAbsolutePath();
        File consoleFile = new File(consoleFilename);
        
        if (consoleFile.exists() && consoleFile.isFile()) {
            out("Using console default file: " + consoleFilename);
            DebugSystem.info(NAME + LOG_TAG, "Using console default file: " + consoleFilename);
            return consoleFilename;
        }
        
        out("Enter file path or press Enter for default [" + defaultFilename + "]");
        out("Or type 'console' to use local default [" + consoleFilename + "]");
        System.out.print("> ");
        System.out.flush();
        
        String userInput = reader.readLine();
        if (userInput == null) {
            userInput = "";
        }
        userInput = userInput.trim();
        
        if (userInput.isEmpty()) {
            System.out.println("Using default file: " + defaultFilename);
            DebugSystem.info(NAME + LOG_TAG, "Using default file: " + defaultFilename);
            return defaultFilename;
        } else if ("console".equalsIgnoreCase(userInput)) {
            System.out.println("Using console file: " + consoleFilename);
            DebugSystem.info(NAME + LOG_TAG, "Using console file: " + consoleFilename);
            return consoleFilename;
        } else {
            out("Using user provided file: " + userInput);
            DebugSystem.info(NAME + LOG_TAG, "Using user provided file: " + userInput);
            return userInput;
        }
    }

    private void executeWithManualInterpreter(Program ast) {
        DebugSystem.info(NAME + LOG_TAG, "=== executeWithManualInterpreter START ===");
        
        if (ENABLE_COMPILED_MODE && vmEntry.isCompiledMode()) {
            DebugSystem.info(NAME + LOG_TAG, "Generating progressive index...");
            DebugSystem.startTimer("index_gen");
            generateUnitIndexes(ast, vmEntry);
            double indexDuration = DebugSystem.stopTimer("index_gen");
            DebugSystem.info(NAME + LOG_TAG, "Index generation took " + indexDuration + " ms");
            
            if (unitManager != null && ast != null && ast.unit != null) {
                DebugSystem.info(NAME + LOG_TAG, "Generating artifacts for parsed files...");
                DebugSystem.startTimer("compilation");
                compileToBytecode(ast, unitManager, releaseMode);
                double compileDuration = DebugSystem.stopTimer("compilation");
                DebugSystem.info(NAME + LOG_TAG, "Compilation took " + compileDuration + " ms");
            }
        } else {
            DebugSystem.info(NAME + LOG_TAG, "Compiled mode disabled - skipping index generation and compilation");
        }
        
        if (ENABLE_COMPILED_MODE && vmEntry.isCompiledMode()) {
            String actualUnitName = null;
            if (ast != null && ast.unit != null) {
                actualUnitName = ast.unit.name;
                DebugSystem.info(NAME + LOG_TAG, "Main unit name: " + actualUnitName);
            }
            
            if (actualUnitName != null && !actualUnitName.equals("default") && unitManager != null) {
                UnitIndex idx = unitManager.loadIndex();
                if (idx != null && actualUnitName.equals(idx.getUnit())) {
                    DebugSystem.info(NAME + LOG_TAG, "✓ Index found for unit '" + actualUnitName + 
                        "' with " + idx.size() + " classes");
                } else {
                    DebugSystem.warn(NAME + LOG_TAG, "✗ No index found for unit '" + actualUnitName + "'");
                }
            }
            
            String projectRoot = unitManager != null ? unitManager.getProjectRoot() : null;
            if (projectRoot != null) {
                File binDir = new File(projectRoot + "/src/bin");
                if (binDir.exists()) {
                    DebugSystem.info(NAME + LOG_TAG, "Bytecode directory exists at: " + binDir.getAbsolutePath());
                } else {
                    DebugSystem.info(NAME + LOG_TAG, "Bytecode directory will be created at: " + binDir.getAbsolutePath());
                }
            }
        }
        
        if (ENABLE_COMPILED_MODE && vmEntry.isCompiledMode() && 
            unitManager != null && ast != null && ast.unit != null) {
            DebugSystem.info(NAME + LOG_TAG, "Compiled execution path");
            Type entryType = findMainType(ast);
            if (entryType != null) {
                DebugSystem.info(NAME + LOG_TAG, "Found main type: " + entryType.name);
                DebugSystem.info(NAME + LOG_TAG, "Loading artifact for: unit=" + ast.unit.name + 
                    ", class=" + entryType.name);
                
                unitManager.clearCache(ast.unit.name, entryType.name);
                
                DebugSystem.startTimer("artifact_load");
                Artifact artifact = unitManager.loadArtifact(ast.unit.name, entryType.name);
                double loadDuration = DebugSystem.stopTimer("artifact_load");
                DebugSystem.info(NAME + LOG_TAG, "Artifact load took " + loadDuration + " ms");
                
                if (artifact != null) {
                    DebugSystem.info(NAME + LOG_TAG, "Artifact loaded successfully. functions count: " + 
                        (artifact.functions != null ? artifact.functions.size() : 0));
                    
                    DebugSystem.startTimer("vm_execution");
                    vmEntry.setCurrentProgram(ast);
                    vmEntry.run(ast, artifact);
                    
                    double duration = DebugSystem.stopTimer("vm_execution");
                    DebugSystem.info(NAME + LOG_TAG, String.format("VM Execution completed in %.3f ms", duration));
                    return;
                } else {
                    DebugSystem.error(NAME + LOG_TAG, "Failed to load artifact for " + 
                        ast.unit.name + "." + entryType.name);
                }
            } else {
                DebugSystem.warn(NAME + LOG_TAG, "No main type found in AST");
            }
        } else {
            DebugSystem.info(NAME + LOG_TAG, "Compiled execution disabled");
        }
        
        DebugSystem.info(NAME + LOG_TAG, "Using AST Interpreter fallback");
        DebugSystem.startTimer("interpretation");
        vmEntry.setExecutionMode(VMEntry.AST);
        vmEntry.run(ast);
        double duration = DebugSystem.stopTimer("interpretation");
        DebugSystem.info(NAME + LOG_TAG, String.format("Interpretation completed in %.3f ms", duration));
        
        DebugSystem.info(NAME + LOG_TAG, "=== executeWithManualInterpreter END ===");
    }

    private boolean performLinting(Program ast) {
        DebugSystem.startTimer("linting");
        Linter linter = new Linter();
        linter.lint(ast);
        DebugSystem.stopTimer("linting");
        boolean lintingCompleted = linter.isCompleted();
        DebugSystem.info(NAME + LOG_TAG, "Linting completed: " + lintingCompleted);
        return lintingCompleted;
    }

    private void flushStreams() {
        try {
            System.out.flush();
            System.err.flush();
        } catch (Exception e) {
        }
    }

    public static void main(String[] args) {
        try {
            new InterpreterTest().run(args);
        } catch (Exception e) {
            e.printStackTrace();
            outE();
            outE("Usage: InterpreterTest [filename] [options]");
            outE("Options:");
            outE("  -o <file>         Output file");
            outE("  -r, --release     Enable release mode (Packer compresses artifact)");
            outE("  --ast             Use AST interpreter mode");
            outE("  --compiled        Use compiled bytecode mode (default)");
            outE();
            outE("Example:");
            outE("  InterpreterTest myprogram.cod");
            outE("  InterpreterTest myprogram.cod --release  # Smaller artifact");
            outE("  InterpreterTest myprogram.cod --ast      # Use AST interpreter");
        }
    }
}