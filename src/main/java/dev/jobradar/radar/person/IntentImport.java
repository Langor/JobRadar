package dev.jobradar.radar.person;

import dev.jobradar.radar.interpretation.CanonicalContent;
import dev.jobradar.radar.interpretation.RuleSetVersionId;
import dev.jobradar.radar.person.IntentFile.IntentEntry;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Imports the owner and their intents idempotently: the person by key, an intent by its name within the person.
 * Nothing is deleted — an intent the file no longer lists stays and is reported — and the watermark an intent keeps
 * of what its owner last reviewed is never touched, because it advances only on an explicit act (ADR-0016).
 */
@Component
public final class IntentImport {

    private final JdbcClient jdbc;
    private final Clock clock;

    public IntentImport(JdbcClient jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    /** Intents that name a profile the scoring profile file does not define. Empty when the file can be imported. */
    public static List<String> problems(IntentFile file, Set<String> profiles) {
        List<String> problems = new ArrayList<>();
        for (IntentEntry intent : file.intents()) {
            if (!profiles.contains(intent.profile())) {
                problems.add("intent " + intent.name() + " ranks by profile " + intent.profile()
                        + ", which the scoring profile file does not define; it defines " + profiles);
            }
        }
        return problems;
    }

    /**
     * Imports the file into the caller's transaction, and refuses to run outside one.
     *
     * @param profiles the version of each scoring profile, by name
     */
    public Summary importFile(IntentFile file, Map<String, RuleSetVersionId> profiles) {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("Intents are imported inside one transaction, and none is active");
        }
        List<String> problems = problems(file, profiles.keySet());
        if (!problems.isEmpty()) {
            throw new IllegalArgumentException("The intents cannot be imported: " + problems);
        }
        Written person = upsertPerson(file.person());
        int inserted = 0;
        int updated = 0;
        int unchanged = 0;
        for (IntentEntry intent : file.intents()) {
            switch (upsertIntent(person.id(), intent, profiles.get(intent.profile()))) {
                case INSERTED -> inserted++;
                case UPDATED -> updated++;
                case UNCHANGED -> unchanged++;
            }
        }
        List<String> names = file.intents().stream().map(IntentEntry::name).toList();
        String notInFile = """
                SELECT name FROM person.intent
                WHERE person_id = :person AND NOT (name = ANY(:names))
                ORDER BY name""";
        return new Summary(
                person.change(),
                inserted,
                updated,
                unchanged,
                jdbc.sql(notInFile)
                        .param("person", person.id())
                        .param("names", names.toArray(String[]::new))
                        .query(String.class)
                        .list());
    }

    private Written upsertPerson(IntentFile.PersonEntry person) {
        String upsert = """
                INSERT INTO person.person AS existing (key, display_name, created_at)
                VALUES (:key, :displayName, :createdAt)
                ON CONFLICT (key) DO UPDATE SET display_name = excluded.display_name
                WHERE existing.display_name IS DISTINCT FROM excluded.display_name
                RETURNING id, xmax = 0 AS inserted""";
        Optional<Written> written = jdbc.sql(upsert)
                .param("key", person.key())
                .param("displayName", person.displayName())
                .param("createdAt", OffsetDateTime.now(clock))
                .query((row, n) ->
                        new Written(row.getLong("id"), row.getBoolean("inserted") ? Change.INSERTED : Change.UPDATED))
                .optional();
        return written.orElseGet(() -> new Written(
                jdbc.sql("SELECT id FROM person.person WHERE key = :key")
                        .param("key", person.key())
                        .query(Long.class)
                        .single(),
                Change.UNCHANGED));
    }

    private Change upsertIntent(long person, IntentEntry intent, RuleSetVersionId profile) {
        String upsert = """
                INSERT INTO person.intent AS existing (person_id, name, criteria, profile_version_id, freshness_days,
                                                       source_selection, created_at)
                VALUES (:person, :name, CAST(:criteria AS jsonb), :profile, :freshnessDays, :sourceSelection,
                        :createdAt)
                ON CONFLICT (person_id, name) DO UPDATE
                SET criteria = excluded.criteria, profile_version_id = excluded.profile_version_id,
                    freshness_days = excluded.freshness_days, source_selection = excluded.source_selection
                WHERE (existing.criteria, existing.profile_version_id, existing.freshness_days,
                       existing.source_selection)
                      IS DISTINCT FROM
                      (excluded.criteria, excluded.profile_version_id, excluded.freshness_days,
                       excluded.source_selection)
                RETURNING xmax = 0 AS inserted""";
        return jdbc.sql(upsert)
                .param("person", person)
                .param("name", intent.name())
                .param("criteria", CanonicalContent.of(intent.criteria()).json())
                .param("profile", profile.value())
                .param("freshnessDays", intent.freshnessDays())
                .param("sourceSelection", intent.sourceSelection().name().toLowerCase(Locale.ROOT))
                .param("createdAt", OffsetDateTime.now(clock))
                .query((row, n) -> row.getBoolean("inserted") ? Change.INSERTED : Change.UPDATED)
                .optional()
                .orElse(Change.UNCHANGED);
    }

    private record Written(long id, Change change) {}

    public enum Change {
        INSERTED,
        UPDATED,
        UNCHANGED
    }

    /** What an import did to the person and their intents, and which stored intents the file no longer lists. */
    public record Summary(Change person, int inserted, int updated, int unchanged, List<String> intentsNotInFile) {

        public Summary {
            intentsNotInFile = List.copyOf(intentsNotInFile);
        }
    }
}
