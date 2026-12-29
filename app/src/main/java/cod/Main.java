// Main.java - Complete with proper error handling for parse failures
package cod;

import cod.compiler.ast.node.*;
import cod.tools.ArtifactInspector;
import cod.debug.DebugSystem;
import cod.error.LexError;
import cod.error.ParseError;
import cod.vm.VMEntry;
import cod.umgr.UnitManager;
import cod.umgr.BuildState;
import cod.bytecode.Artifact;

import java.io.File;
import java.util.Map;

public class Main extends Runner {

    private final VMEntry vmEntry;
    private UnitManager unitManager;
    private boolean releaseMode = true;
    private int exitCode = 0;

    private static final String NAME = "MAIN";

    public Main() {
        this.vmEntry = new VMEntry(VMEntry.COMPILED);
        this.releaseMode = true;
    }

    @Override
    public void run(String[] args) throws Exception {
        if (args.length > 0) {
            String command = args[0];
            if ("compile".equals(command)) {
                handleCompileCommand(args);
                return;
            }
            if ("inspect".equals(command) || "decompile".equals(command)) {
                handleInspectCommand(args);
                return;
            }
        }
        
        String outputFilename = null;
        boolean forceInterpreter = false;
        releaseMode = false;
        boolean noFallback = false;
        boolean explain = false;

        RunnerConfig config = processArgs(args, null, new Configuration() {
            @Override            public void configure(RunnerConfig config) {
                config.withDebugLevel(DebugSystem.Level.INFO);
                config.withLinting(false);
            }
        });

        for (int i = 0; i < args.length; i++) {
            String arg = args[i];
            if ("--interpret".equals(arg) || "-i".equals(arg)) {
                forceInterpreter = true;
                vmEntry.setExecutionMode(VMEntry.AST);
            } else if ("--release".equals(arg) || "-r".equals(arg)) {
                releaseMode = true;
                DebugSystem.info(NAME + LOG_TAG, "Release mode enabled - packer will compress artifact");
            } else if ("--ast".equals(arg)) {
                vmEntry.setExecutionMode(VMEntry.AST);
                DebugSystem.info(NAME + LOG_TAG, "Switched to AST interpreter mode");
            } else if ("--compiled".equals(arg)) {
                vmEntry.setExecutionMode(VMEntry.COMPILED);
                DebugSystem.info(NAME + LOG_TAG, "Switched to compiled bytecode mode");
            } else if ("--lint".equals(arg)) {
                config.enableLinting = true;
                DebugSystem.info(NAME + LOG_TAG, "Linting enabled");
            } else if ("-o".equals(arg)) {
                if (i + 1 < args.length) {
                    outputFilename = args[i + 1];
                    i++;
                } else {
                    outE("Error: -o option requires an output filename.");
                    exitCode = 1;
                }
            } else if ("--no-fallback".equals(arg)) {
                noFallback = true;
                DebugSystem.info(NAME + LOG_TAG, "Fallback disabled - VM will crash on errors");
            } else if ("--debug".equals(arg)) {
                config.debugLevel = DebugSystem.Level.DEBUG;
            } else if ("--trace".equals(arg)) {
                config.debugLevel = DebugSystem.Level.TRACE;
            } else if ("--quiet".equals(arg)) {
                config.debugLevel = DebugSystem.Level.ERROR;
            } else if ("--explain".equals(arg)) {
                explain = true;
            } else if ("--help".equals(arg) || "-h".equals(arg)) {
                printHelp();
                return;
            }
        }

        if (outputFilename != null) {
            config.withOutputFilename(outputFilename);
        }

        if (explain) {
            cod.runtime.LoopReport.reset();
            cod.runtime.LoopReport.enable(vmEntry.isASTMode() ? "AST" : "compiled");
            cod.runtime.LoopReport.setDefaultFile(config.inputFilename);
        }

        configureDebugSystem(config.debugLevel);

        DebugSystem.info(NAME + LOG_TAG, "Starting Main execution");
        DebugSystem.info(NAME + LOG_TAG, "Input file: " + config.inputFilename);
        DebugSystem.info(NAME + LOG_TAG, "Release mode: " + releaseMode);
        DebugSystem.info(NAME + LOG_TAG, "Linting: " + (config.enableLinting ? "ENABLED" : "DISABLED"));
        DebugSystem.info(NAME + LOG_TAG, "Execution mode: " + 
            (vmEntry.isASTMode() ? "AST" : "COMPILED"));

        if (config.inputFilename == null || config.inputFilename.isEmpty()) {
            System.err.println("Error: No input file specified.");
            printHelp();
            exitCode = 1;
            return;
        }

        DebugSystem.startTimer("exec");
        try {
            vmEntry.setFilePath(config.inputFilename);

            DebugSystem.startTimer("parsing");
            Program ast = null;
            try {
                ast = parse(config.inputFilename, vmEntry);
            } catch (ParseError e) {
                DebugSystem.error(NAME + LOG_TAG, "Parse error: " + e.getMessage());
                System.err.println();
                System.err.println("Parse error: " + e.getMessage());
                System.err.println();
                System.err.println("Please fix the syntax error and try again.");
                exitCode = 1;
                return;
            } catch (LexError e) {
                DebugSystem.error(NAME + LOG_TAG, "Lex error: " + e.getMessage());
                System.err.println();
                System.err.println("Syntax Error: " + e.getMessage());
                System.err.println();
                System.err.println("Please fix the syntax error and try again.");
                exitCode = 1;
                return;
            } catch (Exception e) {
                DebugSystem.error(NAME + LOG_TAG, "Unexpected error during parsing: " + e.getMessage());
                throw e;
            }

            if (ast == null) {
                System.err.println("Error: Parsing failed, AST is null.");
                System.err.println("This indicates an internal parser error. Please report this bug.");
                exitCode = 1;
                return;
            }
            DebugSystem.stopTimer("parsing");
            DebugSystem.info(NAME + LOG_TAG, "AST built successfully");
            
            this.unitManager = initializeUnitManager(vmEntry);

            executeInterpretation(ast, forceInterpreter, config.enableLinting);

            DebugSystem.info(NAME + LOG_TAG, "Main execution completed");
        } finally {
            cod.runtime.LoopReport.print();
            double duration = DebugSystem.stopTimer("exec");
            if (!DebugSystem.isBenchmarkMode()) {
                System.out.println("\n-----------------------------");
                System.out.println("Execution completed! Duration: " + duration + "ms");
            }
        }
    }

