package dev.jobradar.architecture;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Whole-word matching over source text after splitting camel case, so that the architecture checks obey
 * invariant 12 themselves: "leverage" is not the provider Lever, while "SmartRecruitersClient",
 * "GREENHOUSE_TOKEN" and "api.smartrecruiters.com" all name a provider.
 */
final class Vocabulary {

    // The providers of modules.md, the two query-by-POST providers named in ADR-0022, and the providers the source
    // research of September 2026 settled (the catalogue in radar.adapter).
    static final Vocabulary PROVIDERS = new Vocabulary(
            "greenhouse",
            "lever",
            "ashby",
            "workable",
            "smart ?recruiters",
            "recruitee",
            "team ?tailor",
            "personio",
            "luxoft",
            "workday",
            "taleo",
            "remote ?ok",
            "bee ?site",
            "job ?stream",
            "amazon ?jobs",
            "oracle ?recruiting",
            "himalayas",
            "peviitor",
            "joberty",
            "hello ?world");

    static final Vocabulary DOMAIN_WORDS = new Vocabulary("vacanc(?:y|ies)", "compan(?:y|ies)", "skills?");

    private static final Pattern CAMEL_CASE_BOUNDARY =
            Pattern.compile("(?<=\\p{Ll})(?=\\p{Lu})|(?<=\\p{Lu})(?=\\p{Lu}\\p{Ll})");

    private final Pattern words;

    private Vocabulary(String... alternatives) {
        // Letters rather than \b delimit a word: in GREENHOUSE_TOKEN the underscore counts as a word character.
        this.words = Pattern.compile("(?<!\\p{L})(?:" + String.join("|", alternatives) + ")(?!\\p{L})");
    }

    /** The distinct words found, lower-cased, in order of first appearance. */
    List<String> findIn(String text) {
        String separated = CAMEL_CASE_BOUNDARY.matcher(text).replaceAll(" ").toLowerCase(Locale.ROOT);
        Matcher matcher = words.matcher(separated);
        LinkedHashSet<String> found = new LinkedHashSet<>();
        while (matcher.find()) {
            found.add(matcher.group());
        }
        return List.copyOf(found);
    }
}
