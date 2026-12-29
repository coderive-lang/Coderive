// AstMarkers.java
package cod.umgr.codec;

/**
 * AST node type markers - organized exactly like VM instructions.
 *
 * Groups:
 * - PROGRAM: 0x00-0x0F (program structure)
 * - DECL: 0x10-0x1F (type declarations)
 * - POLICY: 0x20-0x2F (policy declarations)
 * - STMT: 0x30-0x3F (statements)
 * - EXPR: 0x40-0x4F (expressions)
 * - LITERAL: 0x50-0x5F (literals)
 * - SLOT: 0x60-0x6F (slot operations)
 * - OTHER: 0x70-0x7F (miscellaneous)
 *
 * Each marker = group_base + offset, just like VM instructions!
 */
public final class AstMarkers {

    // ========== GROUP BASES ==========
    private static final int PROGRAM = 0x00;
    private static final int DECL = 0x10;
    private static final int POLICY = 0x20;
    private static final int STMT = 0x30;
    private static final int EXPR = 0x40;
    private static final int LITERAL = 0x50;
    private static final int SLOT = 0x60;
    private static final int OTHER = 0x70;

    // ========== PROGRAM STRUCTURE (0x00-0x0F) ==========
    public static final byte MARKER_PROGRAM = (byte)(0 + PROGRAM);
    public static final byte MARKER_UNIT = (byte)(1 + PROGRAM);
    public static final byte MARKER_USE = (byte)(2 + PROGRAM);

    // ========== TYPE DECLARATIONS (0x10-0x1F) ==========
    public static final byte MARKER_TYPE = (byte)(0 + DECL);
    public static final byte MARKER_DECL = (byte)(1 + DECL);
    public static final byte MARKER_METHOD = (byte)(2 + DECL);
    public static final byte MARKER_CONSTRUCTOR = (byte)(3 + DECL);
    public static final byte MARKER_CONSTRUCTOR_CALL = (byte)(4 + DECL);
    public static final byte MARKER_DECL_STMT = (byte)(5 + DECL);

    // ========== POLICY DECLARATIONS (0x20-0x2F) ==========
    public static final byte MARKER_POLICY = (byte)(0 + POLICY);
    public static final byte MARKER_POLICY_METHOD = (byte)(1 + POLICY);

    // ========== STATEMENTS (0x30-0x3F) ==========
    public static final byte MARKER_BLOCK = (byte)(0 + STMT);
    public static final byte MARKER_ASSIGN = (byte)(1 + STMT);
    public static final byte MARKER_STMT_IF = (byte)(2 + STMT);
    public static final byte MARKER_EXPR_IF = (byte)(3 + STMT);
    public static final byte MARKER_FOR = (byte)(4 + STMT);
    public static final byte MARKER_SKIP = (byte)(5 + STMT);
    public static final byte MARKER_BREAK = (byte)(6 + STMT);
    public static final byte MARKER_EXPR_STMT = (byte)(7 + STMT);
    public static final byte MARKER_TUPLE = (byte)(8 + STMT);

    // ========== EXPRESSIONS (0x40-0x4F) ==========
    public static final byte MARKER_BINARY_OP = (byte)(0 + EXPR);
    public static final byte MARKER_UNARY = (byte)(1 + EXPR);
    public static final byte MARKER_TYPE_CAST = (byte)(2 + EXPR);
    public static final byte MARKER_METHOD_CALL = (byte)(3 + EXPR);
    public static final byte MARKER_ARRAY = (byte)(4 + EXPR);
    public static final byte MARKER_INDEX_ACCESS = (byte)(5 + EXPR);
    public static final byte MARKER_RANGE_INDEX = (byte)(6 + EXPR);
    public static final byte MARKER_BOOLEAN_CHAIN = (byte)(8 + EXPR);
    public static final byte MARKER_CHAINED_COMPARISON = (byte)(9 + EXPR);
    public static final byte MARKER_PROPERTY_ACCESS = (byte)(10 + EXPR);

    // ========== LITERALS (0x50-0x5F) ==========
    public static final byte MARKER_LITERAL = (byte)(1 + LITERAL);

    // ========== SLOT OPERATIONS (0x60-0x6F) ==========
    public static final byte MARKER_SLOT_ACCESS = (byte)(0 + SLOT);
    public static final byte MARKER_SLOT_DECLARATION = (byte)(1 + SLOT);
    public static final byte MARKER_SLOT_ASSIGNMENT = (byte)(2 + SLOT);
    public static final byte MARKER_LAMBDA = (byte)(3 + SLOT);

    // ========== OTHER (0x70-0x7F) ==========
    public static final byte MARKER_THIS = (byte)(0 + OTHER);
    public static final byte MARKER_SUPER = (byte)(1 + OTHER);
    public static final byte MARKER_IDENTIFIER = (byte)(2 + OTHER);
    public static final byte MARKER_RANGE_LITERAL = (byte)(3 + OTHER);
    public static final byte MARKER_TYPE_CONSTRAINT = (byte)(4 + OTHER);

    private AstMarkers() {}
}