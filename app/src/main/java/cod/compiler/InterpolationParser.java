package cod.compiler;

import cod.compiler.ast.node.Expr;

import java.util.ArrayList;
import java.util.List;

/** Splits an interpolated string into text parts (String) and expression parts (Expr). */
final class InterpolationParser {
    private InterpolationParser() {}

    static List<Object> parse(String value) {
        List<Object> parts = new ArrayList<Object>();
        StringBuilder currentText = new StringBuilder();
        int pos = 0;
        boolean inEscape = false;
        
        while (pos < value.length()) {
            char c = value.charAt(pos);
            
            if (inEscape) {
                switch (c) {
                    case 'n': currentText.append('\n'); break;
                    case 't': currentText.append('\t'); break;
                    case 'r': currentText.append('\r'); break;
                    case 'b': currentText.append('\b'); break;
                    case 'f': currentText.append('\f'); break;
                    case '\\': currentText.append('\\'); break;
                    case '"': currentText.append('"'); break;
                    case '{': currentText.append('{'); break;
                    default: currentText.append('\\').append(c); break;
                }
                inEscape = false;
                pos++;
                continue;
            }
            
            if (c == '\\') {
                inEscape = true;
                pos++;
                continue;
            }
            
            if (c == '{') {
                int endPos = findMatchingBrace(value, pos);
                if (endPos == -1) {
                    currentText.append('{');
                    pos++;
                    continue;
                }
                
                if (currentText.length() > 0) {
                    parts.add(currentText.toString());
                    currentText.setLength(0);
                }
                
                String exprText = value.substring(pos + 1, endPos);
                Expr expr = parseInterpolationExpression(exprText);
                parts.add(expr);
                
                pos = endPos + 1;
                continue;
            }
            
            currentText.append(c);
            pos++;
        }
        
        if (currentText.length() > 0) {
            parts.add(currentText.toString());
        }
        
        return parts;
    }

    private static int findMatchingBrace(String str, int startPos) {
        int depth = 0;
        for (int i = startPos + 1; i < str.length(); i++) {
            char c = str.charAt(i);
            if (c == '{') {
                depth++;
            } else if (c == '}') {
                if (depth == 0) {
                    return i;
                }
                depth--;
            } else if (c == '\\') {
                i++;
            }
        }
        return -1;
    }

    private static Expr parseInterpolationExpression(String exprText) {
        cod.compiler.lexer.MainLexer tempLexer = 
            new cod.compiler.lexer.MainLexer(exprText, true);
        List<cod.source.Token> tokens = tempLexer.tokenize();
        
        cod.compiler.parser.context.ParserContext subCtx = 
            new cod.compiler.parser.context.ParserContext(tokens);
        
        cod.compiler.parser.ExpressionParser subParser = 
            new cod.compiler.parser.ExpressionParser(subCtx, null, null);
        
        return subParser.parseExpr();
    }
}