    private void handleCompileCommand(String[] args) throws Exception {
        String sourceFile = null;
        boolean full = false;
        boolean astOnly = false;
        boolean compileRelease = false;
        boolean noFallback = false;
        
        for (int i = 1; i < args.length; i++) {
            String arg = args[i];
            if ("-f".equals(arg)) {
                full = true;
            } else if ("-ast".equals(arg)) {
                astOnly = true;
            } else if ("-r".equals(arg) || "--release".equals(arg)) {
                compileRelease = true;
            } else if ("--no-fallback".equals(arg)) {
                noFallback = true;
            } else if (sourceFile == null && !arg.startsWith("-")) {
                sourceFile = arg;
            }
        }
        
        BuildState state = BuildState.fromFlags(full, astOnly);
        if (state == null) {
            System.err.println("Error: -f and -ast cannot be used together");
            System.err.println("  -f        : Full compilation (both containers)");
            System.err.println("  -ast      : AST only compilation (project-ast.codc only)");
            System.err.println("  (no flag): Compiled only (project.codc only)");
            exitCode = 1;
            return;
        }
        
        if (sourceFile == null) {
            System.err.println("Error: No source file specified");
            System.err.println("Usage: Main compile <filename> [-f|-ast|-r]");
            exitCode = 1;
            return;
        }

        DebugSystem.info(NAME + LOG_TAG, "Compiling: " + sourceFile);
        DebugSystem.info(NAME + LOG_TAG, "Build state: " + getBuildStateDescription(state));
        DebugSystem.info(NAME + LOG_TAG, "Release mode: " + compileRelease);
        if (noFallback) {
            DebugSystem.info(NAME + LOG_TAG, "Fallback disabled");
        }
        
        VMEntry tempVMEntry = new VMEntry(VMEntry.AST);
        tempVMEntry.setFilePath(sourceFile);
        
        Program ast = null;
        try {
            ast = parse(sourceFile, tempVMEntry);
        } catch (ParseError e) {
            DebugSystem.error(NAME + LOG_TAG, "Parse error during compile: " + e.getMessage());
            System.err.println("Parse error: " + e.getMessage());
            System.err.println("Cannot compile due to syntax errors.");
            exitCode = 1;
            return;
        }
        
        if (ast == null) {
            System.err.println("Error: Failed to parse source file");
            exitCode = 1;
            return;
        }
        
        String srcMainRoot = tempVMEntry.getImportResolver().getSrcMainRoot();
        if (srcMainRoot != null) {
            String projectRoot = getProjectRootFromSrcMain(srcMainRoot);
            if (projectRoot != null) {
                UnitManager manager = new UnitManager(projectRoot);
                tempVMEntry.setCurrentProgram(ast);
                cod.compiler.Compiler compiler = new cod.compiler.Compiler(compileRelease);
                
                // Batch every type into a single map; saveAll does one read/write.
                Map<Type, Artifact> batch = new java.util.LinkedHashMap<Type, Artifact>();
                int compiled = 0;
                
                for (Type type : ast.unit.types) {
                    compiler.setKnownTypes(ast.unit.types);
                    Artifact artifact = compiler.compile(ast.unit.name, type);
                    if (artifact != null) {
                        batch.put(type, artifact);
                        compiled++;
                        String unitPath = unitToPath(ast.unit.name);
                        
                        if (state.includeCompiled()) {
                            System.out.println("Compiled (bytecode): " + type.name + 
                                " → " + BuildState.CONTAINER_COMPILED + "::" +
                                unitPath + "/" + type.name + BuildState.EXT_COMPILED);
                        }
                        if (state.includeAst()) {
                            System.out.println("Compiled (AST): " + type.name + 
                                " → " + BuildState.CONTAINER_AST + "::" +
                                unitPath + "/" + type.name + BuildState.EXT_AST);
                        }
                    }
                }
                
                if (!batch.isEmpty()) {
                    manager.saveAll(ast.unit.name, batch, state);
                }
                
                System.out.println("Compilation complete: " + compiled + " class(es) compiled");
                System.out.println("  " + getBuildStateDescription(state));
                if (compileRelease) {
                    System.out.println("  Release mode: Packer enabled (smaller artifact size)");
                }
                if (noFallback) {
                    System.out.println("  Fallback: Disabled (VM will crash on errors)");
                }
            } else {
                System.err.println("Error: Could not determine project root");
                exitCode = 1;
            }
        } else {
            System.err.println("Error: Could not find src/main/ structure");
            exitCode = 1;
        }
    }

