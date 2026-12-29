// AccumulationPattern.java - Complete, fixed with Decl, DeclStmt, and Assign
package cod.pattern;

import cod.compiler.ast.node.*;
import cod.value.Numeric;
import java.util.*;

public class AccumulationPattern {
    
    public enum AccumulationType {
        FSUM,   // Flat Sum (1D polynomial)
        NSUM,   // Nested Sum (ND product of sums)
        FREC,   // Flat Recurrence (1D linear)
        NREC,   // Nested Recurrence (ND linear)
        VEC     // Vector Recurrence (multiple coupled)
    }
    
    public final AccumulationType type;
    public final String[] stateVars;
    
    // For FSUM (1D)
    public final Expr startBound;
    public final Expr endBound;
    public final Expr stepBound;
    public final Numeric[] polynomialCoeffs;
    public final Expr constantExpr;
    
    // For FREC (1D)
    public final Numeric[] recurrenceCoeffs;
    public final int order;
    
    // For NSUM (ND)
    public final List<Expr> nestedBounds;
    public final List<String> nestedIterators;
    public final List<Numeric[]> nestedFactorCoeffs;
    public final boolean isProductOfSums;
    
    // For NREC (ND)
    public final int dimensions;
    public final List<Expr> dimBounds;
    public final List<String> dimIterators;
    public final Numeric[][][] ndCoeffs;
    public final Numeric[] ndInitialState;
    
    // For VEC (Vector)
    public final int vectorDim;
    public final int vectorOrder;
    public final Numeric[][][] vectorCoeffs;
    public final Numeric[] vectorConstants;
    public final Numeric[][] vectorSeedValues;
    public final List<String> vectorVarNames;
    
    public final boolean isOptimizable;
    
    // ========== Constructors ==========
    
    // FSUM Constructor
    public AccumulationPattern(AccumulationType type, String[] stateVars,
                                Expr startBound, Expr endBound, Expr stepBound,
                                Numeric[] coeffs, Expr constantExpr) {
        this.type = type;
        this.stateVars = stateVars;
        this.startBound = startBound;
        this.endBound = endBound;
        this.stepBound = stepBound;
        this.polynomialCoeffs = coeffs;
        this.constantExpr = constantExpr;
        this.recurrenceCoeffs = null;
        this.order = 1;
        this.nestedBounds = null;
        this.nestedIterators = null;
        this.nestedFactorCoeffs = null;
        this.isProductOfSums = false;
        this.dimensions = 0;
        this.dimBounds = null;
        this.dimIterators = null;
        this.ndCoeffs = null;
        this.ndInitialState = null;
        this.vectorDim = 0;
        this.vectorOrder = 0;
        this.vectorCoeffs = null;
        this.vectorConstants = null;
        this.vectorSeedValues = null;
        this.vectorVarNames = null;
        this.isOptimizable = true;
    }
    
    // FREC Constructor
    public AccumulationPattern(AccumulationType type, String[] stateVars,
                                Expr startBound, Expr endBound, Expr stepBound,
                                Numeric[] coeffs) {
        this.type = type;
        this.stateVars = stateVars;
        this.startBound = startBound;
        this.endBound = endBound;
        this.stepBound = stepBound;
        this.polynomialCoeffs = null;
        this.constantExpr = null;
        this.recurrenceCoeffs = coeffs;
        this.order = 2;
        this.nestedBounds = null;
        this.nestedIterators = null;
        this.nestedFactorCoeffs = null;
        this.isProductOfSums = false;
        this.dimensions = 0;
        this.dimBounds = null;
        this.dimIterators = null;
        this.ndCoeffs = null;
        this.ndInitialState = null;
        this.vectorDim = 0;
        this.vectorOrder = 0;
        this.vectorCoeffs = null;
        this.vectorConstants = null;
        this.vectorSeedValues = null;
        this.vectorVarNames = null;
        this.isOptimizable = true;
    }
    
    // NSUM Constructor
    public AccumulationPattern(AccumulationType type, String[] stateVars,
                                List<Expr> nestedBounds, List<String> nestedIterators,
                                List<Numeric[]> nestedFactorCoeffs, boolean isProductOfSums) {
        this.type = type;
        this.stateVars = stateVars;
        this.startBound = null;
        this.endBound = null;
        this.stepBound = null;
        this.polynomialCoeffs = null;
        this.constantExpr = null;
        this.recurrenceCoeffs = null;
        this.order = 0;
        this.nestedBounds = nestedBounds;
        this.nestedIterators = nestedIterators;
        this.nestedFactorCoeffs = nestedFactorCoeffs;
        this.isProductOfSums = isProductOfSums;
        this.dimensions = nestedBounds.size();
        this.dimBounds = null;
        this.dimIterators = null;
        this.ndCoeffs = null;
        this.ndInitialState = null;
        this.vectorDim = 0;
        this.vectorOrder = 0;
        this.vectorCoeffs = null;
        this.vectorConstants = null;
        this.vectorSeedValues = null;
        this.vectorVarNames = null;
        this.isOptimizable = true;
    }
    
