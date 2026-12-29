package cod.compiler.ast.node;

import java.util.ArrayList;
import java.util.List;

public class ImportSpec {

    public enum ImportType {
        CLASS,
        METHOD,
        FIELD,
        MODULE_WILDCARD,
        NESTED,
        RELATIVE
    }

    public final ImportType type;
    public final String unit;
    public final String module;
    public final String className;
    public final String itemName;
    public final List<String> paramTypes;
    public final List<ImportSpec> children;
    public final String fullPath;
    public final int level;
    public final String relativePath;

    private ImportSpec(ImportType type, String unit, String module, String className,
                       String itemName, List<String> paramTypes,
                       List<ImportSpec> children, String fullPath,
                       int level, String relativePath) {
        this.type = type;
        this.unit = unit;
        this.module = module;
        this.className = className;
        this.itemName = itemName;
        this.paramTypes = paramTypes != null ? new ArrayList<String>(paramTypes) : null;
        this.children = children != null ? new ArrayList<ImportSpec>(children) : null;
        this.fullPath = fullPath;
        this.level = level;
        this.relativePath = relativePath;
    }

    public static ImportSpec classImport(String unit, String module, String className) {
        String fullPath = unit + "." + module + "." + className;
        return new ImportSpec(ImportType.CLASS, unit, module, null, className, null, null, fullPath, 0, null);
    }

    public static ImportSpec methodImport(String unit, String module, String className,
                                          String methodName, List<String> paramTypes) {
        String fullPath = unit + "." + module + "." + className + "." + methodName + "()";
        List<String> types = paramTypes != null ? new ArrayList<String>(paramTypes) : new ArrayList<String>();
        return new ImportSpec(ImportType.METHOD, unit, module, className, methodName, types, null, fullPath, 0, null);
    }

    public static ImportSpec functionImport(String unit, String module, String functionName,
                                            List<String> paramTypes) {
        String fullPath = unit + "." + module + "." + functionName + "()";
        List<String> types = paramTypes != null ? new ArrayList<String>(paramTypes) : new ArrayList<String>();
        return new ImportSpec(ImportType.METHOD, unit, module, null, functionName, types, null, fullPath, 0, null);
    }

    public static ImportSpec fieldImport(String unit, String module, String className,
                                         String fieldName) {
        String fullPath = unit + "." + module + "." + className + "." + fieldName;
        return new ImportSpec(ImportType.FIELD, unit, module, className, fieldName, null, null, fullPath, 0, null);
    }

    public static ImportSpec moduleFieldImport(String unit, String module, String fieldName) {
        String fullPath = unit + "." + module + "." + fieldName;
        return new ImportSpec(ImportType.FIELD, unit, module, null, fieldName, null, null, fullPath, 0, null);
    }

    public static ImportSpec moduleWildcard(String unit, String module) {
        String fullPath = unit + "." + module + ".*";
        return new ImportSpec(ImportType.MODULE_WILDCARD, unit, module, null, null, null, null, fullPath, 0, null);
    }

    public static ImportSpec moduleGroupWildcard(String unit, List<String> modules) {
        StringBuilder sb = new StringBuilder();
        sb.append(unit).append(".[");
        for (int i = 0; i < modules.size(); i++) {
            if (i > 0) {
                sb.append(", ");
            }
            sb.append(modules.get(i));
        }
        sb.append("].*");
        String fullPath = sb.toString();
        return new ImportSpec(ImportType.MODULE_WILDCARD, unit, null, null, null, null, null, fullPath, 0, null);
    }

    public static ImportSpec nested(String unit, String module, List<ImportSpec> children) {
        String fullPath = unit + "." + module;
        return new ImportSpec(ImportType.NESTED, unit, module, null, null, null, children, fullPath, 0, null);
    }

    public static ImportSpec relative(int level, String relativePath) {
        String fullPath = "^" + level + " " + relativePath;
        return new ImportSpec(ImportType.RELATIVE, null, null, null, null, null, null, fullPath, level, relativePath);
    }

    public boolean isClass() {
        return type == ImportType.CLASS;
    }

    public boolean isMethod() {
        return type == ImportType.METHOD;
    }

    public boolean isField() {
        return type == ImportType.FIELD;
    }

    public boolean isModuleWildcard() {
        return type == ImportType.MODULE_WILDCARD;
    }

    public boolean isNested() {
        return type == ImportType.NESTED;
    }

    public boolean isRelative() {
        return type == ImportType.RELATIVE;
    }

    public boolean isTopLevelFunction() {
        return type == ImportType.METHOD && className == null;
    }

    public boolean isClassMethod() {
        return type == ImportType.METHOD && className != null;
    }

    public boolean isTopLevelField() {
        return type == ImportType.FIELD && className == null;
    }

    public boolean isClassField() {
        return type == ImportType.FIELD && className != null;
    }

    public boolean isModuleGroupWildcard() {
        return type == ImportType.MODULE_WILDCARD && module == null;
    }

    public String getMethodSignature() {
        if (itemName == null || type != ImportType.METHOD) {
            return null;
        }
        StringBuilder sb = new StringBuilder(itemName);
        sb.append("(");
        if (paramTypes != null) {
            for (int i = 0; i < paramTypes.size(); i++) {
                if (i > 0) {
                    sb.append(", ");
                }
                sb.append(paramTypes.get(i));
            }
        }
        sb.append(")");
        return sb.toString();
    }

    public String getDisplayName() {
        if (type == ImportType.CLASS) {
            return "class " + itemName;
        }
        if (type == ImportType.METHOD) {
            if (className != null) {
                return "method " + className + "." + getMethodSignature();
            }
            return "function " + getMethodSignature();
        }
        if (type == ImportType.FIELD) {
            if (className != null) {
                return "field " + className + "." + itemName;
            }
            return "field " + itemName;
        }
        if (type == ImportType.MODULE_WILDCARD) {
            if (module != null) {
                return "module " + unit + "." + module + ".*";
            }
            return "modules " + unit + ".*";
        }
        if (type == ImportType.RELATIVE) {
            return "relative ^" + level + " " + relativePath;
        }
        return "nested";
    }

    public String toString() {
        return "ImportSpec{type=" + type + ", fullPath='" + fullPath + "'}";
    }
}