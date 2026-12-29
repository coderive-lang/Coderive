// Type.java
package cod.compiler.ast.node;


import java.util.List;
import java.util.ArrayList;
import java.util.Map;

import cod.source.Token;
import cod.source.TokenType.Keyword;

public class Type extends Node {
  public String name;
  /** Name of the unit this class was declared in; used to resolve sibling classes from its own unit. */
  public String unitName;
  public Keyword visibility = Keyword.SHARE;
  public String extendName = null;
  public List<Decl> fields = new ArrayList<Decl>();
  public Constructor constructor;
  public List<Method> methods = new ArrayList<Method>();
  public List<Stmt> statements = new ArrayList<Stmt>();
  public List<Constructor> constructors = new ArrayList<Constructor>();
  public List<String> implementedPolicies = new ArrayList<String>();
  public boolean isUnsafe = false;
  public List<String> typeConstraintTypes = null;
  
  public Token extendToken;
  public Token parentToken;
  public Map<String, Token> policyTokens;
  public List<String> cachedAncestorPolicies = null;
  public boolean viralPoliciesValidated = false;
}