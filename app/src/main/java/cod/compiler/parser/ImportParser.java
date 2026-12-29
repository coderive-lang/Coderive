package cod.compiler.parser;

import cod.compiler.ast.node.ImportSpec;

import cod.debug.DebugSystem;
import cod.source.Token;
import cod.compiler.parser.context.ParserContext;
import cod.error.ErrorLogger;
import java.util.ArrayList;
import java.util.List;

import static cod.source.TokenType.*;
import static cod.source.TokenType.Symbol.*;

public class ImportParser extends BaseParser {

    private static final String LOG_TAG = "IMPORT_PARSER";

    public ImportParser(ParserContext ctx) {
        super(ctx);
        if (TRACE) DebugSystem.trace(LOG_TAG, "ImportParser initialized");
    }

    public ImportSpec parseImportSpec() {
        if (TRACE) DebugSystem.trace(LOG_TAG, "parseImportSpec() at position " + getPosition());
        String raw = parseRawText();
        if (raw.isEmpty()) {
            throw ErrorLogger.emptyImportSpec(now());
        }
        if (TRACE) DebugSystem.trace(LOG_TAG, "parseImportSpec() -> raw: '" + raw + "'");
        return parseImportPath(raw);
    }

    private String parseRawText() {
        if (TRACE) DebugSystem.trace(LOG_TAG, "parseRawText() at position " + getPosition());
        StringBuilder spec = new StringBuilder();
        int parenDepth = 0;
        int bracketDepth = 0;

        while (!is(EOF)) {
            if (parenDepth == 0 && bracketDepth == 0 && (is(COMMA) || is(RBRACE))) {
                break;
            }
            Token token = consume();
            if (token == null || token.type == EOF) {
                break;
            }

            if (token.symbol == LPAREN) {
                parenDepth++;
            } else if (token.symbol == RPAREN && parenDepth > 0) {
                parenDepth--;
            } else if (token.symbol == LBRACKET) {
                bracketDepth++;
            } else if (token.symbol == RBRACKET && bracketDepth > 0) {
                bracketDepth--;
            }

            spec.append(token.getText());
        }

        String result = spec.toString().trim();
        if (TRACE) DebugSystem.trace(LOG_TAG, "parseRawText() -> '" + result + "'");
        return result;
    }

    private ImportSpec parseImportPath(String path) {
        if (TRACE) DebugSystem.trace(LOG_TAG, "parseImportPath() -> '" + path + "'");
        if (path.startsWith("^")) {
            if (TRACE) DebugSystem.trace(LOG_TAG, "parseImportPath() -> relative import");
            return parseRelativeImport(path);
        }

        if (path.endsWith(".*")) {
            String prefix = path.substring(0, path.length() - 2);
            if (TRACE) DebugSystem.trace(LOG_TAG, "parseImportPath() -> wildcard import: '" + prefix + ".*'");
            return parseModuleWildcard(prefix);
        }

        if (path.contains("[") && path.contains("]")) {
            if (TRACE) DebugSystem.trace(LOG_TAG, "parseImportPath() -> grouped import");
            return parseGroupedImport(path);
        }

        if (TRACE) DebugSystem.trace(LOG_TAG, "parseImportPath() -> single import");
        return parseSingleImport(path);
    }

    private ImportSpec parseRelativeImport(String path) {
        if (TRACE) DebugSystem.trace(LOG_TAG, "parseRelativeImport() -> '" + path + "'");
        if (path.length() < 3) {
            throw ErrorLogger.invalidRelativeImport(path, now());
        }

        char secondChar = path.charAt(1);
        if (secondChar < '0' || secondChar > '9') {
            throw ErrorLogger.expectedNumberAfterCaret(path, now());
        }

        int dotIndex = path.indexOf('.', 2);
        if (dotIndex == -1) {
            throw ErrorLogger.invalidRelativeImport(path, now());
        }

        String numPart = path.substring(1, dotIndex);
        int level;
        try {
            level = Integer.parseInt(numPart);
        } catch (NumberFormatException e) {
            throw ErrorLogger.invalidNumberInRelativeImport(numPart, now());
        }

        if (level <= 0) {
            throw ErrorLogger.relativeLevelMustBePositive(level, now());
        }

        String rest = path.substring(dotIndex + 1);
        if (rest.isEmpty()) {
            throw ErrorLogger.missingPathAfterRelative(path, now());
        }

        if (TRACE) DebugSystem.trace(LOG_TAG, "parseRelativeImport() -> level: " + level + ", rest: '" + rest + "'");
        return ImportSpec.relative(level, rest);
    }

