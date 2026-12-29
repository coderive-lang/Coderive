package cod.runtime;

/** A runtime array whose elements can be read by index. Implemented by the VM's lazy arrays. */
public interface ArrayValue {
    long size();
    Object get(long index);
    boolean isMutable();
    boolean hasPendingUpdates();
    void commitUpdates();
}
