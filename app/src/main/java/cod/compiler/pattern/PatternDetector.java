// PatternDetector.java
package cod.compiler.pattern;

import cod.compiler.ast.node.*;
import cod.pattern.*;
import cod.value.Numeric;

import java.util.*;

public final class PatternDetector {
    
    private static final Numeric ONE = Numeric.fromLong(1);

    private PatternDetector() {
    }
    
    public static SequencePattern.Pattern detectSequencePattern(List<Stmt> statements, String iterator) {
        return SequencePattern.extract(statements, iterator);
    }
    
    public static boolean isSequencePatternOptimizable(SequencePattern.Pattern pattern) {
        return pattern != null && pattern.isOptimizable();
    }
    
    public static List<ConditionalPattern> detectConditionalPatterns(StmtIf ifStmt, String iterator) {
        return ConditionalPattern.extractAll(ifStmt, iterator);
    }
    
    public static boolean isConditionalPatternOptimizable(ConditionalPattern pattern) {
        return pattern != null && pattern.isOptimizable();
    }
    
    public static PolynomialSumPattern detectPolynomialSum(For node) {
        return PolynomialSumPattern.extract(node);
    }

    public static AccumulationPattern detectAccumulationPattern(For node) {
        return AccumulationPattern.extract(node);
    }
    
    public static boolean isAccumulationPatternOptimizable(AccumulationPattern pattern) {
        return pattern != null && pattern.isOptimizable;
    }
    
    public static AccumulationPattern detectVectorRecurrencePattern(For node) {
        AccumulationPattern pattern = AccumulationPattern.extract(node);
        if (pattern != null && pattern.type == AccumulationPattern.AccumulationType.VEC) {
            return pattern;
        }
        return null;
    }
    
    public static boolean hasSideEffects(Block body) {
        if (body == null || body.statements == null) return false;
        
        for (Stmt stmt : body.statements) {
            if (hasSideEffect(stmt)) {
                return true;
            }
            if (stmt instanceof StmtIf) {
                StmtIf ifStmt = (StmtIf) stmt;
                if (hasSideEffects(ifStmt.thenBlock) || hasSideEffects(ifStmt.elseBlock)) {
                    return true;
                }
            }
            if (stmt instanceof Block) {
                if (hasSideEffects((Block) stmt)) {
                    return true;
                }
            }
            if (stmt instanceof For) {
                return true;
            }
        }
        return false;
    }
    
    private static boolean hasSideEffect(Stmt stmt) {
        if (stmt instanceof ExprStmt) {
            // Any call made as a statement counts.
            return ((ExprStmt) stmt).expr instanceof MethodCall;
        }
        if (stmt instanceof SlotAccess) {
            return true;
        }
        if (stmt instanceof SlotAssignment) {
            return true;
        }
        if (stmt instanceof Assign) {
            Assign assign = (Assign) stmt;
            if (assign.isSingle()) {
                if (assign.left instanceof PropertyAccess) {
                    return true;
                }
            } else {
                for (Expr expr : assign.leftExprs) {
                    if (expr instanceof PropertyAccess) {
                        return true;
                    }
                }
            }
        }
        return false;
    }
    
    public static boolean hasAnySideEffect(Block body) {
        if (body == null || body.statements == null) return false;
        
        for (Stmt stmt : body.statements) {
            if (stmt instanceof ExprStmt) {
                ExprStmt exprStmt = (ExprStmt) stmt;
                if (exprStmt.expr instanceof MethodCall) {
                    return true;
                }
            }
            if (stmt instanceof SlotAccess) {
                return true;
            }
            if (stmt instanceof SlotAssignment) {
                return true;
            }
            if (stmt instanceof StmtIf) {
                StmtIf ifStmt = (StmtIf) stmt;
                if (hasAnySideEffect(ifStmt.thenBlock) || hasAnySideEffect(ifStmt.elseBlock)) {
                    return true;
                }
            }
            if (stmt instanceof Block) {
                if (hasAnySideEffect((Block) stmt)) {
                    return true;
                }
            }
        }
        return false;
    }
    
