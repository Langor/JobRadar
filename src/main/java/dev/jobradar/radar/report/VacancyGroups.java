package dev.jobradar.radar.report;

import dev.jobradar.harvest.run.RunId;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Collectors;

/**
 * A vacancy assembled from the postings of its group, which are all kept (invariant 8): the employer's own posting
 * leads, else the best described one; what it leaves unknown, another posting of the group may state; it is dated by
 * the employer's own date when there is one (ADR-0024 point 5) and is as old as its earliest posting (ADR-0004).
 */
final class VacancyGroups {

    // What another posting of the group may tell when the leading one does not. Level and stack are not among them:
    // the profile's exclusions by level and stack are computed with the leading posting's score, and a level read
    // elsewhere would let a vacancy past an exclusion it never met. Nor is the language: a copy's language is the
    // copy's, not the position's.
    private static final List<String> FILLABLE =
            List.of("work_arrangement", "remote_scope", "city", "country", "employment_type", "role_family");

    // As for a date later than the read that stated it (ADR-0016 addendum of 2026-10-01): a site a few zones east.
    private static final Duration READ_SLACK = Duration.ofHours(4);

    private static final Comparator<Member> LEADING = Comparator.comparing((Member member) -> !member.ofCompany())
            .thenComparing(member -> !member.active())
            .thenComparing(Comparator.comparingInt(Member::described).reversed())
            .thenComparingLong(member -> member.posting().posting().value());

    private VacancyGroups() {}

    /**
     * One posting of a group, seen on its own.
     *
     * @param posting the posting as a vacancy of its own
     * @param ofCompany whether its board is an employer's own
     * @param complete whether its board's listing is complete, so that its absence is evidence (invariant 3)
     * @param described how long its description is
     * @param source where it is listed, as the report names it
     */
    record Member(
            Vacancy posting,
            long group,
            boolean ofCompany,
            boolean complete,
            int described,
            boolean active,
            String source,
            boolean datedByFirstReading) {

        Member {
            Objects.requireNonNull(posting, "posting");
            Objects.requireNonNull(source, "source");
        }

        Member(
                Vacancy posting,
                long group,
                boolean ofCompany,
                boolean complete,
                int described,
                boolean active,
                String source) {
            this(posting, group, ofCompany, complete, described, active, source, false);
        }
    }

    /** The vacancies of the given postings, one per group, in the order of each group's first posting. */
    static List<Vacancy> assemble(List<Member> members) {
        Map<Long, List<Member>> byGroup = new LinkedHashMap<>();
        members.forEach(member -> byGroup.computeIfAbsent(member.group(), any -> new ArrayList<>())
                .add(member));
        return byGroup.values().stream().map(VacancyGroups::vacancy).toList();
    }

