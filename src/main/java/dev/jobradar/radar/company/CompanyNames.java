package dev.jobradar.radar.company;

import java.text.Normalizer;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * The folded form of a company name that radar.company.normalised_name holds: without diacritics, in lower case,
 * with whitespace collapsed. A fixed fold, not the versioned normalisation rules: removing legal suffixes such as
 * S.R.L. is interpretation's work, and until it exists this column carries no rule version to disagree with
 * (docs/design/deferred.md).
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