    private ImportSpec parseModuleWildcard(String prefix) {
        if (TRACE) DebugSystem.trace(LOG_TAG, "parseModuleWildcard() -> '" + prefix + "'");
        if (prefix.contains("[") && prefix.contains("]")) {
            int bracketStart = prefix.indexOf('[');
            int bracketEnd = findMatchingBracket(prefix, bracketStart);

            String unitPart = prefix.substring(0, bracketStart);
            String modulesStr = prefix.substring(bracketStart + 1, bracketEnd);

            if (unitPart.endsWith(".")) {
                unitPart = unitPart.substring(0, unitPart.length() - 1);
            }

            String unit = unitPart;
            List<String> modules = splitByComma(modulesStr);

            for (String m : modules) {
                if (m.contains("[") || m.contains("]")) {
                    throw ErrorLogger.nestedBracketsNotAllowed(m, now());
                }
            }

            if (TRACE) DebugSystem.trace(LOG_TAG, "parseModuleWildcard() -> module group wildcard: unit='" + unit + "', modules=" + modules);
            return ImportSpec.moduleGroupWildcard(unit, modules);
        }

        int lastDot = prefix.lastIndexOf('.');
        if (lastDot == -1) {
            throw ErrorLogger.invalidModuleWildcard(prefix, now());
        }

        String unit = prefix.substring(0, lastDot);
        String module = prefix.substring(lastDot + 1);
        if (TRACE) DebugSystem.trace(LOG_TAG, "parseModuleWildcard() -> module wildcard: unit='" + unit + "', module='" + module + "'");
        return ImportSpec.moduleWildcard(unit, module);
    }

    private ImportSpec parseSingleImport(String path) {
        if (TRACE) DebugSystem.trace(LOG_TAG, "parseSingleImport() -> '" + path + "'");
        int lastDot = path.lastIndexOf('.');
        if (lastDot == -1) {
            throw ErrorLogger.invalidImportPath(now());
        }

        String prefix = path.substring(0, lastDot);
        String item = path.substring(lastDot + 1);
        if (TRACE) DebugSystem.trace(LOG_TAG, "parseSingleImport() -> prefix='" + prefix + "', item='" + item + "'");

        if (item.contains("(")) {
            if (TRACE) DebugSystem.trace(LOG_TAG, "parseSingleImport() -> method/function import");
            return parseMethodImport(prefix, item);
        }

        if (!item.isEmpty() && Character.isUpperCase(item.charAt(0))) {
            if (TRACE) DebugSystem.trace(LOG_TAG, "parseSingleImport() -> class import");
            return parseClassImport(prefix, item);
        }

        if (TRACE) DebugSystem.trace(LOG_TAG, "parseSingleImport() -> field/function import");
        return parseFieldOrFunctionImport(prefix, item);
    }

    private ImportSpec parseClassImport(String prefix, String className) {
        if (TRACE) DebugSystem.trace(LOG_TAG, "parseClassImport() -> prefix='" + prefix + "', class='" + className + "'");
        int lastDot = prefix.lastIndexOf('.');
        if (lastDot == -1) {
            throw ErrorLogger.invalidClassImport(prefix + "." + className, now());
        }

        String unit = prefix.substring(0, lastDot);
        String module = prefix.substring(lastDot + 1);
        if (TRACE) DebugSystem.trace(LOG_TAG, "parseClassImport() -> unit='" + unit + "', module='" + module + "'");
        return ImportSpec.classImport(unit, module, className);
    }

    private ImportSpec parseMethodImport(String prefix, String methodWithParams) {
        if (TRACE) DebugSystem.trace(LOG_TAG, "parseMethodImport() -> prefix='" + prefix + "', method='" + methodWithParams + "'");
        int lastDot = prefix.lastIndexOf('.');
        if (lastDot == -1) {
            throw ErrorLogger.invalidMethodImport(prefix + "." + methodWithParams, now());
        }

        int parenStart = methodWithParams.indexOf('(');
        String methodName = methodWithParams.substring(0, parenStart);
        String params = methodWithParams.substring(parenStart + 1, methodWithParams.length() - 1);

        List<String> paramTypes = new ArrayList<String>();
        if (!params.isEmpty()) {
            for (String p : params.split(",")) {
                paramTypes.add(p.trim());
            }
        }
        if (TRACE) DebugSystem.trace(LOG_TAG, "parseMethodImport() -> method='" + methodName + "', params=" + paramTypes);

        String[] parts = prefix.split("\\.");
        if (parts.length >= 3) {
            String lastPart = parts[parts.length - 1];
            if (!lastPart.isEmpty() && Character.isUpperCase(lastPart.charAt(0))) {
                String className = lastPart;
                StringBuilder unitModule = new StringBuilder();
                for (int i = 0; i < parts.length - 1; i++) {
                    if (i > 0) {
                        unitModule.append(".");
                    }
                    unitModule.append(parts[i]);
                }
                String unitModuleStr = unitModule.toString();
                int dot = unitModuleStr.lastIndexOf('.');
                String unit;
                String module;
                if (dot == -1) {
                    unit = unitModuleStr;
                    module = "";
                } else {
                    unit = unitModuleStr.substring(0, dot);
                    module = unitModuleStr.substring(dot + 1);
                }
                if (TRACE) DebugSystem.trace(LOG_TAG, "parseMethodImport() -> class method: unit='" + unit + "', module='" + module + "', class='" + className + "'");
                return ImportSpec.methodImport(unit, module, className, methodName, paramTypes);
            }
        }

        int dot = prefix.lastIndexOf('.');
        if (dot == -1) {
            throw ErrorLogger.invalidFunctionImport(prefix + "." + methodWithParams, now());
        }

        String unit = prefix.substring(0, dot);
        String module = prefix.substring(dot + 1);
        if (TRACE) DebugSystem.trace(LOG_TAG, "parseMethodImport() -> function: unit='" + unit + "', module='" + module + "'");
        return ImportSpec.functionImport(unit, module, methodName, paramTypes);
    }

