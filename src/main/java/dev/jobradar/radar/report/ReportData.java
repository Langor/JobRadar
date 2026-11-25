package dev.jobradar.radar.report;

import dev.jobradar.harvest.run.RunId;
import dev.jobradar.radar.company.ExtractionKind;
import dev.jobradar.radar.company.Providers;
import dev.jobradar.radar.interpretation.RuleSetVersionId;
import dev.jobradar.radar.posting.PostingId;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectReader;
import tools.jackson.databind.json.JsonMapper;

/**
 * Reads what a report shows: every vacancy with an active posting, assembled from the postings of its group, as
 * interpreted and scored under the rule versions in force, with the changes recorded after a given run; and the
 * vacancies that went after that run, so the report can say which of the ones it would have shown are gone.
 */
@Component
class ReportData {

    private static final TypeReference<Map<String, String>> EVIDENCE = new TypeReference<>() {};

    private final JdbcClient jdbc;
    private final ObjectReader evidence;
    private final Providers providers;

    ReportData(JdbcClient jdbc, JsonMapper json, Providers providers) {
        this.jdbc = jdbc;
        this.evidence = json.readerFor(EVIDENCE);
        this.providers = providers;
    }

    /**
     * Every vacancy the report can show, one per vacancy group: the active ones, and those gone after the given run.
     *
     * @param changesAfter the run after which changes are read and disappearances shown; none reads no changes
     */
    List<Vacancy> vacancies(RuleSetVersionId dictionary, RuleSetVersionId attributes, Optional<RunId> changesAfter) {
        long after = changesAfter.map(RunId::value).orElse(Long.MAX_VALUE);
        return VacancyGroups.assemble(members(dictionary, attributes, after, false)).stream()
                .filter(vacancy -> vacancy.goneAt().isEmpty() || vacancy.changedAfter(new RunId(after), "disappeared"))
                .toList();
    }

