package cod.tools;

import cod.bytecode.Instruction;
import cod.bytecode.Function;
import cod.bytecode.Artifact;

import cod.vm.*;

import cod.umgr.codec.ArtifactCodec;

import java.io.*;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * ArtifactInspector - Bytecode decompiler for Coderive artifacts.
 * Pure library class - no default paths, no interactive prompts.
 * Supports both .codb files and .codc container files.
 */
public final class ArtifactInspector {
    
    private final boolean verbose;
    private final boolean showPseudocode;
    private final boolean statsOnly;
    private final boolean jsonOutput;
    
    private PrintStream out;
    private int totalArtifacts = 0;
    private int totalFunctions = 0;
    private int totalInstructions = 0;
    
    // Opcode names - using Instruction.Opcode constants
    private static final String[] OPCODE_NAMES = new String[256];
    private static final String[] KIND_NAMES = new String[8];
    
    static {
        // Initialize all to UNKNOWN
        for (int i = 0; i < OPCODE_NAMES.length; i++) {
            OPCODE_NAMES[i] = "UNKNOWN_" + i;
        }
        
        // Core TAC
        OPCODE_NAMES[Instruction.Opcode.NOP] = "NOP";
        OPCODE_NAMES[Instruction.Opcode.ASSIGN] = "ASSIGN";
        OPCODE_NAMES[Instruction.Opcode.ADD] = "ADD";
        OPCODE_NAMES[Instruction.Opcode.SUB] = "SUB";
        OPCODE_NAMES[Instruction.Opcode.MUL] = "MUL";
        OPCODE_NAMES[Instruction.Opcode.DIV] = "DIV";
        OPCODE_NAMES[Instruction.Opcode.MOD] = "MOD";
        OPCODE_NAMES[Instruction.Opcode.EQ] = "EQ";
        OPCODE_NAMES[Instruction.Opcode.NE] = "NE";
        OPCODE_NAMES[Instruction.Opcode.GT] = "GT";
        OPCODE_NAMES[Instruction.Opcode.LT] = "LT";
        OPCODE_NAMES[Instruction.Opcode.GTE] = "GTE";
        OPCODE_NAMES[Instruction.Opcode.LTE] = "LTE";
        OPCODE_NAMES[Instruction.Opcode.BRANCH] = "BRANCH";
        OPCODE_NAMES[Instruction.Opcode.BRANCH_IF] = "BRANCH_IF";
        OPCODE_NAMES[Instruction.Opcode.CALL] = "CALL";
        OPCODE_NAMES[Instruction.Opcode.RETURN] = "RET";
        OPCODE_NAMES[Instruction.Opcode.LOAD] = "LOAD";
        OPCODE_NAMES[Instruction.Opcode.STORE] = "STORE";
        OPCODE_NAMES[Instruction.Opcode.RANGE] = "RANGE";
        OPCODE_NAMES[Instruction.Opcode.RANGE_S] = "RANGE_S";
        OPCODE_NAMES[Instruction.Opcode.MAP] = "MAP";
        OPCODE_NAMES[Instruction.Opcode.FILTER] = "FILTER";
        OPCODE_NAMES[Instruction.Opcode.REDUCE] = "REDUCE";
        OPCODE_NAMES[Instruction.Opcode.WHERE] = "WHERE";
        OPCODE_NAMES[Instruction.Opcode.SCAN] = "SCAN";
        OPCODE_NAMES[Instruction.Opcode.ZIP] = "ZIP";
        OPCODE_NAMES[Instruction.Opcode.TAKE] = "TAKE";
        OPCODE_NAMES[Instruction.Opcode.FILTER_MAP] = "FILTER_MAP";
        OPCODE_NAMES[Instruction.Opcode.FILTER_MAP_REDUCE] = "FILTER_MAP_REDUCE";
        OPCODE_NAMES[Instruction.Opcode.LAMBDA] = "LAMBDA";
        OPCODE_NAMES[Instruction.Opcode.CLOSURE] = "CLOSURE";
        OPCODE_NAMES[Instruction.Opcode.ANCESTOR] = "ANCESTOR";
        OPCODE_NAMES[Instruction.Opcode.NEW] = "NEW";
        OPCODE_NAMES[Instruction.Opcode.UNSAFE] = "UNSAFE";
        OPCODE_NAMES[Instruction.Opcode.SELF] = "SELF";
        OPCODE_NAMES[Instruction.Opcode.TCALL] = "TCALL";
        OPCODE_NAMES[Instruction.Opcode.SGET] = "SGET";
        OPCODE_NAMES[Instruction.Opcode.SSET] = "SSET";
        OPCODE_NAMES[Instruction.Opcode.SRET] = "SRET";
        OPCODE_NAMES[Instruction.Opcode.SNPACK] = "SNPACK";
        OPCODE_NAMES[Instruction.Opcode.LGET] = "LGET";
        OPCODE_NAMES[Instruction.Opcode.LSET] = "LSET";
        OPCODE_NAMES[Instruction.Opcode.LCOMMIT] = "LCOMMIT";
        OPCODE_NAMES[Instruction.Opcode.LSIZE] = "LSIZE";
        OPCODE_NAMES[Instruction.Opcode.LSTEP] = "LSTEP";
        OPCODE_NAMES[Instruction.Opcode.LSLICE] = "LSLICE";
        OPCODE_NAMES[Instruction.Opcode.FSEQ] = "FSEQ";
        OPCODE_NAMES[Instruction.Opcode.FCOND] = "FCOND";
        OPCODE_NAMES[Instruction.Opcode.FRECUR] = "FRECUR";
        OPCODE_NAMES[Instruction.Opcode.FFUSE] = "FFUSE";
        OPCODE_NAMES[Instruction.Opcode.FSUM] = "FSUM";
        OPCODE_NAMES[Instruction.Opcode.FSPLIT] = "FSPLIT";
        
        // Optimizer opcodes
        OPCODE_NAMES[Instruction.Opcode.AND] = "AND";
        OPCODE_NAMES[Instruction.Opcode.SHL] = "SHL";
        OPCODE_NAMES[Instruction.Opcode.SHR] = "SHR";
        
        // Native call opcode for fast global dispatch
        OPCODE_NAMES[Instruction.Opcode.NCALL] = "NCALL";
        
        // Kind names
        KIND_NAMES[Instruction.Kinds.NONE] = "NONE";
        KIND_NAMES[Instruction.Kinds.REG] = "REG";
        KIND_NAMES[Instruction.Kinds.IMM] = "IMM";
        KIND_NAMES[Instruction.Kinds.LABEL] = "LABEL";
        KIND_NAMES[Instruction.Kinds.FUNC] = "FUNC";
        KIND_NAMES[Instruction.Kinds.SLOT] = "SLOT";
        KIND_NAMES[Instruction.Kinds.ID] = "ID";
        KIND_NAMES[Instruction.Kinds.LITERAL] = "LIT";
    }
    
