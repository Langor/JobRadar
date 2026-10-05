package dev.jobradar.radar.interpretation;

import java.util.Arrays;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Applies the normalisation rules: the forms of an employer's name and of a title that are compared when one position
 * is sought in several sources (ADR-0004). Whole names and whole titles are compared, never a part of one (invariant
 * 12); what is removed is only the noise the rules list.
 */
public final class Normaliser {

    private static final Pattern DROPPED = Pattern.compile("[.'’`]");
    private static final Pattern SEPARATORS = Pattern.compile("[^\\p{L}\\p{N}#+]+");
    // Noise removed from noise can uncover more; a few passes settle any title.
    private static final int PASSES = 4;

    private final List<List<String>> legalForms;
    private final List<Pattern> noise;

    public Normaliser(NormalisationRules rules) {
        this.legalForms = rules.employer().legalForms().stream()
                .map(form -> List.of(form.split(" ")))
                .toList();
        this.noise = rules.title().noise().stream().map(Pattern::compile).toList();
    }

    /**
     * Lower case, without diacritics, full stops and apostrophes; every run of anything but letters, digits, # and +
     * one space.
     */
    public static String fold(String text) {
        String dropped = DROPPED.matcher(Text.fold(text)).replaceAll("");
        return SEPARATORS.matcher(dropped).replaceAll(" ").strip();
    }

    /** An employer's name as it is compared: folded, without the legal forms it ends with. */
    public String employer(String name) {
        List<String> words = Arrays.asList(fold(name).split(" "));
        boolean stripped = true;
        while (stripped && !words.isEmpty()) {
            stripped = false;
            for (List<String> form : legalForms) {
                if (words.size() > form.size()
                        && words.subList(words.size() - form.size(), words.size())
                                .equals(form)) {
                    words = words.subList(0, words.size() - form.size());
                    stripped = true;
                }
            }
        }
        return String.join(" ", words);
    }

    /** A title as it is compared: folded, without the noise the rules list. */
    public String title(String title) {
        String text = Text.fold(title);
        for (int pass = 0; pass < PASSES; pass++) {
            String before = text;
            for (Pattern pattern : noise) {
                text = pattern.matcher(text).replaceAll(" ").strip();
            }
            if (text.equals(before)) {
                break;
            }
        }
        return fold(text);
    }
}