    private ImportSpec parseFieldOrFunctionImport(String prefix, String itemName) {
        if (TRACE) DebugSystem.trace(LOG_TAG, "parseFieldOrFunctionImport() -> prefix='" + prefix + "', item='" + itemName + "'");
        int lastDot = prefix.lastIndexOf('.');
        if (lastDot == -1) {
            throw ErrorLogger.invalidImportPath(now());
        }

        String unit = prefix.substring(0, lastDot);
        String module = prefix.substring(lastDot + 1);

        String[] parts = module.split("\\.");
        if (parts.length > 1) {
            String actualModule = parts[0];
            String className = parts[1];
            if (TRACE) DebugSystem.trace(LOG_TAG, "parseFieldOrFunctionImport() -> class field: module='" + actualModule + "', class='" + className + "'");
            return ImportSpec.fieldImport(unit, actualModule, className, itemName);
        }

        if (TRACE) DebugSystem.trace(LOG_TAG, "parseFieldOrFunctionImport() -> module field: unit='" + unit + "', module='" + module + "'");
        return ImportSpec.moduleFieldImport(unit, module, itemName);
    }

    private ImportSpec parseGroupedImport(String path) {
        if (TRACE) DebugSystem.trace(LOG_TAG, "parseGroupedImport() -> '" + path + "'");
        int bracketStart = path.indexOf('[');
        int bracketEnd = findMatchingBracket(path, bracketStart);

        String prefix = path.substring(0, bracketStart);
        String itemsStr = path.substring(bracketStart + 1, bracketEnd);
        String suffix = path.substring(bracketEnd + 1);

        if (prefix.endsWith(".")) {
            prefix = prefix.substring(0, prefix.length() - 1);
        }

        if (suffix.equals(".*")) {
            String unit = prefix;
            List<String> modules = splitByComma(itemsStr);
            for (String m : modules) {
                if (m.contains("[") || m.contains("]")) {
                    throw ErrorLogger.nestedBracketsNotAllowed(m, now());
                }
            }
            if (TRACE) DebugSystem.trace(LOG_TAG, "parseGroupedImport() -> module group wildcard: unit='" + unit + "', modules=" + modules);
            return ImportSpec.moduleGroupWildcard(unit, modules);
        }

        int lastDot = prefix.lastIndexOf('.');
        if (lastDot == -1) {
            throw ErrorLogger.invalidGroupedImport(path, now());
        }

        String unit = prefix.substring(0, lastDot);
        String module = prefix.substring(lastDot + 1);

        String[] parts = module.split("\\.");
        String actualModule;
        String className = null;

        if (parts.length > 1) {
            actualModule = parts[0];
            className = parts[1];
        } else {
            actualModule = module;
        }

        if (TRACE) DebugSystem.trace(LOG_TAG, "parseGroupedImport() -> nested: unit='" + unit + "', module='" + actualModule + "', class='" + className + "'");
        List<ImportSpec> children = parseGroupedItems(itemsStr, unit, actualModule, className);
        return ImportSpec.nested(unit, actualModule, children);
    }

