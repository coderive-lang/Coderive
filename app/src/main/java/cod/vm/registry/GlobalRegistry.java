package cod.vm.registry;

import cod.compiler.ast.node.*;
import cod.debug.DebugSystem;
import cod.error.InternalError;
import cod.error.ProgramError;
import cod.vm.handler.IOHandler;
import cod.vm.context.ExecutionContext;
import cod.value.Numeric;
import cod.vm.array.LazyArray;

import java.util.*;

public class GlobalRegistry implements cod.vm.context.GlobalFunctions {
    
    private final Map<String, GlobalFunction> globalFunctions;
    private final NativeRegistry nativeRegistry;
    private final IOHandler ioHandler;
    
    public GlobalRegistry(IOHandler ioHandler, NativeRegistry nativeRegistry) {
        if (ioHandler == null) {
            throw new InternalError("GlobalRegistry constructed with null ioHandler");
        }
        if (nativeRegistry == null) {
            throw new InternalError("GlobalRegistry constructed with null nativeRegistry");
        }
        
        this.ioHandler = ioHandler;
        this.nativeRegistry = nativeRegistry;
        this.globalFunctions = new HashMap<String, GlobalFunction>();
        
        registerGlobalFunctions();
    }
    
    public IOHandler getIO() {
        return ioHandler;
    }
    
    private String asString(Object arg) {
        if (arg instanceof cod.value.NoneValue) {
            throw new cod.error.ProgramError("Cannot output 'none': the value is undecided");
        }
        if (arg == null) {
            return "null";
        }
        if (arg instanceof Boolean) {
            return ((Boolean) arg).booleanValue() ? "true" : "false";
        }
        if (arg instanceof String) {
            return (String) arg;
        }
        if (arg instanceof Literal) {
            Literal lit = (Literal) arg;
            switch (lit.kind) {
                case INT:
                case FLOAT:
                    return lit.value.toString();
                case BOOL:
                    return ((Boolean) lit.value).toString();
                case TEXT:
                    String text = (String) lit.value;
                    if (text.startsWith("\"") && text.endsWith("\"") && text.length() >= 2) {
                        return text.substring(1, text.length() - 1);
                    }
                    return text;
                case NONE:
                    return "null";
                default:
                    return "literal";
            }
        }
        if (arg instanceof Numeric) {
            return arg.toString();
        }
        if (arg instanceof Number) {
            return String.valueOf(arg);
        }
        return String.valueOf(arg);
    }
    
    private List<Object> expandArguments(List<Object> arguments) {
        List<Object> expanded = new ArrayList<Object>();
        if (arguments == null) {
            return expanded;
        }
        for (Object arg : arguments) {
            if (arg instanceof List) {
                for (Object item : (List<?>) arg) {
                    expanded.add(item);
                }
            } else {
                expanded.add(arg);
            }
        }
        return expanded;
    }
    
    private void autoCommitArrays(List<Object> arguments) {
        if (arguments == null) return;
        for (Object arg : arguments) {
            if (arg instanceof LazyArray) {
                LazyArray arr = (LazyArray) arg;
                if (arr.hasPendingUpdates()) {
                    arr.commitUpdates();
                }
            }
        }
    }
    
    private boolean isInOptimizedLoop() {
        ExecutionContext ctx = ExecutionContext.getCurrentContext();
        return ctx != null && ctx.isInOptimizedLoop();
    }
    
    private void recordOptimizedOutput(List<Object> arguments) {
        ExecutionContext ctx = ExecutionContext.getCurrentContext();
        if (ctx != null && ctx.isInOptimizedLoop()) {
            for (Object arg : arguments) {
                ctx.recordOptimizedOutput(arg);
            }
        }
    }
    
