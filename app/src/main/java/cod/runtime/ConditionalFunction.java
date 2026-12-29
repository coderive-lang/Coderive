package cod.runtime;

/** An index function that can be merged with an older one of the same kind. */
public interface ConditionalFunction extends IndexFunction {
    ConditionalFunction composeOver(ConditionalFunction older);
}
