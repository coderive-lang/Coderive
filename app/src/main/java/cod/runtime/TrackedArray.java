package cod.runtime;

/** An array whose loop-level usage can be tracked by identity. */
public interface TrackedArray {
    int getArrayId();
}
