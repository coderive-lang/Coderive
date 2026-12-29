package cod.vm.handler;

import cod.debug.DebugSystem;
import cod.value.Numeric;
import java.util.Scanner;

public class IOHandler {
    private Scanner inputScanner;
    private boolean closed;
    
    // Infinite loop detection with tolerance - threshold 20
    private static final int INFINITE_LOOP_THRESHOLD = 20;
    private int consecutiveSameOutputCount = 0;
    private String lastOutput = null;
    
    public IOHandler() {
        this.inputScanner = null;
        this.closed = false;
        DebugSystem.debug("IO", "IOHandler initialized (direct output mode)");
    }
    
    /**
     * Check for infinite loop detection with a tolerance threshold.
     * Only throws if the same output repeats more than INFINITE_LOOP_THRESHOLD times consecutively.
     */
    private void checkInfiniteLoop(String output) {
        if (output == null) output = "null";
        if (lastOutput != null && lastOutput.equals(output)) {
            consecutiveSameOutputCount++;
            if (consecutiveSameOutputCount > INFINITE_LOOP_THRESHOLD) {
                throw new RuntimeException(
                    "INFINITE LOOP DETECTED: Output repeated " + consecutiveSameOutputCount + " times.\n" +
                    "Output: '" + output + "'\n" +
                    "This suggests an infinite loop or recursion that is not terminating."
                );
            }
        } else {
            consecutiveSameOutputCount = 1;
            lastOutput = output;
        }
    }
    
    /**
     * Print without newline - direct to System.out
     */
    public void outs(Object value) {
        if (closed) return;
        String output = formatValue(value);
        checkInfiniteLoop(output);
        System.out.print(output);
    }
    
    /**
     * Print with newline - direct to System.out
     */
    public void out(Object value) {
        if (closed) return;
        String output = formatValue(value);
        checkInfiniteLoop(output);
        System.out.println(output);
    }
    
    /**
     * Read input from stdin
     */
    public Object readInput(String targetType) {
        try {
            if (inputScanner == null) {
                inputScanner = new Scanner(System.in);
            }
            
            String inputLine = "";
            if (inputScanner.hasNextLine()) {
                inputLine = inputScanner.nextLine().trim();
            }
            
            DebugSystem.debug("INPUT", "Read: '" + inputLine + "' for type: " + targetType);
            
            if ("int".equalsIgnoreCase(targetType)) {
                try {
                    return Integer.parseInt(inputLine);
                } catch (NumberFormatException e) {
                    throw new RuntimeException("Invalid integer: " + inputLine);
                }
            } 
            else if ("float".equalsIgnoreCase(targetType)) {
                try {
                    return Double.parseDouble(inputLine);
                } catch (NumberFormatException e) {
                    throw new RuntimeException("Invalid float: " + inputLine);
                }
            }
            else if ("bool".equalsIgnoreCase(targetType)) {
                String lower = inputLine.toLowerCase();
                if (lower.equals("true") || lower.equals("1") || 
                    lower.equals("yes") || lower.equals("y")) {
                    return true;
                } else if (lower.equals("false") || lower.equals("0") || 
                          lower.equals("no") || lower.equals("n")) {
                    return false;
                } else {
                    throw new RuntimeException("Invalid boolean: " + inputLine);
                }
            }
            else {
                return inputLine;
            }
            
        } catch (Exception e) {
            DebugSystem.error("INPUT", "Failed: " + e.getMessage());
            throw new RuntimeException("Input error: " + e.getMessage());
        }
    }
    
    /**
     * Format value for output
     */
    private String formatValue(Object value) {
        if (value instanceof cod.value.NoneValue) {
            throw new cod.error.ProgramError("Cannot output 'none': the value is undecided");
        }
        if (value == null) return "null";
        if (value instanceof Boolean) {
            return ((Boolean) value).booleanValue() ? "true" : "false";
        }
        if (value instanceof Numeric) return value.toString();
        return String.valueOf(value);
    }
    
    /**
     * Close the handler
     */
    public void close() {
        closed = true;
        if (inputScanner != null) {
            inputScanner.close();
            inputScanner = null;
        }
        DebugSystem.debug("IO", "IOHandler closed");
    }
    
    /**
     * Reset for reuse
     */
    public void reset() {
        closed = false;
        consecutiveSameOutputCount = 0;
        lastOutput = null;
        if (inputScanner != null) {
            inputScanner.close();
            inputScanner = null;
        }
        DebugSystem.debug("IO", "IOHandler reset");
    }
}