package cod.runtime;

/** A formula bound to its evaluation environment, defined over a range of indices. */
public interface IndexFunction {
    Object apply(long index);
    boolean contains(long index);
}