    public ArtifactInspector() {
        this(false, true, false, false);
    }
    
    public ArtifactInspector(boolean verbose, boolean showPseudocode, 
                             boolean statsOnly, boolean jsonOutput) {
        this.verbose = verbose;
        this.showPseudocode = showPseudocode;
        this.statsOnly = statsOnly;
        this.jsonOutput = jsonOutput;
        this.out = System.out;
    }
    
    public void setOutputStream(PrintStream out) {
        this.out = out;
    }
    
    public boolean inspect(File file) {
        if (file == null || !file.exists() || !file.isFile()) {
            return false;
        }
        
        String fileName = file.getName();
        
        try {
            if (fileName.endsWith(".codc")) {
                // Handle .codc container - inspect all .codb files inside
                return inspectContainer(file);
            } else if (fileName.endsWith(".codb")) {
                // Handle single .codb file
                return inspectSingleFile(file);
            } else {
                return false;
            }
        } catch (IOException e) {
            if (verbose) {
                e.printStackTrace();
            }
            return false;
        }
    }
    
    private boolean inspectContainer(File container) throws IOException {
        boolean anySuccess = false;
        ZipInputStream zis = null;
        
        try {
            zis = new ZipInputStream(new BufferedInputStream(new FileInputStream(container)));
            ZipEntry entry;
            while ((entry = zis.getNextEntry()) != null) {
                if (entry.getName().endsWith(".codb")) {
                    // Read entry data
                    ByteArrayOutputStream baos = new ByteArrayOutputStream();
                    byte[] buffer = new byte[8192];
                    int len;
                    while ((len = zis.read(buffer)) != -1) {
                        baos.write(buffer, 0, len);
                    }
                    
                    // Parse compiled artifact from bytes
                    ByteArrayInputStream bais = new ByteArrayInputStream(baos.toByteArray());
                    DataInputStream dis = new DataInputStream(bais);
                    Artifact artifact = ArtifactCodec.readArtifact(dis);
                    dis.close();
                    
                    if (artifact != null) {
                        printArtifact(entry.getName(), artifact);
                        totalArtifacts++;
                        anySuccess = true;
                    }
                }
            }
        } finally {
            if (zis != null) {
                try { zis.close(); } catch (IOException ignored) {}
            }
        }
        
        return anySuccess;
    }
    
