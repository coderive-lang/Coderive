package cod.compiler.lexer;

import cod.source.Token;
import cod.source.SourceSpan;

import cod.debug.DebugSystem;
import cod.source.TokenType.Keyword;
import java.util.*;

public final class IdentifierLexer {

    private static final String LOG_TAG = "IDENTIFIER";
    private final LexerSource source;
    private final List<String> extractedIdentifiers;
    private boolean extractionMode = false;

    private static final int TABLE_SIZE = Keyword.values().length;
    private static final String[] KEYWORD_STRINGS = new String[TABLE_SIZE];
    private static final Keyword[] KEYWORD_BY_ORDINAL = new Keyword[TABLE_SIZE];

    // Keyword lookup: a hash of the identifier is accumulated while its characters are scanned,
    // then used to pick a tiny bucket. Replaces a linear scan over every keyword plus a throwaway
    // String per identifier.
    private static final int HASH_BUCKETS = 256; // power of two
    private static final int[][] BUCKETS = new int[HASH_BUCKETS][];

    static int hashOf(String s) {
        int h = 0;
        for (int i = 0; i < s.length(); i++) h = 31 * h + s.charAt(i);
        return h & (HASH_BUCKETS - 1);
    }

    static {
        for (Keyword kw : Keyword.values()) {
            int ordinal = kw.ordinal();
            KEYWORD_STRINGS[ordinal] = kw.toString();
            KEYWORD_BY_ORDINAL[ordinal] = kw;
        }
        for (int i = 0; i < TABLE_SIZE; i++) {
            int h = hashOf(KEYWORD_STRINGS[i]);
            int[] old = BUCKETS[h];
            int[] grown = old == null ? new int[1] : Arrays.copyOf(old, old.length + 1);
            grown[grown.length - 1] = i;
            BUCKETS[h] = grown;
        }
    }

    public IdentifierLexer(LexerSource source) {
        this.source = source;
        this.extractedIdentifiers = new ArrayList<>();
    }

    public Token scan() {
        char[] input = source.getInputArray();
        int pos = source.getPosition();
        if (pos < input.length && input[pos] < 128 && CharClassifier.IS_ID_START[input[pos]]) {
            return readIdentifierOrKeyword();
        }
        return null;
    }

    private Token readIdentifierOrKeyword() {
        int startLine = source.getLine();
        int startCol = source.getColumn();
        int startPos = source.getPosition();

        char[] input = source.getInputArray();
        int pos = startPos;
        int hash = 0;
        while (pos < input.length) {
            char c = input[pos];
            if (c >= 128 || !CharClassifier.IS_ID_PART[c]) break;
            hash = 31 * hash + c;
            pos++;
        }
        int length = pos - startPos;

        if (LexerTrace.ENABLED) {
            DebugSystem.trace(LOG_TAG, "Read: '" + new String(input, startPos, length)
                    + "' at line " + startLine + ", col " + startCol);
        }
        SourceSpan span = new SourceSpan(startLine, startCol, startPos);

        int[] bucket = BUCKETS[hash & (HASH_BUCKETS - 1)];
        if (bucket != null) {
            for (int b = 0; b < bucket.length; b++) {
                int i = bucket[b];
                String kw = KEYWORD_STRINGS[i];
                if (kw.length() == length && matchesKeyword(input, startPos, length, kw)) {
                    if (LexerTrace.ENABLED) DebugSystem.trace(LOG_TAG, "Keyword match: '" + kw + "'");
                    source.setPosition(pos);
                    source.setColumn(startCol + length);
                    return Token.createKeyword(input, startPos, length, span, KEYWORD_BY_ORDINAL[i]);
                }
            }
        }

        source.setPosition(pos);
        source.setColumn(startCol + length);
        if (extractionMode) extractedIdentifiers.add(new String(input, startPos, length));
        if (LexerTrace.ENABLED) {
            DebugSystem.trace(LOG_TAG, "Identifier: '" + new String(input, startPos, length) + "'");
        }
        return Token.createIdentifier(input, startPos, length, span);
    }

    private boolean matchesKeyword(char[] input, int start, int length, String keyword) {
        for (int i = 0; i < length; i++) {
            if (input[start + i] != keyword.charAt(i)) return false;
        }
        return true;
    }

    public List<String> extractAllIdentifiers() {
        if (LexerTrace.ENABLED) DebugSystem.trace(LOG_TAG, "Extracting all identifiers");
        extractionMode = true;
        extractedIdentifiers.clear();
        int savedPos = source.getPosition();
        int savedLine = source.getLine();
        int savedCol = source.getColumn();

        source.setPosition(0);
        source.setLine(1);
        source.setColumn(1);

        while (source.getPosition() < source.getInputArray().length) {
            Token token = scan();
            if (token == null) source.consume();
        }

        source.setPosition(savedPos);
        source.setLine(savedLine);
        source.setColumn(savedCol);
        extractionMode = false;
        if (LexerTrace.ENABLED) DebugSystem.trace(LOG_TAG, "Extracted " + extractedIdentifiers.size() + " identifiers");
        return new ArrayList<>(extractedIdentifiers);
    }
}