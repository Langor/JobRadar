package dev.jobradar.migration;

import static dev.jobradar.migration.Constraints.CLOSED_VOCABULARIES;
import static dev.jobradar.migration.Constraints.assertViolates;
import static dev.jobradar.migration.MarketRows.NOON;
import static org.assertj.core.api.Assertions.assertThat;

import dev.jobradar.migration.MarketRows.Market;
import dev.jobradar.testing.DatabaseTest;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;

/**
 * Each constraint of the person schema that holds an invariant, tested by a row it accepts and a row it
 * refuses. A refused statement aborts the transaction, so it always comes last in a test.
 */
@DatabaseTest
@Transactional
class PersonSchemaTest {

    @Autowired
    private JdbcClient jdbc;

    private MarketRows market;
    private PersonRows people;

    @BeforeEach
    void rows() {
        market = new MarketRows(jdbc);
        people = new PersonRows(jdbc);
    }

    @Test
    void refusesASecondPersonWithTheSameKey() {
        insertPerson("owner");

        assertViolates("person_key_key", () -> insertPerson("owner"));
    }

    @Test
    void refusesAKeyThatIsNotLowerKebabCase() {
        insertPerson("second-owner");

        // An address is a way to deliver, not an identity (ADR-0015 addendum); the key is the owner's own word.
        assertViolates("person_key_is_lower_kebab", () -> insertPerson("owner@example.org"));
    }

    @Test
    void refusesAnIntentWhoseProfileIsAnotherKindOfRuleSet() {
        long person = people.person();
        people.intent(person, market.ruleSet("scoring_profile"), null);

        assertViolates(
                "intent_profile_version_id_profile_kind_fkey",
                () -> people.intent(person, market.ruleSet("market_gate"), null));
    }

    @Test
    void refusesAnIntentThatYieldsToAnotherPersonsIntent() {
        long owner = people.person();
        long profile = market.ruleSet("scoring_profile");
        long bucharest = people.intent(owner, profile, null);
        long remote = people.intent(owner, profile, null);
        people.yieldsTo(remote, bucharest);
        long someoneElses = people.intent(people.person(), profile, null);

        assertViolates("intent_yields_to_its_owners_intent", () -> people.yieldsTo(remote, someoneElses));
    }

    @Test
    void refusesAnIntentThatYieldsToItself() {
        long intent = people.intent(people.person(), market.ruleSet("scoring_profile"), null);

        assertViolates("intent_yields_to_another_intent", () -> people.yieldsTo(intent, intent));
    }

    @Test
    void endsTheYieldingWhenTheIntentYieldedToIsRemoved() {
        long owner = people.person();
        long profile = market.ruleSet("scoring_profile");
        long bucharest = people.intent(owner, profile, null);
        long remote = people.intent(owner, profile, null);
        people.yieldsTo(remote, bucharest);

        jdbc.sql("DELETE FROM person.intent WHERE id = :intent")
                .param("intent", bucharest)
                .update();

        assertThat(jdbc.sql("SELECT yields_to_intent_id FROM person.intent WHERE id = :intent")
                        .param("intent", remote)
                        .query(Long.class)
                        .optional())
                .isEmpty();
        assertThat(jdbc.sql("SELECT person_id FROM person.intent WHERE id = :intent")
                        .param("intent", remote)
                        .query(Long.class)
                        .single())
                .isEqualTo(owner);
    }

    @Test
    void refusesToDeliverOnePersonsIntentToAnotherPersonsChannel() {
        long owner = people.person();
        long intent = people.intent(owner, market.ruleSet("scoring_profile"), null);
        people.subscription(owner, intent, people.channel(owner), null);
        long someoneElsesChannel = people.channel(people.person());

        assertViolates(
                "subscription_delivers_to_its_owners_channel",
                () -> people.subscription(owner, intent, someoneElsesChannel, null));
    }

    @Test
    void refusesADigestWithoutASchedule() {
        long person = people.person();
        long intent = people.intent(person, market.ruleSet("scoring_profile"), null);
        long channel = people.channel(person);
        String sql = """
                INSERT INTO person.subscription (person_id, intent_id, channel_id, min_score, max_age_days, mode,
                                                 schedule)
                VALUES (:person, :intent, :channel, 40, 7, :mode, NULL)""";
        Map<String, Object> ids = Map.of("person", person, "intent", intent, "channel", channel);
        jdbc.sql(sql).params(ids).param("mode", "immediate").update();

        assertViolates(
                "subscription_digest_has_a_schedule",
                () -> jdbc.sql(sql).params(ids).param("mode", "digest").update());
    }

    @Test
    void refusesToRemoveAChannelThatSubscriptionsStillUse() {
        long person = people.person();
        long channel = people.channel(person);
        people.subscription(person, people.intent(person, market.ruleSet("scoring_profile"), null), channel, null);

        // A subscription without a channel is meaningless, and dropping it silently would lose it.
        assertViolates(
                "subscription_delivers_to_its_owners_channel",
                () -> jdbc.sql("DELETE FROM person.delivery_channel WHERE id = :channel")
                        .param("channel", channel)
                        .update());
    }

    @Test
    void refusesASecondSubscriptionOfOneIntentToOneChannel() {
        long person = people.person();
        long intent = people.intent(person, market.ruleSet("scoring_profile"), null);
        long channel = people.channel(person);
        people.subscription(person, intent, channel, null);
        people.subscription(person, intent, people.channel(person), null);

        // The import finds a subscription again by its intent and channel.
        assertViolates(
                "subscription_is_one_per_intent_and_channel", () -> people.subscription(person, intent, channel, null));
    }