    private boolean inspectSingleFile(File file) throws IOException {
        try (FileInputStream fis = new FileInputStream(file);
             DataInputStream dis = new DataInputStream(fis)) {
            Artifact artifact = ArtifactCodec.readArtifact(dis);
            
            if (artifact == null) {
                return false;
            }
            
            printArtifact(file.getName(), artifact);
            totalArtifacts++;
            return true;
        }
    }
    
    public int inspectDirectory(File dir, boolean recursive) {
        if (dir == null || !dir.exists() || !dir.isDirectory()) {
            return 0;
        }
        
        int count = 0;
        File[] files = dir.listFiles();
        if (files == null) return 0;
        
        for (File file : files) {
            if (file.isDirectory() && recursive) {
                count += inspectDirectory(file, recursive);
            } else if (file.getName().endsWith(".codb") || file.getName().endsWith(".codc")) {
                if (inspect(file)) count++;
            }
        }
        return count;
    }
    
    public void printStats() {
        if (jsonOutput) {
            out.println("{");
            out.println("  \"totalArtifacts\": " + totalArtifacts + ",");
            out.println("  \"totalFunctions\": " + totalFunctions + ",");
            out.println("  \"totalInstructions\": " + totalInstructions);
            out.println("}");
        } else {
            out.println();
            out.println("============================================================");
            out.println("INSPECTION SUMMARY");
            out.println("============================================================");
            out.println("  Artifacts inspected: " + totalArtifacts);
            out.println("  Total functions:     " + totalFunctions);
            out.println("  Total instructions:  " + totalInstructions);
            out.println("============================================================");
        }
    }
    
    public void resetStats() {
        totalArtifacts = 0;
        totalFunctions = 0;
        totalInstructions = 0;
    }
    
    public int getTotalArtifacts() { return totalArtifacts; }
    public int getTotalFunctions() { return totalFunctions; }
    public int getTotalInstructions() { return totalInstructions; }
    
    private void printArtifact(String name, Artifact artifact) {
        if (jsonOutput) {
            printArtifactJson(name, artifact);
        } else {
            printArtifactText(name, artifact);
        }
        
        if (artifact.functions != null) {
            totalFunctions += artifact.functions.size();
        }
    }
    
    private void printArtifactText(String name, Artifact artifact) {
        out.println();
        out.println("┌─────────────────────────────────────────────────────────────┐");
        String displayName = name.length() > 55 ? name.substring(0, 52) + "..." : name;
        out.printf("│ COMPILED UNIT: %-55s│\n", displayName);
        out.println("├─────────────────────────────────────────────────────────────┤");
        out.println("│ Unit:       " + padRight(safe(artifact.unitName), 48) + "│");
        out.println("│ Class:      " + padRight(safe(artifact.className), 48) + "│");
        if (artifact.functions != null) {
            out.println("│ Functions:  " + padRight(String.valueOf(artifact.functions.size()), 48) + "│");
        }
        if (artifact.sourceHash != null) {
            String hash = artifact.sourceHash.length() > 40 ? artifact.sourceHash.substring(0, 37) + "..." : artifact.sourceHash;
            out.println("│ SourceHash: " + padRight(hash, 48) + "│");
        }
        if (artifact.timestamp > 0) {
            out.println("│ Timestamp:  " + padRight(String.valueOf(artifact.timestamp), 48) + "│");
        }
        out.println("└─────────────────────────────────────────────────────────────┘");
        
        if (!statsOnly) {
            decompileUnit(artifact);
        }
    }
    
