package dev.jobradar.radar.report;

import dev.jobradar.harvest.run.RunId;
import dev.jobradar.radar.interpretation.RuleSetVersionId;
import dev.jobradar.radar.posting.PostingId;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * One vacancy as the report sees it: a vacancy group, shown through its leading posting — the employer's own, else the
 * best described (ADR-0004 addendum of 2026-10-05) — with that posting's latest content, effective attributes under the
 * rules in force, scores by profile version and flags; what it does not know, the group's other postings may.
 *
 * @param posting the leading posting, whose content and score the vacancy shows
 * @param employer the company of its board, or the employer the posting names on a board of many employers
 * @param published the earliest publication date the employer's own postings state, else any of the group's
 * @param firstSeen when the group's first posting was first seen; from it a vacancy is new or not
 * @param attributes effective values by attribute column; several for a multi-valued one
 * @param scores by profile version; absent when the posting was not scored under the versions in force
 * @param lastConfirmed when a listing last showed it, from which "not confirmed for N days" is read (ADR-0005 rule 7)
 * @param goneAt when it disappeared, for a vacancy the report shows only as gone
 * @param changes what happened to its leading posting after the run the report reads changes from
 * @param postings every posting of the group, the leading one first
 * @param alsoOn the group's other postings, where they are listed
 * @param filledFrom attributes the leading posting left unknown and another posting of the group stated, with where
 * @param publishedOnFirstReading whether the publication date is the run that first listed the vacancy on a board that
 *     states no dates and is read whole, no posting of the group stating one (ADR-0016 addendum of 2026-11-25)
 */
record Vacancy(
        PostingId posting,
        String title,
        Optional<String> url,
        Optional<String> employer,
        String board,
        List<String> locations,
        Optional<Instant> published,
        Instant firstSeen,
        RunId firstSeenRun,
        Map<String, List<String>> attributes,
        Map<String, String> unknownBecause,
        Map<RuleSetVersionId, Scored> scores,
        List<String> flags,
        Instant lastConfirmed,
        Optional<Instant> goneAt,
        List<Change> changes,
        List<PostingId> postings,
        List<Elsewhere> alsoOn,
        Map<String, String> filledFrom,
        boolean publishedOnFirstReading) {

    Vacancy {
        Objects.requireNonNull(posting, "posting");
        Objects.requireNonNull(title, "title");
        locations = List.copyOf(locations);
        attributes = Map.copyOf(attributes);
        unknownBecause = Map.copyOf(unknownBecause);
        scores = Map.copyOf(scores);
        flags = List.copyOf(flags);
        Objects.requireNonNull(lastConfirmed, "lastConfirmed");
        Objects.requireNonNull(goneAt, "goneAt");
        changes = List.copyOf(changes);
        postings = List.copyOf(postings);
        alsoOn = List.copyOf(alsoOn);
        filledFrom = Map.copyOf(filledFrom);
    }

    /** A vacancy seen in one posting only. */
    Vacancy(
            PostingId posting,
            String title,
            Optional<String> url,
            Optional<String> employer,
            String board,
            List<String> locations,
            Optional<Instant> published,
            Instant firstSeen,
            RunId firstSeenRun,
            Map<String, List<String>> attributes,
            Map<String, String> unknownBecause,
            Map<RuleSetVersionId, Scored> scores,
            List<String> flags,
            Instant lastConfirmed,
            Optional<Instant> goneAt,
            List<Change> changes) {
        this(
                posting,
                title,
                url,
                employer,
                board,
                locations,
                published,
                firstSeen,
                firstSeenRun,
                attributes,
                unknownBecause,
                scores,
                flags,
                lastConfirmed,
                goneAt,
                changes,
                List.of(posting),
                List.of(),
                Map.of(),
                false);
    }

    /**
     * Another posting of the vacancy, as the report points to it.
     *
     * @param source where it is listed, such as {@code hipo.ro}
     */
    record Elsewhere(String source, Optional<String> url) {

        Elsewhere {
            Objects.requireNonNull(source, "source");
            Objects.requireNonNull(url, "url");
        }
    }

    /** The changes of the given kind after a run. */
    boolean changedAfter(RunId run, String kind) {
        return changes.stream()
                .anyMatch(change -> change.kind().equals(kind) && change.run().value() > run.value());
    }

    /** The effective value of a single-valued attribute, or unknown. */
    String attribute(String name) {
        List<String> values = attributes.getOrDefault(name, List.of());
        return values.isEmpty() ? "unknown" : values.getFirst();
    }

    List<String> values(String name) {
        return attributes.getOrDefault(name, List.of());
    }

    /** A presence event: appeared, reappeared, changed or disappeared, in a run. */
    record Change(String kind, RunId run, Instant at) {}

    /** A stored score: excluded with a reason, or a total with its terms. */
    record Scored(Optional<String> exclusion, int total, List<Line> terms) {

        Scored {
            terms = List.copyOf(terms);
        }
    }

    /**
     * One term of a score.
     *
     * @param kind core, adjacent, cap, bonus or penalty
     */
    record Line(String kind, String rule, String label, int points, Map<String, String> evidence) {

        Line {
            evidence = Map.copyOf(evidence);
        }
    }
}
