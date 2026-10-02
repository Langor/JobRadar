package dev.jobradar.radar.person;

import dev.jobradar.radar.interpretation.EmploymentType;
import dev.jobradar.radar.interpretation.Names;
import dev.jobradar.radar.interpretation.RoleFamily;
import dev.jobradar.radar.interpretation.WorkArrangement;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * The owner, the channels they are reached on, and the searches they run with what each delivers where (ADR-0015,
 * ADR-0016). A person is found by a key they choose and never change; an address to deliver to is a channel, not an
 * identity, and replacing it touches nothing else (ADR-0015 addendum). The file is private: only its anonymised
 * example is committed.
 */
public record IntentFile(PersonEntry person, List<IntentEntry> intents) {

    public IntentFile {
        Objects.requireNonNull(person, "The intents file needs a person");
        intents = intents == null ? List.of() : List.copyOf(intents);
        Set<String> names = new HashSet<>();
        Set<ChannelKind> kinds =
                person.channels().stream().map(ChannelEntry::kind).collect(Collectors.toSet());
        for (IntentEntry intent : intents) {
            if (!names.add(Objects.requireNonNull(intent, "intent").name())) {
                throw new IllegalArgumentException("Two intents are named " + intent.name());
            }
            for (SubscriptionEntry subscription : intent.subscriptions()) {
                if (!kinds.contains(subscription.channel())) {
                    throw new IllegalArgumentException("Intent " + intent.name() + " delivers to "
                            + lower(subscription.channel()) + ", which is not a channel of the person");
                }
            }
        }
    }

    /**
     * The owner.
     *
     * @param channels where the person is reached, one of each kind: a subscription names its channel by kind
     */
    public record PersonEntry(String key, String displayName, List<ChannelEntry> channels) {

        public PersonEntry {
            Names.requireKey("A person key", key);
            if (displayName == null || displayName.isBlank()) {
                throw new IllegalArgumentException("Person " + key + " needs a display name");
            }
            displayName = displayName.strip();
            channels = channels == null ? List.of() : List.copyOf(channels);
            Set<ChannelKind> kinds = new HashSet<>();
            for (ChannelEntry channel : channels) {
                if (!kinds.add(Objects.requireNonNull(channel, "channel").kind())) {
                    throw new IllegalArgumentException(
                            "Person " + key + " has two " + lower(channel.kind()) + " channels; one of each kind");
                }
            }
        }

        /** A person reached nowhere yet. */
        public PersonEntry(String key, String displayName) {
            this(key, displayName, List.of());
        }
    }

    /**
     * One way to reach the person.
     *
     * @param address an email address, or the id of the Telegram chat the bot writes to
     */
    public record ChannelEntry(ChannelKind kind, String address) {

        public ChannelEntry {
            Objects.requireNonNull(kind, "A channel needs a kind");
            if (address == null || address.isBlank()) {
                throw new IllegalArgumentException("A " + lower(kind) + " channel needs an address");
            }
            address = address.strip();
        }
    }

    /**
     * What an intent delivers to one channel: after each run, a digest of what crossed both thresholds (ADR-0016
     * point 5).
     *
     * @param minScore the least score a vacancy needs
     * @param maxAgeDays the most days since its real publication date
     */
    public record SubscriptionEntry(ChannelKind channel, int minScore, int maxAgeDays) {

        public SubscriptionEntry {
            Objects.requireNonNull(channel, "A subscription names its channel");
            if (maxAgeDays <= 0) {
                throw new IllegalArgumentException("A subscription needs a positive max-age-days, was " + maxAgeDays);
            }
        }
    }

    /**
     * One search: what it looks for, the scoring profile it ranks by, how fresh a vacancy must be to matter, and
     * where it delivers.
     *
     * @param profile the name of a profile in the scoring profile file; the intent follows that profile's latest
     *     version
     */
    public record IntentEntry(
            String name,
            String profile,
            int freshnessDays,
            SourceSelection sourceSelection,
            Criteria criteria,
            List<SubscriptionEntry> subscriptions) {

        public IntentEntry {
            Names.requireKey("An intent name", name);
            Names.requireKey("The profile of intent " + name, profile);
            if (freshnessDays <= 0) {
                throw new IllegalArgumentException(
                        "Intent " + name + " needs a positive freshness in days, was " + freshnessDays);
            }
            sourceSelection = sourceSelection == null ? SourceSelection.BY_SCOPE : sourceSelection;
            Objects.requireNonNull(criteria, "Intent " + name + " needs criteria");
            subscriptions = subscriptions == null ? List.of() : List.copyOf(subscriptions);
            Set<ChannelKind> channels = new HashSet<>();
            for (SubscriptionEntry subscription : subscriptions) {
                if (!channels.add(
                        Objects.requireNonNull(subscription, "subscription").channel())) {
                    throw new IllegalArgumentException("Intent " + name + " subscribes one channel twice");
                }
            }
        }

        /** An intent that delivers nowhere. */
        public IntentEntry(
                String name, String profile, int freshnessDays, SourceSelection sourceSelection, Criteria criteria) {
            this(name, profile, freshnessDays, sourceSelection, criteria, List.of());
        }
    }

    /**
     * What an intent looks for. An absent list does not restrict; the values are the ones the derived attributes
     * take (ADR-0018), never unknown, which is kept by rule rather than asked for.
     *
     * @param cities normalised city keys such as {@code bucharest}; a vacancy elsewhere in the countries is still
     *     seen, so a profile can rank it lower instead of it vanishing
     * @param remoteOpenTo countries a remote vacancy must be open to
     * @param languages the languages the person works in: a vacancy that requires another, or is written in one, is
     *     excluded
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

    private static String lower(ChannelKind kind) {
        return kind.name().toLowerCase(Locale.ROOT);
    }
}
