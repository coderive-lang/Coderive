// Method.java
package cod.compiler.ast.node;


import java.util.List;
import java.util.ArrayList;

import cod.source.TokenType.Keyword;

public class Method extends Node {
    public String methodName;
    public String associatedClass;
    /** The class declaring this method, set at parse time so calls resolve it from its own unit. */
    public Type ownerType;
    public Keyword visibility = Keyword.SHARE;
    public List<Decl> returnSlots = new ArrayList<Decl>();
    public List<Decl> parameters = new ArrayList<Decl>();
    public List<Stmt> body = new ArrayList<Stmt>();
    public boolean isNative = false;
    public boolean isPolicyMethod = false;
    public boolean isUnsafe = false;
    public String returnType = null;
    public List<String> returnTypeConstraint = null;
}