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
 * One active posting as the report sees it: its latest content, its effective attributes under the rules in force,
 * its scores by profile version, and its flags.
 *
 * @param employer the company of its board, or the employer the posting names on a board of many employers
 * @param attributes effective values by attribute column; several for a multi-valued one
 * @param scores by profile version; absent when the posting was not scored under the versions in force
 * @param lastConfirmed when a listing last showed it, from which "not confirmed for N days" is read (ADR-0005 rule 7)
 * @param goneAt when it disappeared, for a posting the report shows only as gone
 * @param changes what happened to it after the run the report reads changes from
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
        List<Change> changes) {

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
