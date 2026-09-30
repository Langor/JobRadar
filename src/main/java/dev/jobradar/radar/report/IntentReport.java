package dev.jobradar.radar.report;

import dev.jobradar.harvest.run.RunId;
import dev.jobradar.radar.interpretation.WorkArrangement;
import dev.jobradar.radar.person.Intents;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeMap;

/**
 * One intent's part of a report: every active vacancy placed in exactly one section. The intent's criteria and its
 * freshness decide what is in scope; the profile's score decides what is excluded; an unknown attribute that an
 * exclusion depends on sends a vacancy to "needs a look", never out (invariant 4).
 */
record IntentReport(
        Intents.Intent intent,
        List<Placed> matches,
        List<Placed> look,
        List<Placed> lookAbroad,
        List<Placed> dateUnknown,
        Map<String, Integer> outOfScope,
        List<Placed> excluded,
        Optional<RunId> reviewedUpTo) {

    // The attributes an exclusion reads: unknown in one of them asks for a look. The work arrangement joins them only
    // for an intent that wants nothing but remote work; for one that takes an office in its city, a posting in that
    // city is wanted whatever its arrangement turns out to be.
    private static final List<String> DECISIVE = List.of("seniority", "role_family", "role_stack");

    IntentReport {
        Objects.requireNonNull(intent, "intent");
        matches = List.copyOf(matches);
        look = List.copyOf(look);
        lookAbroad = List.copyOf(lookAbroad);
        dateUnknown = List.copyOf(dateUnknown);
        outOfScope = Map.copyOf(outOfScope);
        excluded = List.copyOf(excluded);
    }

    /** A vacancy in its section, with its score under the intent's profile and why it is where it is. */
    record Placed(Vacancy vacancy, Vacancy.Scored score, List<String> reasons, boolean isNew) {

        Placed {
            reasons = List.copyOf(reasons);
        }
    }

    static IntentReport of(Intents.Intent intent, List<Vacancy> vacancies, Instant now) {
        List<Placed> matches = new ArrayList<>();
        List<Placed> look = new ArrayList<>();
        List<Placed> lookAbroad = new ArrayList<>();
        List<Placed> dateUnknown = new ArrayList<>();
        List<Placed> excluded = new ArrayList<>();
        Map<String, Integer> outOfScope = new TreeMap<>();
        Duration fresh = Duration.ofDays(intent.freshnessDays());
        for (Vacancy vacancy : vacancies) {
            Vacancy.Scored score = vacancy.scores().get(intent.profile());
            boolean isNew = intent.lastReviewed()
                    .map(reviewed -> vacancy.firstSeenRun().value() > reviewed.value())
                    .orElse(true);
            Instant dated = vacancy.published().orElse(vacancy.firstSeen());
            if (dated.isBefore(now.minus(fresh))) {
                count(
                        outOfScope,
                        vacancy.published().isPresent()
                                ? "published more than " + intent.freshnessDays() + " days ago"
                                : "no date, first seen more than " + intent.freshnessDays() + " days ago");
                continue;
            }
            if (score == null) {
                count(outOfScope, "not scored under the rules in force");
                continue;
            }
            Place place = place(intent, vacancy);
            if (place.outside().isPresent()) {
                count(outOfScope, place.outside().get());
                continue;
            }
            Optional<String> criteria = criteria(intent, vacancy);
            if (criteria.isPresent()) {
                excluded.add(new Placed(vacancy, score, List.of(criteria.get()), isNew));
                continue;
            }
            if (score.exclusion().isPresent()) {
                excluded.add(
                        new Placed(vacancy, score, List.of(score.exclusion().get()), isNew));
                continue;
            }
            List<String> reasons = new ArrayList<>(place.unknown());
            List<String> decisive = new ArrayList<>(DECISIVE);
            if (remoteOnly(intent)) {
                decisive.add("work_arrangement");
            }
            for (String attribute : decisive) {
                if (vacancy.attribute(attribute).equals("unknown")) {
                    reasons.add(label(attribute) + " unknown ("
                            + vacancy.unknownBecause().getOrDefault(attribute, "nothing says") + ")");
                }
            }
            Placed placed = new Placed(vacancy, score, reasons, isNew);
            if (place.abroad()) {
                lookAbroad.add(placed);
            } else if (!reasons.isEmpty()) {
                look.add(placed);
            } else if (vacancy.published().isEmpty()) {
                dateUnknown.add(new Placed(vacancy, score, List.of("the posting states no publication date"), isNew));
            } else {
                matches.add(placed);
            }
        }
        Comparator<Placed> byScore = Comparator.comparingInt(
                        (Placed placed) -> placed.score().total())
                .reversed()
                .thenComparing(
                        placed -> placed.vacancy()
                                .published()
                                .orElse(placed.vacancy().firstSeen()),
                        Comparator.reverseOrder());
        matches.sort(byScore);
        look.sort(byScore);
        lookAbroad.sort(byScore);
        dateUnknown.sort(byScore);
        excluded.sort(Comparator.comparing((Placed placed) -> placed.reasons().getFirst())
                .thenComparing(byScore));
        return new IntentReport(
                intent, matches, look, lookAbroad, dateUnknown, outOfScope, excluded, intent.lastReviewed());
    }

    /**
     * Whether the vacancy is where the intent looks. Outside means a known place or arrangement the intent does not
     * want; unknown ones are kept, with the reason.
     */
    private record Place(Optional<String> outside, List<String> unknown, boolean abroad) {

        static Place inside(List<String> unknown) {
            return new Place(Optional.empty(), unknown, false);
        }

        static Place outside(String reason) {
            return new Place(Optional.of(reason), List.of(), false);
        }
    }

    private static Place place(Intents.Intent intent, Vacancy vacancy) {
        List<String> wantedArrangements = intent.criteria().workArrangements().stream()
                .map(arrangement -> arrangement.name().toLowerCase(Locale.ROOT))
                .toList();
        String arrangement = vacancy.attribute("work_arrangement");
        List<String> countries = vacancy.values("country");
        List<String> scope = vacancy.values("remote_scope");
        boolean remoteWanted = wantedArrangements.contains(lower(WorkArrangement.REMOTE));
        if (!arrangement.equals("unknown")
                && !wantedArrangements.isEmpty()
                && !wantedArrangements.contains(arrangement)) {
            return Place.outside(arrangement.equals("remote") ? "remote" : "not remote (" + arrangement + ")");
        }
        if (remoteWanted && intent.criteria().countries().isEmpty()) {
            List<String> openTo = intent.criteria().remoteOpenTo();
            if (arrangement.equals("remote")) {
                if (scope.isEmpty() || scope.contains("unknown")) {
                    return Place.inside(List.of("remote, open to whom unknown"));
                }
                boolean open = scope.contains("worldwide") || scope.stream().anyMatch(openTo::contains);
                return open
                        ? Place.inside(List.of())
                        : Place.outside("remote, not open to " + String.join(", ", openTo));
            }
            // Arrangement unknown: kept, and a posting located abroad goes to a section of its own.
            boolean abroad = !countries.isEmpty() && countries.stream().noneMatch(openTo::contains);
            return new Place(Optional.empty(), List.of(), abroad);
        }
        List<String> wantedCountries = intent.criteria().countries();
        if (wantedCountries.isEmpty()) {
            return Place.inside(List.of());
        }
        if (countries.isEmpty()) {
            return Place.inside(List.of("country unknown"));
        }
        return countries.stream().anyMatch(wantedCountries::contains)
                ? Place.inside(List.of())
                : Place.outside("outside " + String.join(", ", wantedCountries));
    }

    private static boolean remoteOnly(Intents.Intent intent) {
        return intent.criteria().workArrangements().equals(List.of(WorkArrangement.REMOTE));
    }

    private static Optional<String> criteria(Intents.Intent intent, Vacancy vacancy) {
        String type = vacancy.attribute("employment_type");
        List<String> types = intent.criteria().employmentTypes().stream()
                .map(IntentReport::lower)
                .toList();
        if (!type.equals("unknown") && !types.isEmpty() && !types.contains(type)) {
            return Optional.of("employment type " + type.replace('_', ' '));
        }
        String family = vacancy.attribute("role_family");
        List<String> families = intent.criteria().roleFamilies().stream()
                .map(IntentReport::lower)
                .toList();
        if (!family.equals("unknown") && !families.isEmpty() && !families.contains(family)) {
            return Optional.of("role family " + family);
        }
        return Optional.empty();
    }

    private static void count(Map<String, Integer> counts, String reason) {
        counts.merge(reason, 1, Integer::sum);
    }

    static String label(String attribute) {
        return switch (attribute) {
            case "seniority" -> "level";
            case "role_family" -> "role";
            case "role_stack" -> "stack";
            case "work_arrangement" -> "arrangement";
            default -> attribute.replace('_', ' ');
        };
    }

    private static String lower(Enum<?> value) {
        return value.name().toLowerCase(Locale.ROOT);
    }
}