    // NREC Constructor
    public AccumulationPattern(AccumulationType type, String[] stateVars,
                                List<Expr> dimBounds, List<String> dimIterators,
                                Numeric[][][] ndCoeffs, Numeric[] ndInitialState) {
        this.type = type;
        this.stateVars = stateVars;
        this.startBound = null;
        this.endBound = null;
        this.stepBound = null;
        this.polynomialCoeffs = null;
        this.constantExpr = null;
        this.recurrenceCoeffs = null;
        this.order = 0;
        this.nestedBounds = null;
        this.nestedIterators = null;
        this.nestedFactorCoeffs = null;
        this.isProductOfSums = false;
        this.dimensions = dimBounds.size();
        this.dimBounds = dimBounds;
        this.dimIterators = dimIterators;
        this.ndCoeffs = ndCoeffs;
        this.ndInitialState = ndInitialState;
        this.vectorDim = 0;
        this.vectorOrder = 0;
        this.vectorCoeffs = null;
        this.vectorConstants = null;
        this.vectorSeedValues = null;
        this.vectorVarNames = null;
        this.isOptimizable = true;
    }
    
    // VEC Constructor
    public AccumulationPattern(AccumulationType type, String[] stateVars,
                                int vectorDim, int vectorOrder,
                                Numeric[][][] vectorCoeffs,
                                Numeric[] vectorConstants,
                                Numeric[][] vectorSeedValues,
                                List<String> vectorVarNames) {
        this.type = type;
        this.stateVars = stateVars;
        this.startBound = null;
        this.endBound = null;
        this.stepBound = null;
        this.polynomialCoeffs = null;
        this.constantExpr = null;
        this.recurrenceCoeffs = null;
        this.order = 0;
        this.nestedBounds = null;
        this.nestedIterators = null;
        this.nestedFactorCoeffs = null;
        this.isProductOfSums = false;
        this.dimensions = 0;
        this.dimBounds = null;
        this.dimIterators = null;
        this.ndCoeffs = null;
        this.ndInitialState = null;
        this.vectorDim = vectorDim;
        this.vectorOrder = vectorOrder;
        this.vectorCoeffs = vectorCoeffs;
        this.vectorConstants = vectorConstants;
        this.vectorSeedValues = vectorSeedValues;
        this.vectorVarNames = vectorVarNames;
        this.isOptimizable = true;
    }
    
    // ========== Helper Methods ==========
    
    private static final Numeric ZERO = Numeric.fromLong(0);
    private static final Numeric ONE = Numeric.fromLong(1);
    private static final Numeric MINUS_ONE = Numeric.fromLong(-1);
    private static final int MAX_LAG = 64;
    
    // ========== Main Extract Method ==========
    
    public static AccumulationPattern extract(For node) {
        if (!cod.config.CoderiveConfig.optimizerEnabled()) return null;
        if (node == null || node.body == null || node.body.statements == null) {
            return null;
        }
        
        int depth = getNestingDepth(node);
        
        if (depth > 1) {
            AccumulationPattern nestedSum = extractNestedSum(node, depth);
            if (nestedSum != null) {
                return nestedSum;
            }
            
            AccumulationPattern nestedRecurrence = extractNestedRecurrence(node, depth);
            if (nestedRecurrence != null) {
                return nestedRecurrence;
            }
        }
        
        List<Stmt> stmts = node.body.statements;
        String iterator = node.iterator;
        Expr startBound = (node.range != null) ? node.range.start : null;
        Expr endBound = (node.range != null) ? node.range.end : null;
        Expr stepBound = (node.range != null) ? node.range.step : null;
        
        // Try vector recurrence pattern (multiple assignments)
        AccumulationPattern vecPattern = extractVectorRecurrence(stmts, iterator,
                                                                  startBound, endBound, stepBound);
        if (vecPattern != null) {
            return vecPattern;
        }
        
        // Try flat sum pattern (single assignment)
        if (stmts.size() == 1) {
            AccumulationPattern sumPattern = extractFlatSum(stmts.get(0), iterator, 
                                                             startBound, endBound, stepBound);
            if (sumPattern != null) {
                return sumPattern;
            }
        } else {
            // Try flat recurrence pattern
            AccumulationPattern recurrencePattern = extractFlatRecurrence(stmts, iterator,
                                                                           startBound, endBound, stepBound);
            if (recurrencePattern != null) {
                return recurrencePattern;
            }
        }
        
        return null;
    }
    
