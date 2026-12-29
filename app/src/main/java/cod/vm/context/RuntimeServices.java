package cod.vm.context;

import cod.build.ImportResolver;
import cod.compiler.ast.node.Method;
import cod.compiler.ast.node.MethodCall;
import cod.compiler.ast.node.Program;
import cod.runtime.ObjectInstance;
import java.util.Map;
import java.util.Set;

/** Runtime services the interpreter needs; implemented by the VM entry point. */
public interface RuntimeServices {
    Evaluator getInterpreter();
    Program getCurrentProgram();
    ImportResolver getImportResolver();
    ConstructorAccess getConstructorResolver();
    GlobalFunctions getGlobalRegistry();
    boolean shouldReturnEarly(Map<String, Object> slotValues, Set<String> slotsInCurrentPath);
    Object evalMethodCall(MethodCall call, ObjectInstance obj, Map<String, Object> locals, Method methodParam);
    Object handleNativeMethod(Method node, MethodCall call);
}
