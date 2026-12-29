// LoopReport.java - records what happened to each loop so `--explain` can say whether it was reduced.
package cod.runtime;

import cod.compiler.ast.node.For;
import cod.source.SourceSpan;
import cod.source.Token;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Collects one line per loop site: reduced to a closed form, or run as an ordinary loop, and why.
 *
 * It is off unless Main sees `--explain`. Every hook is guarded by {@link #isEnabled()} so a normal
 * run pays one boolean read per loop and builds no strings.
 *
 * AST mode reports what happened at run time, per execution. Compiled mode reports the compile-time
 * decision (what the compiler emitted) and, for closed-form candidates, whether the FSUM instruction
 * applied when the loop ran. Java 7 compatible (no lambdas).
 */
public final class LoopReport {

    public enum Outcome {
        /** The loop body did not run per iteration; a formula produced the result. */
        REDUCED,
        /** A formula was emitted or matched, but nothing is known yet about a run (compiled mode). */
        CANDIDATE,
        /** The loop ran iteration by iteration. */
        LOOP
    }

    private static final class Site {
        final String file;
        final int line;
        final int column;
        final String iterator;
        // key: outcome + "|" + technique + "|" + reason -> count; insertion ordered
        final Map<String, Entry> entries = new LinkedHashMap<String, Entry>();

        Site(String file, int line, int column, String iterator) {
            this.file = file;
            this.line = line;
            this.column = column;
            this.iterator = iterator;
        }
    }

    private static final class Entry {
        final Outcome outcome;
        final String technique;
        final String reason;
        /** True for a decision made by the compiler (one per site), false for a run-time event. */
        final boolean compileTime;
        /** True when the AST interpreter did the work (in compiled mode, other classes' methods). */
        final boolean interpreter;
        int count;

        Entry(Outcome outcome, String technique, String reason, boolean compileTime, boolean interpreter) {
            this.outcome = outcome;
            this.technique = technique;
            this.reason = reason;
            this.compileTime = compileTime;
            this.interpreter = interpreter;
        }
    }

    private static boolean enabled = false;
    private static final Map<String, Site> sites = new LinkedHashMap<String, Site>();
    /** Compiled mode: generated term-lambda name to its loop, so a runtime FSUM finds its site. */
    private static final Map<String, For> lambdaSites = new HashMap<String, For>();
    private static String mode = "AST";
    /** Used when a token carries no file name (the entry file is not stamped on its tokens). */
    private static String defaultFile = null;

    public static void setDefaultFile(String path) {
        defaultFile = path;
    }

    private LoopReport() {
    }

    public static void enable(String executionMode) {
        enabled = true;
        mode = executionMode;
    }

    public static boolean isEnabled() {
        return enabled;
    }

    public static void setMode(String executionMode) {
        mode = executionMode;
    }

    public static void reset() {
        sites.clear();
        lambdaSites.clear();
    }

    /** True when the loop was written in source (the compiler also builds loops with no position). */
    public static boolean hasSource(For node) {
        return node != null && node.iteratorToken != null && node.iteratorToken.span != null;
    }

    private static String keyOf(For node) {
        Token t = node.iteratorToken;
        SourceSpan s = t == null ? null : t.span;
        String file = t == null || t.fileName == null ? String.valueOf(defaultFile) : t.fileName;
        return file + ":" + (s == null ? -1 : s.line) + ":" + (s == null ? -1 : s.column) + ":" + node.iterator;
    }

    private static Site siteOf(For node) {
        String key = keyOf(node);
        Site site = sites.get(key);
        if (site == null) {
            Token t = node.iteratorToken;
            SourceSpan s = t == null ? null : t.span;
            site = new Site(baseName(t == null || t.fileName == null ? defaultFile : t.fileName),
                    s == null ? -1 : s.line, s == null ? -1 : s.column, node.iterator);
            sites.put(key, site);
        }
        return site;
    }

    private static String baseName(String path) {
        if (path == null) return "?";
        int slash = Math.max(path.lastIndexOf('/'), path.lastIndexOf('\\'));
        return slash >= 0 ? path.substring(slash + 1) : path;
    }

    /** AST interpreter: one execution of a loop. */
    public static void record(For node, Outcome outcome, String technique, String reason) {
        if (!enabled || !hasSource(node)) return;
        add(siteOf(node), outcome, technique, reason, false, true);
    }

    /** Compiler: the decision made for a loop when it was compiled. */
    public static void recordCompiled(For node, Outcome outcome, String technique, String reason) {
        if (!enabled || !hasSource(node)) return;
        add(siteOf(node), outcome, technique, reason, true, false);
    }

    private static void add(Site site, Outcome outcome, String technique, String reason,
                            boolean compileTime, boolean interpreter) {
        String key = outcome + "|" + technique + "|" + reason + "|" + compileTime + "|" + interpreter;
        Entry e = site.entries.get(key);
        if (e == null) {
            e = new Entry(outcome, technique, reason, compileTime, interpreter);
            site.entries.put(key, e);
        }
        e.count++;
    }

    /** Compiled mode: remember which loop a generated term lambda belongs to. */
    public static void registerCompiledSite(String lambdaName, For node) {
        if (!enabled || !hasSource(node) || lambdaName == null) return;
        lambdaSites.put(lambdaName, node);
    }

    /** Compiled mode: the FSUM instruction ran. Reports whether the closed form applied. */
    public static void recordRuntimeFsum(String lambdaName, boolean applied, String reason) {
        if (!enabled || lambdaName == null) return;
        For node = lambdaSites.get(lambdaName);
        if (node == null) return;
        Site site = siteOf(node);
        if (applied) {
            add(site, Outcome.REDUCED, "closed-form sum", null, false, false);
        } else {
            add(site, Outcome.LOOP, "closed-form sum matched", reason == null ? "declined at run time" : reason, false, false);
        }
    }

    /** Writes the report to stderr, so it never mixes into the program's own output. */
    public static void print() {
        if (!enabled) return;
        List<Site> ordered = new ArrayList<Site>(sites.values());
        Collections.sort(ordered, new Comparator<Site>() {
            public int compare(Site a, Site b) {
                int c = a.file.compareTo(b.file);
                if (c != 0) return c;
                if (a.line != b.line) return a.line < b.line ? -1 : 1;
                return a.column < b.column ? -1 : (a.column == b.column ? 0 : 1);
            }
        });

        System.err.println();
        System.err.println("== Loop report (" + mode + " mode) ==");
        if (ordered.isEmpty()) {
            System.err.println("  No loops were executed.");
            return;
        }

        int reduced = 0, plain = 0, candidates = 0;
        for (Site site : ordered) {
            for (Entry e : site.entries.values()) {
                StringBuilder sb = new StringBuilder();
                sb.append("  ").append(pad(site.file + ":" + site.line, 24));
                sb.append(pad("for " + site.iterator, 8));
                sb.append(pad(tag(e.outcome), 9));
                if (e.technique != null) sb.append(e.technique);
                if (!e.compileTime) {
                    sb.append("  [").append(e.count).append(e.count == 1 ? " run" : " runs");
                    if (e.interpreter && mode.startsWith("compiled")) sb.append(", AST interpreter");
                    sb.append("]");
                } else {
                    sb.append("  [compile time]");
                }
                System.err.println(sb.toString());
                if (e.reason != null) {
                    System.err.println("      why: " + e.reason);
                }
                if (e.outcome == Outcome.REDUCED) reduced++;
                else if (e.outcome == Outcome.CANDIDATE) candidates++;
                else plain++;
            }
        }
        System.err.println("  --");
        StringBuilder total = new StringBuilder("  " + ordered.size() + (ordered.size() == 1 ? " loop: " : " loops: "));
        total.append(reduced).append(" reduced, ").append(plain).append(" ran as plain loops");
        if (candidates > 0) total.append(", ").append(candidates).append(" compiled with a formula (see notes)");
        System.err.println(total.toString());
    }

    private static String tag(Outcome o) {
        switch (o) {
            case REDUCED: return "REDUCED";
            case CANDIDATE: return "FORMULA";
            default: return "LOOP";
        }
    }

    private static String pad(String s, int width) {
        StringBuilder sb = new StringBuilder(s);
        while (sb.length() < width) sb.append(' ');
        return sb.toString();
    }
}
