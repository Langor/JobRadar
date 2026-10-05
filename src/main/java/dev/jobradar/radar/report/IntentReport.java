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
 * exclusion depends on sends a vacancy to "needs a look", never out (invariant 4). Since the last review, the ones
 * shown that came back or changed are listed again, and the ones that would be shown but are gone, once.
 */
record IntentReport(
        Intents.Intent intent,
        List<Placed> matches,
        List<Placed> look,
        List<Placed> lookAbroad,
        List<Placed> dateUnknown,
        Map<String, Integer> outOfScope,
        List<Placed> excluded,
        List<Placed> changed,
        List<Placed> gone,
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
        changed = List.copyOf(changed);
        gone = List.copyOf(gone);
    }

    /** A vacancy in its section, with its score under the intent's profile and why it is where it is. */
    record Placed(Vacancy vacancy, Vacancy.Scored score, List<String> reasons, boolean isNew) {

        Placed {
            reasons = List.copyOf(reasons);
        }
    }

    /** The sections a vacancy can be placed in. */
    enum Section {
        MATCH,
        LOOK,
        LOOK_ABROAD,
        DATE_UNKNOWN,
        EXCLUDED,
        OUT_OF_SCOPE;

        /** Whether the section is one the reader is shown vacancies of, rather than counts. */
        boolean shown() {
            return this == MATCH || this == LOOK || this == DATE_UNKNOWN;
        }
    }

    /** Where one vacancy goes for an intent; out of scope has no placed vacancy, only the reason it is counted. */
    record Placement(Section section, Optional<Placed> placed, String outOfScope) {}

    static IntentReport of(Intents.Intent intent, List<Vacancy> vacancies, Instant now) {
        List<Placed> matches = new ArrayList<>();
        List<Placed> look = new ArrayList<>();
        List<Placed> lookAbroad = new ArrayList<>();
        List<Placed> dateUnknown = new ArrayList<>();
        List<Placed> excluded = new ArrayList<>();
        List<Placed> changed = new ArrayList<>();
        List<Placed> gone = new ArrayList<>();
        Map<String, Integer> outOfScope = new TreeMap<>();
        for (Vacancy vacancy : vacancies) {
            Placement placement = placement(intent, vacancy, now);
            if (vacancy.goneAt().isPresent()) {
                // Gone since the last review: said once, if the reader would have been shown it.
                if (placement.section().shown() && intent.lastReviewed().isPresent()) {
                    Placed placed = placement.placed().orElseThrow();
                    gone.add(new Placed(vacancy, placed.score(), List.of("gone"), false));
                }
                continue;
            }
            switch (placement.section()) {
                case MATCH -> matches.add(placement.placed().orElseThrow());
                case LOOK -> look.add(placement.placed().orElseThrow());
                case LOOK_ABROAD -> lookAbroad.add(placement.placed().orElseThrow());
                case DATE_UNKNOWN -> dateUnknown.add(placement.placed().orElseThrow());
                case EXCLUDED -> excluded.add(placement.placed().orElseThrow());
                case OUT_OF_SCOPE -> count(outOfScope, placement.outOfScope());
            }
            if (placement.section().shown() && intent.lastReviewed().isPresent()) {
                RunId reviewed = intent.lastReviewed().get();
                Placed placed = placement.placed().orElseThrow();
                // A posting back after being gone is not a find (ADR-0016 point 3), and is said to be back.
                if (vacancy.changedAfter(reviewed, "reappeared")) {
                    changed.add(new Placed(vacancy, placed.score(), List.of("back after being gone"), false));
                } else if (vacancy.changedAfter(reviewed, "changed")) {
                    changed.add(new Placed(vacancy, placed.score(), List.of("its content changed"), false));
                }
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
        changed.sort(byScore);
        gone.sort(byScore);
        excluded.sort(Comparator.comparing((Placed placed) -> placed.reasons().getFirst())
                .thenComparing(byScore));
        return new IntentReport(
                intent,
                matches,
                look,
                lookAbroad,
                dateUnknown,
                outOfScope,
                excluded,
                changed,
                gone,
                intent.lastReviewed());
    }

    /** The one section a vacancy belongs in for an intent, by the rules every report and digest share (ADR-0016). */
    static Placement placement(Intents.Intent intent, Vacancy vacancy, Instant now) {
        Vacancy.Scored score = vacancy.scores().get(intent.profile());
        boolean isNew = intent.lastReviewed()
                .map(reviewed -> vacancy.firstSeenRun().value() > reviewed.value())
                .orElse(true);
        Instant dated = vacancy.published().orElse(vacancy.firstSeen());
        if (dated.isBefore(now.minus(Duration.ofDays(intent.freshnessDays())))) {
            return outside(
                    vacancy.published().isPresent()
                            ? "published more than " + intent.freshnessDays() + " days ago"
                            : "no date, first seen more than " + intent.freshnessDays() + " days ago");
        }
        if (score == null) {
            return outside("not scored under the rules in force");
        }
        Place place = place(intent, vacancy);
        if (place.outside().isPresent()) {
            return outside(place.outside().get());
        }
        Optional<String> criteria = criteria(intent, vacancy);
        if (criteria.isPresent()) {
            return placed(Section.EXCLUDED, new Placed(vacancy, score, List.of(criteria.get()), isNew));
        }
        if (score.exclusion().isPresent()) {
            return placed(
                    Section.EXCLUDED,
                    new Placed(vacancy, score, List.of(score.exclusion().get()), isNew));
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
            return placed(Section.LOOK_ABROAD, placed);
        }
        if (!reasons.isEmpty()) {
            return placed(Section.LOOK, placed);
        }
        if (vacancy.published().isEmpty()) {
            return placed(
                    Section.DATE_UNKNOWN,
                    new Placed(vacancy, score, List.of("the posting states no publication date"), isNew));
        }
        return placed(Section.MATCH, placed);
    }

    private static Placement outside(String reason) {
        return new Placement(Section.OUT_OF_SCOPE, Optional.empty(), reason);
    }

    private static Placement placed(Section section, Placed placed) {
        return new Placement(section, Optional.of(placed), "");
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
        // A vacancy in a city of the intent this one yields to is that intent's, unless it is stated remote: it is
        // shown there, so leaving it out here loses nothing, whatever its arrangement turns out to be (invariant 4).
        if (intent.yieldsTo().isPresent() && !arrangement.equals("remote")) {
            Intents.Yield yielded = intent.yieldsTo().get();
            Optional<String> city = vacancy.values("city").stream()
                    .filter(yielded.cities()::contains)
                    .findFirst();
            if (city.isPresent()) {
                return Place.outside("in " + city.get() + ", left to " + yielded.intent());
            }
        }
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
        // A language the posting requires, or is written in, that the intent does not work in.
        List<String> languages = intent.criteria().languages();
        if (!languages.isEmpty()) {
            Optional<String> other = vacancy.values("language_requirement").stream()
                    .filter(code -> !languages.contains(code))
                    .findFirst();
            if (other.isPresent()) {
                return Optional.of("requires the " + other.get() + " language");
            }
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
