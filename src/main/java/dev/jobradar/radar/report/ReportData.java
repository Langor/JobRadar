package dev.jobradar.radar.report;

import dev.jobradar.harvest.run.RunId;
import dev.jobradar.radar.interpretation.RuleSetVersionId;
import dev.jobradar.radar.posting.PostingId;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectReader;
import tools.jackson.databind.json.JsonMapper;

/**
 * Reads what a report shows: every active posting, as interpreted and scored under the rule versions in force, with
 * the changes recorded for it after a given run; and the postings that disappeared after that run, so the report can
 * say which of the ones it would have shown are gone.
 */
@Component
class ReportData {

    private static final TypeReference<Map<String, String>> EVIDENCE = new TypeReference<>() {};

    private final JdbcClient jdbc;
    private final ObjectReader evidence;

    ReportData(JdbcClient jdbc, JsonMapper json) {
        this.jdbc = jdbc;
        this.evidence = json.readerFor(EVIDENCE);
    }

    /**
     * @param changesAfter the run after which changes are read and disappearances shown; none reads no changes
     */
    List<Vacancy> vacancies(RuleSetVersionId dictionary, RuleSetVersionId attributes, Optional<RunId> changesAfter) {
        // A posting is as old as the earliest date it ever stated: a board that re-indexes moves the date forward,
        // and age counts from the first publication (ADR-0004).
        String sql = """
                WITH latest AS (
                    SELECT DISTINCT ON (posting_id) *
                    FROM radar.posting_content
                    ORDER BY posting_id, observed_at DESC, id DESC),
                earliest AS (
                    SELECT posting_id, min(published_at) AS published_at
                    FROM radar.posting_content
                    GROUP BY posting_id)
                SELECT p.id AS posting_id, l.id AS content_id, l.title, l.url, l.city_raw, e.published_at,
                       coalesce(co.display_name, l.employer_name) AS employer, s.key AS board,
                       r.started_at AS first_seen, p.first_observed_run_id, p.last_confirmed_at, p.gone_at
                FROM radar.posting p
                JOIN latest l ON l.posting_id = p.id
                JOIN earliest e ON e.posting_id = p.id
                JOIN radar.board b ON b.id = p.board_id
                JOIN harvest.source s ON s.id = b.harvest_source_id
                LEFT JOIN radar.company co ON co.id = b.company_id
                JOIN harvest.run r ON r.id = p.first_observed_run_id
                WHERE p.presence_state = 'active'
                   OR EXISTS (SELECT 1 FROM radar.presence_event e
                              JOIN harvest.fetch_attempt a ON a.id = e.fetch_attempt_id
                              WHERE e.posting_id = p.id AND e.kind = 'disappeared' AND a.run_id > :after
                                AND p.presence_state = 'gone')""";
        long after = changesAfter.map(RunId::value).orElse(Long.MAX_VALUE);
        Map<Long, Map<String, List<String>>> attributesOf = attributes(attributes);
        Map<Long, Map<String, String>> unknownOf = unknownReasons(attributes);
        Map<Long, Map<RuleSetVersionId, Vacancy.Scored>> scoresOf = scores(dictionary, attributes);
        Map<Long, List<String>> flagsOf = flags();
        Map<Long, List<Vacancy.Change>> changesOf = changes(after);
        return jdbc.sql(sql)
                .param("after", after)
                .query((row, n) -> {
                    long content = row.getLong("content_id");
                    long posting = row.getLong("posting_id");
                    String cityRaw = row.getString("city_raw");
                    return new Vacancy(
                            new PostingId(posting),
                            row.getString("title"),
                            Optional.ofNullable(row.getString("url")),
                            Optional.ofNullable(row.getString("employer")),
                            row.getString("board"),
                            cityRaw == null ? List.of() : List.of(cityRaw),
                            Optional.ofNullable(row.getObject("published_at", OffsetDateTime.class))
                                    .map(OffsetDateTime::toInstant),
                            row.getObject("first_seen", OffsetDateTime.class).toInstant(),
                            new RunId(row.getLong("first_observed_run_id")),
                            attributesOf.getOrDefault(content, Map.of()),
                            unknownOf.getOrDefault(content, Map.of()),
                            scoresOf.getOrDefault(content, Map.of()),
                            flagsOf.getOrDefault(posting, List.of()),
                            row.getObject("last_confirmed_at", OffsetDateTime.class)
                                    .toInstant(),
                            Optional.ofNullable(row.getObject("gone_at", OffsetDateTime.class))
                                    .map(OffsetDateTime::toInstant),
                            changesOf.getOrDefault(posting, List.of()));
                })
                .list();
    }

    // What happened to each posting after the run, in the order it happened (ADR-0016 point 3).
    private Map<Long, List<Vacancy.Change>> changes(long after) {
        String sql = """
                SELECT e.posting_id, e.kind, a.run_id, e.occurred_at
                FROM radar.presence_event e JOIN harvest.fetch_attempt a ON a.id = e.fetch_attempt_id
                WHERE a.run_id > :after
                ORDER BY e.posting_id, e.occurred_at, e.id""";
        Map<Long, List<Vacancy.Change>> byPosting = new HashMap<>();
        jdbc.sql(sql)
                .param("after", after)
                .query((row, n) -> byPosting
                        .computeIfAbsent(row.getLong("posting_id"), posting -> new ArrayList<>())
                        .add(new Vacancy.Change(
                                row.getString("kind"),
                                new RunId(row.getLong("run_id")),
                                row.getObject("occurred_at", OffsetDateTime.class)
                                        .toInstant())))
                .list();
        return byPosting;
    }

