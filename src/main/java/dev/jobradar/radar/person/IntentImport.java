package dev.jobradar.radar.person;

import dev.jobradar.radar.interpretation.CanonicalContent;
import dev.jobradar.radar.interpretation.RuleSetVersionId;
import dev.jobradar.radar.person.IntentFile.IntentEntry;
import java.sql.Types;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Imports the owner, their channels and their intents idempotently: the person by key, an intent by its name within
 * the person, a channel by its kind and address, a subscription by its intent and the kind of its channel. No intent
 * is deleted — one the file no longer lists stays and is reported — and neither watermark is touched: what the owner
 * last reviewed advances only on an explicit act, what was last delivered only on delivery (ADR-0016). A channel whose
 * address changed is a new channel, and its subscriptions move to it with their watermark; a subscription the file no
 * longer lists stops, and keeps what it sent.
 */
@Component
public class IntentImport {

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
    @Transactional(propagation = Propagation.MANDATORY)
    public Summary importFile(IntentFile file, Map<String, RuleSetVersionId> profiles) {
        List<String> problems = problems(file, profiles.keySet());
        if (!problems.isEmpty()) {
            throw new IllegalArgumentException("The intents cannot be imported: " + problems);
        }
        Written person = upsertPerson(file.person());
        int inserted = 0;
        int updated = 0;
        int unchanged = 0;
        Map<String, Change> changes = new LinkedHashMap<>();
        for (IntentEntry intent : file.intents()) {
            changes.put(intent.name(), upsertIntent(person.id(), intent, profiles.get(intent.profile())));
        }
        // The intent yielded to may come later in the file, so it is named once every intent exists.
        for (IntentEntry intent : file.intents()) {
            if (importYielding(person.id(), intent)) {
                changes.computeIfPresent(
                        intent.name(), (name, change) -> change == Change.UNCHANGED ? Change.UPDATED : change);
            }
        }
        for (Change change : changes.values()) {
            switch (change) {
                case INSERTED -> inserted++;
                case UPDATED -> updated++;
                case UNCHANGED -> unchanged++;
            }
        }
        Map<ChannelKind, Long> channels =
                importChannels(person.id(), file.person().channels());
        int subscriptions = 0;
        for (IntentEntry intent : file.intents()) {
            subscriptions += importSubscriptions(person.id(), intent, channels);
        }
        removeUnusedChannels(person.id(), channels);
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
                        .list(),
                subscriptions);
    }

    /**
     * Marks a channel as reached: delivery succeeded on it once. The writer of person.delivery_channel is this
     * package, so delivery asks it (ADR-0023).
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void reached(long channel) {
        String sql = """
                UPDATE person.delivery_channel SET verified_at = :at
                WHERE id = :channel AND verified_at IS NULL""";
        jdbc.sql(sql)
                .param("at", OffsetDateTime.now(clock))
                .param("channel", channel)
                .update();
    }

    private Map<ChannelKind, Long> importChannels(long person, List<IntentFile.ChannelEntry> entries) {
        Map<ChannelKind, Long> ids = new EnumMap<>(ChannelKind.class);
        for (IntentFile.ChannelEntry channel : entries) {
            String insert = """
                    INSERT INTO person.delivery_channel (person_id, kind, address)
                    VALUES (:person, :kind, :address)
                    ON CONFLICT (person_id, kind, address) DO NOTHING""";
            String kind = channel.kind().name().toLowerCase(Locale.ROOT);
            jdbc.sql(insert)
                    .param("person", person)
                    .param("kind", kind)
                    .param("address", channel.address())
                    .update();
            String find = """
                    SELECT id FROM person.delivery_channel
                    WHERE person_id = :person AND kind = :kind AND address = :address""";
            ids.put(
                    channel.kind(),
                    jdbc.sql(find)
                            .param("person", person)
                            .param("kind", kind)
                            .param("address", channel.address())
                            .query(Long.class)
                            .single());
        }
        return ids;
    }

    // One subscription per intent and kind of channel: an existing one follows its kind to the channel's current
    // address, keeping the run it last delivered; the ones the file no longer lists stop.
    private int importSubscriptions(long person, IntentEntry intent, Map<ChannelKind, Long> channels) {
        long intentId = jdbc.sql("SELECT id FROM person.intent WHERE person_id = :person AND name = :name")
                .param("person", person)
                .param("name", intent.name())
                .query(Long.class)
                .single();
        List<String> kinds = new ArrayList<>();
        for (IntentFile.SubscriptionEntry subscription : intent.subscriptions()) {
            String kind = subscription.channel().name().toLowerCase(Locale.ROOT);
            kinds.add(kind);
            String update = """
                    UPDATE person.subscription s
                    SET channel_id = :channel, min_score = :minScore, max_age_days = :maxAgeDays, active = true
                    FROM person.delivery_channel c
                    WHERE c.id = s.channel_id AND s.intent_id = :intent AND c.kind = :kind""";
            int moved = jdbc.sql(update)
                    .param("channel", channels.get(subscription.channel()))
                    .param("minScore", subscription.minScore())
                    .param("maxAgeDays", subscription.maxAgeDays())
                    .param("intent", intentId)
                    .param("kind", kind)
                    .update();
            if (moved == 0) {
                String insert = """
                        INSERT INTO person.subscription (person_id, intent_id, channel_id, min_score, max_age_days,
                                                         mode, schedule)
                        VALUES (:person, :intent, :channel, :minScore, :maxAgeDays, 'digest', 'after_run')""";
                jdbc.sql(insert)
                        .param("person", person)
                        .param("intent", intentId)
                        .param("channel", channels.get(subscription.channel()))
                        .param("minScore", subscription.minScore())
                        .param("maxAgeDays", subscription.maxAgeDays())
                        .update();
            }
        }
        String stop = """
                UPDATE person.subscription s SET active = false
                FROM person.delivery_channel c
                WHERE c.id = s.channel_id AND s.intent_id = :intent AND s.active AND NOT (c.kind = ANY(:kinds))""";
        jdbc.sql(stop)
                .param("intent", intentId)
                .param("kinds", kinds.toArray(String[]::new))
                .update();
        return intent.subscriptions().size();
    }

    // A replaced address is a channel nothing uses any more, and goes; one a stopped subscription still names stays.
    private void removeUnusedChannels(long person, Map<ChannelKind, Long> kept) {
        String sql = """
                DELETE FROM person.delivery_channel c
                WHERE c.person_id = :person AND NOT (c.id = ANY(:kept))
                  AND NOT EXISTS (SELECT 1 FROM person.subscription s WHERE s.channel_id = c.id)""";
        jdbc.sql(sql)
                .param("person", person)
                .param("kept", kept.values().toArray(Long[]::new))
                .update();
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
                                                       source_selection, unknown_matches_from, created_at)
                VALUES (:person, :name, CAST(:criteria AS jsonb), :profile, :freshnessDays, :sourceSelection,
                        :unknownMatchesFrom, :createdAt)
                ON CONFLICT (person_id, name) DO UPDATE
                SET criteria = excluded.criteria, profile_version_id = excluded.profile_version_id,
                    freshness_days = excluded.freshness_days, source_selection = excluded.source_selection,
                    unknown_matches_from = excluded.unknown_matches_from
                WHERE (existing.criteria, existing.profile_version_id, existing.freshness_days,
                       existing.source_selection, existing.unknown_matches_from)
                      IS DISTINCT FROM
                      (excluded.criteria, excluded.profile_version_id, excluded.freshness_days,
                       excluded.source_selection, excluded.unknown_matches_from)
                RETURNING xmax = 0 AS inserted""";
        return jdbc.sql(upsert)
                .param("person", person)
                .param("name", intent.name())
                .param("criteria", CanonicalContent.of(intent.criteria()).json())
                .param("profile", profile.value())
                .param("freshnessDays", intent.freshnessDays())
                .param("sourceSelection", intent.sourceSelection().name().toLowerCase(Locale.ROOT))
                .param("unknownMatchesFrom", intent.unknownMatchesFrom(), Types.INTEGER)
                .param("createdAt", OffsetDateTime.now(clock))
                .query((row, n) -> row.getBoolean("inserted") ? Change.INSERTED : Change.UPDATED)
                .optional()
                .orElse(Change.UNCHANGED);
    }

    // Whether the intent now yields to another than it did.
    private boolean importYielding(long person, IntentEntry intent) {
        String sql = """
                UPDATE person.intent i
                SET yields_to_intent_id = (SELECT y.id FROM person.intent y
                                           WHERE y.person_id = :person AND y.name = :yieldsTo)
                WHERE i.person_id = :person AND i.name = :name
                  AND i.yields_to_intent_id IS DISTINCT FROM (SELECT y.id FROM person.intent y
                                                             WHERE y.person_id = :person AND y.name = :yieldsTo)""";
        return jdbc.sql(sql)
                        .param("person", person)
                        .param("name", intent.name())
                        .param("yieldsTo", intent.yieldsTo())
                        .update()
                > 0;
    }

    private record Written(long id, Change change) {}

    public enum Change {
        INSERTED,
        UPDATED,
        UNCHANGED
    }

    /**
     * What an import did to the person and their intents, which stored intents the file no longer lists, and how many
     * subscriptions it holds.
     */
    public record Summary(
            Change person, int inserted, int updated, int unchanged, List<String> intentsNotInFile, int subscriptions) {

        public Summary {
            intentsNotInFile = List.copyOf(intentsNotInFile);
        }
    }
}