    private static int getNestingDepth(For node) {
        int depth = 1;
        For current = node;
        while (current.body != null && current.body.statements != null && 
               current.body.statements.size() == 1) {
            Stmt stmt = current.body.statements.get(0);
            if (stmt instanceof For) {
                depth++;
                current = (For) stmt;
            } else {
                break;
            }
        }
        return depth;
    }
    
    // ========== Vector Recurrence Extraction ==========
    
    private static AccumulationPattern extractVectorRecurrence(List<Stmt> stmts, String iterator,
                                                                Expr startBound, Expr endBound, Expr stepBound) {
        if (stmts.size() < 2) {
            return null;
        }
        
        List<Assign> assignments = new ArrayList<Assign>();
        List<String> varNames = new ArrayList<String>();
        Map<String, Integer> varIndex = new HashMap<String, Integer>();
        
        for (Stmt stmt : stmts) {
            if (stmt instanceof Assign) {
                Assign assign = (Assign) stmt;
                if (assign.isSingle() && !assign.isDeclaration && assign.left instanceof Identifier && assign.right != null) {
                    String varName = ((Identifier) assign.left).name;
                    if (!varIndex.containsKey(varName)) {
                        varIndex.put(varName, varNames.size());
                        varNames.add(varName);
                    }
                    assignments.add(assign);
                }
            } else if (stmt instanceof DeclStmt) {
                DeclStmt ds = (DeclStmt) stmt;
                Decl d = ds.declaration;
                if (d.kind == Decl.Kind.VAR && d.name != null && d.value != null) {
                    String varName = d.name;
                    if (!varIndex.containsKey(varName)) {
                        varIndex.put(varName, varNames.size());
                        varNames.add(varName);
                    }
                    Assign assign = new Assign(new Identifier(varName), d.value, true);
                    assignments.add(assign);
                }
            }
        }
        
        if (assignments.size() < 2) {
            return null;
        }
        
        int vectorDim = varNames.size();
        int maxLag = 0;
        
        Numeric[][][] coeffs = new Numeric[vectorDim][MAX_LAG + 1][vectorDim];
        Numeric[] constants = new Numeric[vectorDim];
        
        for (int i = 0; i < vectorDim; i++) {
            constants[i] = ZERO;
            for (int lag = 0; lag <= MAX_LAG; lag++) {
                for (int j = 0; j < vectorDim; j++) {
                    coeffs[i][lag][j] = ZERO;
                }
            }
        }
        
        for (Assign assign : assignments) {
            int targetIdx = varIndex.get(((Identifier) assign.left).name);
            Numeric[] constRef = new Numeric[]{ZERO};
            if (!collectVectorTerms(assign.right, varIndex, iterator, coeffs[targetIdx], constRef, ONE)) {
                return null;
            }
            constants[targetIdx] = constRef[0];
        }
        
        for (int i = 0; i < vectorDim; i++) {
            for (int lag = 1; lag <= MAX_LAG; lag++) {
                for (int j = 0; j < vectorDim; j++) {
                    if (!coeffs[i][lag][j].isZero() && lag > maxLag) {
                        maxLag = lag;
                    }
                }
            }
        }
        
        if (maxLag == 0) {
            return null;
        }
        
        Numeric[][][] flatCoeffs = new Numeric[vectorDim][vectorDim * maxLag][1];
        for (int i = 0; i < vectorDim; i++) {
            for (int lag = 1; lag <= maxLag; lag++) {
                for (int j = 0; j < vectorDim; j++) {
                    int flatCol = ((lag - 1) * vectorDim) + j;
                    flatCoeffs[i][flatCol][0] = coeffs[i][lag][j];
                }
            }
        }
        
        Numeric[][] seedValues = new Numeric[vectorDim][maxLag];
        
        return new AccumulationPattern(
            AccumulationType.VEC,
            varNames.toArray(new String[vectorDim]),
            vectorDim, maxLag,
            flatCoeffs, constants, seedValues,
            varNames
        );
    }
    
