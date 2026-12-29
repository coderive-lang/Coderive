// ConditionalFormula.java - Updated to use Evaluator directly
package cod.vm.formula;

import cod.compiler.ast.Factory;
import cod.compiler.ast.node.*;
import cod.error.ProgramError;
import cod.value.Numeric;
import cod.vm.context.Evaluator;
import cod.vm.context.ExecutionContext;
import cod.vm.types.TypeChecker;
import java.util.*;

public class ConditionalFormula implements cod.runtime.ConditionalFunction {

    private transient cod.vm.context.Evaluator boundInterpreter;
    private transient ExecutionContext boundContext;

    /** Binds the evaluation environment used when this formula is applied by an array. */
    public ConditionalFormula bind(cod.vm.context.Evaluator interpreter, ExecutionContext context) {
        this.boundInterpreter = interpreter;
        this.boundContext = context;
        return this;
    }

    @Override
    public Object apply(long index) {
        return evaluate(index, boundInterpreter, boundContext);
    }

    private static final int MAX_FAST_PATH_EXPR_NODES = 4096;

    public final long start;
    public final long end;
    public final String indexVar;

    private final Expr unifiedExpression;
    private final boolean hasFastPathExpression;

    private final List<Expr> conditions;
    private final List<List<Stmt>> branchStatements;
    private final List<Stmt> elseStatements;

    private final ConditionalFormula newerFormula;
    private final ConditionalFormula olderFormula;

    public ConditionalFormula(long start, long end, String indexVar,
                             List<Expr> conditions,
                             List<List<Stmt>> branchStatements,
                             List<Stmt> elseStatements) {
        this.start = start;
        this.end = end;
        this.indexVar = indexVar;
        this.conditions = conditions != null ? conditions : new ArrayList<Expr>();
        this.branchStatements = branchStatements != null ? branchStatements : new ArrayList<List<Stmt>>();
        this.elseStatements = elseStatements != null ? elseStatements : new ArrayList<Stmt>();
        this.newerFormula = null;
        this.olderFormula = null;

        Expr built = buildUnifiedExpressionIncremental();
        this.unifiedExpression = built;
        this.hasFastPathExpression = built != null;
    }

    private ConditionalFormula(long start, long end, String indexVar,
                               ConditionalFormula newerFormula,
                               ConditionalFormula olderFormula) {
        this.start = start;
        this.end = end;
        this.indexVar = indexVar;
        this.newerFormula = newerFormula;
        this.olderFormula = olderFormula;

        this.conditions = new ArrayList<Expr>();
        this.branchStatements = new ArrayList<List<Stmt>>();
        this.elseStatements = new ArrayList<Stmt>();
        this.unifiedExpression = null;
        this.hasFastPathExpression = false;
    }

    @Override
    public ConditionalFormula composeOver(cod.runtime.ConditionalFunction older) {
        ConditionalFormula merged = compose(this, (ConditionalFormula) older);
        merged.bind(boundInterpreter, boundContext);
        return merged;
    }

    public static ConditionalFormula compose(ConditionalFormula newerFormula, ConditionalFormula olderFormula) {
        if (newerFormula == null) return olderFormula;
        if (olderFormula == null) return newerFormula;
        long mergedStart = Math.min(newerFormula.start, olderFormula.start);
        long mergedEnd = Math.max(newerFormula.end, olderFormula.end);
        String mergedIndexVar = newerFormula.indexVar != null ? newerFormula.indexVar : olderFormula.indexVar;
        return new ConditionalFormula(mergedStart, mergedEnd, mergedIndexVar, newerFormula, olderFormula);
    }

    public boolean contains(long index) {
        if (isComposite()) {
            return (newerFormula != null && newerFormula.contains(index))
                || (olderFormula != null && olderFormula.contains(index));
        }
        return index >= start && index <= end;
    }

