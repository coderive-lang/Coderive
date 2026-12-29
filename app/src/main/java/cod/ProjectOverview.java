package cod;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/**
 * ProjectOverview - Simple directory tree viewer
 * Works in any Java 7 environment
 */
public class ProjectOverview {
    
    private static final String PROJECT_PATH = cod.config.CoderiveConfig.require("project.root");
    
    private int fileCount;
    private int dirCount;
    
    public ProjectOverview() {
        this.fileCount = 0;
        this.dirCount = 0;
    }
    
    public static void main(String[] args) {
        System.out.println("========================================");
        System.out.println("PROJECT OVERVIEW - Project Structure");
        System.out.println("========================================");
        
        ProjectOverview overview = new ProjectOverview();
        overview.scanAndPrint();
    }
    
    public void scanAndPrint() {
        File projectDir = new File(PROJECT_PATH);
        
        if (!projectDir.exists()) {
            System.err.println("ERROR: Directory not found!");
            System.err.println("Path: " + PROJECT_PATH);
            return;
        }
        
        if (!projectDir.isDirectory()) {
            System.err.println("ERROR: Path is not a directory!");
            System.err.println("Path: " + PROJECT_PATH);
            return;
        }
        
        System.out.println("Root: " + projectDir.getAbsolutePath());
        System.out.println("----------------------------------------");
        System.out.println();
        
        scanDirectory(projectDir, 0, true);
        
        System.out.println();
        System.out.println("----------------------------------------");
        System.out.println("SUMMARY:");
        System.out.println("  Directories: " + dirCount);
        System.out.println("  Files: " + fileCount);
        System.out.println("----------------------------------------");
    }
    
    private void scanDirectory(File dir, int depth, boolean isLast) {
        dirCount++;
        
        File[] files = dir.listFiles();
        if (files == null || files.length == 0) {
            printWithHierarchy(depth, isLast, "[FOLDER] " + dir.getName() + " (empty)");
            return;
        }
        
        List<File> sortedFiles = new ArrayList<File>();
        for (File file : files) {
            if (!file.isHidden()) {
                sortedFiles.add(file);
            }
        }
        
        Collections.sort(sortedFiles, new Comparator<File>() {
            @Override
            public int compare(File f1, File f2) {
                if (f1.isDirectory() && !f2.isDirectory()) {
                    return -1;
                } else if (!f1.isDirectory() && f2.isDirectory()) {
                    return 1;
                } else {
                    return f1.getName().compareToIgnoreCase(f2.getName());
                }
            }
        });
        
        int total = sortedFiles.size();
        for (int i = 0; i < total; i++) {
            File file = sortedFiles.get(i);
            boolean isLastItem = (i == total - 1);
            
            if (file.isDirectory()) {
                printWithHierarchy(depth, isLastItem, "[FOLDER] " + file.getName() + "/");
                scanDirectory(file, depth + 1, isLastItem);
            } else {
                fileCount++;
                String size = formatFileSize(file.length());
                String ext = getFileExtension(file.getName());
                StringBuilder info = new StringBuilder();
                info.append(file.getName());
                if (!ext.isEmpty()) {
                    info.append(" (").append(ext).append(", ").append(size).append(")");
                } else {
                    info.append(" (").append(size).append(")");
                }
                printWithHierarchy(depth, isLastItem, info.toString());
            }
        }
    }
    
    private void printWithHierarchy(int depth, boolean isLast, String text) {
        StringBuilder prefix = new StringBuilder();
        
        for (int i = 0; i < depth; i++) {
            if (i == depth - 1) {
                if (isLast) {
                    prefix.append("└── ");
                } else {
                    prefix.append("├── ");
                }
            } else {
                prefix.append("│   ");
            }
        }
        
        System.out.println(prefix.toString() + text);
    }
    
    private String formatFileSize(long size) {
        if (size < 1024) {
            return size + " B";
        } else if (size < 1024 * 1024) {
            return String.format("%.1f KB", size / 1024.0);
        } else if (size < 1024 * 1024 * 1024) {
            return String.format("%.1f MB", size / (1024.0 * 1024.0));
        } else {
            return String.format("%.1f GB", size / (1024.0 * 1024.0 * 1024.0));
        }
    }
    
    private String getFileExtension(String fileName) {
        int lastDot = fileName.lastIndexOf('.');
        if (lastDot > 0 && lastDot < fileName.length() - 1) {
            return fileName.substring(lastDot + 1).toLowerCase();
        }
        return "";
    }
}