    private void printArtifactJson(String name, Artifact artifact) {
        out.println("{");
        out.println("  \"fileName\": \"" + escapeJson(name) + "\",");
        out.println("  \"unitName\": \"" + escapeJson(artifact.unitName) + "\",");
        out.println("  \"className\": \"" + escapeJson(artifact.className) + "\",");
        if (artifact.sourceHash != null) {
            out.println("  \"sourceHash\": \"" + escapeJson(artifact.sourceHash) + "\",");
        }
        out.println("  \"timestamp\": " + artifact.timestamp + ",");
        if (artifact.functions != null) {
            out.println("  \"functions\": [");
            for (int i = 0; i < artifact.functions.size(); i++) {
                Function fn = artifact.functions.get(i);
                out.println("    {");
                out.println("      \"name\": \"" + escapeJson(fn.name) + "\",");
                out.println("      \"instructions\": " + fn.instructionCount);
                out.println("    }" + (i < artifact.functions.size() - 1 ? "," : ""));
            }
            out.println("  ]");
        }
        out.println("}");
    }
    
    private void decompileUnit(Artifact artifact) {
        out.println();
        out.println("╔═══════════════════════════════════════════════════════════════╗");
        out.println("║ BYTECODE DECOMPILATION                                        ║");
        out.println("╚═══════════════════════════════════════════════════════════════╝");
        
        if (artifact.entryFunction != null) {
            out.println("Entry point: " + artifact.entryFunction);
            out.println();
        }
        
        if (artifact.getLiteralCount() > 0 && verbose) {
            out.println("Literal table:");
            for (int i = 0; i < artifact.getLiteralCount(); i++) {
                String literal = artifact.getLiteral(i);
                out.println("  [" + i + "] \"" + literal + "\"");
            }
            out.println();
        }
        
        for (Function fn : artifact.functions) {
            decompileFunction(artifact, fn);
            out.println();
        }
    }
    
    private void decompileFunction(Artifact artifact, Function fn) {
        totalInstructions += fn.instructionCount;
        
        out.println("┌───────────────────────────────────────────────────────────────┐");
        out.println("│ FUNCTION: " + fn.name);
        out.println("├───────────────────────────────────────────────────────────────┤");
        
        if (fn.parameters != null && fn.parameters.length > 0) {
            StringBuilder params = new StringBuilder();
            for (int i = 0; i < fn.parameters.length; i++) {
                if (i > 0) params.append(", ");
                String name = artifact.registerTable.getName(fn.parameters[i]);
                params.append(name != null ? name : ("p" + fn.parameters[i]));
            }
            out.println("│ Parameters: " + params.toString());
        } else {
            out.println("│ Parameters: none");
        }
        
        out.println("│ Instructions: " + fn.instructionCount);
        out.println("├───────────────────────────────────────────────────────────────┤");
        out.println("│ [DISASSEMBLY]");
        
        for (int i = 0; i < fn.instructionCount; i++) {
            disassembleInstruction(artifact, fn, i);
        }
        
        if (showPseudocode) {
            out.println("├───────────────────────────────────────────────────────────────┤");
            out.println("│ [PSEUDOCODE]");
            generatePseudocode(artifact, fn);
        }
        
        out.println("└───────────────────────────────────────────────────────────────┘");
    }
    
