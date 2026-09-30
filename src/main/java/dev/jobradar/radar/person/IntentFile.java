package dev.jobradar.radar.person;

import dev.jobradar.radar.interpretation.EmploymentType;
import dev.jobradar.radar.interpretation.Names;
import dev.jobradar.radar.interpretation.RoleFamily;
import dev.jobradar.radar.interpretation.WorkArrangement;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * The owner and the searches they run (ADR-0015). A person is found by a key they choose and never change; an
 * address to deliver to or a way to sign in is not an identity and does not belong here (ADR-0015 addendum). The
 * file is private: only its anonymised example is committed.
 */
public record IntentFile(PersonEntry person, List<IntentEntry> intents) {

    public IntentFile {
        Objects.requireNonNull(person, "The intents file needs a person");
        intents = intents == null ? List.of() : List.copyOf(intents);
        Set<String> names = new HashSet<>();
        for (IntentEntry intent : intents) {
            if (!names.add(Objects.requireNonNull(intent, "intent").name())) {
                throw new IllegalArgumentException("Two intents are named " + intent.name());
            }
        }
    }

    public record PersonEntry(String key, String displayName) {

        public PersonEntry {
            Names.requireKey("A person key", key);
            if (displayName == null || displayName.isBlank()) {
                throw new IllegalArgumentException("Person " + key + " needs a display name");
            }
            displayName = displayName.strip();
        }
    }

    /**
     * One search: what it looks for, the scoring profile it ranks by, and how fresh a vacancy must be to matter.
     *
     * @param profile the name of a profile in the scoring profile file; the intent follows that profile's latest
     *     version
     */
    public record IntentEntry(
            String name, String profile, int freshnessDays, SourceSelection sourceSelection, Criteria criteria) {

        public IntentEntry {
            Names.requireKey("An intent name", name);
            Names.requireKey("The profile of intent " + name, profile);
            if (freshnessDays <= 0) {
                throw new IllegalArgumentException(
                        "Intent " + name + " needs a positive freshness in days, was " + freshnessDays);
            }
            sourceSelection = sourceSelection == null ? SourceSelection.BY_SCOPE : sourceSelection;
            Objects.requireNonNull(criteria, "Intent " + name + " needs criteria");
        }
    }

    /**
     * What an intent looks for. An absent list does not restrict; the values are the ones the derived attributes
     * take (ADR-0018), never unknown, which is kept by rule rather than asked for.
     *
     * @param cities normalised city keys such as {@code bucharest}; a vacancy elsewhere in the countries is still
     *     seen, so a profile can rank it lower instead of it vanishing
     * @param remoteOpenTo countries a remote vacancy must be open to
     */
    public record Criteria(
            List<String> countries,
            List<String> cities,
            List<WorkArrangement> workArrangements,
            List<String> remoteOpenTo,
            List<EmploymentType> employmentTypes,
            List<RoleFamily> roleFamilies,
            List<String> languages) {

        public Criteria {
            countries = List.copyOf(Names.asSet(countries, Names::requireCountry, Comparator.naturalOrder()));
            cities = List.copyOf(
                    Names.asSet(cities, city -> Names.requireKey("A city", city), Comparator.naturalOrder()));
            workArrangements = List.copyOf(Names.asSet(workArrangements, Criteria::named, Comparator.naturalOrder()));
            remoteOpenTo = List.copyOf(Names.asSet(remoteOpenTo, Names::requireCountry, Comparator.naturalOrder()));
            employmentTypes = List.copyOf(Names.asSet(employmentTypes, Criteria::named, Comparator.naturalOrder()));
            roleFamilies = List.copyOf(Names.asSet(roleFamilies, Criteria::named, Comparator.naturalOrder()));
            languages = List.copyOf(Names.asSet(languages, Names::requireLanguage, Comparator.naturalOrder()));
        }

        private static <T extends Enum<?>> T named(T value) {
            if (value.name().equals("UNKNOWN")) {
                throw new IllegalArgumentException(
                        "An intent never asks for unknown; a vacancy with an unknown attribute is kept by rule");
            }
            return value;
        }
    }
}
