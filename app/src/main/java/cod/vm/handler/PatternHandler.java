// PatternHandler.java - Full file without HandlerBase
package cod.vm.handler;

import cod.compiler.ast.node.*;
import cod.vm.types.TypeChecker;
import cod.debug.DebugSystem;
import cod.error.InternalError;
import cod.error.ProgramError;
import cod.vm.context.Evaluator;
import cod.value.Numeric;
import cod.vm.array.LazyArray;
import cod.vm.array.FormulaSources;
import cod.vm.context.ExecutionContext;
import cod.pattern.ArrayLoopGuard;
import cod.pattern.FormulaSafety;
import cod.vm.formula.AccumulationFormula;
import cod.vm.formula.ConditionalFormula;
import cod.vm.formula.SequenceFormula;
import cod.pattern.AccumulationPattern;
import cod.pattern.ConditionalPattern;
import cod.pattern.SequencePattern;

import java.util.*;

public class PatternHandler {
    
    public enum PatternType {
        CONDITIONAL,
        SEQUENCE,
        ARRAY_RECURRENCE,
        VECTOR_RECURRENCE
    }

    public static class PatternResult {
        public final PatternType type;
        public final Object pattern;
        public final Expr targetArray;

        public PatternResult(PatternType type, Object pattern, Expr targetArray) {
            if (type == null) throw new InternalError("PatternResult constructed with null type");
            if (pattern == null) throw new InternalError("PatternResult constructed with null pattern");
            this.type = type;
            this.pattern = pattern;
            this.targetArray = targetArray;
        }
    }

    private final Evaluator interpreter;
    private final TypeChecker typeChecker;
    private final ExpressionHandler exprHandler;
    private final ArrayHandler arrayHandler;

    public PatternHandler(Evaluator interpreter, TypeChecker typeChecker,
                         ExpressionHandler exprHandler,
                         ArrayHandler arrayHandler) {
        if (interpreter == null) {
            throw new InternalError("PatternHandler constructed with null interpreter");
        }
        if (typeChecker == null) {
            throw new InternalError("PatternHandler constructed with null typeChecker");
        }
        if (exprHandler == null) {
            throw new InternalError("PatternHandler exprHandler is null");
        }
        if (arrayHandler == null) {
            throw new InternalError("PatternHandler arrayHandler is null");
        }
        this.interpreter = interpreter;
        this.typeChecker = typeChecker;
        this.exprHandler = exprHandler;
        this.arrayHandler = arrayHandler;
    }