    public static long estimateLoopSize(For node) {
        if (node == null) return -1;
        if (node.range == null) return -1;
        
        try {
            Expr startExpr = node.range.start;
            Expr endExpr = node.range.end;
            Expr stepExpr = node.range.step;
            
            if (startExpr instanceof Literal && ((Literal) startExpr).kind == Literal.Kind.INT) {
                Numeric start = (Numeric) ((Literal) startExpr).value;
                if (endExpr instanceof Literal && ((Literal) endExpr).kind == Literal.Kind.INT) {
                    Numeric end = (Numeric) ((Literal) endExpr).value;
                    Numeric step = ONE;
                    
                    if (stepExpr instanceof Literal && ((Literal) stepExpr).kind == Literal.Kind.INT) {
                        step = (Numeric) ((Literal) stepExpr).value;
                    } else if (stepExpr instanceof Unary) {
                        Unary unary = (Unary) stepExpr;
                        if ("-".equals(unary.op) && unary.operand instanceof Literal && 
                            ((Literal) unary.operand).kind == Literal.Kind.INT) {
                            step = ((Numeric) ((Literal) unary.operand).value).negate();
                        }
                    } else if (stepExpr != null) {
                        return -1;
                    }
                    
                    if (step.isZero()) return 0;
                    
                    boolean increasing = step.isPositive();
                    if (increasing && start.compareTo(end) > 0) return 0;
                    if (!increasing && start.compareTo(end) < 0) return 0;
                    
                    Numeric diff = increasing ? end.subtract(start) : start.subtract(end);
                    Numeric steps = diff.divide(step.abs());
                    Numeric size = steps.add(ONE);
                    
                    return size.longValue();
                }
            }
        } catch (Exception e) {
        }
        
        return -1;
    }
    
    public static boolean isPureExpression(Expr expr) {
        if (expr == null) return false;
        
        if (expr instanceof Identifier ||
            expr instanceof Literal) {
            return true;
        }
        
        if (expr instanceof BinaryOp) {
            BinaryOp op = (BinaryOp) expr;
            return isPureExpression(op.left) && isPureExpression(op.right);
        }
        
        if (expr instanceof Unary) {
            Unary unary = (Unary) expr;
            return isPureExpression(unary.operand);
        }
        
        if (expr instanceof TypeCast) {
            TypeCast cast = (TypeCast) expr;
            return isPureExpression(cast.expression);
        }
        
        if (expr instanceof ExprIf) {
            ExprIf exprIf = (ExprIf) expr;
            return isPureExpression(exprIf.condition) &&
                   isPureExpression(exprIf.thenExpr) &&
                   isPureExpression(exprIf.elseExpr);
        }
        
        return false;
    }
    
    public static void collectTargetArrays(Stmt stmt, String iterator, Set<String> targets) {
        if (stmt instanceof Assign) {
            Assign assign = (Assign) stmt;
            if (assign.isSingle()) {
                if (assign.left instanceof IndexAccess) {
                    IndexAccess ia = (IndexAccess) assign.left;
                    if (ia.array instanceof Identifier && ia.singleIndex() instanceof Identifier) {
                        Identifier indexIdent = (Identifier) ia.singleIndex();
                        if (indexIdent.name.equals(iterator)) {
                            Identifier arrayIdent = (Identifier) ia.array;
                            targets.add(arrayIdent.name);
                        }
                    }
                }
            } else {
                for (Expr expr : assign.leftExprs) {
                    collectTargetArraysFromExpr(expr, iterator, targets);
                }
            }
        } else if (stmt instanceof ExprStmt) {
            ExprStmt exprStmt = (ExprStmt) stmt;
            collectTargetArraysFromExpr(exprStmt.expr, iterator, targets);
        } else if (stmt instanceof Block) {
            Block block = (Block) stmt;
            for (Stmt bs : block.statements) {
                collectTargetArrays(bs, iterator, targets);
            }
        } else if (stmt instanceof StmtIf) {
            StmtIf si = (StmtIf) stmt;
            if (si.thenBlock != null) {
                for (Stmt bs : si.thenBlock.statements) {
                    collectTargetArrays(bs, iterator, targets);
                }
            }
            if (si.elseBlock != null) {
                for (Stmt bs : si.elseBlock.statements) {
                    collectTargetArrays(bs, iterator, targets);
                }
            }
        }
    }
    
    private static void collectTargetArraysFromExpr(Expr expr, String iterator, Set<String> targets) {
        if (expr instanceof IndexAccess) {
            IndexAccess ia = (IndexAccess) expr;
            if (ia.array instanceof Identifier && ia.singleIndex() instanceof Identifier) {
                Identifier indexIdent = (Identifier) ia.singleIndex();
                if (indexIdent.name.equals(iterator)) {
                    Identifier arrayIdent = (Identifier) ia.array;
                    targets.add(arrayIdent.name);
                }
            }
        } else if (expr instanceof BinaryOp) {
            BinaryOp binOp = (BinaryOp) expr;
            collectTargetArraysFromExpr(binOp.left, iterator, targets);
            collectTargetArraysFromExpr(binOp.right, iterator, targets);
        } else if (expr instanceof Unary) {
            Unary unary = (Unary) expr;
            collectTargetArraysFromExpr(unary.operand, iterator, targets);
        }
    }
}