package cod.umgr.index;

import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

public class UnitIndex {

    private final String unit;
    private final Map<String, String> classToFile;
    private final Map<String, String> classToHash;   // NEW
    private final Map<String, String> moduleToFile;
    private final Set<String> parsedFiles;

    public UnitIndex(String unit) {
        this.unit = unit;
        this.classToFile = new LinkedHashMap<String, String>();
        this.classToHash = new LinkedHashMap<String, String>();
        this.moduleToFile = new LinkedHashMap<String, String>();
        this.parsedFiles = new HashSet<String>();
    }

    public String getUnit() {
        return unit;
    }

    public boolean isEmpty() {
        return classToFile.isEmpty() && moduleToFile.isEmpty();
    }

    public int size() {
        return classToFile.size();
    }

    public int moduleCount() {
        return moduleToFile.size();
    }

    public void add(String className, String fileName) {
        classToFile.put(className, fileName);
    }

    public void add(String className, String fileName, String sourceHash) {
        classToFile.put(className, fileName);
        if (sourceHash != null) {
            classToHash.put(className, sourceHash);
        }
    }

    public String getFile(String className) {
        return classToFile.get(className);
    }

    public String getSourceHash(String className) {
        return classToHash.get(className);
    }

    public boolean hasClass(String className) {
        return classToFile.containsKey(className);
    }

    public Set<String> getClasses() {
        return new HashSet<String>(classToFile.keySet());
    }

    public Set<String> getClassNamesInFile(String fileName) {
        Set<String> result = new HashSet<String>();
        for (Map.Entry<String, String> entry : classToFile.entrySet()) {
            if (entry.getValue().equals(fileName)) {
                result.add(entry.getKey());
            }
        }
        return result;
    }

    public void addModule(String moduleName, String fileName) {
        moduleToFile.put(moduleName, fileName);
    }

    public String getModuleFile(String moduleName) {
        return moduleToFile.get(moduleName);
    }

    public boolean hasModule(String moduleName) {
        return moduleToFile.containsKey(moduleName);
    }

    public Set<String> getModules() {
        return new HashSet<String>(moduleToFile.keySet());
    }

    public Set<String> getAllFiles() {
        Set<String> files = new HashSet<String>();
        files.addAll(classToFile.values());
        files.addAll(moduleToFile.values());
        return files;
    }

    public void markParsed(String fileName) {
        parsedFiles.add(fileName);
    }

    public boolean isParsed(String fileName) {
        return parsedFiles.contains(fileName);
    }

    public Set<String> getParsedFiles() {
        return new HashSet<String>(parsedFiles);
    }

    public String serialize() {
        StringBuilder sb = new StringBuilder();
        sb.append("unit ").append(unit).append("\n");
        sb.append("toolchain ").append(cod.umgr.SourceHash.toolchainId()).append("\n");

        sb.append("classes:\n");
        for (Map.Entry<String, String> entry : classToFile.entrySet()) {
            sb.append("  ").append(entry.getKey()).append(": ").append(entry.getValue());
            String hash = classToHash.get(entry.getKey());
            if (hash != null) {
                sb.append(" sha1:").append(hash);
            }
            sb.append("\n");
        }

        sb.append("modules:\n");
        for (Map.Entry<String, String> entry : moduleToFile.entrySet()) {
            sb.append("  ").append(entry.getKey()).append(": ").append(entry.getValue()).append("\n");
        }

        sb.append("parsed:\n");
        for (String file : parsedFiles) {
            sb.append("  ").append(file).append("\n");
        }

        return sb.toString();
    }

    public static UnitIndex deserialize(String content) {
        if (content == null || content.trim().isEmpty()) {
            return null;
        }

        String[] lines = content.split("\n");
        String unit = null;
        UnitIndex index = null;
        String section = null;

        // An index written by a different compiler/VM is stale: discard it so units rebuild.
        String stamp = null;
        for (String l : lines) {
            if (l.trim().startsWith("toolchain ")) { stamp = l.trim().substring("toolchain ".length()).trim(); break; }
        }
        if (stamp == null || !stamp.equals(cod.umgr.SourceHash.toolchainId())) {
            return null;
        }

        for (String line : lines) {
            line = line.trim();
            if (line.isEmpty()) {
                continue;
            }

            if (line.startsWith("unit ")) {
                unit = line.substring(5).trim();
                index = new UnitIndex(unit);
            } else if (line.equals("classes:")) {
                section = "classes";
            } else if (line.equals("modules:")) {
                section = "modules";
            } else if (line.equals("parsed:")) {
                section = "parsed";
            } else if (section != null && line.startsWith("  ")) {
                String contentLine = line.substring(2);
                if (section.equals("classes")) {
                    // Format: "ClassName: FileName.cod sha1:HASH"
                    int colon = contentLine.indexOf(':');
                    if (colon > 0) {
                        String className = contentLine.substring(0, colon).trim();
                        String rest = contentLine.substring(colon + 1).trim();
                        
                        int shaIdx = rest.indexOf(" sha1:");
                        if (shaIdx >= 0) {
                            String fileName = rest.substring(0, shaIdx).trim();
                            String sourceHash = rest.substring(shaIdx + 6).trim();
                            if (index != null && !sourceHash.isEmpty()) {
                                index.add(className, fileName, sourceHash);
                            }
                        }
                    }
                } else if (section.equals("modules")) {
                    int colon = contentLine.indexOf(':');
                    if (colon > 0) {
                        String moduleName = contentLine.substring(0, colon).trim();
                        String fileName = contentLine.substring(colon + 1).trim();
                        if (index != null) {
                            index.addModule(moduleName, fileName);
                        }
                    }
                } else if (section.equals("parsed")) {
                    if (index != null) {
                        index.markParsed(contentLine);
                    }
                }
            }
        }

        return index;
    }
}