package cod.bytecode;

/**
 * A lambda value in compiled mode: the bytecode function plus the frame it was created in.
 * The frame arrays are shared, not copied, so a call sees the outer locals as they are then.
 */
public final class Closure {
    public final Function fn;
    public final Object[] objRegs;
    public final long[] primRegs;
    public final int[] types;
    /** The lambda this one was created inside, or null. Used by ^~N. */
    public final Closure parent;

    public Closure(Function fn, Object[] objRegs, long[] primRegs, int[] types, Closure parent) {
        this.fn = fn;
        this.objRegs = objRegs;
        this.primRegs = primRegs;
        this.types = types;
        this.parent = parent;
    }
}