    public Object evaluate(long index, Evaluator interpreter, ExecutionContext context) {
    if (isComposite()) {
        return evaluateComposite(index, interpreter, context);
    }

    // Create a copy of the context for evaluation
    ExecutionContext evalCtx = context.copyWithVariable(indexVar, index, null);
    evalCtx.setVariable(indexVar, index);
    
    // Push the context onto the stack before visiting!
    interpreter.pushContext(evalCtx);
    try {
        if (hasFastPathExpression) {
            try {
                return interpreter.visit(unifiedExpression);
            } catch (ProgramError e) {
                return interpretiveEvaluation(evalCtx, interpreter);
            } catch (Exception e) {
                return interpretiveEvaluation(evalCtx, interpreter);
            }
        }
        return interpretiveEvaluation(evalCtx, interpreter);
    } finally {
        interpreter.popContext();  // Clean up!
    }
}

    private boolean isComposite() {
        return newerFormula != null || olderFormula != null;
    }

    private Object evaluateComposite(long index, Evaluator interpreter, ExecutionContext context) {
        if (newerFormula != null && newerFormula.contains(index)) {
            return newerFormula.evaluate(index, interpreter, context);
        }
        if (olderFormula != null && olderFormula.contains(index)) {
            return olderFormula.evaluate(index, interpreter, context);
        }
        return null;
    }

    private Object interpretiveEvaluation(ExecutionContext evalCtx, Evaluator interpreter) {
        TypeChecker typeChecker = new TypeChecker();
        for (int i = 0; i < conditions.size(); i++) {
            Object condResult = interpreter.visit(conditions.get(i));
            if (typeChecker.isTruthy(typeChecker.unwrap(condResult))) {
                return executeStatementSequence(branchStatements.get(i), interpreter, evalCtx);
            }
        }
        return executeStatementSequence(elseStatements, interpreter, evalCtx);
    }

    private Expr buildUnifiedExpressionIncremental() {
        if (conditions.isEmpty() || branchStatements.isEmpty() || conditions.size() != branchStatements.size()) {
            return null;
        }
        if (indexVar == null || indexVar.isEmpty()) {
            return null;
        }

        Expr elseExpr = extractPureBranchExpression(elseStatements);
        if (elseExpr == null || !isPureExpression(elseExpr)) {
            return null;
        }

        Expr unified = simplifyExpr(cloneExpr(elseExpr));
        if (countNodesWithinBudget(unified, MAX_FAST_PATH_EXPR_NODES) > MAX_FAST_PATH_EXPR_NODES) {
            return null;
        }

        for (int i = conditions.size() - 1; i >= 0; i--) {
            Expr condition = conditions.get(i);
            if (condition == null || !isPureExpression(condition)) {
                return null;
            }
            Expr indicator = buildNumericIndicator(condition);
            if (indicator == null) {
                return null;
            }
            Expr branchExpr = extractPureBranchExpression(branchStatements.get(i));
            if (branchExpr == null || !isPureExpression(branchExpr)) {
                return null;
            }

            indicator = simplifyExpr(cloneExpr(indicator));
            branchExpr = simplifyExpr(cloneExpr(branchExpr));
            Expr complementIndicator = simplifyExpr(Factory.createBinaryOp(one(), "-", indicator, null));
            Expr leftTerm = simplifyExpr(Factory.createBinaryOp(indicator, "*", branchExpr, null));
            Expr rightTerm = simplifyExpr(Factory.createBinaryOp(complementIndicator, "*", unified, null));
            unified = simplifyExpr(Factory.createBinaryOp(leftTerm, "+", rightTerm, null));
            if (countNodesWithinBudget(unified, MAX_FAST_PATH_EXPR_NODES) > MAX_FAST_PATH_EXPR_NODES) {
                return null;
            }
        }
        return simplifyExpr(unified);
    }

