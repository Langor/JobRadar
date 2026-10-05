package dev.jobradar.migration;

import static dev.jobradar.migration.MarketRows.NOON;

import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Inserts the smallest valid row of each person table. Every method returns the new row's id. */
class PersonRows {

    private final JdbcClient jdbc;
    private final AtomicInteger sequence = new AtomicInteger();

    PersonRows(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    long person() {
        String sql = """
                INSERT INTO person.person (key, display_name, created_at)
                VALUES (:key, 'Owner', :createdAt)
                RETURNING id""";
        return jdbc.sql(sql)
                .param("key", "owner-" + sequence.incrementAndGet())
                .param("createdAt", NOON)
                .query(Long.class)
                .single();
    }

    long intent(long person, long profile, Long lastReviewedRun) {
        String sql = """
                INSERT INTO person.intent (person_id, name, criteria, profile_version_id, freshness_days,
                                           source_selection, last_reviewed_run_id, created_at)
                VALUES (:person, :name, '{"region":"RO"}', :profile, 21, 'by_scope', :run, :createdAt)
                RETURNING id""";
        return jdbc.sql(sql)
                .param("person", person)
                .param("name", "intent-" + sequence.incrementAndGet())
                .param("profile", profile)
                .param("run", lastReviewedRun)
                .param("createdAt", NOON)
                .query(Long.class)
                .single();
    }

    void yieldsTo(long intent, long to) {
        jdbc.sql("UPDATE person.intent SET yields_to_intent_id = :to WHERE id = :intent")
                .param("to", to)
                .param("intent", intent)
                .update();
    }

    void intentBoard(long intent, long board) {
        String sql = """
                INSERT INTO person.intent_board (intent_id, board_id, mode)
                VALUES (:intent, :board, 'included')""";
        jdbc.sql(sql).param("intent", intent).param("board", board).update();
    }

    long channel(long person) {
        String sql = """
                INSERT INTO person.delivery_channel (person_id, kind, address)
                VALUES (:person, 'email', :address)
                RETURNING id""";
        return jdbc.sql(sql)
                .param("person", person)
                .param("address", "inbox" + sequence.incrementAndGet() + "@example.org")
                .query(Long.class)
                .single();
    }

    long subscription(long person, long intent, long channel, Long lastDeliveredRun) {
        String sql = """
                INSERT INTO person.subscription (person_id, intent_id, channel_id, min_score, max_age_days, mode,
                                                 schedule, last_delivered_run_id)
                VALUES (:person, :intent, :channel, 30, 14, 'digest', '0 0 8 * * FRI', :run)
                RETURNING id""";
        return jdbc.sql(sql)
                .param("person", person)
                .param("intent", intent)
                .param("channel", channel)
                .param("run", lastDeliveredRun)
                .query(Long.class)
                .single();
    }

    long notification(long subscription, String dedupKey) {
        String sql = """
                INSERT INTO person.notification (subscription_id, dedup_key, payload, created_at, not_before)
                VALUES (:subscription, :key, '{}', :createdAt, :createdAt)
                RETURNING id""";
        return jdbc.sql(sql)
                .param("subscription", subscription)
                .param("key", dedupKey)
                .param("createdAt", NOON)
                .query(Long.class)
                .single();
    }

    long note(long person, long posting) {
        String sql = """
                INSERT INTO person.annotation (person_id, posting_id, kind, value, created_at)
                VALUES (:person, :posting, 'note', 'worth a look despite the score', :createdAt)
                RETURNING id""";
        return jdbc.sql(sql)
                .param("person", person)
                .param("posting", posting)
                .param("createdAt", NOON)
                .query(Long.class)
                .single();
    }

    long override(long person, long posting, String attribute, String value) {
        String sql = """
                INSERT INTO person.annotation (person_id, posting_id, kind, attribute, value, created_at)
                VALUES (:person, :posting, 'attribute_override', :attribute, :value, :createdAt)
                RETURNING id""";
        return jdbc.sql(sql)
                .param("person", person)
                .param("posting", posting)
                .param("attribute", attribute)
                .param("value", value)
                .param("createdAt", NOON)
                .query(Long.class)
                .single();
    }

    long scoreTerm(long person, long posting, int points) {
        String sql = """
                INSERT INTO person.annotation (person_id, posting_id, kind, points, reason, created_at)
                VALUES (:person, :posting, 'score_term', :points, 'the team is the one I want', :createdAt)
                RETURNING id""";
        return jdbc.sql(sql)
                .param("person", person)
                .param("posting", posting)
                .param("points", points)
                .param("createdAt", NOON)
                .query(Long.class)
                .single();
    }
}