    private void registerGlobalFunctions() {
    
         registerGlobal("now", new GlobalFunction() {
            @Override
            public Object execute(final List<Object> arguments) {

                int argCount = arguments != null ? arguments.size() : 0;
                long nanos = System.nanoTime();
                
                if (argCount == 0) {
                    return nanos / 1_000_000.0;
                } else if (argCount == 1) {
                    String unit = asString(arguments.get(0)).toLowerCase();
                    
                    if ("ns".equals(unit) || "nanos".equals(unit)) {
                        return (double) nanos;
                    } else if ("us".equals(unit) || "micros".equals(unit)) {
                        return nanos / 1_000.0;
                    } else if ("ms".equals(unit) || "millis".equals(unit)) {
                        return nanos / 1_000_000.0;
                    } else if ("s".equals(unit) || "sec".equals(unit) || "seconds".equals(unit)) {
                        return nanos / 1_000_000_000.0;
                    } else {
                        throw new ProgramError(
                            "Unknown time unit: '" + unit + "'. Valid units: ns, us, ms, s"
                        );
                    }
                }
                return null;
            }
            
            @Override
            public String getSignature() {
                return "now() -> ms | now(unit) -> now_in_unit";
            }
        });
        
        registerGlobal("out", new GlobalFunction() {
            @Override
            public Object execute(List<Object> arguments) {
                try {
                    if (isInOptimizedLoop()) {
                        recordOptimizedOutput(arguments);
                        return null;
                    }
                    
                    autoCommitArrays(arguments);
                    
                    // Handle no args: output a blank line
                    if (arguments == null || arguments.isEmpty()) {
                        ioHandler.out("");
                        return null;
                    }
                    
                    List<Object> expandedArgs = expandArguments(arguments);
                    
                    // Each argument = one line (with newline)
                    for (Object arg : expandedArgs) {
                        ioHandler.out(asString(arg));
                    }
                    return null;
                } catch (ProgramError e) {
                    throw e;
                } catch (Exception e) {
                    throw new InternalError("out() execution failed", e);
                }
            }
            
            @Override
            public String getSignature() {
                return "out(value) -> value\\n | out(v1, v2, ...) -> each on new line";
            }
        });

        registerGlobal("outs", new GlobalFunction() {
            @Override
            public Object execute(List<Object> arguments) {
                try {
                    if (isInOptimizedLoop()) {
                        recordOptimizedOutput(arguments);
                        return null;
                    }
                    
                    autoCommitArrays(arguments);
                    
                    // Handle no args: output a space! (symmetry with out() which outputs newline)
                    if (arguments == null || arguments.isEmpty()) {
                        ioHandler.outs(" ");
                        return null;
                    }
                    
                    List<Object> expandedArgs = expandArguments(arguments);
                    
                    // Build result with space AFTER EVERY argument (symmetry with out() which has newline after every argument)
                    StringBuilder result = new StringBuilder();
                    for (Object arg : expandedArgs) {
                        result.append(asString(arg));
                        result.append(" ");  // ← Space after EVERY arg!
                    }
                    ioHandler.outs(result.toString());
                    return null;
                } catch (ProgramError e) {
                    throw e;
                } catch (Exception e) {
                    throw new InternalError("outs() execution failed", e);
                }
            }
            
            @Override
            public String getSignature() {
                return "outs(value) -> value | outs(v1, v2, ...) -> space-separated with trailing space";
            }
        });

        
        registerGlobal("in", new GlobalFunction() {
            @Override
            public Object execute(List<Object> arguments) {
                try {
                    int argCount = arguments != null ? arguments.size() : 0;
                    
                    String expectedType = "text";
                    String message = "";
                    
                    if (argCount == 0) {
                        expectedType = "text";
                    } else if (argCount == 1) {
                        expectedType = asString(arguments.get(0));
                    } else if (argCount == 2) {
                        expectedType = asString(arguments.get(0));
                        message = asString(arguments.get(1));
                    } else if (argCount == 3) {
                        expectedType = asString(arguments.get(0));
                        message = asString(arguments.get(1));
                        String source = asString(arguments.get(2));
                        
                        if (!"stdin".equals(source)) {
                            throw new ProgramError("Only 'stdin' source is currently supported for input");
                        }
                    } else {
                        throw new ProgramError("in() takes 0-3 arguments, got " + argCount);
                    }
                    
                    if (!message.isEmpty()) {
                        ioHandler.outs(message);
                    }
                    
                    return ioHandler.readInput(expectedType);
                } catch (ProgramError e) {
                    throw e;
                } catch (Exception e) {
                    throw new InternalError("in() execution failed", e);
                }
            }
            
            @Override
            public String getSignature() {
                return "in() | in(type) | in(type, message) | in(type, message, source) -> value";
            }
        });
    }
    
    private void registerGlobal(String name, GlobalFunction function) {
        if (name == null || name.isEmpty()) {
            throw new InternalError("registerGlobal called with null/empty name");
        }
        if (function == null) {
            throw new InternalError("registerGlobal called with null function");
        }
        
        globalFunctions.put(name, function);
        DebugSystem.debug("GLOBAL", "Registered global function: " + name + " -> " + function.getSignature());
    }
    
    public boolean isGlobal(String functionName) {
        if (functionName == null) {
            return false;
        }
        return globalFunctions.containsKey(functionName) || nativeRegistry.isNative(functionName);
    }
    
    public GlobalFunction getFunction(String name) {
        return globalFunctions.get(name);
    }
    
    public Object executeGlobal(String functionName, List<Object> arguments) {
        if (functionName == null) {
            throw new InternalError("executeGlobal called with null functionName");
        }
        
        GlobalFunction globalFunc = globalFunctions.get(functionName);
        if (globalFunc != null) {
            DebugSystem.debug("GLOBAL", "Executing global function: " + functionName + " with args: " + arguments);
            try {
                return globalFunc.execute(arguments);
            } catch (ProgramError e) {
                throw e;
            } catch (Exception e) {
                throw new InternalError("Global function execution failed: " + functionName, e);
            }
        }
        
        if (nativeRegistry.isNative(functionName)) {
            DebugSystem.debug("GLOBAL", "Executing native as global: " + functionName);
            try {
                return nativeRegistry.executeNative(functionName, arguments);
            } catch (ProgramError e) {
                throw e;
            } catch (Exception e) {
                throw new InternalError("Native execution as global failed: " + functionName, e);
            }
        }
        
        throw new ProgramError("Unknown global function: " + functionName);
    }
    
    public Set<String> getGlobalFunctionNames() {
        Set<String> names = new HashSet<String>();
        names.addAll(globalFunctions.keySet());
        names.addAll(nativeRegistry.getRegisteredNatives());
        return Collections.unmodifiableSet(names);
    }
    
    public interface GlobalFunction {
        Object execute(List<Object> arguments);
        String getSignature();
    }
}