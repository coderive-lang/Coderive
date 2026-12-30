package cod.bytecode;

/**
 * Compact instruction representation using primitive arrays. Defines all opcodes, operand kinds,
 * flags, and decoder utilities.
 */
public final class Instruction {

  public static final class Opcode {
    // Group bases (16 slots each)
    private static final int CTRL = 0x00;
    private static final int MATH = 0x10;
    private static final int CMP = 0x20;
    private static final int MEM = 0x30;
    private static final int LAZY = 0x40;
    private static final int FUNC = 0x50;
    private static final int SLOT = 0x60;
    private static final int FORMULA = 0x70;

    // Control flow (0x00-0x0F)
    public static final byte NOP =  (0 + CTRL);
    public static final byte BRANCH =  (1 + CTRL);
    public static final byte BRANCH_IF =  (2 + CTRL);
    public static final byte RETURN =  (3 + CTRL);
    public static final byte CALL =  (4 + CTRL);
    public static final byte NCALL =  (5 + CTRL);
    public static final byte TCALL =  (6 + CTRL);
    public static final byte SELF =  (7 + CTRL);
    public static final byte CLOSURE =  (8 + CTRL);
    public static final byte LAMBDA =  (9 + CTRL);
    public static final byte ANCESTOR =  (10 + CTRL);
    /** Calls a method of another class by name, e.g. Helper.calc(...). Args are packed into one list. */
    public static final byte CALLSTATIC =  (11 + CTRL);
    /** Constructs an object: class name id, packed argument list, optional comma-joined argument names. */
    public static final byte NEW =  (12 + CTRL);
    /** safe(...) boundary: immediate 1 allows unsafe calls from here on, 0 ends the allowance. */
    public static final byte UNSAFE =  (13 + CTRL);

    // Arithmetic (0x10-0x1F)
    public static final byte ASSIGN =  (0 + MATH);
    public static final byte ADD =  (1 + MATH);
    public static final byte SUB =  (2 + MATH);
    public static final byte MUL =  (3 + MATH);
    public static final byte DIV =  (4 + MATH);
    public static final byte MOD =  (5 + MATH);
    public static final byte AND =  (6 + MATH);
    public static final byte SHL =  (7 + MATH);
    public static final byte SHR =  (8 + MATH);

    // Comparison (0x20-0x2F)
    public static final byte EQ =  (0 + CMP);
    public static final byte NE =  (1 + CMP);
    public static final byte GT =  (2 + CMP);
    public static final byte LT =  (3 + CMP);
    public static final byte GTE =  (4 + CMP);
    public static final byte LTE =  (5 + CMP);

    // Memory (0x30-0x3F)
    public static final byte LOAD =  (0 + MEM);
    public static final byte STORE =  (1 + MEM);

    // Lazy operations (0x40-0x4F)
    public static final byte LGET =  (0 + LAZY);
    public static final byte LSET =  (1 + LAZY);
    public static final byte LCOMMIT =  (2 + LAZY);
    public static final byte LSIZE =  (3 + LAZY);
    public static final byte LSLICE =  (4 + LAZY);
    /** LSTEP dest, value: the step of a "for x of array by n" loop, which must be positive. */
    public static final byte LSTEP =  (5 + LAZY);

    // Functional (0x50-0x5F)
    public static final byte RANGE =  (0 + FUNC);
    public static final byte RANGE_S =  (1 + FUNC);
    public static final byte MAP =  (2 + FUNC);
    public static final byte FILTER =  (3 + FUNC);
    public static final byte REDUCE =  (4 + FUNC);
    public static final byte WHERE =  (5 + FUNC);
    public static final byte SCAN =  (6 + FUNC);
    public static final byte ZIP =  (7 + FUNC);
    public static final byte TAKE =  (8 + FUNC);
    public static final byte FILTER_MAP =  (9 + FUNC);
    public static final byte FILTER_MAP_REDUCE =  (10 + FUNC);

    // Slot operations (0x60-0x6F)
    public static final byte SGET =  (0 + SLOT);
    public static final byte SSET =  (1 + SLOT);
    public static final byte SRET =  (2 + SLOT);
    public static final byte SNPACK =  (3 + SLOT);

    // Formula operations (0x70-0x7F)
    public static final byte FSEQ =  (0 + FORMULA);
    public static final byte FCOND =  (1 + FORMULA);
    public static final byte FRECUR =  (2 + FORMULA);
    public static final byte FFUSE =  (3 + FORMULA);
    /** FSUM flag=degree, dest=applied flag; target REG, range REG, term FUNC: closed-form polynomial sum. */
    public static final byte FSUM =  (4 + FORMULA);
    /** FSPLIT dest=applied flag; target REG, range REG, FUNC (i, case) with its SplitPlan in the name. */
    public static final byte FSPLIT =  (5 + FORMULA);

    private Opcode() {}
  }

  // ========== OPERAND KINDS ==========
  public static final class Kinds {
    public static final int NONE = 0;
    public static final int REG = 1;
    public static final int IMM = 2;
    public static final int LABEL = 3;
    public static final int FUNC = 4;
    public static final int SLOT = 5;
    public static final int ID = 6;
    public static final int LITERAL = 7;

    private Kinds() {}
  }

  // ========== FLAGS ==========
  public static final class Flags {
    public static final int LAZY = 1 << 0;
    public static final int TAIL = 1 << 1;
    public static final int PURE = 1 << 2;
    public static final int FUSION_HINT = 1 << 3;

    private Flags() {}
  }

  // ========== DECODER UTILITIES ==========

  public static final long MASK_OPCODE = 0xFFL;
  public static final int SHIFT_DEST = 32;

  public static final int SHIFT_KIND_0 = 16;
  public static final int SHIFT_KIND_1 = 20;
  public static final int SHIFT_KIND_2 = 24;
  public static final int MASK_KIND = 0xF;

  public static final int SHIFT_VAL_0_L = 43;
  public static final int SHIFT_VAL_1_L = 22;
  public static final int SHIFT_VAL_2_L = 1;
  public static final int SHIFT_VAL_R = 43;

  /** An operand value field is 21 bits signed; an IMM operand must fit this range. */
  public static final int IMM_MIN = -(1 << 20);
  public static final int IMM_MAX = (1 << 20) - 1;

  public static boolean fitsImmediate(long v) {
    return v >= IMM_MIN && v <= IMM_MAX;
  }

  /** The flag bits (see {@link Flags}) packed beside the opcode. */
  public static int flags(long inst0) {
    return (int) ((inst0 >> 8) & 0xFFL);
  }

  public static int op(long inst0) {
    return (int) (inst0 & MASK_OPCODE);
  }

  public static int dest(long inst0) {
    return (int) (inst0 >> SHIFT_DEST);
  }

  public static int kind(long inst0, int pos) {
    switch (pos) {
      case 0:
        return (int) ((inst0 >> SHIFT_KIND_0) & MASK_KIND);
      case 1:
        return (int) ((inst0 >> SHIFT_KIND_1) & MASK_KIND);
      case 2:
        return (int) ((inst0 >> SHIFT_KIND_2) & MASK_KIND);
      default:
        return Kinds.NONE;
    }
  }

  public static int value(long inst1, int pos) {
    switch (pos) {
      case 0:
        return (int) (inst1 << SHIFT_VAL_0_L >> SHIFT_VAL_R);
      case 1:
        return (int) (inst1 << SHIFT_VAL_1_L >> SHIFT_VAL_R);
      case 2:
        return (int) (inst1 << SHIFT_VAL_2_L >> SHIFT_VAL_R);
      default:
        return 0;
    }
  }

  private Instruction() {}
}