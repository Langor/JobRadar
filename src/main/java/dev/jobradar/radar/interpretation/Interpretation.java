package dev.jobradar.radar.interpretation;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * What interpretation derived from one content version: attributes with their provenance and confidence, several
 * candidates of one attribute kept side by side so a conflict stays visible (ADR-0018), and the skills mentioned.
 */
public record Interpretation(List<Derived> attributes, List<SkillMatcher.Mention> skills) {

    public Interpretation {
        attributes = List.copyOf(attributes);
        skills = List.copyOf(skills);
    }

    /** The effective value of a single-valued attribute; unknown when nothing decided it. */
    public String effective(Attribute attribute) {
        return attributes.stream()
                .filter(derived -> derived.attribute() == attribute && derived.effective())
                .map(Derived::value)
                .findFirst()
                .orElse(UNKNOWN);
    }

    /** Every effective value of a multi-valued attribute, such as the cities a posting is in. */
    public List<String> values(Attribute attribute) {
        return attributes.stream()
                .filter(derived -> derived.attribute() == attribute && derived.effective())
                .map(Derived::value)
                .distinct()
                .toList();
    }

    public Optional<Derived> evidence(Attribute attribute) {
        return attributes.stream()
                .filter(derived -> derived.attribute() == attribute && derived.effective())
                .findFirst();
    }

    public static final String UNKNOWN = "unknown";

    /** The attributes of radar.attribute. */
    public enum Attribute {
        ROLE_FAMILY,
        ROLE_STACK,
        SENIORITY,
        WORK_ARRANGEMENT,
        REMOTE_SCOPE,
        EMPLOYMENT_TYPE,
        LANGUAGE_REQUIREMENT,
        CITY,
        COUNTRY;

        public String column() {
            return name().toLowerCase(Locale.ROOT);
        }

        public boolean multiValued() {
            return this == REMOTE_SCOPE || this == LANGUAGE_REQUIREMENT || this == CITY || this == COUNTRY;
        }
    }

    /** Where a derived value was read from; mirrors radar.attribute.provenance. */
    public enum Provenance {
        PROVIDER_FIELD,
        MARKUP,
        TEXT_INFERENCE
    }

    /**
     * One candidate value of one attribute.
     *
     * @param high whether the source is trusted for this attribute, or only a hint
     * @param evidence what was matched and where, for the vacancy card and for "needs a look"
     * @param effective whether precedence made this candidate the attribute's value
     */
    public record Derived(
            Attribute attribute,
            String value,
            Provenance provenance,
            boolean high,
            Map<String, String> evidence,
            boolean effective) {

        public Derived {
            Objects.requireNonNull(attribute, "attribute");
            Objects.requireNonNull(value, "value");
            Objects.requireNonNull(provenance, "provenance");
            evidence = Map.copyOf(evidence);
        }

        public Derived asEffective(boolean value) {
            return new Derived(attribute, this.value, provenance, high, evidence, value);
        }
    }
}
