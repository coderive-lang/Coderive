package cod.build;

import cod.compiler.ast.node.Decl;
import cod.compiler.ast.node.Method;
import cod.compiler.ast.node.Program;
import cod.compiler.ast.node.Type;
import cod.compiler.ast.node.ImportSpec;
import java.util.List;

public class ImportResult {

    public final ImportSpec.ImportType type;
    public final Type classType;
    public final Method method;
    public final Decl field;  // Changed from Field
    public final List<Type> types;
    public final Program program;
    public final List<ImportResult> children;
    public final ImportSpec spec;

    private ImportResult(ImportSpec.ImportType type, Type classType, Method method, Decl field,
                         List<Type> types, Program program,
                         List<ImportResult> children, ImportSpec spec) {
        this.type = type;
        this.classType = classType;
        this.method = method;
        this.field = field;
        this.types = types;
        this.program = program;
        this.children = children;
        this.spec = spec;
    }

    public static ImportResult classResult(Type classType, ImportSpec spec) {
        return new ImportResult(ImportSpec.ImportType.CLASS, classType, null, null, null, null, null, spec);
    }

    public static ImportResult methodResult(Method method, ImportSpec spec) {
        return new ImportResult(ImportSpec.ImportType.METHOD, null, method, null, null, null, null, spec);
    }

    public static ImportResult fieldResult(Decl field, ImportSpec spec) {
        return new ImportResult(ImportSpec.ImportType.FIELD, null, null, field, null, null, null, spec);
    }

    public static ImportResult moduleWildcardResult(List<Type> types, Program program, ImportSpec spec) {
        return new ImportResult(ImportSpec.ImportType.MODULE_WILDCARD, null, null, null, types, program, null, spec);
    }

    public static ImportResult nestedResult(List<ImportResult> children, ImportSpec spec) {
        return new ImportResult(ImportSpec.ImportType.NESTED, null, null, null, null, null, children, spec);
    }

    public boolean isClass() {
        return type == ImportSpec.ImportType.CLASS;
    }

    public boolean isMethod() {
        return type == ImportSpec.ImportType.METHOD;
    }

    public boolean isField() {
        return type == ImportSpec.ImportType.FIELD;
    }

    public boolean isModuleWildcard() {
        return type == ImportSpec.ImportType.MODULE_WILDCARD;
    }

    public boolean isNested() {
        return type == ImportSpec.ImportType.NESTED;
    }

    public boolean isSuccessful() {
        return classType != null || method != null || field != null || types != null || children != null;
    }

    public Type getClassType() {
        if (type != ImportSpec.ImportType.CLASS) {
            throw new IllegalStateException("Not a class import");
        }
        return classType;
    }

    public Method getMethod() {
        if (type != ImportSpec.ImportType.METHOD) {
            throw new IllegalStateException("Not a method import");
        }
        return method;
    }

    public Decl getField() {
        if (type != ImportSpec.ImportType.FIELD) {
            throw new IllegalStateException("Not a field import");
        }
        return field;
    }

    public List<Type> getTypes() {
        if (type != ImportSpec.ImportType.MODULE_WILDCARD) {
            throw new IllegalStateException("Not a module wildcard import");
        }
        return types;
    }

    public List<ImportResult> getChildren() {
        if (type != ImportSpec.ImportType.NESTED) {
            throw new IllegalStateException("Not a nested import");
        }
        return children;
    }

    public String toString() {
        return "ImportResult{type=" + type +
               ", classType=" + (classType != null ? classType.name : "null") +
               ", method=" + (method != null ? method.methodName : "null") +
               ", field=" + (field != null ? field.name : "null") + "}";
    }
}