    @Test
    void refusesTheSameEventTwiceForOneSubscription() {
        long person = people.person();
        long intent = people.intent(person, market.ruleSet("scoring_profile"), null);
        long email = people.subscription(person, intent, people.channel(person), null);
        long telegram = people.subscription(person, intent, people.channel(person), null);
        // One event reaches every channel of an intent (ADR-0016).
        people.notification(email, "vacancy-1:appeared");
        people.notification(telegram, "vacancy-1:appeared");

        assertViolates(
                "notification_subscription_id_dedup_key_key", () -> people.notification(email, "vacancy-1:appeared"));
    }

    @Test
    void refusesASentNotificationWithoutTheTimeItWasSent() {
        long notification = aNotification();
        updateNotification(notification, "state = 'sent', attempts = 1, sent_at = :at");

        assertViolates("notification_sent_has_a_time", () -> updateNotification(notification, "sent_at = NULL"));
    }

    @Test
    void refusesAFailedNotificationThatWasNeverAttempted() {
        long notification = aNotification();

        assertViolates("notification_failed_was_attempted", () -> updateNotification(notification, "state = 'failed'"));
    }

    @Test
    void claimsPendingNotificationsThroughThePartialIndex() {
        aNotification();
        String claim = """
                EXPLAIN SELECT id FROM person.notification
                WHERE state = 'pending' AND not_before <= '2026-09-13T12:00:00Z'
                ORDER BY not_before
                LIMIT 10
                FOR UPDATE SKIP LOCKED""";

        // The table is tiny, so the planner would scan it; forbidding that shows the index fits the query.
        jdbc.sql("SET LOCAL enable_seqscan = off").update();
        assertThat(String.join("\n", jdbc.sql(claim).query(String.class).list()))
                .contains("notification_pending_idx");
    }

    @Test
    void acceptsEveryOverrideTheMarketWouldAccept() {
        long person = people.person();
        Market posting = market.market();

        for (Map.Entry<String, List<String>> vocabulary : CLOSED_VOCABULARIES.entrySet()) {
            for (String value : vocabulary.getValue()) {
                people.override(person, posting.posting(), vocabulary.getKey(), value);
            }
        }
        assertThat(jdbc.sql("SELECT count(*) FROM person.annotation WHERE person_id = :person")
                        .param("person", person)
                        .query(Integer.class)
                        .single())
                .isEqualTo(CLOSED_VOCABULARIES.values().stream()
                        .mapToInt(List::size)
                        .sum());
    }

    @Test
    void refusesAnOverrideOutsideAClosedVocabulary() {
        long person = people.person();
        long posting = market.market().posting();

        assertViolates(
                "annotation_value_is_in_its_vocabulary",
                () -> people.override(person, posting, "employment_type", "contract"));
    }

    @Test
    void refusesAnOverrideThatNamesNoAttribute() {
        long person = people.person();
        long posting = market.market().posting();

        assertViolates("annotation_override_names_an_attribute", () -> insertAnnotation(person, posting, """
                'attribute_override', NULL, 'senior', NULL, NULL"""));
    }

    @Test
    void refusesAManualScoreTermWithoutPoints() {
        long person = people.person();
        long posting = market.market().posting();
        people.scoreTerm(person, posting, 5);

        assertViolates("annotation_score_term_has_points", () -> insertAnnotation(person, posting, """
                'score_term', NULL, NULL, NULL, 'the team is the one I want'"""));
    }

    @Test
    void refusesAManualScoreTermWithoutAReason() {
        long person = people.person();
        long posting = market.market().posting();

        // ADR-0010: a manual term carries its author, its date and its reason.
        assertViolates("annotation_score_term_has_a_reason", () -> insertAnnotation(person, posting, """
                'score_term', NULL, NULL, 5, NULL"""));
    }

    @Test
    void refusesAnEmptyNote() {
        long person = people.person();
        long posting = market.market().posting();
        people.note(person, posting);

        assertViolates("annotation_has_a_value_unless_a_score_term", () -> insertAnnotation(person, posting, """
                'note', NULL, NULL, NULL, 'no text'"""));
    }

    private void insertPerson(String key) {
        jdbc.sql("INSERT INTO person.person (key, display_name, created_at) VALUES (:key, 'Owner', :createdAt)")
                .param("key", key)
                .param("createdAt", NOON)
                .update();
    }

    private long aNotification() {
        long person = people.person();
        long intent = people.intent(person, market.ruleSet("scoring_profile"), null);
        return people.notification(people.subscription(person, intent, people.channel(person), null), "event");
    }

    private void updateNotification(long notification, String assignments) {
        String sql = "UPDATE person.notification SET " + assignments + " WHERE id = :notification";
        var statement = jdbc.sql(sql).param("notification", notification);
        if (sql.contains(":at")) {
            statement = statement.param("at", NOON);
        }
        statement.update();
    }

    /** Inserts kind, attribute, value, points and reason exactly as given, as SQL literals. */
    private void insertAnnotation(long person, long posting, String kindAttributeValuePointsReason) {
        String sql = """
                INSERT INTO person.annotation (person_id, posting_id, kind, attribute, value, points, reason,
                                               created_at)
                VALUES (:person, :posting, %s, :createdAt)""".formatted(kindAttributeValuePointsReason.strip());
        jdbc.sql(sql)
                .param("person", person)
                .param("posting", posting)
                .param("createdAt", NOON)
                .update();
    }
}