    private static boolean collectVectorTerms(Expr expr, Map<String, Integer> varIndex,
                                               String iterator, Numeric[][] coeffs,
                                               Numeric[] constant, Numeric sign) {
        if (expr == null) return false;
        
        if (expr instanceof BinaryOp) {
            BinaryOp bin = (BinaryOp) expr;
            if ("+".equals(bin.op)) {
                return collectVectorTerms(bin.left, varIndex, iterator, coeffs, constant, sign) &&
                       collectVectorTerms(bin.right, varIndex, iterator, coeffs, constant, sign);
            }
            if ("-".equals(bin.op)) {
                return collectVectorTerms(bin.left, varIndex, iterator, coeffs, constant, sign) &&
                       collectVectorTerms(bin.right, varIndex, iterator, coeffs, constant, sign.multiply(MINUS_ONE));
            }
            if ("*".equals(bin.op)) {
                VectorTermRef ref = extractVectorTerm(bin.left, varIndex, iterator);
                Numeric scalar = toNumericLiteral(bin.right);
                if (ref == null || scalar == null) {
                    ref = extractVectorTerm(bin.right, varIndex, iterator);
                    scalar = toNumericLiteral(bin.left);
                }
                if (ref != null && scalar != null) {
                    Numeric delta = sign.multiply(scalar);
                    coeffs[ref.lag][ref.varIndex] = coeffs[ref.lag][ref.varIndex].add(delta);
                    return true;
                }
                return false;
            }
            return false;
        }
        
        VectorTermRef ref = extractVectorTerm(expr, varIndex, iterator);
        if (ref != null) {
            coeffs[ref.lag][ref.varIndex] = coeffs[ref.lag][ref.varIndex].add(sign);
            return true;
        }
        
        Numeric literal = toNumericLiteral(expr);
        if (literal != null) {
            constant[0] = constant[0].add(sign.multiply(literal));
            return true;
        }
        
        return false;
    }
    
    private static class VectorTermRef {
        final int lag;
        final int varIndex;
        VectorTermRef(int lag, int varIndex) {
            this.lag = lag;
            this.varIndex = varIndex;
        }
    }
    
    private static VectorTermRef extractVectorTerm(Expr expr, Map<String, Integer> varIndex, String iterator) {
        if (!(expr instanceof IndexAccess)) {
            return null;
        }
        IndexAccess access = (IndexAccess) expr;
        if (!(access.array instanceof Identifier)) {
            return null;
        }
        String varName = ((Identifier) access.array).name;
        Integer idx = varIndex.get(varName);
        if (idx == null) {
            return null;
        }
        int lag = extractLag(access.singleIndex(), iterator);
        if (lag <= 0 || lag > MAX_LAG) {
            return null;
        }
        return new VectorTermRef(lag, idx);
    }
    
    // ========== Nested Sum Extraction ==========
    
    private static AccumulationPattern extractNestedSum(For node, int depth) {
        List<Expr> bounds = new ArrayList<Expr>();
        List<String> iterators = new ArrayList<String>();
        List<Numeric[]> factorCoeffs = new ArrayList<Numeric[]>();
        For current = node;
        
        for (int i = 0; i < depth; i++) {
            iterators.add(current.iterator);
            if (current.range != null && current.range.end != null) {
                bounds.add(current.range.end);
            } else {
                return null;
            }
            if (i < depth - 1 && current.body != null && current.body.statements != null &&
                current.body.statements.size() == 1 && current.body.statements.get(0) instanceof For) {
                current = (For) current.body.statements.get(0);
            }
        }
        
        For innermost = (depth > 1) ? current : node;
        String accumulatorVar = null;
        Expr addedExpr = null;
        
        for (Stmt stmt : innermost.body.statements) {
            if (stmt instanceof Assign) {
                Assign assign = (Assign) stmt;
                if (assign.isSingle() && !assign.isDeclaration && assign.left instanceof Identifier) {
                    if (assign.right instanceof BinaryOp) {
                        BinaryOp bin = (BinaryOp) assign.right;
                        if ("+".equals(bin.op)) {
                            if (bin.left instanceof Identifier && 
                                ((Identifier) bin.left).name.equals(((Identifier) assign.left).name)) {
                                accumulatorVar = ((Identifier) assign.left).name;
                                addedExpr = bin.right;
                                break;
                            }
                        }
                    }
                }
            } else if (stmt instanceof DeclStmt) {
                DeclStmt ds = (DeclStmt) stmt;
                Decl d = ds.declaration;
                if (d.kind == Decl.Kind.VAR && d.name != null && d.value instanceof BinaryOp) {
                    BinaryOp bin = (BinaryOp) d.value;
                    if ("+".equals(bin.op) && bin.left instanceof Identifier &&
                        ((Identifier) bin.left).name.equals(d.name)) {
                        accumulatorVar = d.name;
                        addedExpr = bin.right;
                        break;
                    }
                }
            }
        }
        
        if (accumulatorVar == null || addedExpr == null) {
            return null;
        }
        
        for (int i = 0; i < depth; i++) {
            String iter = iterators.get(i);
            Numeric[] coeffs = extractPolynomialCoefficientsForIterator(addedExpr, iter);
            if (coeffs == null) {
                coeffs = new Numeric[]{ONE, ZERO, ZERO, ZERO};
            }
            factorCoeffs.add(coeffs);
        }
        
        return new AccumulationPattern(
            AccumulationType.NSUM,
            new String[]{accumulatorVar},
            bounds, iterators, factorCoeffs, true
        );
    }
    
