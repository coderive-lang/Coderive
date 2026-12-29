package cod.test;


import cod.tools.ArtifactInspector;
import cod.debug.DebugSystem;

import java.io.File;
import java.io.PrintStream;
import java.util.Scanner;

/**
 * InspectorTest - Interactive runner for inspecting compiled bytecode artifacts.
 * 
 * Always prompts for file path using Scanner. Ignores command line arguments.
 * Writes decompiled output to a file in the Programming-Language directory.
 * Works in both terminal and IDE consoles.
 * 
 * Usage:
 *   InspectorTest   # Prompts for file path, writes to output file
 */
public class InspectorTest {
    
    private static final String NAME = "INSPECTOR_TEST";
    
    private static final String ANDROID_PATH = cod.config.CoderiveConfig.require("storage.root");
    private static final String DEMO_ROOT = cod.config.CoderiveConfig.require("demo.root");
    private static final String DEFAULT_CODC_PATH = new File(DEMO_ROOT, "src/bin/project.codc").getPath();
    private static final String CONSOLE_RELATIVE_PATH = "src/bin/project.codc";
    private static final String OUTPUT_FILE_PATH = ANDROID_PATH + "/JavaNIDE/Programming-Language/decompiled_output.txt";
    
    public static void main(String[] args) {
        DebugSystem.setLevel(DebugSystem.Level.INFO);
        DebugSystem.info(NAME, "Starting Artifact Inspection Test");
        
        Scanner scanner = new Scanner(System.in);
        
        System.out.println("Coderive Artifact Inspector");
        System.out.println("===========================");
        System.out.print("Enter .codb or .codc file path (or press Enter for default): ");
        System.out.flush();
        
        String artifactPath = scanner.nextLine().trim();
        scanner.close();
        
        if (artifactPath.isEmpty()) {
            // Try console relative path first
            File consoleFile = new File(DEMO_ROOT, CONSOLE_RELATIVE_PATH);
            if (consoleFile.exists()) {
                artifactPath = consoleFile.getAbsolutePath();
            } else {
                artifactPath = DEFAULT_CODC_PATH;
            }
            System.out.println("Using default artifact: " + artifactPath);
        }
        
        File artifactFile = new File(artifactPath);
        if (!artifactFile.exists()) {
            System.err.println("Error: File not found: " + artifactPath);
            return;
        }
        
        // Create output file
        File outputFile = new File(OUTPUT_FILE_PATH);
        File parentDir = outputFile.getParentFile();
        if (parentDir != null && !parentDir.exists()) {
            parentDir.mkdirs();
        }
        
        System.out.println("Writing decompiled output to: " + OUTPUT_FILE_PATH);
        System.out.println();
        
        try {
            PrintStream fileOut = new PrintStream(outputFile);
            // verbose=true, showPseudocode=true, statsOnly=false, jsonOutput=false
            ArtifactInspector inspector = new ArtifactInspector(true, true, false, false);
            inspector.setOutputStream(fileOut);
            
            if (inspector.inspect(artifactFile)) {
                fileOut.flush();
                fileOut.close();
                System.out.println("\n✓ Inspection complete. Output written to: " + OUTPUT_FILE_PATH);
            } else {
                fileOut.close();
                System.err.println("\n✗ Inspection failed.");
            }
        } catch (Exception e) {
            System.err.println("Error writing to output file: " + e.getMessage());
        }
    }
}