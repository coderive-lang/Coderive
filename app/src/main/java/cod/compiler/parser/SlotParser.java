// SlotParser.java
package cod.compiler.parser;


import cod.compiler.ast.Factory;
import cod.compiler.ast.node.*;
import cod.source.Token;
import cod.error.ErrorLogger;
import static cod.source.TokenType.*;
import static cod.source.TokenType.Symbol.*;
import java.util.ArrayList;
import java.util.List;

public class SlotParser {
    
    private final BaseParser parser;
    private final ExpressionParser exprParser;
    
    public SlotParser(ExpressionParser parser) {
        this.parser = parser;
        this.exprParser = parser;
    }
    
    public SlotParser(StatementParser parser) {
        this.parser = parser;
        this.exprParser = parser.expressionParser;
    }
    
    public SlotParser(DeclarationParser parser) {
        this.parser = parser;
        this.exprParser = parser.getStatementParser().expressionParser;
    }
    
    public List<Decl> parseSlotContract() {
        parser.expect(DOUBLE_COLON);
        List<Decl> slots = new ArrayList<Decl>();
        
        boolean isNamedMode = false;
        boolean determined = false;
        int index = 0;
        
        if (parser.like(ID, COLON)) {
            isNamedMode = true;
            determined = true;
        }

        do {
            int startPosition = parser.getPosition();
            Token startToken = parser.now();

            if (!determined) {
                determined = true;
            } else {
                if (isNamedMode && !parser.like(ID, COLON)) {
                    throw ErrorLogger.inconsistentNamedSlot(parser.now());
                }
                if (!isNamedMode && parser.like(ID, COLON)) {
                    throw ErrorLogger.inconsistentUnnamedSlot(parser.now());
                }
            }

            String name;
            String type;
            List<String> typeConstraintTypes = null;
            Token nameToken = null;
            
            if (isNamedMode) {
                nameToken = parser.now();
                name = parser.expect(ID).getText();
                parser.expect(COLON);
                if (parser.isTypeConstraint()) {
                    typeConstraintTypes = parser.parseTypeConstraint();
                    type = "type";
                } else {
                    type = parser.parseTypeReference();
                }
            } else {
                name = String.valueOf(index++);
                if (parser.isTypeConstraint()) {
                    typeConstraintTypes = parser.parseTypeConstraint();
                    type = "type";
                } else {
                    type = parser.parseTypeReference();
                }
            }
            
            Decl slot;
            if (typeConstraintTypes != null) {
                slot = Factory.createSlotWithTypeConstraint(name, typeConstraintTypes, nameToken);
            } else {
                slot = Factory.createSlot(name, type, nameToken);
            }
            slot.setSpan(startToken.span); 
            slots.add(slot);

            if (parser.getPosition() == startPosition) {
                throw ErrorLogger.parserStuckInSlotContract(parser.now());
            }
            
        } while (parser.consume(COMMA));
        
        return slots;
    }

    private SlotAssignment parseUnifiedSlotAssignments() {
        Token startToken = parser.now();
        SlotAssignment slots = Factory.createSlotAssignment(startToken);
        slots.setSpan(startToken.span); 
        
        do {
            int startPosition = parser.getPosition();

            String slotName = null;
            if (parser.like(ID, COLON)) {
                slotName = parser.expect(ID).getText();
                parser.expect(COLON);
            }
            
            Expr value = exprParser.parseExpr();
            
            if (slotName != null) {
                slots.add(slotName, value);
            } else {
                slots.add(value);
            }

            if (parser.getPosition() == startPosition) {
                throw ErrorLogger.parserStuckInSlotAssignment(parser.now());
            }
            
        } while (parser.consume(COMMA));
        
        return slots;
    }
    
    public SlotAssignment parseParenthesizedSlotAssignments(Token tildeArrowToken) {
        parser.expect(LPAREN);
        if (parser.is(RPAREN)) {
            throw ErrorLogger.lambdaNeedsReturnValue(tildeArrowToken);
        }
        SlotAssignment slots = parseUnifiedSlotAssignments();
        parser.expect(RPAREN);
        return slots;
    }
    
    public SlotAssignment parseSlotAssignmentsAsStmt(Token tildeArrowToken) {
        return parseParenthesizedSlotAssignments(tildeArrowToken);
    }
    
    public void validateSlotCount(List<Decl> contract, SlotAssignment assignments, Token errorToken) {
        if (contract != null && !contract.isEmpty() && contract.size() != assignments.values.size()) {
            throw ErrorLogger.slotCountMismatch(contract.size(), assignments.values.size(), errorToken);
        }
    }
}