    private int countNodesWithinBudget(Expr expr, int maxNodes) {
        if (expr == null) return 0;
        int count = 1;

        if (expr instanceof BinaryOp) {
            BinaryOp op = (BinaryOp) expr;
            count += countNodesWithinBudget(op.left, maxNodes - count);
            if (count > maxNodes) return count;
            count += countNodesWithinBudget(op.right, maxNodes - count);
            return count;
        }
        if (expr instanceof Unary) {
            Unary unary = (Unary) expr;
            count += countNodesWithinBudget(unary.operand, maxNodes - count);
            return count;
        }
        if (expr instanceof TypeCast) {
            TypeCast cast = (TypeCast) expr;
            count += countNodesWithinBudget(cast.expression, maxNodes - count);
            return count;
        }
        if (expr instanceof ExprIf) {
            ExprIf exprIf = (ExprIf) expr;
            count += countNodesWithinBudget(exprIf.condition, maxNodes - count);
            if (count > maxNodes) return count;
            count += countNodesWithinBudget(exprIf.thenExpr, maxNodes - count);
            if (count > maxNodes) return count;
            count += countNodesWithinBudget(exprIf.elseExpr, maxNodes - count);
            return count;
        }
        if (expr instanceof ChainedComparison) {
            ChainedComparison chain = (ChainedComparison) expr;
            if (chain.expressions != null) {
                for (Expr item : chain.expressions) {
                    count += countNodesWithinBudget(item, maxNodes - count);
                    if (count > maxNodes) return count;
                }
            }
            return count;
        }
        if (expr instanceof BooleanChain) {
            BooleanChain chain = (BooleanChain) expr;
            if (chain.expressions != null) {
                for (Expr item : chain.expressions) {
                    count += countNodesWithinBudget(item, maxNodes - count);
                    if (count > maxNodes) return count;
                }
            }
            return count;
        }
        return count;
    }

    private Expr extractPureBranchExpression(List<Stmt> statements) {
        if (statements == null) return null;
        Map<String, Expr> tempExpressions = new HashMap<String, Expr>();
        Expr finalExpression = null;

        for (Stmt stmt : statements) {
            if (stmt == null) continue;
            
            if (stmt instanceof DeclStmt) {
                DeclStmt ds = (DeclStmt) stmt;
                Decl d = ds.declaration;
                if (d.kind == Decl.Kind.VAR) {
                    if (d.name == null || d.value == null || !isPureExpression(d.value)) {
                        return null;
                    }
                    Expr resolved = substituteIdentifiers(cloneExpr(d.value), tempExpressions);
                    if (!isPureExpression(resolved)) {
                        return null;
                    }
                    tempExpressions.put(d.name, resolved);
                }
                continue;
            }

            if (stmt instanceof Assign) {
                Assign assign = (Assign) stmt;
                if (!assign.isSingle()) {
                    return null;
                }
                
                if (assign.left instanceof Identifier && assign.isDeclaration) {
                    Identifier id = (Identifier) assign.left;
                    if (id.name == null || assign.right == null || !isPureExpression(assign.right)) {
                        return null;
                    }
                    Expr resolved = substituteIdentifiers(cloneExpr(assign.right), tempExpressions);
                    if (!isPureExpression(resolved)) {
                        return null;
                    }
                    tempExpressions.put(id.name, resolved);
                    continue;
                }

                if (assign.left instanceof IndexAccess) {
                    IndexAccess indexAccess = (IndexAccess) assign.left;
                    if (!(indexAccess.singleIndex() instanceof Identifier)) {
                        return null;
                    }
                    Identifier idx = (Identifier) indexAccess.singleIndex();
                    if (idx.name == null || !idx.name.equals(indexVar) || assign.right == null) {
                        return null;
                    }
                    Expr resolved = substituteIdentifiers(cloneExpr(assign.right), tempExpressions);
                    if (!isPureExpression(resolved)) {
                        return null;
                    }
                    finalExpression = resolved;
                    continue;
                }
            }

            return null;
        }

        return finalExpression;
    }