    private String getBuildStateDescription(BuildState state) {
        if (state == null) {
            return "Unknown";
        }
        switch (state) {
            case COMPILED_ONLY:
                return "Compiled bytecode only (project.codc)";
            case AST_ONLY:
                return "AST only (project-ast.codc)";
            case FULL:
                return "Both compiled bytecode (project.codc) and AST (project-ast.codc)";
            default:
                return "Unknown";
        }
    }

    private void handleInspectCommand(String[] args) {
        String targetFile = null;
        boolean verbose = false;
        boolean showPseudocode = true;
        boolean statsOnly = false;
        boolean jsonOutput = false;
        String outputFile = null;
        
        for (int i = 1; i < args.length; i++) {
            String arg = args[i];
            if ("-v".equals(arg) || "--verbose".equals(arg)) {
                verbose = true;
            } else if ("-p".equals(arg) || "--pseudocode".equals(arg)) {
                showPseudocode = true;
            } else if ("-s".equals(arg) || "--stats".equals(arg)) {
                statsOnly = true;
            } else if ("-j".equals(arg) || "--json".equals(arg)) {
                jsonOutput = true;
            } else if ("-o".equals(arg) || "--output".equals(arg)) {
                if (i + 1 < args.length) {
                    outputFile = args[++i];
                } else {
                    System.err.println("Error: -o requires a filename");
                    exitCode = 1;
                    return;
                }
            } else if ("-h".equals(arg) || "--help".equals(arg)) {
                printInspectHelp();
                return;
            } else if (!arg.startsWith("-")) {
                targetFile = arg;
            } else {
                System.err.println("Unknown option: " + arg);
                exitCode = 1;
                printInspectHelp();
                return;
            }
        }
        
        if (targetFile == null) {
            System.err.println("Error: No file specified for inspection");
            exitCode = 1;
            printInspectHelp();
            return;
        }
        
        File file = new File(targetFile);
        if (!file.exists()) {
            System.err.println("Error: File not found: " + targetFile);
            exitCode = 1;
            return;
        }
        
        try {
            ArtifactInspector inspector = new ArtifactInspector(verbose, showPseudocode, statsOnly, jsonOutput);
            
            if (outputFile != null) {
                java.io.PrintStream fileOut = new java.io.PrintStream(new java.io.FileOutputStream(outputFile));
                inspector.setOutputStream(fileOut);
                System.out.println("Writing output to: " + outputFile);
            }
            
            boolean success;
            if (file.isDirectory()) {
                int count = inspector.inspectDirectory(file, true);
                success = count > 0;
                System.out.println("\nInspected " + count + " artifact(s)");
            } else {
                success = inspector.inspect(file);
            }
            
            if (success && !statsOnly && (file.isFile() || (file.isDirectory() && outputFile == null))) {
                inspector.printStats();
            }
            
            if (outputFile != null) {
                inspector.setOutputStream(System.out);
            }
            
        } catch (Exception e) {
            System.err.println("Error during inspection: " + e.getMessage());
            exitCode = 1;
        }
    }