    public Object applyPatterns(For node, List<PatternResult> patterns) {
        if (node == null) throw new InternalError("applyPatterns called with null node");
        if (patterns == null) throw new InternalError("applyPatterns called with null patterns");

        pendingWatches.clear();
        try {
            if (isVectorRecurrenceSet(patterns)) {
                return applyVectorRecurrencePatterns(node, patterns);
            }

            List<LazyArray> targetArrays = new ArrayList<LazyArray>();
            List<List<PatternResult>> groupedPatterns = new ArrayList<List<PatternResult>>();
            Map<Integer, Integer> arrayIdToGroupIndex = new HashMap<Integer, Integer>();

            for (PatternResult result : patterns) {
                if (result == null || result.targetArray == null) continue;

                Object resolvedArray = interpreter.visit(result.targetArray);
                resolvedArray = typeChecker.unwrap(resolvedArray);

                if (!(resolvedArray instanceof LazyArray)) {
                    DebugSystem.debug("OPTIMIZER", "Array not optimizable, falling back to normal execution");
                    throw new InternalError("Pattern not applicable; the loop runs normally");
                }

                LazyArray naturalArray = (LazyArray) resolvedArray;
                int arrayId = naturalArray.getArrayId();
                Integer existingGroup = arrayIdToGroupIndex.get(arrayId);
                int groupIndex = existingGroup != null ? existingGroup : -1;

                if (groupIndex == -1) {
                    targetArrays.add(naturalArray);
                    List<PatternResult> newGroup = new ArrayList<PatternResult>();
                    newGroup.add(result);
                    groupedPatterns.add(newGroup);
                    arrayIdToGroupIndex.put(arrayId, targetArrays.size() - 1);
                } else {
                    groupedPatterns.get(groupIndex).add(result);
                }
            }

            if (targetArrays.isEmpty()) {
                DebugSystem.debug("OPTIMIZER", "No target arrays found, falling back to normal execution");
                throw new InternalError("Pattern not applicable; the loop runs normally");
            }

            long start = 0, end = 0;
            boolean boundsFound = false;

            if (node.range != null) {
                Object startObj = interpreter.visit(node.range.start);
                Object endObj = interpreter.visit(node.range.end);
                start = exprHandler.toLong(startObj);
                end = exprHandler.toLong(endObj);
                boundsFound = true;
            } else if (node.arraySource != null) {
                Object sourceObj = interpreter.visit(node.arraySource);
                if (sourceObj instanceof LazyArray) {
                    LazyArray sourceArr = (LazyArray) sourceObj;
                    if (sourceArr.size() > 0) {
                        start = 0;
                        end = sourceArr.size() - 1;
                        boundsFound = true;
                    }
                }
            }

            if (!boundsFound) {
                DebugSystem.debug("OPTIMIZER", "Could not determine bounds, falling back to normal execution");
                throw new InternalError("Pattern not applicable; the loop runs normally");
            }

            long min = Math.min(start, end);
            long max = Math.max(start, end);

            // A formula is lazy, so the loop must be unable to fail before one may replace it.
            final ExecutionContext current = interpreter.getCurrentContext();
            if (!FormulaSafety.allows(FormulaSafety.describe(node.body.statements, node.iterator,
                    current.currentClass), min, max,
                    new FormulaSafety.Lookup() {
                        public Object get(String name) {
                            return typeChecker.unwrap(current.getVariable(name));
                        }
                    }, typeChecker)) {
                throw new InternalError("The loop could raise an error; it runs normally");
            }

            // Checked for every array before the first formula goes on: all of them or none.
            for (int arrayIndex = 0; arrayIndex < targetArrays.size(); arrayIndex++) {
                for (PatternResult result : groupedPatterns.get(arrayIndex)) {
                    if ((result.type == PatternType.SEQUENCE || result.type == PatternType.CONDITIONAL)
                            && !targetArrays.get(arrayIndex).canTakeFormula()) {
                        throw new InternalError("A formula cannot go over this array; the loop runs normally");
                    }
                }
            }

            for (int arrayIndex = 0; arrayIndex < targetArrays.size(); arrayIndex++) {
                LazyArray arr = targetArrays.get(arrayIndex);
                List<PatternResult> arrayPatterns = groupedPatterns.get(arrayIndex);

                for (PatternResult result : arrayPatterns) {
                    if (result.type != PatternType.ARRAY_RECURRENCE) {
                        arr.startLayer();
                        break;
                    }
                }

                for (PatternResult result : arrayPatterns) {
                    if (result.type == PatternType.SEQUENCE) {
                        applySequencePattern(arr, (SequencePattern.Pattern) result.pattern, min, max, node.iterator);
                    } else if (result.type == PatternType.CONDITIONAL) {
                        applyConditionalPattern(arr, (ConditionalPattern) result.pattern, min, max, node.iterator);
                    } else if (result.type == PatternType.ARRAY_RECURRENCE) {
                        applyArrayRecurrencePattern(arr, (AccumulationPattern) result.pattern, min, max, node.iterator);
                    }
                }
            }

            registerWatches();
            return targetArrays.get(targetArrays.size() - 1);
        } catch (ProgramError e) {
            throw e;
        } catch (Exception e) {
            throw new InternalError("Pattern application failed, falling back to normal execution", e);
        }
    }

    public void applyConditionalPattern(LazyArray arr, ConditionalPattern pattern,
                                        long min, long max, String iterator) {
        if (pattern == null) throw new InternalError("applyConditionalPattern called with null pattern");
        if (arr == null) throw new InternalError("applyConditionalPattern called with null array");

        try {
            List<Expr> conditions = new ArrayList<Expr>();
            List<List<Stmt>> branchStatements = new ArrayList<List<Stmt>>();

            for (ConditionalPattern.Branch branch : pattern.branches) {
                conditions.add(branch.condition);
                branchStatements.add(branch.statements);
            }

            ConditionalFormula formula = new ConditionalFormula(
                min, max, iterator,
                conditions,
                branchStatements,
                pattern.elseStatements
            );
            arr.addConditionalFormula(formula.bind(interpreter, snapshot(iterator)));
            List<Stmt> read = new ArrayList<Stmt>();
            for (List<Stmt> statements : branchStatements) read.addAll(statements);
            if (pattern.elseStatements != null) read.addAll(pattern.elseStatements);
            for (Expr condition : conditions) {
                read.add(new Assign(new Identifier(iterator), condition, false));
            }
            watch(ArrayLoopGuard.readsOf(read, iterator), arr, min, max);
        } catch (ProgramError e) {
            throw e;
        } catch (Exception e) {
            throw new InternalError("Failed to apply conditional pattern", e);
        }
    }

    public void applySequencePattern(LazyArray arr, SequencePattern.Pattern pattern,
                                     long min, long max, String iterator) {
        if (pattern == null) throw new InternalError("applySequencePattern called with null pattern");
        if (arr == null) throw new InternalError("applySequencePattern called with null array");

        try {
            SequenceFormula formula;

            if (pattern.isSimple()) {
                formula = SequenceFormula.createSimple(min, max, pattern.getFinalExpression(), iterator);
            } else {
                formula = SequenceFormula.createFromSequence(
                    min, max, iterator,
                    pattern.getTempVarNames(),
                    pattern.getTempExpressions(),
                    pattern.getFinalExpression()
                );
            }

            arr.addSequenceFormula(formula.bind(interpreter, snapshot(iterator)));
            List<Stmt> read = new ArrayList<Stmt>();
            for (Expr temp : pattern.getTempExpressions()) {
                read.add(new Assign(new Identifier(iterator), temp, false));
            }
            read.add(new Assign(new Identifier(iterator), pattern.getFinalExpression(), false));
            watch(ArrayLoopGuard.readsOf(read, iterator), arr, min, max);
        } catch (ProgramError e) {
            throw e;
        } catch (Exception e) {
            throw new InternalError("Failed to apply sequence pattern", e);
        }
    }

