package dev.jobradar.migration;

import static org.assertj.core.api.Assertions.assertThat;

import dev.jobradar.migration.MarketRows.Market;
import dev.jobradar.testing.DatabaseTest;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;

/**
 * Invariant 14: erasing a person removes every row of theirs in person and changes nothing in radar or
 * harvest. The person's rows sit on real market rows — postings, content, scores, runs, snapshots — so a
 * cascade that leaked out of person would have something to destroy.
 */
@DatabaseTest
@Transactional
class PersonErasureTest {

    /** Each person table, and how to find the person who owns a row of it. */
    private static final Map<String, String> OWNERS = Map.of(
            "person", "SELECT id FROM person.person",
            "intent", "SELECT person_id FROM person.intent",
            "intent_board", """
                    SELECT i.person_id FROM person.intent_board b JOIN person.intent i ON i.id = b.intent_id""",
            "delivery_channel", "SELECT person_id FROM person.delivery_channel",
            "subscription", "SELECT person_id FROM person.subscription",
            "notification", """
                    SELECT s.person_id FROM person.notification n
                    JOIN person.subscription s ON s.id = n.subscription_id""",
            "annotation", "SELECT person_id FROM person.annotation");

    @Autowired
    private JdbcClient jdbc;

    @Test
    void erasingAPersonRemovesTheirRowsAndLeavesTheMarketAndTheArchiveUntouched() {
        MarketRows market = new MarketRows(jdbc);
        PersonRows people = new PersonRows(jdbc);
        Market first = market.market();
        Market second = market.market();
        long profile = market.ruleSet("scoring_profile");
        market.score(first.content(), profile, market.ruleSet("dictionary"));

        long erased = people.person();
        everythingOf(people, erased, profile, first, second);
        long bystander = people.person();
        everythingOf(people, bystander, profile, first, second);

        Map<String, String> marketAndArchive = digestOfEveryTableIn("radar", "harvest");
        Map<String, Integer> erasedRows = rowsOwnedBy(erased);
        Map<String, Integer> bystanderRows = rowsOwnedBy(bystander);
        assertThat(erasedRows)
                .as("the erased person's rows, so erasure has something to do")
                .allSatisfy((table, n) -> assertThat(n).as(table).isPositive());

        jdbc.sql("DELETE FROM person.person WHERE id = :person")
                .param("person", erased)
                .update();

        assertThat(rowsOwnedBy(erased))
                .as("the erased person's rows")
                .allSatisfy((table, n) -> assertThat(n).as(table).isZero());
        assertThat(rowsOwnedBy(bystander)).as("another person's rows").isEqualTo(bystanderRows);
        assertThat(digestOfEveryTableIn("radar", "harvest")).isEqualTo(marketAndArchive);
    }

    @Test
    void coversEveryPersonTable() {
        String sql = "SELECT table_name FROM information_schema.tables WHERE table_schema = 'person'";

        // A new personal table must say how erasure finds its rows, or the test above would not look at it.
        assertThat(jdbc.sql(sql).query(String.class).list()).containsExactlyInAnyOrderElementsOf(OWNERS.keySet());
    }

    /** Gives the person a row in every person table, on top of real market rows. */
    private void everythingOf(PersonRows people, long person, long profile, Market first, Market second) {
        long bucharest = people.intent(person, profile, first.run());
        long remote = people.intent(person, profile, null);
        // Intents of one person reference each other; erasure removes both in one statement.
        people.yieldsTo(remote, bucharest);
        people.intentBoard(bucharest, first.board());
        people.intentBoard(remote, second.board());
        long email = people.channel(person);
        long digest = people.subscription(person, bucharest, email, first.run());
        people.subscription(person, remote, email, null);
        people.notification(digest, "vacancy-" + first.posting() + ":appeared");
        people.note(person, first.posting());
        people.override(person, first.posting(), "seniority", "senior");
        people.scoreTerm(person, second.posting(), 5);
    }

    private Map<String, Integer> rowsOwnedBy(long person) {
        Map<String, Integer> counts = new TreeMap<>();
        OWNERS.forEach((table, owners) -> counts.put(
                table,
                jdbc.sql("SELECT count(*) FROM (" + owners + ") AS owned (owner) WHERE owner = :person")
                        .param("person", person)
                        .query(Integer.class)
                        .single()));
        return counts;
    }

    /** One digest per table over every row, so any insert, update or delete in it changes the map. */
    private Map<String, String> digestOfEveryTableIn(String... schemas) {
        String sql = """
                SELECT table_schema || '.' || table_name AS name,
                       md5(query_to_xml(format('SELECT * FROM %I.%I AS t ORDER BY t::text',
                                               table_schema, table_name), true, false, '')::text) AS digest
                FROM information_schema.tables
                WHERE table_schema IN (:schemas) AND table_type = 'BASE TABLE'""";
        Map<String, String> digests = new TreeMap<>();
        jdbc.sql(sql)
                .param("schemas", List.of(schemas))
                .query((row, n) -> Map.entry(row.getString("name"), row.getString("digest")))
                .list()
                .forEach(table -> digests.put(table.getKey(), table.getValue()));
        return digests;
    }
}
