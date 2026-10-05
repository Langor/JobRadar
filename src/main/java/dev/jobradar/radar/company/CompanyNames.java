package dev.jobradar.radar.company;

import java.text.Normalizer;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * The folded form of a company name that radar.company.normalised_name holds: without diacritics, in lower case,
 * with whitespace collapsed. A fixed fold that nothing compares by: names are compared under the versioned
 * normalisation rules, legal forms aside (interpretation's Normaliser, ADR-0004 addendum of 2026-10-05), so the column
 * waits to be dropped (docs/design/deferred.md).
 */
final class CompanyNames {

    private static final Pattern MARKS = Pattern.compile("\\p{M}+");
    private static final Pattern WHITESPACE = Pattern.compile("\\s+");

    private CompanyNames() {}

    static String fold(String name) {
        String decomposed = Normalizer.normalize(name, Normalizer.Form.NFKD);
        String withoutMarks = MARKS.matcher(decomposed).replaceAll("");
        return WHITESPACE
                .matcher(withoutMarks.toLowerCase(Locale.ROOT))
                .replaceAll(" ")
                .strip();
    }
}
