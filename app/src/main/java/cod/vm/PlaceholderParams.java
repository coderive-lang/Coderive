package cod.vm;

import cod.compiler.ast.node.*;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;

/** Infers lambda parameters from the $name placeholders used in a lambda body. */
final class PlaceholderParams {
  private PlaceholderParams() {}

  static List<Decl> infer(Lambda lambda) {
    if (lambda == null) {
      return new ArrayList<Decl>();
    }
    LinkedHashSet<String> names = new LinkedHashSet<String>();

    if (lambda.expressionBody != null) {
      collectPlaceholderNames(lambda.expressionBody, names);
    } else if (lambda.body != null) {
      collectPlaceholderNames(lambda.body, names);
    }

    List<Decl> params = new ArrayList<Decl>();
    for (String name : names) {
      Decl param = Decl.param(name, null, null, false);
      param.typeInferred = true;
      param.isLambdaParameter = true;
      params.add(param);
    }
    return params;
  }

  private static void collectPlaceholderNames(Base node, LinkedHashSet<String> names) {
    if (node == null) return;

    if (node instanceof Identifier) {
      String name = ((Identifier) node).name;
      if (name != null && name.startsWith("$") && name.length() > 1) {
        names.add(name);
      }
      return;
    }

    if (node instanceof BinaryOp) {
      BinaryOp n = (BinaryOp) node;
      collectPlaceholderNames(n.left, names);
      collectPlaceholderNames(n.right, names);
      return;
    }
    if (node instanceof Unary) {
      collectPlaceholderNames(((Unary) node).operand, names);
      return;
    }
    if (node instanceof TypeCast) {
      collectPlaceholderNames(((TypeCast) node).expression, names);
      return;
    }
    if (node instanceof MethodCall) {
      MethodCall n = (MethodCall) node;
      if (n.exprArgs != null) {
        for (Expr arg : n.exprArgs) {
          collectPlaceholderNames(arg, names);
        }
      }
      if (n.target != null) {
        collectPlaceholderNames(n.target, names);
      }
      return;
    }
    if (node instanceof PropertyAccess) {
      PropertyAccess n = (PropertyAccess) node;
      collectPlaceholderNames(n.left, names);
      collectPlaceholderNames(n.right, names);
      return;
    }
    if (node instanceof IndexAccess) {
      IndexAccess n = (IndexAccess) node;
      collectPlaceholderNames(n.array, names);
      for (Expr index : n.indices) collectPlaceholderNames(index, names);
      return;
    }
    if (node instanceof Array) {
      Array n = (Array) node;
      if (n.elements != null) {
        for (Expr elem : n.elements) {
          collectPlaceholderNames(elem, names);
        }
      }
      return;
    }
    if (node instanceof Tuple) {
      Tuple n = (Tuple) node;
      if (n.elements != null) {
        for (Expr elem : n.elements) {
          collectPlaceholderNames(elem, names);
        }
      }
      return;
    }
    if (node instanceof ExprIf) {
      ExprIf n = (ExprIf) node;
      collectPlaceholderNames(n.condition, names);
      collectPlaceholderNames(n.thenExpr, names);
      collectPlaceholderNames(n.elseExpr, names);
      return;
    }
    if (node instanceof BooleanChain) {
      BooleanChain n = (BooleanChain) node;
      if (n.expressions != null) {
        for (Expr expr : n.expressions) {
          collectPlaceholderNames(expr, names);
        }
      }
      return;
    }
    if (node instanceof ChainedComparison) {
      ChainedComparison n = (ChainedComparison) node;
      if (n.expressions != null) {
        for (Expr expr : n.expressions) {
          collectPlaceholderNames(expr, names);
        }
      }
      return;
    }
    if (node instanceof Lambda) {
      return;
    }

    if (node instanceof Block) {
      Block n = (Block) node;
      if (n.statements != null) {
        for (Stmt stmt : n.statements) {
          collectPlaceholderNames(stmt, names);
        }
      }
      return;
    }
    if (node instanceof SlotAssignment) {
      SlotAssignment n = (SlotAssignment) node;
      for (Expr val : n.values) {
        collectPlaceholderNames(val, names);
      }
      return;
    }
    if (node instanceof Assign) {
      Assign n = (Assign) node;
      if (n.isSingle()) {
        collectPlaceholderNames(n.left, names);
        collectPlaceholderNames(n.right, names);
      } else {
        for (Expr expr : n.leftExprs) {
          collectPlaceholderNames(expr, names);
        }
        for (Expr expr : n.rightExprs) {
          collectPlaceholderNames(expr, names);
        }
      }
      return;
    }
    if (node instanceof Decl) {
      Decl d = (Decl) node;
      if (d.kind == Decl.Kind.VAR) {
        collectPlaceholderNames(d.value, names);
      }
      return;
    }
    if (node instanceof DeclStmt) {
      DeclStmt ds = (DeclStmt) node;
      collectPlaceholderNames(ds.declaration, names);
      return;
    }
    if (node instanceof SlotAccess) {
      SlotAccess n = (SlotAccess) node;
      collectPlaceholderNames(n.methodCall, names);
      collectPlaceholderNames(n.lambda, names);
      return;
    }
  }
}
