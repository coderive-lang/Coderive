// VMParityTest.java - Updated to use VMEntry
package cod.test;

import cod.compiler.ast.node.*;
import cod.debug.DebugSystem;
import cod.vm.VMEntry;
import cod.umgr.UnitManager;
import cod.umgr.BuildState;
import cod.bytecode.Artifact;
import cod.Runner;
import cod.compiler.semantic.Linter;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.FilterInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Scanner;

public final class VMParityTest extends Runner {
    private static final int DEFAULT_INPUT_LINE_COUNT = 10;
    private static final String DEFAULT_INPUT = buildDefaultInput(DEFAULT_INPUT_LINE_COUNT);
    
    // Working directory of this test: .../Programming-Language/Coderive/demo
    private final String demoRoot = cod.config.CoderiveConfig.require("demo.root");
    private final String baseTestPath = "src/main/test/";
    
    private static String buildDefaultInput(int lines) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < lines; i++) {
            sb.append('\n');
        }
        return sb.toString();
    }

    @Override
    public void run(String[] args) throws Exception {
        List<String> files = new ArrayList<String>();
        
        if (args != null && args.length > 0) {
            for (String arg : args) {
                if (arg != null && !arg.trim().isEmpty() && !arg.startsWith("-")) {
                    File f = new File(arg);
                    if (f.isDirectory()) {
                        files.addAll(findCodFiles(f));
                    } else if (f.exists() && arg.endsWith(".cod")) {
                        files.add(f.getAbsolutePath());
                    }
                }
            }
        }
        
        if (files.isEmpty()) {
            Scanner scanner = null;
            try {
                scanner = newSystemInScanner();
                File androidTestDir = new File(demoRoot, baseTestPath);
                if (androidTestDir.exists() && androidTestDir.isDirectory()) {
                    System.out.println("Found test directory at: " + androidTestDir.getPath());
                    System.out.print("Use Android tests? (y/n): ");
                    System.out.flush();
                    
                    String response = scanner.nextLine().trim().toLowerCase();
                    
                    if (response.equals("y") || response.equals("yes")) {
                        files.addAll(findCodFiles(androidTestDir));
                    } else {
                        System.out.print("Enter directory or file path: ");
                        String userPath = scanner.nextLine().trim();
                        if (!userPath.isEmpty()) {
                            File userFile = new File(userPath);
                            if (userFile.isDirectory()) {
                                files.addAll(findCodFiles(userFile));
                            } else if (userFile.exists() && userPath.endsWith(".cod")) {
                                files.add(userFile.getAbsolutePath());
                            }
                        }
                    }
                } else {
                    System.out.println("No test directory found at: " + androidTestDir.getPath());
                    System.out.print("Enter directory or file path: ");
                    System.out.flush();
                    
                    String userPath = scanner.nextLine().trim();
                    if (!userPath.isEmpty()) {
                        File userFile = new File(userPath);
                        if (userFile.isDirectory()) {
                            files.addAll(findCodFiles(userFile));
                        } else if (userFile.exists() && userPath.endsWith(".cod")) {
                            files.add(userFile.getAbsolutePath());
                        }
                    }
                }
            } finally {
                if (scanner != null) {
                    scanner.close();
                }
            }
        }
        
        if (files.isEmpty()) {
            System.out.println("No .cod files found.");
            System.out.println("Usage: VMParityTest <file.cod> or <directory>");
            return;
        }

        // Warm up the lexer, parser, linter and both VM paths before the real runs.
        warmUp(resolveWarmupRounds(args));

        // Timestamped log lines would end up in the captured output and make every comparison
        // differ, so keep the logs silent while comparing.
        DebugSystem.setLevel(DebugSystem.Level.OFF);

        int passed = 0;
        int failed = 0;
        List<String> failures = new ArrayList<String>();

        System.out.println();
        System.out.println("VM Parity Validation");
        System.out.println("=========================");
        System.out.println("Found " + files.size() + " test file(s)");
        System.out.println();

        for (int i = 0; i < files.size(); i++) {
            final String file = files.get(i);
            String shortName = new File(file).getName();
            
            System.out.print("[" + (i + 1) + "/" + files.size() + "] Testing " + shortName + "... ");
            System.out.flush();
            
            PathResult astResult = executePath(new PathSupplier() {
                @Override
                public String get() throws Exception {
                    return runAstPath(file);
                }
            });
            PathResult ptacResult = executePath(new PathSupplier() {
                @Override
                public String get() throws Exception {
                    return runVMPath(file);
                }
            });

            if (astResult.ok && ptacResult.ok) {
                if (normalize(astResult.text).equals(normalize(ptacResult.text))) {
                    System.out.println("PASSED");
                    passed++;
                } else {
                    System.out.println("FAILED");
                    failed++;
                    failures.add(shortName + " - output mismatch");
                }
            } else if (!astResult.ok && !ptacResult.ok) {
                if (normalize(astResult.error).equals(normalize(ptacResult.error))) {
                    System.out.println("PASSED");
                    passed++;
                } else {
                    System.out.println("FAILED");
                    failed++;
                    failures.add(shortName + " - error mismatch");
                }
            } else {
                String astState = astResult.ok ? "ok" : "error";
                String ptacState = ptacResult.ok ? "ok" : "error";
                System.out.println("FAILED");
                failed++;
                failures.add(shortName + " - AST(" + astState + ") vs VM(" + ptacState + ")");
            }
            
            System.out.flush();
        }

        System.out.println();
        System.out.println("=========================");
        System.out.println("Results: " + passed + " passed, " + failed + " failed, " + files.size() + " total");
        
        if (!failures.isEmpty()) {
            System.out.println();
            System.out.println("Failed tests:");
            for (String failure : failures) {
                System.out.println("  - " + failure);
            }
        }
        
        System.out.println();
        System.out.println("Parity check complete.");
    }
    
    private List<String> findCodFiles(File dir) {
        List<String> files = new ArrayList<String>();
        File[] entries = dir.listFiles();
        if (entries == null) return files;
        
        for (File entry : entries) {
            if (entry.isDirectory()) {
                files.addAll(findCodFiles(entry));
            } else if (entry.getName().endsWith(".cod")) {
                files.add(entry.getAbsolutePath());
            }
        }
        return files;
    }

    private String runAstPath(String file) throws Exception {
        VMEntry vmEntry = new VMEntry(VMEntry.AST);
        vmEntry.setFilePath(file);
        Program ast = parse(file, vmEntry);
        
        Linter linter = new Linter();
        linter.lint(ast);
        
        return captureOutput(vmEntry, ast);
    }

    private String runVMPath(String file) throws Exception {
        VMEntry vmEntry = new VMEntry(VMEntry.COMPILED);
        vmEntry.setFilePath(file);
        Program ast = parse(file, vmEntry);
        vmEntry.setCurrentProgram(ast);
        
        if (ast == null || ast.unit == null || ast.unit.types == null || ast.unit.types.isEmpty()) {
            return captureOutput(vmEntry, ast);
        }

        String srcMainRoot = vmEntry.getImportResolver().getSrcMainRoot();
        String projectRoot = getProjectRootFromSrcMain(srcMainRoot);
        
        if (projectRoot == null) {
            projectRoot = new File(".").getAbsoluteFile().getAbsolutePath();
        }
        
        UnitManager manager = new UnitManager(projectRoot);
        String unitName = ast.unit.name;
        Type entryType = findMainType(ast);
        
        if (entryType == null) {
            return captureOutput(vmEntry, ast);
        }
        
        // Compile to an artifact (save() alone only writes the index, so loadArtifact would be null).
        compileToBytecode(ast, manager, false);
        
        Artifact unit = manager.loadArtifact(unitName, entryType.name);
        if (unit == null) {
            throw new Exception("Failed to load compiled unit for: " + file);
        }

        return captureOutputVM(unit, vmEntry);
    }

    private String captureOutput(VMEntry vmEntry, Program ast) {
        PrintStream oldOut = System.out;
        PrintStream oldErr = System.err;
        InputStream oldIn = System.in;
        ByteArrayOutputStream outBuffer = new ByteArrayOutputStream();
        ByteArrayOutputStream errBuffer = new ByteArrayOutputStream();
        PrintStream outReplacement = new PrintStream(outBuffer);
        PrintStream errReplacement = new PrintStream(errBuffer);
        
        try {
            System.setOut(outReplacement);
            System.setErr(errReplacement);
            System.setIn(new ByteArrayInputStream(DEFAULT_INPUT.getBytes(StandardCharsets.UTF_8)));
            vmEntry.run(ast);
            outReplacement.flush();
            errReplacement.flush();
            
            String output = outBuffer.toString();
            String error = errBuffer.toString();
            
            if (error != null && !error.trim().isEmpty()) {
                output = output + "\n[STDERR]\n" + error;
            }
            return output;
        } finally {
            outReplacement.close();
            errReplacement.close();
            System.setOut(oldOut);
            System.setErr(oldErr);
            System.setIn(oldIn);
        }
    }

    private String captureOutputVM(Artifact unit, VMEntry vmEntry) {
        PrintStream oldOut = System.out;
        PrintStream oldErr = System.err;
        InputStream oldIn = System.in;
        ByteArrayOutputStream outBuffer = new ByteArrayOutputStream();
        ByteArrayOutputStream errBuffer = new ByteArrayOutputStream();
        PrintStream outReplacement = new PrintStream(outBuffer);
        PrintStream errReplacement = new PrintStream(errBuffer);
        
        try {
            System.setOut(outReplacement);
            System.setErr(errReplacement);
            System.setIn(new ByteArrayInputStream(DEFAULT_INPUT.getBytes(StandardCharsets.UTF_8)));
            
            // VMEntry handles everything internally
            vmEntry.run(vmEntry.getCurrentProgram(), unit);
            
            outReplacement.flush();
            errReplacement.flush();
            
            String output = outBuffer.toString();
            String error = errBuffer.toString();
            
            if (error != null && !error.trim().isEmpty()) {
                output = output + "\n[STDERR]\n" + error;
            }
            return output;
        } finally {
            outReplacement.close();
            errReplacement.close();
            System.setOut(oldOut);
            System.setErr(oldErr);
            System.setIn(oldIn);
        }
    }
    
    private PathResult executePath(PathSupplier supplier) {
        try {
            return new PathResult(true, supplier.get(), null);
        } catch (Throwable t) {
            String msg = t.getMessage();
            if (msg == null || msg.trim().isEmpty()) {
                msg = t.getClass().getName();
            }
            return new PathResult(false, null, msg);
        }
    }

    private String normalize(String text) {
        if (text == null) return "";
        return text.replace("\r\n", "\n").replace("\r", "\n").trim();
    }

    private Scanner newSystemInScanner() {
        InputStream nonClosingIn =
            new FilterInputStream(System.in) {
                @Override
                public void close() throws IOException {
                }
            };
        return new Scanner(nonClosingIn);
    }
    
    private interface PathSupplier {
        String get() throws Exception;
    }
    
    private static final class PathResult {
        final boolean ok;
        final String text;
        final String error;
        
        PathResult(boolean ok, String text, String error) {
            this.ok = ok;
            this.text = text;
            this.error = error;
        }
    }

    public static void main(String[] args) {
        VMParityTest runner = new VMParityTest();
        try {
            runner.run(args);
        } catch (Exception e) {
            System.err.println("Error: " + e.getMessage());
            e.printStackTrace();
        }
    }
}