// SequenceFormula.java - Updated to use Evaluator directly
package cod.vm.formula;

import cod.compiler.ast.node.Expr;
import cod.vm.context.Evaluator;
import cod.vm.context.ExecutionContext;
import java.util.*;

public class SequenceFormula implements cod.runtime.IndexFunction {

    private transient cod.vm.context.Evaluator boundInterpreter;
    private transient ExecutionContext boundContext;

    /** Binds the evaluation environment used when this formula is applied by an array. */
    public SequenceFormula bind(cod.vm.context.Evaluator interpreter, ExecutionContext context) {
        this.boundInterpreter = interpreter;
        this.boundContext = context;
        return this;
    }

    @Override
    public Object apply(long index) {
        if (boundContext == null) {
            return evaluate(index, boundInterpreter, boundContext);
        }
        boundInterpreter.pushContext(boundContext);
        try {
            return evaluate(index, boundInterpreter, boundContext);
        } finally {
            boundInterpreter.popContext();
        }
    }

    public final long start;
    public final long end;
    public final String indexVar;
    public final List<Step> steps;
    
    public static class Step {
        public final String tempVar;
        public final Expr expression;
        
        public Step(String tempVar, Expr expression) {
            this.tempVar = tempVar;
            this.expression = expression;
        }
        
        public boolean isFinal() {
            return tempVar == null;
        }
    }
    
    public SequenceFormula(long start, long end, Expr formula, String indexVar) {
        this.start = start;
        this.end = end;
        this.indexVar = indexVar;
        this.steps = new ArrayList<Step>();
        this.steps.add(new Step(null, formula));
    }
    
    public SequenceFormula(long start, long end, String indexVar, List<Step> steps) {
        this.start = start;
        this.end = end;
        this.indexVar = indexVar;
        this.steps = steps != null ? steps : new ArrayList<Step>();
        
        if (this.steps.isEmpty()) {
            throw new IllegalArgumentException("SequenceFormula must have at least one step");
        }
        
        Step lastStep = this.steps.get(this.steps.size() - 1);
        if (lastStep.tempVar != null) {
            throw new IllegalArgumentException("Last step must have null tempVar (final result)");
        }
    }
    
    public boolean contains(long index) {
        return index >= start && index <= end;
    }
    
    public Object evaluate(long index, Evaluator interpreter, ExecutionContext context) {
        // Save old values to restore later
        Object oldIndexValue = context.getVariable(indexVar);
        Map<String, Object> oldTempValues = new HashMap<String, Object>();
        
        try {
            // Set the current index
            context.setVariable(indexVar, index);
            
            Object lastResult = null;
            
            // Execute each step in sequence
            for (int i = 0; i < steps.size(); i++) {
                Step step = steps.get(i);
                
                // Evaluate the expression in current context
                Object stepResult = interpreter.visit(step.expression);
                
                if (step.tempVar != null) {
                    // Save old value if exists
                    Object oldTemp = context.getVariable(step.tempVar);
                    if (oldTemp != null) {
                        oldTempValues.put(step.tempVar, oldTemp);
                    }
                    
                    // Store new value
                    context.setVariable(step.tempVar, stepResult);
                }
                
                lastResult = stepResult;
            }
            
            return lastResult;
            
        } finally {
            // Restore index variable
            if (oldIndexValue != null) {
                context.setVariable(indexVar, oldIndexValue);
            } else {
                context.removeVariable(indexVar);
            }
            
            // Restore or remove temp variables
            for (Step step : steps) {
                if (step.tempVar != null) {
                    if (oldTempValues.containsKey(step.tempVar)) {
                        context.setVariable(step.tempVar, oldTempValues.get(step.tempVar));
                    } else {
                        context.removeVariable(step.tempVar);
                    }
                }
            }
        }
    }
    
    public static SequenceFormula createSimple(long start, long end, Expr formula, String indexVar) {
        return new SequenceFormula(start, end, formula, indexVar);
    }
    
    public static SequenceFormula createFromSequence(long start, long end, String indexVar,
                                                    List<String> tempVarNames,
                                                    List<Expr> tempExpressions,
                                                    Expr finalExpr) {
        if (tempVarNames.size() != tempExpressions.size()) {
            throw new IllegalArgumentException("tempVarNames and tempExpressions must have same size");
        }
        
        List<Step> steps = new ArrayList<Step>();
        
        for (int i = 0; i < tempVarNames.size(); i++) {
            steps.add(new Step(tempVarNames.get(i), tempExpressions.get(i)));
        }
        
        steps.add(new Step(null, finalExpr));
        
        return new SequenceFormula(start, end, indexVar, steps);
    }
    
    public int getStepCount() {
        return steps.size();
    }
    
    public boolean isSimple() {
        return steps.size() == 1 && steps.get(0).isFinal();
    }
    
    public List<String> getTempVarNames() {
        List<String> names = new ArrayList<String>();
        for (Step step : steps) {
            if (step.tempVar != null) {
                names.add(step.tempVar);
            }
        }
        return names;
    }
    
    @Override
    public String toString() {
        StringBuilder sb = new StringBuilder();
        sb.append(String.format("SequenceFormula[%d to %d]: ", start, end));
        
        if (isSimple()) {
            sb.append("simple: ").append(steps.get(0).expression);
        } else {
            sb.append("steps=").append(steps.size());
            sb.append(", temps=").append(getTempVarNames());
        }
        
        return sb.toString();
    }
}