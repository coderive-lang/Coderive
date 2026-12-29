package cod.compiler.ast.node;

import cod.compiler.ast.node.ImportSpec;
import java.util.ArrayList;
import java.util.List;

public class Use extends Node {

    public List<String> imports;
    public List<ImportSpec> importSpecs;
    public Program resolvedProgram;

    public Use() {
        this.imports = new ArrayList<String>();
        this.importSpecs = new ArrayList<ImportSpec>();
        this.resolvedProgram = null;
    }

    public Use(List<String> imports) {
        this.imports = imports != null ? imports : new ArrayList<String>();
        this.importSpecs = new ArrayList<ImportSpec>();
        this.resolvedProgram = null;
    }
}