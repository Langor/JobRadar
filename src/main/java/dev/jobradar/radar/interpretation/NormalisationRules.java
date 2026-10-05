package dev.jobradar.radar.interpretation;

import java.util.List;
import java.util.Objects;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/**
 * The normalisation rules as the committed file states them (ADR-0004): the legal forms an employer's name may end
 * with, and the patterns of known noise in a title. Registered as a rule set of its own, so a similarity key names the
 * version it was computed under (ADR-0008); {@link Normaliser} applies them.
 */
public record NormalisationRules(Employer employer, Title title) {

    public NormalisationRules {
        Objects.requireNonNull(employer, "The normalisation rules need an employer section");
        Objects.requireNonNull(title, "The normalisation rules need a title section");
    }

    /** @param legalForms legal forms as they read once folded, such as {@code srl} or {@code sp z o o} */
    public record Employer(List<String> legalForms) {

        public Employer {
            legalForms = List.copyOf(Names.asSet(
                    legalForms,
                    form -> {
                        if (form.isBlank() || !Normaliser.fold(form).equals(form)) {
                            throw new IllegalArgumentException(
                                    "A legal form is written as it reads once folded, was '" + form + "'");
                        }
                        return form;
                    },
                    String::compareTo));
        }
    }

    /** @param noise regular expressions over the folded title, each removed wherever it matches */
    public record Title(List<String> noise) {

        public Title {
            noise = List.copyOf(Objects.requireNonNullElse(noise, List.<String>of()));
            for (String pattern : noise) {
                try {
                    Pattern.compile(Objects.requireNonNull(pattern, "noise"));
                } catch (PatternSyntaxException e) {
                    throw new IllegalArgumentException(
                            "A title's noise is a regular expression, and '" + pattern + "' is not one: "
                                    + e.getDescription(),
                            e);
                }
            }
        }
    }
}
