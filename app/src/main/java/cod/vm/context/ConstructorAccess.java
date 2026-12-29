package cod.vm.context;

import cod.compiler.ast.node.ConstructorCall;
import cod.compiler.ast.node.Method;
import cod.compiler.ast.node.Type;
import cod.runtime.ObjectInstance;

/** The constructor-resolution services the interpreter and handlers use. */
public interface ConstructorAccess {
    Type findParentType(Type childType, ExecutionContext ctx);
    Object getFieldFromHierarchy(Type type, String fieldName, ExecutionContext ctx);
    /** Reads a field of a specific object, after the visibility check. Null if the type has no such field. */
    Object readField(ObjectInstance target, String fieldName, ExecutionContext ctx);
    /** Writes a field of a specific object: visibility check, then mutability check. */
    void writeField(ObjectInstance target, String fieldName, Object value, ExecutionContext ctx);
    /** Throws a ProgramError if the calling class may not see fieldName of type. */
    void checkFieldAccess(Type type, String fieldName, ExecutionContext ctx);
    Method findMethodInHierarchy(Type type, String methodName, ExecutionContext ctx);
    ObjectInstance resolveAndCreate(ConstructorCall call, ExecutionContext ctx);
}