    private Expr substituteIdentifiers(Expr expr, Map<String, Expr> replacements) {
        if (expr == null) return null;

        if (expr instanceof Identifier) {
            Identifier id = (Identifier) expr;
            Expr replacement = replacements.get(id.name);
            return replacement != null ? cloneExpr(replacement) : expr;
        }

        if (expr instanceof BinaryOp) {
            BinaryOp op = (BinaryOp) expr;
            return Factory.createBinaryOp(
                substituteIdentifiers(op.left, replacements),
                op.op,
                substituteIdentifiers(op.right, replacements),
                null
            );
        }

        if (expr instanceof Unary) {
            Unary unary = (Unary) expr;
            return Factory.createUnaryOp(unary.op, substituteIdentifiers(unary.operand, replacements), null);
        }

        if (expr instanceof TypeCast) {
            TypeCast cast = (TypeCast) expr;
            return Factory.createTypeCast(cast.targetType, substituteIdentifiers(cast.expression, replacements), null);
        }

        if (expr instanceof ExprIf) {
            ExprIf exprIf = (ExprIf) expr;
            return new ExprIf(
                substituteIdentifiers(exprIf.condition, replacements),
                substituteIdentifiers(exprIf.thenExpr, replacements),
                substituteIdentifiers(exprIf.elseExpr, replacements)
            );
        }

        if (expr instanceof ChainedComparison) {
            ChainedComparison cmp = (ChainedComparison) expr;
            List<Expr> copiedExpressions = new ArrayList<Expr>();
            if (cmp.expressions != null) {
                for (Expr item : cmp.expressions) {
                    copiedExpressions.add(substituteIdentifiers(item, replacements));
                }
            }
            List<String> copiedOperators = cmp.operators != null ? new ArrayList<String>(cmp.operators) : new ArrayList<String>();
            return new ChainedComparison(copiedExpressions, copiedOperators);
        }

        if (expr instanceof BooleanChain) {
            BooleanChain chain = (BooleanChain) expr;
            List<Expr> expressions = new ArrayList<Expr>();
            if (chain.expressions != null) {
                for (Expr item : chain.expressions) {
                    expressions.add(substituteIdentifiers(item, replacements));
                }
            }
            return Factory.createBooleanChain(chain.isAll, expressions, null);
        }

        return expr;
    }

    private Expr buildNumericIndicator(Expr condition) {
        return simplifyExpr(convertBooleanToNumeric(cloneExpr(condition)));
    }

    private Expr convertBooleanToNumeric(Expr condition) {
        if (condition == null) return null;

        Boolean constant = evaluateConstantBoolean(condition);
        if (constant != null) {
            return constant.booleanValue() ? one() : zero();
        }

        if (condition instanceof Literal) {
            Literal lit = (Literal) condition;
            if (lit.kind == Literal.Kind.BOOL) {
                return ((Boolean) lit.value) ? one() : zero();
            }
        }

        if (condition instanceof Unary) {
            Unary unary = (Unary) condition;
            if ("!".equals(unary.op)) {
                Expr inner = convertBooleanToNumeric(unary.operand);
                if (inner == null) return null;
                return Factory.createBinaryOp(one(), "-", inner, null);
            }
        }

        if (condition instanceof BooleanChain) {
            return new ExprIf(condition, one(), zero());
        }

        if (condition instanceof ChainedComparison) {
            return new ExprIf(condition, one(), zero());
        }

        if (condition instanceof BinaryOp) {
            BinaryOp binary = (BinaryOp) condition;
            String op = binary.op;
            if (isComparisonOperator(op)) {
                return new ExprIf(condition, one(), zero());
            }
        }

        return new ExprIf(condition, one(), zero());
    }

    private boolean isComparisonOperator(String op) {
        return "==".equals(op) || "!=".equals(op) ||
               ">".equals(op) || "<".equals(op) ||
               ">=".equals(op) || "<=".equals(op);
    }

    private boolean isPureExpression(Expr expr) {
        if (expr == null) return false;

        if (expr instanceof Identifier
            || expr instanceof Literal) {
            return true;
        }

        if (expr instanceof BooleanChain) {
            BooleanChain chain = (BooleanChain) expr;
            if (chain.expressions != null) {
                for (Expr item : chain.expressions) {
                    if (!isPureExpression(item)) return false;
                }
            }
            return true;
        }

        if (expr instanceof ChainedComparison) {
            ChainedComparison chain = (ChainedComparison) expr;
            if (chain.expressions != null) {
                for (Expr item : chain.expressions) {
                    if (!isPureExpression(item)) return false;
                }
            }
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
            return isPureExpression(exprIf.condition)
                && isPureExpression(exprIf.thenExpr)
                && isPureExpression(exprIf.elseExpr);
        }

        return false;
    }