    private void printInspectHelp() {
        out("Coderive Artifact Inspector");
        out("Usage: Main inspect <file.codb> [options]");
        out("       Main decompile <file.codb> [options]");
        out();
        out("Options:");
        out("  -v, --verbose        Show detailed instruction info");
        out("  -x, --hex            Show raw hex dumps");
        out("  -p, --pseudocode     Show pseudocode (default: true)");
        out("  -s, --stats          Show statistics only");
        out("  -j, --json           Output in JSON format");
        out("  -o, --output <file>  Write output to file");
        out("  -h, --help           Show this help");
        out();
        out("Examples:");
        out("  Main inspect MyClass.codb");
        out("  Main inspect MyClass.codb -v -p");
        out("  Main decompile MyClass.codb -o output.txt");
        out("  Main inspect ./src/bin -s");
    }

    private void executeInterpretation(Program ast, boolean forceInterpreter, boolean enableLinting) {
        if (ast == null) {
            DebugSystem.error(NAME + LOG_TAG, "Cannot execute interpretation with null AST");
            return;
        }

        DebugSystem.info(NAME + LOG_TAG, "Starting program interpretation");

        // Static pass (N-codes): runs once for both execution modes, before any compile or run.
        cod.compiler.semantic.StaticChecker.check(ast);

        boolean hasImports =
            ast != null
                && ast.unit != null
                && ast.unit.imports != null
                && ast.unit.imports.imports != null
                && !ast.unit.imports.imports.isEmpty();

        if (hasImports) {
            DebugSystem.info(NAME + LOG_TAG, "Generating progressive index...");
            generateUnitIndexes(ast, vmEntry);

            if (unitManager != null) {
                DebugSystem.info(NAME + LOG_TAG, "Generating bytecode for parsed files...");
                // compileToBytecode is now batch-aware; it internally calls saveAll.
                vmEntry.setCurrentProgram(ast);
                compileToBytecode(ast, unitManager, releaseMode);
            }
        } else {
            DebugSystem.debug(NAME + LOG_TAG, "No imports, skipping index/bytecode generation");
        }

        // The bytecode VM has no storage for top-level variables yet, so such files run on the
        // AST interpreter. That keeps the results of both modes the same.
        if (vmEntry.isCompiledMode() && hasTopLevelVariables(ast)) {
            cod.runtime.LoopReport.setMode("AST (file has top-level variables)");
            vmEntry.setExecutionMode(VMEntry.AST);
        }

        // If AST mode is forced or compiled mode is not available, use AST
        if (forceInterpreter || vmEntry.isASTMode()) {
            DebugSystem.info(NAME + LOG_TAG, "Using AST interpreter");
            vmEntry.run(ast);
            DebugSystem.info(NAME + LOG_TAG, "Program execution completed");
            return;
        }

        // Try compiled mode with fallback to AST if needed
        if (vmEntry.isCompiledMode() && unitManager != null && ast != null && ast.unit != null) {
            Type entryType = findMainType(ast);
            if (entryType != null) {
                // Always compile from the current source. A cached artifact is not checked against
                // the source for files without imports, so it could run an older program.
                vmEntry.setCurrentProgram(ast);
                cod.compiler.Compiler compiler = new cod.compiler.Compiler(releaseMode);
                compiler.setKnownTypes(ast.unit.types);
                Artifact artifact = compiler.compile(ast.unit.name, entryType);
                if (artifact != null) {
                    Map<Type, Artifact> single = new java.util.LinkedHashMap<Type, Artifact>();
                    single.put(entryType, artifact);
                    unitManager.saveAll(ast.unit.name, single, BuildState.COMPILED_ONLY);
                }
                
                if (artifact != null) {
                    DebugSystem.info(NAME + LOG_TAG, "Executing compiled bytecode");
                    vmEntry.setCurrentProgram(ast);
                    vmEntry.run(ast, artifact);
                    DebugSystem.info(NAME + LOG_TAG, "Program execution completed");
                    return;
                }
            }
        }

        // Fallback to AST
        cod.runtime.LoopReport.setMode("AST (fallback from compiled)");
        DebugSystem.info(NAME + LOG_TAG, "Falling back to AST interpreter");
        if (enableLinting) {
            DebugSystem.info(NAME + LOG_TAG, "Linting enabled - performing static analysis");
            DebugSystem.startTimer("linting");
            cod.compiler.semantic.Linter linter = new cod.compiler.semantic.Linter();
            linter.lint(ast);
            DebugSystem.stopTimer("linting");
            DebugSystem.info(NAME + LOG_TAG, "Linting completed: " + linter.isCompleted());
        }

        vmEntry.run(ast);
        DebugSystem.info(NAME + LOG_TAG, "Program interpretation completed");
    }

