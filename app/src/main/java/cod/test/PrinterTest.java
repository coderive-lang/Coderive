// PrinterTest.java - Updated to use VMEntry
package cod.test;

import java.io.File;
import cod.compiler.ast.node.*;
import cod.debug.DebugSystem;
import cod.compiler.ast.Printer;
import cod.vm.VMEntry;
import cod.umgr.UnitManager;
import cod.umgr.BuildState;
import cod.Runner;
import cod.compiler.semantic.Linter;

import java.util.Scanner;

public class PrinterTest extends Runner {

    // Working directory of this test: .../Programming-Language/Coderive/demo
    private final String demoRoot = cod.config.CoderiveConfig.require("demo.root");
    private final String definedFilePath = "src/main/test/lazyloop/LazyLoop.cod";
    private static final String NAME = "PRINTER";
    
    @Override
    public void run(String[] args) throws Exception {
        DebugSystem.info(NAME + LOG_TAG, "Starting " + NAME + LOG_TAG);
        
        String inputFilename = getInputFilename(args);
        validateSourceFilePath(inputFilename);
        
        for (String arg : args) {
            if ("--help".equals(arg) || "-h".equals(arg)) {
                printHelp();
                return;
            }
        }
        
        RunnerConfig config = processArgs(args, inputFilename, new Configuration() {
            @Override
            public void configure(RunnerConfig config) {
                config.withDebugLevel(DebugSystem.Level.DEBUG);
                config.withLinting(true);
            }
        });
        
        configureDebugSystem(config.debugLevel);
        DebugSystem.info(NAME + LOG_TAG, "Starting PrinterTest execution...");
        DebugSystem.info(NAME + LOG_TAG, "Input file: " + config.inputFilename);
        DebugSystem.info(NAME + LOG_TAG, "Linting: ENABLED (default for tests)");
        
        VMEntry vmEntry = new VMEntry(VMEntry.AST);
        vmEntry.setFilePath(config.inputFilename);
        
        Program ast = parse(config.inputFilename, vmEntry);
        if (ast == null) {
            DebugSystem.error(NAME + LOG_TAG, "Parsing failed, AST is null");
            throw new RuntimeException("Parsing failed, AST is null.");
        }
        DebugSystem.info(NAME + LOG_TAG, "AST parsed successfully");
        
        Linter linter = new Linter();
        linter.lint(ast);
        DebugSystem.info(NAME + LOG_TAG, "Linting completed: " + linter.isCompleted());
        
        String srcMainRoot = vmEntry.getImportResolver().getSrcMainRoot();
        String projectRoot = getProjectRootFromSrcMain(srcMainRoot);
        
        if (projectRoot != null && ast != null && ast.unit != null) {
            UnitManager manager = new UnitManager(projectRoot);
            DebugSystem.info(NAME + LOG_TAG, "Attempting to load cached AST from project-ast.codc");
            
            boolean cacheUsed = false;
            for (Type type : ast.unit.types) {
                Type cachedType = manager.load(ast.unit.name, type.name, BuildState.AST_ONLY);
                if (cachedType != null) {
                    DebugSystem.info(NAME + LOG_TAG, "Using cached AST for: " + type.name);
                    Printer.print(cachedType);
                    cacheUsed = true;
                } else {
                    DebugSystem.info(NAME + LOG_TAG, "No cached AST for: " + type.name + ", using parsed AST");
                    Printer.print(type);
                }
            }
            if (!cacheUsed) {
                DebugSystem.info(NAME + LOG_TAG, "No cached AST found in project-ast.codc, using parsed AST");
                Printer.print(ast);
            }
        } else {
            DebugSystem.info(NAME + LOG_TAG, "Project root not found, using parsed AST");
            Printer.print(ast);
        }
        
        DebugSystem.info(NAME + LOG_TAG, "AST printing completed");
    }
    
    private void validateSourceFilePath(String filePath) {
        String normalized = filePath.replace('\\', '/');
        if (!normalized.contains("/src/main/")) {
            DebugSystem.warn(NAME + LOG_TAG, "Source file not under src/main/: " + filePath);
        }
    }
    
    private String getInputFilename(String[] args) {
        for (String arg : args) {
            if (!arg.startsWith("-") && !arg.equals("--help") && !arg.equals("-h")) {
                DebugSystem.debug(NAME + LOG_TAG, "Found input file in args: " + arg);
                return arg;
            }
        }
        
        Scanner scanner = new Scanner(System.in);
        String defaultFilename = new File(demoRoot, definedFilePath).getPath();
        
        out("Enter file path or press Enter for default [" + defaultFilename + "]:");
        System.out.print("> ");
        
        String userInput = scanner.nextLine().trim();
        scanner.close();
        
        if (userInput.isEmpty()) {
            out("Using default file: " + defaultFilename);
            DebugSystem.info(NAME + LOG_TAG, "Using default file: " + defaultFilename);
            return defaultFilename;
        } else {
            out("Using user provided file: " + userInput);
            DebugSystem.info(NAME + LOG_TAG, "Using user file: " + userInput);
            return userInput;
        }
    }
    
    private void printHelp() {
        out(NAME + " Display Abstract Syntax Trees");
        out("Usage: " + NAME + LOG_TAG + " [filename] [options]");
        out();
        out("Options:");
        out("  -h, --help         Show this help message");
        out();
        out("Examples:");
        out(NAME + LOG_TAG + " program.cod               # Show AST");
        out();
        out("Note: Default file is used if no filename provided.");
        out("Source files should be under src/main/ directory");
        DebugSystem.info(NAME + LOG_TAG, "Printed help message");
    }

    public static void main(String[] args) {
        try {
            DebugSystem.setLevel(DebugSystem.Level.INFO);
            DebugSystem.info(NAME + LOG_TAG, "Starting " + NAME + LOG_TAG);
            PrinterTest runner = new PrinterTest();
            runner.run(args);
        } catch (Exception e) {
            outE("AST " + NAME + " Error: " + e.getMessage());
            DebugSystem.error(NAME + LOG_TAG, "Error: " + e.getMessage());
            outE();
            outE("Use --help for usage information.");
            
            if (DebugSystem.getLevel().compareTo(DebugSystem.Level.DEBUG) >= 0) {
                e.printStackTrace();
            }
        }
    }
}