    // ========== Nested Recurrence Extraction ==========
    
    private static AccumulationPattern extractNestedRecurrence(For node, int depth) {
        if (depth < 2) {
            return null;
        }
        
        List<For> loops = new ArrayList<For>();
        For current = node;
        for (int i = 0; i < depth; i++) {
            loops.add(current);
            if (i < depth - 1 && current.body != null && current.body.statements != null &&
                current.body.statements.size() == 1 && current.body.statements.get(0) instanceof For) {
                current = (For) current.body.statements.get(0);
            }
        }
        
        List<Expr> bounds = new ArrayList<Expr>();
        List<String> iterators = new ArrayList<String>();
        for (For loop : loops) {
            iterators.add(loop.iterator);
            if (loop.range != null && loop.range.end != null) {
                bounds.add(loop.range.end);
            } else {
                return null;
            }
        }
        
        For innermost = loops.get(loops.size() - 1);
        Expr assignedExpr = null;
        String targetVar = null;
        for (Stmt stmt : innermost.body.statements) {
            if (stmt instanceof Assign) {
                Assign assign = (Assign) stmt;
                if (assign.isSingle() && !assign.isDeclaration && assign.left instanceof Identifier) {
                    targetVar = ((Identifier) assign.left).name;
                    assignedExpr = assign.right;
                    break;
                }
            } else if (stmt instanceof DeclStmt) {
                DeclStmt ds = (DeclStmt) stmt;
                Decl d = ds.declaration;
                if (d.kind == Decl.Kind.VAR && d.name != null && d.value != null) {
                    targetVar = d.name;
                    assignedExpr = d.value;
                    break;
                }
            }
        }
        
        if (assignedExpr == null || targetVar == null) {
            return null;
        }
        
        boolean[] hasPrev = new boolean[depth];
        Set<String> deps = collectDependencies(assignedExpr);
        
        for (int d = 0; d < depth; d++) {
            String iter = iterators.get(d);
            if (deps.contains(iter + "-1") || 
                deps.contains(iter + " - 1") ||
                assignedExpr.toString().contains(iter + "-1") ||
                assignedExpr.toString().contains(iter + " - 1")) {
                hasPrev[d] = true;
            }
        }
        
        boolean hasAnyPrev = false;
        for (int d = 0; d < depth; d++) {
            if (hasPrev[d]) {
                hasAnyPrev = true;
                break;
            }
        }
        if (!hasAnyPrev) {
            return null;
        }
        
        int stateSize = 1 << depth;
        Numeric[][][] ndCoeffs = new Numeric[stateSize][stateSize][depth + 1];
        for (int i = 0; i < stateSize; i++) {
            for (int j = 0; j < stateSize; j++) {
                for (int k = 0; k <= depth; k++) {
                    ndCoeffs[i][j][k] = ZERO;
                }
            }
        }
        
        for (int d = 0; d < depth; d++) {
            if (hasPrev[d]) {
                for (int prevState = 0; prevState < stateSize; prevState++) {
                    if ((prevState & (1 << d)) != 0) {
                        int currState = prevState;
                        ndCoeffs[currState][prevState][d] = ONE;
                    }
                }
            }
        }
        
        Numeric[] initialState = new Numeric[stateSize];
        for (int i = 0; i < stateSize; i++) {
            initialState[i] = ZERO;
        }
        
        return new AccumulationPattern(
            AccumulationType.NREC,
            new String[]{targetVar},
            bounds, iterators, ndCoeffs, initialState
        );
    }
    
    // ========== Flat Sum Extraction ==========
    
