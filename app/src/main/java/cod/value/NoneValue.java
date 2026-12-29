package cod.value;

/**
 * The language value `none`: undecided. It is a value of type `none`, with no other behavior.
 * Java null is never used for this in user-visible code.
 */
public final class NoneValue {
    public static final NoneValue INSTANCE = new NoneValue();

    private NoneValue() {}

    @Override
    public String toString() {
        return "none";
    }
}
