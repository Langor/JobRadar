package dev.jobradar.radar.person;

import dev.jobradar.harvest.run.RunId;
import dev.jobradar.radar.company.BoardId;
import dev.jobradar.radar.interpretation.RuleSetVersionId;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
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
                SELECT id, name, criteria::text AS criteria, profile_version_id, freshness_days, source_selection,
                       last_reviewed_run_id
                FROM person.intent
                ORDER BY name""";
        return jdbc.sql(sql)
                .query((row, n) -> {
                    long reviewed = row.getLong("last_reviewed_run_id");
                    Optional<RunId> lastReviewed = row.wasNull() ? Optional.empty() : Optional.of(new RunId(reviewed));
                    return new Intent(
                            row.getLong("id"),
                            row.getString("name"),
                            CRITERIA.readValue(row.getString("criteria"), IntentFile.Criteria.class),
                            new RuleSetVersionId(row.getLong("profile_version_id")),
                            row.getInt("freshness_days"),
                            SourceSelection.valueOf(
                                    row.getString("source_selection").toUpperCase(Locale.ROOT)),
                            lastReviewed);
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
     */
    public record Intent(
            long id,
            String name,
            IntentFile.Criteria criteria,
            RuleSetVersionId profile,
            int freshnessDays,
            SourceSelection sourceSelection,
            Optional<RunId> lastReviewed) {}
}