    private static AccumulationPattern extractFlatSum(Stmt stmt, String iterator,
                                                       Expr startBound, Expr endBound, Expr stepBound) {
        if (stmt instanceof Assign) {
            Assign assign = (Assign) stmt;
            if (!assign.isSingle()) {
                return null;
            }
            if (assign.isDeclaration) {
                return null;
            }
            if (!(assign.left instanceof Identifier)) {
                return null;
            }
            
            String target = ((Identifier) assign.left).name;
            Expr right = assign.right;
            
            if (!(right instanceof BinaryOp)) {
                return null;
            }
            
            BinaryOp bin = (BinaryOp) right;
            if (!(bin.left instanceof Identifier)) {
                return null;
            }
            
            String leftVar = ((Identifier) bin.left).name;
            if (!leftVar.equals(target)) {
                return null;
            }
            
            if (!"+".equals(bin.op)) {
                return null;
            }
            
            Expr expr = bin.right;
            
            if (!containsIterator(expr, iterator)) {
                return new AccumulationPattern(
                    AccumulationType.FSUM,
                    new String[]{target},
                    startBound, endBound, stepBound,
                    null, expr
                );
            }
            
            Numeric[] coeffs = extractPolynomialCoefficients(expr, iterator);
            if (coeffs == null) {
                return null;
            }
            
            return new AccumulationPattern(
                AccumulationType.FSUM,
                new String[]{target},
                startBound, endBound, stepBound,
                coeffs, null
            );
        } else if (stmt instanceof DeclStmt) {
            DeclStmt ds = (DeclStmt) stmt;
            Decl d = ds.declaration;
            if (d.kind != Decl.Kind.VAR || d.name == null || d.value == null) {
                return null;
            }
            
            String target = d.name;
            Expr right = d.value;
            
            if (!(right instanceof BinaryOp)) {
                return null;
            }
            
            BinaryOp bin = (BinaryOp) right;
            if (!(bin.left instanceof Identifier)) {
                return null;
            }
            
            String leftVar = ((Identifier) bin.left).name;
            if (!leftVar.equals(target)) {
                return null;
            }
            
            if (!"+".equals(bin.op)) {
                return null;
            }
            
            Expr expr = bin.right;
            
            if (!containsIterator(expr, iterator)) {
                return new AccumulationPattern(
                    AccumulationType.FSUM,
                    new String[]{target},
                    startBound, endBound, stepBound,
                    null, expr
                );
            }
            
            Numeric[] coeffs = extractPolynomialCoefficients(expr, iterator);
            if (coeffs == null) {
                return null;
            }
            
            return new AccumulationPattern(
                AccumulationType.FSUM,
                new String[]{target},
                startBound, endBound, stepBound,
                coeffs, null
            );
        }
        
        return null;
    }
    
    // ========== Flat Recurrence Extraction ==========
    
    private static AccumulationPattern extractFlatRecurrence(List<Stmt> stmts, String iterator,
                                                          Expr startBound, Expr endBound, Expr stepBound) {
        Map<String, Expr> tempVars = new HashMap<String, Expr>();
        List<Stmt> nonDeclStmts = new ArrayList<Stmt>();
        
        for (Stmt stmt : stmts) {
            if (stmt instanceof DeclStmt) {
                DeclStmt ds = (DeclStmt) stmt;
                Decl d = ds.declaration;
                if (d.kind == Decl.Kind.VAR && d.value != null && d.name != null) {
                    tempVars.put(d.name, d.value);
                }
            } else if (stmt instanceof Assign && ((Assign) stmt).isSingle() && ((Assign) stmt).isDeclaration) {
                Assign assign = (Assign) stmt;
                if (assign.left instanceof Identifier && assign.right != null) {
                    tempVars.put(((Identifier) assign.left).name, assign.right);
                }
            } else {
                nonDeclStmts.add(stmt);
            }
        }
        
        Map<String, Assign> assignments = new LinkedHashMap<String, Assign>();
        
        for (Stmt stmt : nonDeclStmts) {
            if (stmt instanceof Assign) {
                Assign assign = (Assign) stmt;
                if (assign.isSingle() && !assign.isDeclaration && assign.left instanceof Identifier) {
                    String var = ((Identifier) assign.left).name;
                    assignments.put(var, assign);
                }
            }
        }
        
        if (assignments.size() != 2) {
            return null;
        }
        
        String[] vars = assignments.keySet().toArray(new String[2]);
        Assign a1 = assignments.get(vars[0]);
        Assign a2 = assignments.get(vars[1]);
        
        Expr right1 = substituteTempVars(a1.right, tempVars);
        Expr right2 = substituteTempVars(a2.right, tempVars);
        
        Set<String> deps1 = collectDependencies(right1);
        Set<String> deps2 = collectDependencies(right2);
        
        boolean isRecurrence = (deps1.contains(vars[1]) && deps2.contains(vars[0])) ||
                               (deps1.contains(vars[0]) && deps2.contains(vars[1]));
        
        if (!isRecurrence) {
            return null;
        }
        
        Numeric[] coeffs = extractRecurrenceCoefficients(right1, right2, vars);
        if (coeffs == null) {
            return null;
        }
        return new AccumulationPattern(
            AccumulationType.FREC,
            vars,
            startBound, endBound, stepBound,
            coeffs
        );
    }
    