    private List<ImportSpec> parseGroupedItems(String itemsStr, String unit, String module, String parentClassName) {
        if (TRACE) DebugSystem.trace(LOG_TAG, "parseGroupedItems() -> unit='" + unit + "', module='" + module + "', parentClass='" + parentClassName + "'");
        List<ImportSpec> children = new ArrayList<ImportSpec>();

        List<String> items = splitByComma(itemsStr);

        for (String item : items) {
            String trimmed = item.trim();
            if (trimmed.isEmpty()) {
                continue;
            }

            if (trimmed.contains("[") && trimmed.contains("]")) {
                if (TRACE) DebugSystem.trace(LOG_TAG, "parseGroupedItems() -> nested item: '" + trimmed + "'");
                children.add(parseNestedItem(trimmed, unit, module, parentClassName));
            } else if (trimmed.contains("(")) {
                String methodName = trimmed.substring(0, trimmed.indexOf('('));
                String params = trimmed.substring(trimmed.indexOf('(') + 1, trimmed.length() - 1);
                List<String> paramTypes = new ArrayList<String>();
                if (!params.isEmpty()) {
                    for (String p : params.split(",")) {
                        paramTypes.add(p.trim());
                    }
                }
                if (parentClassName != null) {
                    if (TRACE) DebugSystem.trace(LOG_TAG, "parseGroupedItems() -> class method: '" + methodName + "'");
                    children.add(ImportSpec.methodImport(unit, module, parentClassName, methodName, paramTypes));
                } else {
                    if (TRACE) DebugSystem.trace(LOG_TAG, "parseGroupedItems() -> function: '" + methodName + "'");
                    children.add(ImportSpec.functionImport(unit, module, methodName, paramTypes));
                }
            } else if (Character.isUpperCase(item.charAt(0))) {
                if (parentClassName != null) {
                    if (TRACE) DebugSystem.trace(LOG_TAG, "parseGroupedItems() -> class field: '" + item + "'");
                    children.add(ImportSpec.fieldImport(unit, module, parentClassName, item));
                } else {
                    if (TRACE) DebugSystem.trace(LOG_TAG, "parseGroupedItems() -> class: '" + item + "'");
                    children.add(ImportSpec.classImport(unit, module, item));
                }
            } else {
                if (parentClassName != null) {
                    if (TRACE) DebugSystem.trace(LOG_TAG, "parseGroupedItems() -> class field: '" + item + "'");
                    children.add(ImportSpec.fieldImport(unit, module, parentClassName, item));
                } else {
                    if (TRACE) DebugSystem.trace(LOG_TAG, "parseGroupedItems() -> module field: '" + item + "'");
                    children.add(ImportSpec.moduleFieldImport(unit, module, item));
                }
            }
        }

        if (TRACE) DebugSystem.trace(LOG_TAG, "parseGroupedItems() -> " + children.size() + " children");
        return children;
    }

    private ImportSpec parseNestedItem(String item, String unit, String module, String parentClassName) {
        if (TRACE) DebugSystem.trace(LOG_TAG, "parseNestedItem() -> '" + item + "'");
        int bracketStart = item.indexOf('[');
        int bracketEnd = findMatchingBracket(item, bracketStart);

        String className = item.substring(0, bracketStart).trim();
        String itemsStr = item.substring(bracketStart + 1, bracketEnd);

        List<ImportSpec> children = new ArrayList<ImportSpec>();

        for (String method : splitByComma(itemsStr)) {
            String trimmed = method.trim();
            if (trimmed.isEmpty()) {
                continue;
            }

            if (trimmed.contains("(")) {
                String methodName = trimmed.substring(0, trimmed.indexOf('('));
                String params = trimmed.substring(trimmed.indexOf('(') + 1, trimmed.length() - 1);
                List<String> paramTypes = new ArrayList<String>();
                if (!params.isEmpty()) {
                    for (String p : params.split(",")) {
                        paramTypes.add(p.trim());
                    }
                }
                if (TRACE) DebugSystem.trace(LOG_TAG, "parseNestedItem() -> nested method: '" + methodName + "'");
                children.add(ImportSpec.methodImport(unit, module, className, methodName, paramTypes));
            } else {
                if (TRACE) DebugSystem.trace(LOG_TAG, "parseNestedItem() -> nested field: '" + trimmed + "'");
                children.add(ImportSpec.fieldImport(unit, module, className, trimmed));
            }
        }

        return ImportSpec.nested(unit, module, children);
    }

    private List<String> splitByComma(String str) {
        List<String> result = new ArrayList<String>();
        int depth = 0;
        StringBuilder current = new StringBuilder();

        for (int i = 0; i < str.length(); i++) {
            char c = str.charAt(i);
            if (c == '[' || c == '(') {
                depth++;
            } else if (c == ']' || c == ')') {
                depth--;
            } else if (c == ',' && depth == 0) {
                String trimmed = current.toString().trim();
                if (!trimmed.isEmpty()) {
                    result.add(trimmed);
                }
                current.setLength(0);
                continue;
            }
            current.append(c);
        }

        if (current.length() > 0) {
            String trimmed = current.toString().trim();
            if (!trimmed.isEmpty()) {
                result.add(trimmed);
            }
        }

        return result;
    }

    private int findMatchingBracket(String str, int start) {
        int depth = 1;
        for (int i = start + 1; i < str.length(); i++) {
            char c = str.charAt(i);
            if (c == '[') {
                depth++;
            } else if (c == ']') {
                depth--;
                if (depth == 0) {
                    return i;
                }
            }
        }
        throw ErrorLogger.unclosedBracket(str, now());
    }
}