    private boolean hasTopLevelVariables(Program ast) {
        if (ast.unit == null || ast.unit.types == null) return false;
        for (Type type : ast.unit.types) {
            if ("__StaticModule__".equals(type.name) && !type.fields.isEmpty()) return true;
        }
        return false;
    }

    private void printHelp() {
        out("Coderive Main - Execute Coderive programs");
        out("Usage: Main <filename> [options]");
        out("       Main compile <filename> [-f|-ast|-r]");
        out("       Main inspect <file.codb> [options]");
        out("       Main decompile <file.codb> [options]");
        out();
        out("Options:");
        out("  -i, --interpret     Force AST interpreter execution");
        out("  --ast               Use AST interpreter mode");
        out("  --compiled          Use compiled bytecode mode (default)");
        out("  -r, --release       Enable release mode (Packer compresses artifact for smaller size)");
        out("  --lint              Enable static analysis (linting)");
        out("  -o <file>           Write output to file");
        out("  --no-fallback       Disable VM fallback to interpreter (VM crashes on errors)");
        out("  --debug             Enable debug output");
        out("  --trace             Enable trace-level debugging");
        out("  --quiet             Only show errors");
        out("  --explain           After the run, report which loops were reduced to a closed form,");
        out("                      which ran as plain loops, and why (printed to stderr)");
        out("  -h, --help          Show this help message");
        out();
        out("Compile commands:");
        out("  compile <file>      Compile source to bytecode (project.codc only)");
        out("  compile <file> -f   Full compilation (both project.codc and project-ast.codc)");
        out("  compile <file> -ast AST only compilation (project-ast.codc only)");
        out("  compile <file> -r   Release mode (enable Packer for smaller artifacts)");
        out();
        out("Inspect commands:");
        out("  inspect <file>      Decompile bytecode artifact");
        out("  decompile <file>    Same as inspect");
        out();
        out("Environment flags:");
        out("  COD_PTAC_MODE=interpreter|compile-only|compile-execute (default: compile-execute)");
        out("  COD_PTAC_FALLBACK=true|false (default: true)");
        out();
        out("Examples:");
        out("  Main program.cod");
        out("  Main program.cod -o output.txt");
        out("  Main program.cod --release    # Smaller artifact");
        out("  Main program.cod --ast        # Use AST interpreter");
        out("  Main program.cod --lint       # Enable linting");
        out("  Main compile program.cod");
        out("  Main compile program.cod -f");
        out("  Main compile program.cod -ast");
        out("  Main compile program.cod -r   # Release mode compile");
        out("  Main inspect MyClass.codb -v");
        out("  Main decompile MyClass.codb -o decompiled.txt");
    }

    public static void main(String[] args) {
        try {
            Main runner = new Main();
            runner.run(args);
            if (runner.exitCode != 0) {
                System.exit(runner.exitCode);
            }
        } catch (ParseError e) {
            System.err.println();
            System.err.println("Syntax Error: " + e.getMessage());
            System.err.println();
            System.err.println("Please fix the syntax error and try again.");
            System.exit(1);
        } catch (LexError e) {
            System.err.println();
            System.err.println("Syntax Error: " + e.getMessage());
            System.err.println();
            System.err.println("Please fix the syntax error and try again.");
            System.exit(1);
        } catch (Exception e) {
            DebugSystem.error(NAME + LOG_TAG, "Execution failed: " + e.getMessage());
            e.printStackTrace();
            System.exit(1);
        }
    }
}