    private static Numeric[] extractPolynomialCoefficientsForIterator(Expr expr, String iterator) {
        if (!containsIterator(expr, iterator)) {
            return null;
        }
        
        if (expr instanceof Identifier && ((Identifier) expr).name.equals(iterator)) {
            return new Numeric[]{ZERO, ONE, ZERO, ZERO};
        }
        
        if (expr instanceof BinaryOp) {
            BinaryOp bin = (BinaryOp) expr;
            if ("*".equals(bin.op)) {
                if (bin.left instanceof Identifier && ((Identifier) bin.left).name.equals(iterator) &&
                    bin.right instanceof Identifier && ((Identifier) bin.right).name.equals(iterator)) {
                    return new Numeric[]{ZERO, ZERO, ONE, ZERO};
                }
                Numeric constVal = null;
                if (bin.left instanceof Literal && ((Literal) bin.left).kind == Literal.Kind.INT &&
                    bin.right instanceof Identifier && ((Identifier) bin.right).name.equals(iterator)) {
                    constVal = (Numeric) ((Literal) bin.left).value;
                    return new Numeric[]{ZERO, constVal, ZERO, ZERO};
                }
                if (bin.right instanceof Literal && ((Literal) bin.right).kind == Literal.Kind.INT &&
                    bin.left instanceof Identifier && ((Identifier) bin.left).name.equals(iterator)) {
                    constVal = (Numeric) ((Literal) bin.right).value;
                    return new Numeric[]{ZERO, constVal, ZERO, ZERO};
                }
            }
        }
        
        if (expr instanceof Literal && ((Literal) expr).kind == Literal.Kind.INT) {
            return new Numeric[]{((Numeric) ((Literal) expr).value), ZERO, ZERO, ZERO};
        }
        
        return null;
    }
    
    private static boolean containsIterator(Expr expr, String iterator) {
        if (expr == null) return false;
        if (expr instanceof Identifier) {
            return ((Identifier) expr).name.equals(iterator);
        }
        if (expr instanceof Literal) {
            return false;
        }
        if (expr instanceof BinaryOp) {
            BinaryOp bin = (BinaryOp) expr;
            return containsIterator(bin.left, iterator) || containsIterator(bin.right, iterator);
        }
        if (expr instanceof Unary) {
            return containsIterator(((Unary) expr).operand, iterator);
        }
        if (expr instanceof IndexAccess) {
            IndexAccess access = (IndexAccess) expr;
            return containsIterator(access.array, iterator) || containsIteratorInAny(access.indices, iterator);
        }
        return false;
    }
    
    private static Numeric[] extractPolynomialCoefficients(Expr expr, String iterator) {
        if (expr instanceof Identifier && ((Identifier) expr).name.equals(iterator)) {
            return new Numeric[]{ZERO, ONE, ZERO, ZERO};
        }
        
        if (expr instanceof BinaryOp) {
            BinaryOp bin = (BinaryOp) expr;
            if ("*".equals(bin.op)) {
                if (bin.left instanceof Identifier && ((Identifier) bin.left).name.equals(iterator) &&
                    bin.right instanceof Identifier && ((Identifier) bin.right).name.equals(iterator)) {
                    return new Numeric[]{ZERO, ZERO, ONE, ZERO};
                }
                Numeric constVal = null;
                if (bin.left instanceof Literal && ((Literal) bin.left).kind == Literal.Kind.INT &&
                    bin.right instanceof Identifier && ((Identifier) bin.right).name.equals(iterator)) {
                    constVal = (Numeric) ((Literal) bin.left).value;
                    return new Numeric[]{ZERO, constVal, ZERO, ZERO};
                }
                if (bin.right instanceof Literal && ((Literal) bin.right).kind == Literal.Kind.INT &&
                    bin.left instanceof Identifier && ((Identifier) bin.left).name.equals(iterator)) {
                    constVal = (Numeric) ((Literal) bin.right).value;
                    return new Numeric[]{ZERO, constVal, ZERO, ZERO};
                }
            }
        }
        
        if (expr instanceof Literal && ((Literal) expr).kind == Literal.Kind.INT) {
            return new Numeric[]{((Numeric) ((Literal) expr).value), ZERO, ZERO, ZERO};
        }
        
        return null;
    }
    