    /** The latest attempt of each board, for the coverage section of a report that did not run itself. */
    Map<String, String> latestOutcomes() {
        String sql = """
                SELECT DISTINCT ON (a.source_id) s.key, coalesce(a.outcome, 'no verdict') AS outcome
                FROM harvest.fetch_attempt a JOIN harvest.source s ON s.id = a.source_id
                ORDER BY a.source_id, a.run_id DESC""";
        Map<String, String> outcomes = new HashMap<>();
        jdbc.sql(sql)
                .query((row, n) -> outcomes.put(row.getString("key"), row.getString("outcome")))
                .list();
        return outcomes;
    }

    private Map<Long, Map<String, List<String>>> attributes(RuleSetVersionId version) {
        String sql = """
                SELECT posting_content_id, attribute, value FROM radar.attribute
                WHERE rules_version_id = :version AND is_effective
                ORDER BY posting_content_id, attribute, id""";
        Map<Long, Map<String, List<String>>> byContent = new HashMap<>();
        jdbc.sql(sql)
                .param("version", version.value())
                .query((row, n) -> byContent
                        .computeIfAbsent(row.getLong("posting_content_id"), content -> new LinkedHashMap<>())
                        .computeIfAbsent(row.getString("attribute"), attribute -> new ArrayList<>())
                        .add(row.getString("value")))
                .list();
        return byContent;
    }

    // Why an attribute is unknown, from the evidence of its effective candidate or of the candidates that disagreed.
    private Map<Long, Map<String, String>> unknownReasons(RuleSetVersionId version) {
        String sql = """
                SELECT posting_content_id, attribute, evidence::text AS evidence FROM radar.attribute
                WHERE rules_version_id = :version AND is_effective AND value = 'unknown'""";
        Map<Long, Map<String, String>> byContent = new HashMap<>();
        jdbc.sql(sql)
                .param("version", version.value())
                .query((row, n) -> {
                    Map<String, String> said = evidence.readValue(row.getString("evidence"));
                    String reason = said.containsKey("found")
                            ? "\"" + said.get("found") + "\" in the " + said.getOrDefault("in", "text")
                            : said.getOrDefault("reason", "nothing says");
                    return byContent
                            .computeIfAbsent(row.getLong("posting_content_id"), content -> new HashMap<>())
                            .put(row.getString("attribute"), reason);
                })
                .list();
        return byContent;
    }

    private Map<Long, Map<RuleSetVersionId, Vacancy.Scored>> scores(
            RuleSetVersionId dictionary, RuleSetVersionId attributes) {
        String terms = """
                SELECT t.score_id, t.kind, t.rule_key, t.label, t.points, t.evidence::text AS evidence
                FROM radar.score_term t JOIN radar.score s ON s.id = t.score_id
                WHERE s.dictionary_version_id = :dictionary AND s.attributes_version_id = :attributes
                ORDER BY t.score_id, t.id""";
        Map<Long, List<Vacancy.Line>> linesOf = new HashMap<>();
        jdbc.sql(terms)
                .param("dictionary", dictionary.value())
                .param("attributes", attributes.value())
                .query((row, n) -> linesOf.computeIfAbsent(row.getLong("score_id"), score -> new ArrayList<>())
                        .add(new Vacancy.Line(
                                row.getString("kind"),
                                row.getString("rule_key"),
                                row.getString("label"),
                                row.getInt("points"),
                                evidence.readValue(row.getString("evidence")))))
                .list();
        String scores = """
                SELECT id, posting_content_id, profile_version_id, exclusion_reason, coalesce(total, 0) AS total
                FROM radar.score
                WHERE dictionary_version_id = :dictionary AND attributes_version_id = :attributes""";
        Map<Long, Map<RuleSetVersionId, Vacancy.Scored>> byContent = new HashMap<>();
        jdbc.sql(scores)
                .param("dictionary", dictionary.value())
                .param("attributes", attributes.value())
                .query((row, n) -> byContent
                        .computeIfAbsent(row.getLong("posting_content_id"), content -> new HashMap<>())
                        .put(
                                new RuleSetVersionId(row.getLong("profile_version_id")),
                                new Vacancy.Scored(
                                        Optional.ofNullable(row.getString("exclusion_reason")),
                                        row.getInt("total"),
                                        linesOf.getOrDefault(row.getLong("id"), List.of()))))
                .list();
        return byContent;
    }

    private Map<Long, List<String>> flags() {
        Map<Long, List<String>> byPosting = new HashMap<>();
        jdbc.sql("SELECT posting_id, flag FROM radar.posting_flag ORDER BY posting_id, flag")
                .query((row, n) -> byPosting
                        .computeIfAbsent(row.getLong("posting_id"), posting -> new ArrayList<>())
                        .add(row.getString("flag")))
                .list();
        return byPosting;
    }
}