    static Vacancy vacancy(List<Member> group) {
        List<Member> ordered = new ArrayList<>(group);
        ordered.sort(LEADING);
        Member lead = ordered.getFirst();
        Vacancy leading = lead.posting();
        if (ordered.size() == 1
                && !(lead.datedByFirstReading() && leading.published().isEmpty())) {
            return leading;
        }
        // A copy on a listing that is never evidence of absence follows the postings whose listings are.
        List<Member> deciding = ordered.stream().filter(Member::complete).toList();
        if (deciding.isEmpty()) {
            deciding = ordered;
        }
        boolean active = deciding.stream().anyMatch(Member::active);
        Optional<Instant> goneAt = active
                ? Optional.empty()
                : deciding.stream()
                        .map(member -> member.posting().goneAt())
                        .flatMap(Optional::stream)
                        .max(Comparator.naturalOrder());
        Instant lastConfirmed = deciding.stream()
                .map(member -> member.posting().lastConfirmed())
                .max(Comparator.naturalOrder())
                .orElse(leading.lastConfirmed());
        Member first = ordered.stream()
                .min(Comparator.comparing((Member member) -> member.posting().firstSeen())
                        .thenComparingLong(
                                member -> member.posting().firstSeenRun().value()))
                .orElse(lead);
        // The employer's date wins (ADR-0024 point 5). Without one, a copy's date counts unless it is later than the
        // vacancy was first seen: then it is the day a board indexed it, and a board that stamps each page with the
        // day it serves it would make an old vacancy look new.
        Optional<Instant> stated = earliest(
                        ordered.stream().filter(Member::ofCompany).toList())
                .or(() -> earliest(ordered)
                        .filter(date ->
                                !date.isAfter(first.posting().firstSeen().plus(READ_SLACK))));
        // A date any posting states wins over the run that first listed one on a board that states none (ADR-0016
        // addendum of 2026-11-25).
        Optional<Instant> firstListed = ordered.stream()
                .filter(Member::datedByFirstReading)
                .map(member -> member.posting().firstSeen())
                .min(Comparator.naturalOrder());
        Optional<Instant> published = stated.or(() -> firstListed);
        RunId firstRun = ordered.stream()
                .map(member -> member.posting().firstSeenRun())
                .min(Comparator.comparingLong(RunId::value))
                .orElse(leading.firstSeenRun());
        Map<String, List<String>> attributes = new HashMap<>(leading.attributes());
        Map<String, String> unknownBecause = new HashMap<>(leading.unknownBecause());
        Map<String, String> filledFrom = new LinkedHashMap<>();
        for (String attribute : FILLABLE) {
            if (known(attributes.get(attribute))) {
                continue;
            }
            // Whom a remote position is open to says nothing of one in an office.
            if (attribute.equals("remote_scope")
                    && !attributes.getOrDefault("work_arrangement", List.of()).contains("remote")) {
                continue;
            }
            for (Member other : ordered.subList(1, ordered.size())) {
                List<String> values = other.posting().attributes().get(attribute);
                if (known(values) && !defaultOf(other, attribute, values)) {
                    attributes.put(attribute, values);
                    unknownBecause.remove(attribute);
                    filledFrom.put(attribute, other.source());
                    break;
                }
            }
        }
        return new Vacancy(
                leading.posting(),
                leading.title(),
                leading.url(),
                leading.employer(),
                leading.board(),
                leading.locations(),
                published,
                first.posting().firstSeen(),
                firstRun,
                attributes,
                unknownBecause,
                leading.scores(),
                leading.flags(),
                lastConfirmed,
                goneAt,
                leading.changes(),
                ordered.stream().map(member -> member.posting().posting()).toList(),
                // A posting its board published before, which this one continues, is not "elsewhere"; a board that
                // lists the position twice is named once.
                ordered.subList(1, ordered.size()).stream()
                        .filter(member -> !member.source().equals(lead.source()))
                        .collect(Collectors.toMap(
                                Member::source,
                                member -> new Vacancy.Elsewhere(
                                        member.source(), member.posting().url()),
                                (kept, repeated) -> kept,
                                LinkedHashMap::new))
                        .values()
                        .stream()
                        .toList(),
                filledFrom,
                stated.isEmpty() && firstListed.isPresent());
    }

    private static Optional<Instant> earliest(List<Member> members) {
        return members.stream()
                .map(member -> member.posting().published())
                .flatMap(Optional::stream)
                .min(Comparator.naturalOrder());
    }

    // Boards of many employers state "on-site" for postings that say nothing: in the first linked archive, 35 of the
    // 36 copies saying on-site whose employer stated an arrangement were hybrid or remote there. Taken as known it
    // would
    // send a remote position out of a remote search; it is no evidence, so it fills nothing (invariant 4).
    private static boolean defaultOf(Member member, String attribute, List<String> values) {
        return !member.ofCompany() && attribute.equals("work_arrangement") && values.equals(List.of("onsite"));
    }

    private static boolean known(List<String> values) {
        return values != null && !values.isEmpty() && !values.contains("unknown");
    }
}
