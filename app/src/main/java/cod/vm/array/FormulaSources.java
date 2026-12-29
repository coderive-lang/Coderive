// FormulaSources.java - pins down what a lazy loop formula reads at the moment its loop runs.
package cod.vm.array;

import cod.runtime.Ranges;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;

/** Looks up variables by name in whichever engine created the formula. */
public final class FormulaSources {

    public interface Lookup {
        Object get(String name);
    }

    private FormulaSources() {
    }

    /** Eager containers have no write hook, so the formula gets its own copy of them. */
    public static Object snapshot(Object value) {
        if (value instanceof List) return new ArrayList<Object>((List<?>) value);
        if (value instanceof Ranges.RangeSpec) {
            Ranges.RangeSpec old = (Ranges.RangeSpec) value;
            Ranges.RangeSpec copy = new Ranges.RangeSpec(old.start, old.end, old.step);
            if (old.mutations != null) copy.mutations = new HashMap<Long, Object>(old.mutations);
            if (old.formulas != null) copy.formulas = new ArrayList<cod.runtime.RangeFormula>(old.formulas);
            return copy;
        }
        return value;
    }

    /** reads is ArrayLoopGuard.readsOf output; target has just received a formula over [lo, hi]. */
    public static void watch(String reads, LazyArray target, long lo, long hi, Lookup lookup) {
        if (reads.length() == 0) return;
        for (String entry : reads.split(";")) {
            int at = entry.lastIndexOf('@');
            Object source = lookup.get(entry.substring(0, at));
            if (source instanceof LazyArray) {
                String d = entry.substring(at + 1);
                ((LazyArray) source).watch(target, "*".equals(d) ? null : Long.valueOf(d), lo, hi);
            }
        }
    }
}