    private Expr simplifyExpr(Expr expr) {
        if (!(expr instanceof BinaryOp)) return expr;

        BinaryOp op = (BinaryOp) expr;
        Expr left = simplifyExpr(op.left);
        Expr right = simplifyExpr(op.right);

        Expr folded = foldNumericConstants(op.op, left, right);
        if (folded != null) {
            return folded;
        }

        if ("*".equals(op.op)) {
            if (isZero(left) || isZero(right)) return zero();
            if (isOne(left)) return right;
            if (isOne(right)) return left;
        } else if ("+".equals(op.op)) {
            if (isZero(left)) return right;
            if (isZero(right)) return left;
            if (structurallyEqual(left, right)) {
                return Factory.createBinaryOp(new Literal(2), "*", left, null);
            }
            Expr factored = tryFactorCommonTerm(left, right);
            if (factored != null) {
                return simplifyExpr(factored);
            }
            Expr branchCollapse = tryCollapseEquivalentBranchMix(left, right);
            if (branchCollapse != null) {
                return branchCollapse;
            }
        } else if ("-".equals(op.op)) {
            if (isZero(right)) return left;
            if (sameLiteral(left, right) || structurallyEqual(left, right)) return zero();
        }

        return Factory.createBinaryOp(left, op.op, right, null);
    }

    private Expr foldNumericConstants(String op, Expr left, Expr right) {
        if (!(left instanceof Literal) || !(right instanceof Literal)) {
            return null;
        }
        Literal leftLit = (Literal) left;
        Literal rightLit = (Literal) right;
        if (leftLit.kind != Literal.Kind.INT || rightLit.kind != Literal.Kind.INT) {
            return null;
        }
        long leftValue = ((Numeric) leftLit.value).longValue();
        long rightValue = ((Numeric) rightLit.value).longValue();
        if ("+".equals(op)) return new Literal(leftValue + rightValue);
        if ("-".equals(op)) return new Literal(leftValue - rightValue);
        if ("*".equals(op)) return new Literal(leftValue * rightValue);
        if ("/".equals(op)) {
            if (rightValue == 0L) return null;
            if (leftValue % rightValue != 0L) return null;
            return new Literal(leftValue / rightValue);
        }
        return null;
    }

    private Expr tryFactorCommonTerm(Expr left, Expr right) {
        if (!(left instanceof BinaryOp) || !(right instanceof BinaryOp)) {
            return null;
        }
        BinaryOp leftBin = (BinaryOp) left;
        BinaryOp rightBin = (BinaryOp) right;
        if (!"*".equals(leftBin.op) || !"*".equals(rightBin.op)) {
            return null;
        }

        if (structurallyEqual(leftBin.left, rightBin.left)) {
            Expr sum = simplifyExpr(Factory.createBinaryOp(leftBin.right, "+", rightBin.right, null));
            return Factory.createBinaryOp(leftBin.left, "*", sum, null);
        }
        if (structurallyEqual(leftBin.left, rightBin.right)) {
            Expr sum = simplifyExpr(Factory.createBinaryOp(leftBin.right, "+", rightBin.left, null));
            return Factory.createBinaryOp(leftBin.left, "*", sum, null);
        }
        if (structurallyEqual(leftBin.right, rightBin.left)) {
            Expr sum = simplifyExpr(Factory.createBinaryOp(leftBin.left, "+", rightBin.right, null));
            return Factory.createBinaryOp(leftBin.right, "*", sum, null);
        }
        if (structurallyEqual(leftBin.right, rightBin.right)) {
            Expr sum = simplifyExpr(Factory.createBinaryOp(leftBin.left, "+", rightBin.left, null));
            return Factory.createBinaryOp(leftBin.right, "*", sum, null);
        }
        return null;
    }

    private Expr tryCollapseEquivalentBranchMix(Expr left, Expr right) {
        Expr[] leftParts = splitProduct(left);
        Expr[] rightParts = splitProduct(right);
        if (leftParts == null || rightParts == null) {
            return null;
        }

        Expr leftCoefficient = leftParts[0];
        Expr leftValue = leftParts[1];
        Expr rightCoefficient = rightParts[0];
        Expr rightValue = rightParts[1];

        if (!structurallyEqual(leftValue, rightValue)) {
            return null;
        }
        if (isComplementIndicator(leftCoefficient, rightCoefficient)) {
            return leftValue;
        }
        return null;
    }

    private Expr[] splitProduct(Expr expr) {
        if (!(expr instanceof BinaryOp)) return null;
        BinaryOp op = (BinaryOp) expr;
        if (!"*".equals(op.op)) return null;
        return new Expr[] { op.left, op.right };
    }

