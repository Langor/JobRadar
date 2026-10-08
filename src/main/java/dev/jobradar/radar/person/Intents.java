package dev.jobradar.radar.person;

import dev.jobradar.harvest.run.RunId;
import dev.jobradar.radar.company.BoardId;
import dev.jobradar.radar.interpretation.RuleSetVersionId;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.OptionalInt;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.MapperFeature;
import tools.jackson.databind.PropertyNamingStrategies;
import tools.jackson.databind.json.JsonMapper;

/**
 * The intents a run serves and a report is written for (ADR-0015), and the one watermark a report moves: the run
 * an intent was last reviewed at (ADR-0016). Reviewing is an explicit act, so only a report written after a run
 * moves it; rebuilding a report to calibrate a profile does not.
 */
@Component
public class Intents {

    // The criteria are stored as the file spells them, so they are read back the same way.
    private static final JsonMapper CRITERIA = JsonMapper.builder()
            .propertyNamingStrategy(PropertyNamingStrategies.KEBAB_CASE)
            .enable(MapperFeature.ACCEPT_CASE_INSENSITIVE_ENUMS)
            .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .build();

    private final JdbcClient jdbc;

    public Intents(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public List<Intent> all() {
        String sql = """
                SELECT i.id, i.name, i.criteria::text AS criteria, i.profile_version_id, i.freshness_days,
                       i.source_selection, i.last_reviewed_run_id, i.unknown_matches_from,
                       y.name AS yields_to, y.criteria::text AS yields_to_criteria
                FROM person.intent i
                LEFT JOIN person.intent y ON y.id = i.yields_to_intent_id
                ORDER BY i.name""";
        return jdbc.sql(sql)
                .query((row, n) -> {
                    long reviewed = row.getLong("last_reviewed_run_id");
                    Optional<RunId> lastReviewed = row.wasNull() ? Optional.empty() : Optional.of(new RunId(reviewed));
                    int from = row.getInt("unknown_matches_from");
                    OptionalInt unknownMatchesFrom = row.wasNull() ? OptionalInt.empty() : OptionalInt.of(from);
                    String yieldsTo = row.getString("yields_to");
                    Optional<Yield> yielding = yieldsTo == null
                            ? Optional.empty()
                            : Optional.of(new Yield(
                                    yieldsTo,
                                    CRITERIA.readValue(row.getString("yields_to_criteria"), IntentFile.Criteria.class)
                                            .cities()));
                    return new Intent(
                            row.getLong("id"),
                            row.getString("name"),
                            CRITERIA.readValue(row.getString("criteria"), IntentFile.Criteria.class),
                            new RuleSetVersionId(row.getLong("profile_version_id")),
                            row.getInt("freshness_days"),
                            SourceSelection.valueOf(
                                    row.getString("source_selection").toUpperCase(Locale.ROOT)),
                            lastReviewed,
                            yielding,
                            unknownMatchesFrom);
                })
                .list();
    }

    /** The boards an intent names explicitly, included or excluded, on top of scope matching. */
    public List<BoardId> boards(Intent intent, boolean included) {
        return jdbc
                .sql("SELECT board_id FROM person.intent_board WHERE intent_id = :intent AND mode = :mode")
                .param("intent", intent.id())
                .param("mode", included ? "included" : "excluded")
                .query(Long.class)
                .list()
                .stream()
                .map(BoardId::new)
                .toList();
    }

    /** Marks everything first seen up to this run as reviewed by the intent's owner (ADR-0016 rule 1). */
    @Transactional
    public void markReviewed(Intent intent, RunId run) {
        String sql = """
                UPDATE person.intent SET last_reviewed_run_id = :run
                WHERE id = :intent AND (last_reviewed_run_id IS NULL OR last_reviewed_run_id < :run)""";
        jdbc.sql(sql).param("run", run.value()).param("intent", intent.id()).update();
    }

    /**
     * One search as stored.
     *
     * @param lastReviewed the run up to which the owner has seen what the intent found; empty before the first report
     * @param yieldsTo the intent of the same person that has priority over this one in its cities
     * @param unknownMatchesFrom the score from which a vacancy whose role or stack is unknown is a match; empty sends
     *     every such vacancy to a look
     */
    public record Intent(
            long id,
            String name,
            IntentFile.Criteria criteria,
            RuleSetVersionId profile,
            int freshnessDays,
            SourceSelection sourceSelection,
            Optional<RunId> lastReviewed,
            Optional<Yield> yieldsTo,
            OptionalInt unknownMatchesFrom) {

        /** An intent that sends every vacancy with an unknown role or stack to a look. */
        public Intent(
                long id,
                String name,
                IntentFile.Criteria criteria,
                RuleSetVersionId profile,
                int freshnessDays,
                SourceSelection sourceSelection,
                Optional<RunId> lastReviewed,
                Optional<Yield> yieldsTo) {
            this(
                    id,
                    name,
                    criteria,
                    profile,
                    freshnessDays,
                    sourceSelection,
                    lastReviewed,
                    yieldsTo,
                    OptionalInt.empty());
        }

        /** An intent that yields to none. */
        public Intent(
                long id,
                String name,
                IntentFile.Criteria criteria,
                RuleSetVersionId profile,
                int freshnessDays,
                SourceSelection sourceSelection,
                Optional<RunId> lastReviewed) {
            this(id, name, criteria, profile, freshnessDays, sourceSelection, lastReviewed, Optional.empty());
        }
    }

    /**
     * The intent another yields to, and the cities in which it has priority: a vacancy there that is not stated remote
     * is that intent's alone (ADR-0015 addendum of 2026-10-05).
     */
    public record Yield(String intent, List<String> cities) {

        public Yield {
            cities = List.copyOf(cities);
        }
    }
}