    public void applyArrayRecurrencePattern(LazyArray arr, AccumulationPattern pattern,
                                            long min, long max, String iterator) {
        DebugSystem.debug("PATTERN", "Array recurrence pattern not yet implemented");
    }

    /** The variables as they are now; later reassignment must not change what the formula computes. */
    private ExecutionContext snapshot(String iterator) {
        ExecutionContext live = interpreter.getCurrentContext();
        ExecutionContext copy = live.copyWithVariable(iterator, Long.valueOf(0L), null);
        copy.currentClass = live.currentClass;
        for (Map.Entry<String, Object> e : copy.locals().entrySet()) {
            Object value = typeChecker.unwrap(e.getValue());
            Object pinned = FormulaSources.snapshot(value);
            if (pinned != value) copy.setVariable(e.getKey(), pinned);
        }
        return copy;
    }

    /** Watches wait until every formula of the loop exists, so the loop's own arrays do not freeze each other. */
    private final List<Runnable> pendingWatches = new ArrayList<Runnable>();

    private void watch(final String reads, final LazyArray target, final long min, final long max) {
        final ExecutionContext live = interpreter.getCurrentContext();
        pendingWatches.add(new Runnable() {
            public void run() {
                FormulaSources.watch(reads, target, min, max, new FormulaSources.Lookup() {
                    public Object get(String name) {
                        return typeChecker.unwrap(live.getVariable(name));
                    }
                });
            }
        });
    }

    private void registerWatches() {
        for (Runnable r : pendingWatches) r.run();
        pendingWatches.clear();
    }

    private boolean isVectorRecurrenceSet(List<PatternResult> patterns) {
        if (patterns == null || patterns.isEmpty()) return false;
        for (PatternResult result : patterns) {
            if (result == null || result.type != PatternType.VECTOR_RECURRENCE) {
                return false;
            }
            if (!(result.pattern instanceof AccumulationPattern)) {
                return false;
            }
            AccumulationPattern acc = (AccumulationPattern) result.pattern;
            if (acc.type != AccumulationPattern.AccumulationType.VEC) {
                return false;
            }
        }
        return true;
    }

    private Object applyVectorRecurrencePatterns(For node, List<PatternResult> patterns) {
        PatternResult first = patterns.get(0);
        AccumulationPattern pattern = (AccumulationPattern) first.pattern;

        long start = 0L, end = 0L;
        boolean boundsFound = false;

        if (node.range != null) {
            Object startObj = interpreter.visit(node.range.start);
            Object endObj = interpreter.visit(node.range.end);
            start = exprHandler.toLong(startObj);
            end = exprHandler.toLong(endObj);
            boundsFound = true;
        } else if (node.arraySource != null) {
            Object sourceObj = interpreter.visit(node.arraySource);
            sourceObj = typeChecker.unwrap(sourceObj);
            if (sourceObj instanceof LazyArray) {
                LazyArray sourceArr = (LazyArray) sourceObj;
                if (sourceArr.size() > 0) {
                    start = 0L;
                    end = sourceArr.size() - 1L;
                    boundsFound = true;
                }
            } else if (sourceObj instanceof List) {
                List<?> sourceList = (List<?>) sourceObj;
                if (!sourceList.isEmpty()) {
                    start = 0L;
                    end = sourceList.size() - 1L;
                    boundsFound = true;
                }
            }
        }

        if (!boundsFound) {
            DebugSystem.debug("OPTIMIZER", "Vector recurrence: unable to resolve loop bounds");
            throw new InternalError("Pattern not applicable; the loop runs normally");
        }

        long min = Math.min(start, end);
        long max = Math.max(start, end);
        long iterations = max - min + 1;

        AccumulationFormula vecFormula = new AccumulationFormula(
            pattern.vectorDim,
            pattern.vectorOrder,
            pattern.vectorCoeffs,
            pattern.vectorConstants,
            pattern.vectorSeedValues
        );
        
        Numeric result = vecFormula.evaluate(Numeric.fromLong(iterations));
        
        for (PatternResult resultPattern : patterns) {
            Object resolved = interpreter.visit(resultPattern.targetArray);
            resolved = typeChecker.unwrap(resolved);
            if (resolved instanceof LazyArray) {
                ((LazyArray) resolved).set(0, result);
                break;
            }
        }
        
        return result;
    }
}