    private void disassembleInstruction(Artifact artifact, Function fn, int pc) {
        int opcode = fn.op(pc);
        int dest = fn.dest(pc);
        
        int kind0 = fn.kind(pc, 0);
        int kind1 = fn.kind(pc, 1);
        int kind2 = fn.kind(pc, 2);
        
        int val0 = fn.value(pc, 0);
        int val1 = fn.value(pc, 1);
        int val2 = fn.value(pc, 2);
        
        String opName = (opcode >= 0 && opcode < OPCODE_NAMES.length) ? OPCODE_NAMES[opcode] : "UNKNOWN_" + opcode;
        
        out.printf("  %04d: %-12s", pc, opName);
        
        if (dest >= 0) {
            String destName = artifact.registerTable.getName(dest);
            out.print(" " + (destName != null ? destName : ("r" + dest)));
        }
        
        out.print(formatOperand(artifact, kind0, val0));
        out.print(formatOperand(artifact, kind1, val1));
        out.print(formatOperand(artifact, kind2, val2));
        out.println();
        
        if (verbose) {
            out.printf("        ; kinds: %s, %s, %s\n", 
                getKindName(kind0), getKindName(kind1), getKindName(kind2));
        }
    }
    
    private String formatOperand(Artifact artifact, int kind, int value) {
        if (kind == Instruction.Kinds.NONE) return "";
        
        switch (kind) {
            case Instruction.Kinds.REG:
                String name = artifact.registerTable.getName(value);
                return " " + (name != null ? name : ("r" + value));
            case Instruction.Kinds.IMM:
                return " " + value;
            case Instruction.Kinds.LABEL:
                return " L" + value;
            case Instruction.Kinds.FUNC:
                String func = artifact.registerTable.getName(value);
                return " @func:" + (func != null ? func : String.valueOf(value));
            case Instruction.Kinds.SLOT:
                String slot = artifact.registerTable.getName(value);
                return " %" + (slot != null ? slot : String.valueOf(value));
            case Instruction.Kinds.ID:
                String id = artifact.registerTable.getName(value);
                if (id != null && (id.startsWith("#NUM#") || id.startsWith("#FLT#"))) {
                    return " \"" + id.substring(5) + "\"";
                }
                return " \"" + (id != null ? id : String.valueOf(value)) + "\"";
            case Instruction.Kinds.LITERAL:
                return " lit:" + value;
            default:
                return " ?" + value;
        }
    }
    
    private String getKindName(int kind) {
        if (kind >= 0 && kind < KIND_NAMES.length) {
            return KIND_NAMES[kind];
        }
        return "UNKNOWN";
    }
    
    private void generatePseudocode(Artifact artifact, Function fn) {
        for (int i = 0; i < fn.instructionCount; i++) {
            String pseudo = instructionToPseudo(artifact, fn, i);
            if (pseudo != null) {
                out.println("  " + pseudo);
            }
        }
    }
    