    // Every posting of each group that has an active posting or one that went after the run, or of every group there
    // is, for the search index, which keeps the vacancies that went. A posting is as old as
    // the earliest date it ever stated: a board that re-indexes moves the date forward, and age counts from the first
    // publication (ADR-0004). A date later than the read that stated it is none, as for a new version (ADR-0016
    // addendum of 2026-10-01); versions stored before that rule still hold such dates. The employer a board of many
    // employers names is shown as the company it belongs to,
    // as the linking found it under the rules in force (the similarity key starts with that company's key).
    private List<VacancyGroups.Member> members(
            RuleSetVersionId dictionary, RuleSetVersionId attributes, long after, boolean everyGroup) {
        String sql = """
                WITH latest AS (
                    SELECT DISTINCT ON (posting_id) *
                    FROM radar.posting_content
                    ORDER BY posting_id, observed_at DESC, id DESC),
                earliest AS (
                    SELECT posting_id,
                           min(published_at) FILTER (WHERE published_at <= observed_at + interval '4 hours')
                               AS published_at
                    FROM radar.posting_content
                    GROUP BY posting_id),
                shown AS (
                    SELECT DISTINCT p.vacancy_group_id
                    FROM radar.posting p
                    WHERE :everyGroup OR p.presence_state = 'active'
                       OR EXISTS (SELECT 1 FROM radar.presence_event e
                                  JOIN harvest.fetch_attempt a ON a.id = e.fetch_attempt_id
                                  WHERE e.posting_id = p.id AND e.kind = 'disappeared' AND a.run_id > :after))
                SELECT p.id AS posting_id, p.vacancy_group_id, p.presence_state, l.id AS content_id, l.title, l.url,
                       l.city_raw, e.published_at, coalesce(length(l.description), 0) AS described,
                       coalesce(co.display_name, named.display_name, l.employer_name) AS employer,
                       b.company_id IS NOT NULL AS of_company, b.declares_complete, b.extraction_kind, b.provider,
                       s.key AS board, s.host,
                       r.started_at AS first_seen, p.first_observed_run_id, p.last_confirmed_at, p.gone_at
                FROM radar.posting p
                JOIN shown g ON g.vacancy_group_id = p.vacancy_group_id
                JOIN latest l ON l.posting_id = p.id
                JOIN earliest e ON e.posting_id = p.id
                JOIN radar.board b ON b.id = p.board_id
                JOIN harvest.source s ON s.id = b.harvest_source_id
                LEFT JOIN radar.company co ON co.id = b.company_id
                LEFT JOIN radar.company named
                       ON p.similarity_key LIKE 'company:%'
                      AND named.canonical_key = split_part(substring(p.similarity_key FROM 9), '|', 1)
                JOIN harvest.run r ON r.id = p.first_observed_run_id
                ORDER BY p.id""";
        Map<Long, Map<String, List<String>>> attributesOf = attributes(attributes);
        Map<Long, Map<String, String>> unknownOf = unknownReasons(attributes);
        Map<Long, Map<RuleSetVersionId, Vacancy.Scored>> scoresOf = scores(dictionary, attributes);
        Map<Long, List<String>> flagsOf = flags();
        Map<Long, List<Vacancy.Change>> changesOf = changes(after);
        return jdbc.sql(sql)
                .param("after", after)
                .param("everyGroup", everyGroup)
                .query((row, n) -> {
                    long content = row.getLong("content_id");
                    long posting = row.getLong("posting_id");
                    String cityRaw = row.getString("city_raw");
                    Vacancy alone = new Vacancy(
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
                    return new VacancyGroups.Member(
                            alone,
                            row.getLong("vacancy_group_id"),
                            row.getBoolean("of_company"),
                            row.getBoolean("declares_complete"),
                            row.getInt("described"),
                            row.getString("presence_state").equals("active"),
                            source(row.getString("host")),
                            datedByFirstReading(row.getString("extraction_kind"), row.getString("provider")));
                })
                .list();
    }

    /** Every vacancy there is, gone ones too, assembled by the same rules as the report's: what the index holds. */
    List<Vacancy> everyVacancy(RuleSetVersionId dictionary, RuleSetVersionId attributes) {
        return VacancyGroups.assemble(members(dictionary, attributes, Long.MAX_VALUE, true));
    }

    // Whether a board's postings that state no date are dated by the run that first listed them: a trait of how its
    // listing is read, which the adapters know (ADR-0016 addendum of 2026-11-25).
    private boolean datedByFirstReading(String kind, String provider) {
        return providers
                .traits(ExtractionKind.valueOf(kind.toUpperCase(Locale.ROOT)), provider)
                .map(Providers.Traits::datedByFirstReading)
                .orElse(false);
    }

    // A host as the report names a source: example.org, not www.example.org or api.example.org.
    static String source(String host) {
        return host.replaceFirst("^(www|api|jobs|careers)\\.", "");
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

    /**
     * What following copies' links did on each host in a run (ADR-0026): the given run, or for a report that did not
     * run, the latest run that followed any.
     */
    List<Report.Followed> followed(Optional<RunId> run) {
        String sql = """
                WITH chosen AS (
                    SELECT coalesce(CAST(:run AS bigint),
                                    (SELECT max(a.run_id) FROM radar.posting_check c
                                     JOIN harvest.fetch_attempt a ON a.id = c.fetch_attempt_id)) AS run_id)
                SELECT s.host, s.robots_state,
                       count(*) AS pages,
                       count(*) FILTER (WHERE c.verdict = 'described') AS described,
                       count(*) FILTER (WHERE c.verdict IN ('absent', 'expired', 'moved_away', 'closed_text'))
                           AS closing,
                       count(*) FILTER (WHERE c.verdict = 'refused') AS unanswered
                FROM radar.posting_check c
                JOIN harvest.fetch_attempt a ON a.id = c.fetch_attempt_id
                JOIN harvest.source s ON s.id = a.source_id
                WHERE a.run_id = (SELECT run_id FROM chosen)
                GROUP BY s.host, s.robots_state
                ORDER BY count(*) DESC, s.host""";
        return jdbc.sql(sql)
                .param("run", run.map(RunId::value).orElse(null))
                .query((row, n) -> new Report.Followed(
                        row.getString("host"),
                        row.getString("robots_state"),
                        row.getInt("pages"),
                        row.getInt("described"),
                        row.getInt("closing"),
                        row.getInt("unanswered")))
                .list();
    }

    /** Where the active copies on boards of many employers link to. */
    List<String> copyLinks() {
        String sql = """
                WITH latest AS (
                    SELECT DISTINCT ON (posting_id) posting_id, url
                    FROM radar.posting_content
                    ORDER BY posting_id, observed_at DESC, id DESC)
                SELECT l.url
                FROM radar.posting p
                JOIN radar.board b ON b.id = p.board_id
                JOIN latest l ON l.posting_id = p.id
                WHERE b.company_id IS NULL AND p.presence_state = 'active' AND l.url IS NOT NULL""";
        return jdbc.sql(sql).query(String.class).list();
    }

    /** The boards configured, as provider and slug in lower case. */
    Set<String> configuredBoards() {
        String sql = """
                SELECT lower(provider) || ':' || lower(slug) FROM radar.board
                WHERE provider IS NOT NULL AND slug IS NOT NULL""";
        return new HashSet<>(jdbc.sql(sql).query(String.class).list());
    }

    private Map<Long, Map<String, List<String>>> attributes(RuleSetVersionId version) {
        String sql = """
                SELECT posting_content_id, attribute, value FROM radar.attribute
                WHERE rules_version_id = :version AND is_effective
                ORDER BY posting_content_id, attribute, id""";
        Map<Long, Map<String, List<String>>> byContent = new HashMap<>();
        jdbc.sql(sql)
                .param("version", version.value())
                .query((row, n) -> {
                    List<String> values = byContent
                            .computeIfAbsent(row.getLong("posting_content_id"), content -> new LinkedHashMap<>())
                            .computeIfAbsent(row.getString("attribute"), attribute -> new ArrayList<>());
                    String value = row.getString("value");
                    // A reach a board's field states and the description states too is effective twice, once by
                    // each provenance, and is one value: "remote (RO, RO)" said nothing more than "remote (RO)".
                    return values.contains(value) || values.add(value);
                })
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