    private boolean isComplementIndicator(Expr a, Expr b) {
        if (!(b instanceof BinaryOp)) return false;
        BinaryOp bOp = (BinaryOp) b;
        return "-".equals(bOp.op) && isOne(bOp.left) && structurallyEqual(a, bOp.right);
    }

    private boolean structurallyEqual(Expr a, Expr b) {
        if (a == b) return true;
        if (a == null || b == null) return false;
        if (!a.getClass().equals(b.getClass())) return false;

        if (a instanceof Identifier) {
            String leftName = ((Identifier) a).name;
            String rightName = ((Identifier) b).name;
            return leftName != null ? leftName.equals(rightName) : rightName == null;
        }
        if (a instanceof Literal) {
            Literal leftLit = (Literal) a;
            Literal rightLit = (Literal) b;
            if (leftLit.kind != rightLit.kind) return false;
            return Objects.equals(leftLit.value, rightLit.value);
        }
        if (a instanceof BinaryOp) {
            BinaryOp x = (BinaryOp) a;
            BinaryOp y = (BinaryOp) b;
            return Objects.equals(x.op, y.op)
                && structurallyEqual(x.left, y.left)
                && structurallyEqual(x.right, y.right);
        }
        if (a instanceof Unary) {
            Unary x = (Unary) a;
            Unary y = (Unary) b;
            return Objects.equals(x.op, y.op) && structurallyEqual(x.operand, y.operand);
        }
        if (a instanceof ExprIf) {
            ExprIf x = (ExprIf) a;
            ExprIf y = (ExprIf) b;
            return structurallyEqual(x.condition, y.condition)
                && structurallyEqual(x.thenExpr, y.thenExpr)
                && structurallyEqual(x.elseExpr, y.elseExpr);
        }
        return false;
    }

    private Boolean evaluateConstantBoolean(Expr expr) {
        if (expr == null) return null;

        if (expr instanceof Literal && ((Literal) expr).kind == Literal.Kind.BOOL) {
            return (Boolean) ((Literal) expr).value;
        }
        if (expr instanceof Unary) {
            Unary unary = (Unary) expr;
            if ("!".equals(unary.op)) {
                Boolean inner = evaluateConstantBoolean(unary.operand);
                return inner != null ? Boolean.valueOf(!inner.booleanValue()) : null;
            }
        }
        if (expr instanceof BinaryOp) {
            BinaryOp op = (BinaryOp) expr;

            Object leftConst = constantValue(op.left);
            Object rightConst = constantValue(op.right);
            if (leftConst == null || rightConst == null) {
                return null;
            }

            if ("==".equals(op.op)) return Boolean.valueOf(leftConst.equals(rightConst));
            if ("!=".equals(op.op)) return Boolean.valueOf(!leftConst.equals(rightConst));

            Integer cmp = compareConstants(leftConst, rightConst);
            if (cmp == null) return null;
            if (">".equals(op.op)) return Boolean.valueOf(cmp.intValue() > 0);
            if ("<".equals(op.op)) return Boolean.valueOf(cmp.intValue() < 0);
            if (">=".equals(op.op)) return Boolean.valueOf(cmp.intValue() >= 0);
            if ("<=".equals(op.op)) return Boolean.valueOf(cmp.intValue() <= 0);
        }
        return null;
    }

    private Object constantValue(Expr expr) {
        if (expr instanceof Literal) {
            Literal lit = (Literal) expr;
            switch (lit.kind) {
                case INT:
                case FLOAT:
                    return lit.value;
                case BOOL:
                    return lit.value;
                case TEXT:
                    return lit.value;
                default:
                    return null;
            }
        }
        return null;
    }

    private Integer compareConstants(Object left, Object right) {
        if (left instanceof Numeric && right instanceof Numeric) {
            return Integer.valueOf(((Numeric) left).compareTo((Numeric) right));
        }
        if (left instanceof Boolean && right instanceof Boolean) {
            boolean leftBool = ((Boolean) left).booleanValue();
            boolean rightBool = ((Boolean) right).booleanValue();
            return Integer.valueOf(leftBool == rightBool ? 0 : (leftBool ? 1 : -1));
        }
        if (left instanceof String && right instanceof String) {
            return Integer.valueOf(((String) left).compareTo((String) right));
        }
        return null;
    }

