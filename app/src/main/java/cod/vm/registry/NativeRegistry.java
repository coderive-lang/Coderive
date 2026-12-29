// NativeRegistry.java - updated to handle Literal
package cod.vm.registry;


import cod.compiler.ast.node.*;
import cod.debug.DebugSystem;
import cod.error.InternalError;
import cod.error.ProgramError;

import java.util.*;

public class NativeRegistry {
    
    private final Map<String, NativeMethod> nativeMethods;
    
    public NativeRegistry() {
        this.nativeMethods = new HashMap<String, NativeMethod>();
        registerNatives();
    }
    
    private String asString(Object arg) {
        if (arg instanceof String) {
            return (String) arg;
        }
        if (arg instanceof Literal) {
            Literal lit = (Literal) arg;
            if (lit.kind == Literal.Kind.TEXT) {
                String text = lit.getTextValue();
                if (text.startsWith("\"") && text.endsWith("\"") && text.length() >= 2) {
                    return text.substring(1, text.length() - 1);
                }
                return text;
            }
            return lit.toString();
        }
        return String.valueOf(arg);
    }
    
    private void registerNatives() {
        registerMethod("now", new NativeMethod() {
            @Override
            public Object execute(List<Object> arguments) {
                try {
                    int argCount = arguments != null ? arguments.size() : 0;
                    long nanos = System.nanoTime();
                    
                    if (argCount == 0) {
                        // Return Long object (still boxed, but lighter than Numeric)
                        return nanos;
                    } else if (argCount == 1) {
                        String unit = asString(arguments.get(0)).toLowerCase();
                        
                        if ("ns".equals(unit) || "nanos".equals(unit)) {
                            return nanos;
                        } else if ("us".equals(unit) || "micros".equals(unit)) {
                            return nanos / 1000.0;  // Double
                        } else if ("ms".equals(unit) || "millis".equals(unit)) {
                            return nanos / 1_000_000.0;  // Double
                        } else if ("s".equals(unit) || "sec".equals(unit) || "seconds".equals(unit)) {
                            return nanos / 1_000_000_000.0;  // Double
                        } else {
                            throw new ProgramError(
                                "Unknown time unit: '" + unit + "'. Valid units: ns, us, ms, s"
                            );
                        }
                    } else {
                        throw new ProgramError("now() takes 0 or 1 argument, got " + argCount);
                    }
                    
                } catch (ProgramError e) {
                    throw e;
                } catch (Exception e) {
                    throw new InternalError("now() native execution failed", e);
                }
            }
            
            @Override
            public String getSignature() {
                return "now() -> ns | now(unit) -> time_in_unit";
            }
        });
    }
    
    private void registerMethod(String name, NativeMethod method) {
        if (name == null || name.isEmpty()) {
            throw new InternalError("registerMethod called with null/empty name");
        }
        if (method == null) {
            throw new InternalError("registerMethod called with null method");
        }
        
        nativeMethods.put(name, method);
        DebugSystem.debug("NATIVE", "Registered native method: " + name + " -> " + method.getSignature());
    }
    
    public boolean isNative(String methodName) {
        return methodName != null && nativeMethods.containsKey(methodName);
    }
    
    public Object executeNative(String methodName, List<Object> arguments) {
        if (methodName == null) {
            throw new InternalError("executeNative called with null methodName");
        }
        
        NativeMethod method = nativeMethods.get(methodName);
        if (method == null) {
            throw new ProgramError("Unknown native method: " + methodName);
        }
        
        DebugSystem.debug("NATIVE", "Executing native: " + methodName);
        try {
            return method.execute(arguments);
        } catch (ProgramError e) {
            throw e;
        } catch (Exception e) {
            throw new InternalError("Native execution failed: " + methodName, e);
        }
    }
    
    public Set<String> getRegisteredNatives() {
        return Collections.unmodifiableSet(nativeMethods.keySet());
    }
    
    public interface NativeMethod {
        Object execute(List<Object> arguments);
        String getSignature();
    }
}