    private static Expr substituteTempVars(Expr expr, Map<String, Expr> tempVars) {
        if (expr == null) return null;
        if (expr instanceof Identifier) {
            String name = ((Identifier) expr).name;
            if (tempVars.containsKey(name)) {
                return tempVars.get(name);
            }
            return expr;
        }
        if (expr instanceof BinaryOp) {
            BinaryOp bin = (BinaryOp) expr;
            Expr left = substituteTempVars(bin.left, tempVars);
            Expr right = substituteTempVars(bin.right, tempVars);
            return new BinaryOp(left, bin.op, right);
        }
        if (expr instanceof Unary) {
            Unary unary = (Unary) expr;
            Expr operand = substituteTempVars(unary.operand, tempVars);
            return new Unary(unary.op, operand);
        }
        if (expr instanceof Literal) {
            return expr;
        }
        return expr;
    }
    
    private static Numeric[] extractRecurrenceCoefficients(Expr expr1, Expr expr2, String[] vars) {
        Numeric[] coeffs = new Numeric[3];
        coeffs[0] = ZERO;
        coeffs[1] = ZERO;
        coeffs[2] = ZERO;
        
        if (expr1 instanceof Identifier) {
            String var1 = ((Identifier) expr1).name;
            if (var1.equals(vars[1])) {
                coeffs[1] = ONE;
            }
        }
        
        if (expr2 instanceof BinaryOp) {
            BinaryOp bin = (BinaryOp) expr2;
            if ("+".equals(bin.op)) {
                if (bin.left instanceof Identifier && bin.right instanceof Identifier) {
                    String left = ((Identifier) bin.left).name;
                    String right = ((Identifier) bin.right).name;
                    if ((left.equals(vars[0]) && right.equals(vars[1])) ||
                        (left.equals(vars[1]) && right.equals(vars[0]))) {
                        coeffs[0] = ONE;
                        coeffs[1] = ONE;
                    }
                }
            }
        }
        
        return coeffs;
    }
    
    private static Set<String> collectDependencies(Expr expr) {
        Set<String> deps = new HashSet<String>();
        collectDepsRecursive(expr, deps);
        return deps;
    }
    
    private static void collectDepsRecursive(Expr expr, Set<String> deps) {
        if (expr == null) return;
        if (expr instanceof Identifier) {
            deps.add(((Identifier) expr).name);
            return;
        }
        if (expr instanceof Literal) {
            return;
        }
        if (expr instanceof BinaryOp) {
            BinaryOp bin = (BinaryOp) expr;
            collectDepsRecursive(bin.left, deps);
            collectDepsRecursive(bin.right, deps);
            return;
        }
        if (expr instanceof Unary) {
            collectDepsRecursive(((Unary) expr).operand, deps);
            return;
        }
        if (expr instanceof IndexAccess) {
            IndexAccess access = (IndexAccess) expr;
            collectDepsRecursive(access.array, deps);
            for (Expr index : access.indices) collectDepsRecursive(index, deps);
        }
    }
    
    private static boolean containsIteratorInAny(List<Expr> exprs, String iterator) {
        for (Expr expr : exprs) {
            if (containsIterator(expr, iterator)) return true;
        }
        return false;
    }

    private static int extractLag(Expr indexExpr, String iterator) {
        if (indexExpr instanceof BinaryOp) {
            BinaryOp bin = (BinaryOp) indexExpr;
            if ("-".equals(bin.op) && bin.left instanceof Identifier &&
                iterator.equals(((Identifier) bin.left).name)) {
                Numeric n = toNumericLiteral(bin.right);
                if (n == null) return -1;
                long lag = n.longValue();
                if (lag <= 0 || lag > Integer.MAX_VALUE) return -1;
                return (int) lag;
            }
        }
        return -1;
    }
    
    private static Numeric toNumericLiteral(Expr expr) {
        if (expr instanceof Literal) {
            Literal lit = (Literal) expr;
            if (lit.kind == Literal.Kind.INT || lit.kind == Literal.Kind.FLOAT) {
                return (Numeric) lit.value;
            }
            return null;
        }
        if (expr instanceof Unary) {
            Unary unary = (Unary) expr;
            if ("-".equals(unary.op)) {
                Numeric inner = toNumericLiteral(unary.operand);
                if (inner == null) return null;
                return ZERO.subtract(inner);
            }
            if ("+".equals(unary.op)) {
                return toNumericLiteral(unary.operand);
            }
        }
        return null;
    }
}