    private String instructionToPseudo(Artifact artifact, Function fn, int pc) {
        int opcode = fn.op(pc);
        int dest = fn.dest(pc);
        String destName = null;
        if (dest >= 0) {
            String name = artifact.registerTable.getName(dest);
            destName = name != null ? name : ("r" + dest);
        }
        
        int kind0 = fn.kind(pc, 0);
        int kind1 = fn.kind(pc, 1);
        int kind2 = fn.kind(pc, 2);
        
        int val0 = fn.value(pc, 0);
        int val1 = fn.value(pc, 1);
        int val2 = fn.value(pc, 2);
        
        String op0 = formatOperandForPseudo(artifact, kind0, val0);
        String op1 = formatOperandForPseudo(artifact, kind1, val1);
        String op2 = formatOperandForPseudo(artifact, kind2, val2);
        
        switch (opcode) {
            case Instruction.Opcode.ASSIGN:
                if (destName != null) return destName + " = " + op0 + ";";
                return null;
            case Instruction.Opcode.ADD:
                if (destName != null) return destName + " = " + op0 + " + " + op1 + ";";
                return null;
            case Instruction.Opcode.SUB:
                if (destName != null) return destName + " = " + op0 + " - " + op1 + ";";
                return null;
            case Instruction.Opcode.MUL:
                if (destName != null) return destName + " = " + op0 + " * " + op1 + ";";
                return null;
            case Instruction.Opcode.DIV:
                if (destName != null) return destName + " = " + op0 + " / " + op1 + ";";
                return null;
            case Instruction.Opcode.MOD:
                if (destName != null) return destName + " = " + op0 + " % " + op1 + ";";
                return null;
            case Instruction.Opcode.AND:
                if (destName != null) return destName + " = " + op0 + " & " + op1 + ";";
                return null;
            case Instruction.Opcode.SHL:
                if (destName != null) return destName + " = " + op0 + " << " + op1 + ";";
                return null;
            case Instruction.Opcode.SHR:
                if (destName != null) return destName + " = " + op0 + " >>> " + op1 + ";";
                return null;
            case Instruction.Opcode.EQ:
                if (destName != null) return destName + " = (" + op0 + " == " + op1 + ");";
                return null;
            case Instruction.Opcode.NE:
                if (destName != null) return destName + " = (" + op0 + " != " + op1 + ");";
                return null;
            case Instruction.Opcode.GT:
                if (destName != null) return destName + " = (" + op0 + " > " + op1 + ");";
                return null;
            case Instruction.Opcode.LT:
                if (destName != null) return destName + " = (" + op0 + " < " + op1 + ");";
                return null;
            case Instruction.Opcode.GTE:
                if (destName != null) return destName + " = (" + op0 + " >= " + op1 + ");";
                return null;
            case Instruction.Opcode.LTE:
                if (destName != null) return destName + " = (" + op0 + " <= " + op1 + ");";
                return null;
            case Instruction.Opcode.BRANCH:
                return "goto L" + op0 + ";";
            case Instruction.Opcode.BRANCH_IF:
                return "if (" + op0 + ") goto L" + op1 + ";";
            case Instruction.Opcode.CALL:
                if (destName != null) {
                    if (op1.isEmpty()) return destName + " = " + op0 + "();";
                    return destName + " = " + op0 + "(" + op1 + ");";
                }
                return null;
            case Instruction.Opcode.NCALL:
                if (destName != null) {
                    if (op1.isEmpty()) return destName + " = native " + op0 + "();";
                    return destName + " = native " + op0 + "(" + op1 + ");";
                }
                return null;
            case Instruction.Opcode.RETURN:
                return "return " + op0 + ";";
            case Instruction.Opcode.LOAD:
                if (destName != null) return destName + " = " + op0 + "." + op1 + ";";
                return null;
            case Instruction.Opcode.LGET:
                if (destName != null) return destName + " = " + op0 + "[" + op1 + "];";
                return null;
            case Instruction.Opcode.LSET:
                return op0 + "[" + op1 + "] = " + op2 + ";";
            case Instruction.Opcode.SRET:
                return "return slots;";
            default:
                return null;
        }
    }
    
    private String formatOperandForPseudo(Artifact artifact, int kind, int value) {
        switch (kind) {
            case Instruction.Kinds.REG:
                String name = artifact.registerTable.getName(value);
                return name != null ? name : ("r" + value);
            case Instruction.Kinds.IMM:
                return String.valueOf(value);
            case Instruction.Kinds.LABEL:
                return "L" + value;
            case Instruction.Kinds.FUNC:
                String func = artifact.registerTable.getName(value);
                return func != null ? func : ("func_" + value);
            case Instruction.Kinds.SLOT:
                String slot = artifact.registerTable.getName(value);
                return "%" + (slot != null ? slot : String.valueOf(value));
            case Instruction.Kinds.ID:
                String id = artifact.registerTable.getName(value);
                if (id != null && (id.startsWith("#NUM#") || id.startsWith("#FLT#"))) {
                    return id.substring(5);
                }
                return "\"" + (id != null ? id : String.valueOf(value)) + "\"";
            case Instruction.Kinds.LITERAL:
                return "lit:" + value;
            default:
                return "";
        }
    }
    
    private String padRight(String s, int length) {
        if (s == null) s = "";
        if (s.length() >= length) return s.substring(0, length);
        StringBuilder sb = new StringBuilder(s);
        for (int i = s.length(); i < length; i++) sb.append(' ');
        return sb.toString();
    }
    
    private String safe(String s) {
        return s != null ? s : "<null>";
    }
    
    private String escapeJson(String s) {
        if (s == null) return "";
        return s.replace("\\", "\\\\")
                .replace("\"", "\\\"")
                .replace("\n", "\\n")
                .replace("\r", "\\r")
                .replace("\t", "\\t");
    }
}