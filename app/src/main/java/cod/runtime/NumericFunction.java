package cod.runtime;

import cod.value.Numeric;

/** A recurrence formula that maps a value to the next value. */
public interface NumericFunction {
    Numeric apply(Numeric n);
}