    private boolean isZero(Expr expr) {
        if (expr instanceof Literal && ((Literal) expr).kind == Literal.Kind.INT) {
            return ((Numeric) ((Literal) expr).value).isZero();
        }
        return false;
    }

    private boolean isOne(Expr expr) {
        if (expr instanceof Literal && ((Literal) expr).kind == Literal.Kind.INT) {
            return ((Numeric) ((Literal) expr).value).longValue() == 1L;
        }
        return false;
    }

    private boolean sameLiteral(Expr a, Expr b) {
        if (a instanceof Literal && b instanceof Literal) {
            Literal la = (Literal) a;
            Literal lb = (Literal) b;
            if (la.kind != lb.kind) return false;
            return Objects.equals(la.value, lb.value);
        }
        return false;
    }

    private Expr cloneExpr(Expr expr) {
        if (expr == null) return null;
        if (expr instanceof Identifier) return Factory.createIdentifier(((Identifier) expr).name, null);
        if (expr instanceof Literal) {
            Literal lit = (Literal) expr;
            switch (lit.kind) {
                case INT: return new Literal(((Numeric) lit.value).longValue());
                case FLOAT: return new Literal((Numeric) lit.value);
                case BOOL: return new Literal((Boolean) lit.value);
                case TEXT: return new Literal((String) lit.value, lit.isInterpolated);
                case NONE: return Literal.none();
                default: return expr;
            }
        }
        if (expr instanceof BinaryOp) {
            BinaryOp op = (BinaryOp) expr;
            return Factory.createBinaryOp(cloneExpr(op.left), op.op, cloneExpr(op.right), null);
        }
        if (expr instanceof Unary) {
            Unary unary = (Unary) expr;
            return Factory.createUnaryOp(unary.op, cloneExpr(unary.operand), null);
        }
        if (expr instanceof TypeCast) {
            TypeCast cast = (TypeCast) expr;
            return Factory.createTypeCast(cast.targetType, cloneExpr(cast.expression), null);
        }
        if (expr instanceof ExprIf) {
            ExprIf exprIf = (ExprIf) expr;
            return new ExprIf(cloneExpr(exprIf.condition), cloneExpr(exprIf.thenExpr), cloneExpr(exprIf.elseExpr));
        }
        if (expr instanceof ChainedComparison) {
            ChainedComparison source = (ChainedComparison) expr;
            List<Expr> copiedExpressions = new ArrayList<Expr>();
            if (source.expressions != null) {
                for (Expr item : source.expressions) {
                    copiedExpressions.add(cloneExpr(item));
                }
            }
            List<String> copiedOperators = source.operators != null ? new ArrayList<String>(source.operators) : new ArrayList<String>();
            return new ChainedComparison(copiedExpressions, copiedOperators);
        }
        if (expr instanceof BooleanChain) {
            BooleanChain source = (BooleanChain) expr;
            List<Expr> items = new ArrayList<Expr>();
            if (source.expressions != null) {
                for (Expr item : source.expressions) {
                    items.add(cloneExpr(item));
                }
            }
            return Factory.createBooleanChain(source.isAll, items, null);
        }
        return expr;
    }

    private Expr zero() {
        return new Literal(0);
    }

    private Expr one() {
        return new Literal(1);
    }

    private Object executeStatementSequence(List<Stmt> statements, Evaluator interpreter, ExecutionContext ctx) {
        // Only an element write gives the element a value; a branch of temporaries leaves it alone.
        Object element = null;
        ctx.pushScope();
        try {
            for (Stmt stmt : statements) {
                // Evaluate the element's value without writing it: a write from inside a read would land
                // in the newest layer even when this formula belongs to an older one. get() stores the value.
                if (stmt instanceof Assign && ((Assign) stmt).left instanceof IndexAccess) {
                    element = interpreter.visit(((Assign) stmt).right);
                } else {
                    interpreter.visit(stmt);
                }
            }
        } finally {
            ctx.popScope();
        }
        return element;
    }
}