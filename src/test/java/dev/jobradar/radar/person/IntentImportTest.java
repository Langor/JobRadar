package dev.jobradar.radar.person;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.jobradar.radar.interpretation.EmploymentType;
import dev.jobradar.radar.interpretation.RoleFamily;
import dev.jobradar.radar.interpretation.RuleSetKind;
import dev.jobradar.radar.interpretation.RuleSetVersionId;
import dev.jobradar.radar.interpretation.RuleSets;
import dev.jobradar.radar.interpretation.WorkArrangement;
import dev.jobradar.radar.person.IntentFile.Criteria;
import dev.jobradar.radar.person.IntentFile.IntentEntry;
import dev.jobradar.radar.person.IntentFile.PersonEntry;
import dev.jobradar.testing.DatabaseTest;
import dev.jobradar.testing.RadarRows;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@DatabaseTest
@Transactional
class IntentImportTest {

    private static final PersonEntry OWNER = new PersonEntry("owner", "Owner");
    private static final Criteria BUCHAREST = new Criteria(
            List.of("RO"),
            List.of("bucharest"),
            List.of(WorkArrangement.HYBRID, WorkArrangement.ONSITE),
            null,
            List.of(EmploymentType.PERMANENT),
            List.of(RoleFamily.BACKEND),
            List.of("en"));

    @Autowired
    private IntentImport intentImport;

    @Autowired
    private RuleSets ruleSets;

    @Autowired
    private Intents intents;

    @Autowired
    private JdbcClient jdbc;

    private Map<String, RuleSetVersionId> profiles;

    @BeforeEach
    void profiles() {
        profiles = Map.of("onsite", profile("first"));
    }

    @Test
    void importsThePersonAndTheirIntents() {
        IntentImport.Summary summary = intentImport.importFile(file(intent("bucharest-onsite", 21)), profiles);

        assertThat(summary).isEqualTo(new IntentImport.Summary(IntentImport.Change.INSERTED, 1, 0, 0, List.of(), 0));
        String stored = """
                SELECT intent.criteria->>'cities' AS cities, intent.source_selection, intent.freshness_days,
                       intent.profile_version_id
                FROM person.intent intent JOIN person.person person ON person.id = intent.person_id
                WHERE person.key = 'owner' AND intent.name = 'bucharest-onsite'""";
        assertThat(jdbc.sql(stored).query().singleRow())
                .containsEntry("cities", "[\"bucharest\"]")
                .containsEntry("source_selection", "by_scope")
                .containsEntry("freshness_days", 21)
                .containsEntry("profile_version_id", profiles.get("onsite").value());
    }

    @Test
    void changesNoRowWhenTheSameFileIsImportedAgain() {
        IntentFile file = file(intent("bucharest-onsite", 21));
        intentImport.importFile(file, profiles);
        String before = rowVersions();

        IntentImport.Summary again = intentImport.importFile(file, profiles);

        assertThat(again).isEqualTo(new IntentImport.Summary(IntentImport.Change.UNCHANGED, 0, 0, 1, List.of(), 0));
        assertThat(rowVersions()).isEqualTo(before);
    }

    @Test
    void followsTheLatestVersionOfItsProfile() {
        intentImport.importFile(file(intent("bucharest-onsite", 21)), profiles);
        RuleSetVersionId changed = profile("second");

        IntentImport.Summary summary =
                intentImport.importFile(file(intent("bucharest-onsite", 21)), Map.of("onsite", changed));

        assertThat(summary.updated()).isEqualTo(1);
        assertThat(jdbc.sql("SELECT profile_version_id FROM person.intent WHERE name = 'bucharest-onsite'")
                        .query(Long.class)
                        .single())
                .isEqualTo(changed.value());
    }

    @Test
    void keepsAnIntentTheFileNoLongerListsAndSaysSo() {
        intentImport.importFile(file(intent("bucharest-onsite", 21), intent("remote-romania", 30)), profiles);

        IntentImport.Summary summary = intentImport.importFile(file(intent("bucharest-onsite", 21)), profiles);

        assertThat(summary.intentsNotInFile()).containsExactly("remote-romania");
    }

    @Test
    void importsTheIntentOneYieldsToWhereverTheFileDefinesIt() {
        // The intent yielded to comes later in the file.
        IntentFile file = file(remote("bucharest-onsite"), intent("bucharest-onsite", 21));

        IntentImport.Summary first = intentImport.importFile(file, profiles);
        String before = rowVersions();
        IntentImport.Summary again = intentImport.importFile(file, profiles);

        assertThat(first.inserted()).isEqualTo(2);
        assertThat(intents.all().stream()
                        .filter(intent -> intent.name().equals("remote-romania"))
                        .findFirst()
                        .orElseThrow()
                        .yieldsTo())
                .contains(new Intents.Yield("bucharest-onsite", List.of("bucharest")));
        assertThat(again.unchanged()).isEqualTo(2);
        assertThat(rowVersions()).isEqualTo(before);
    }

    @Test
    void importsTheScoreFromWhichAnUnknownRoleOrStackIsAMatch() {
        IntentEntry vouching = new IntentEntry(
                "bucharest-onsite", "onsite", 21, SourceSelection.BY_SCOPE, BUCHAREST, List.of(), null, 10);
        intentImport.importFile(file(intent("bucharest-onsite", 21)), profiles);
        assertThat(intents.all().getFirst().unknownMatchesFrom()).isEmpty();

        IntentImport.Summary summary = intentImport.importFile(file(vouching), profiles);
        String before = rowVersions();
        IntentImport.Summary again = intentImport.importFile(file(vouching), profiles);

        assertThat(summary.updated()).isEqualTo(1);
        assertThat(intents.all().getFirst().unknownMatchesFrom()).hasValue(10);
        assertThat(again.unchanged()).isEqualTo(1);
        assertThat(rowVersions()).isEqualTo(before);
    }

    @Test
    void endsAYieldingTheFileNoLongerStates() {
        intentImport.importFile(file(remote("bucharest-onsite"), intent("bucharest-onsite", 21)), profiles);

        IntentImport.Summary summary =
                intentImport.importFile(file(remote(null), intent("bucharest-onsite", 21)), profiles);

        assertThat(summary.updated()).isEqualTo(1);
        assertThat(intents.all())
                .allSatisfy(intent -> assertThat(intent.yieldsTo()).isEmpty());
    }

    @Test
    void refusesToYieldToAnIntentTheFileDoesNotDefine() {
        assertThatThrownBy(() -> file(remote("bucharest-onsite")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("which the file does not define");
    }

    @Test
    void refusesToYieldToAnIntentWithoutCities() {
        Criteria anywhere = new Criteria(List.of("RO"), null, null, null, null, null, null);

        assertThatThrownBy(() -> file(
                        remote("everywhere"),
                        new IntentEntry("everywhere", "onsite", 21, SourceSelection.BY_SCOPE, anywhere)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("which names no cities");
    }

    @Test
    void refusesTwoIntentsThatYieldToEachOther() {
        IntentEntry bucharest = new IntentEntry(
                "bucharest-onsite", "onsite", 21, SourceSelection.BY_SCOPE, BUCHAREST, List.of(), "other");
        IntentEntry other = new IntentEntry(
                "other", "onsite", 21, SourceSelection.BY_SCOPE, BUCHAREST, List.of(), "bucharest-onsite");

        assertThatThrownBy(() -> file(bucharest, other))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("yields back to it");
    }

    @Test
    void importsChannelsAndSubscriptionsAndMovesThemWithANewAddress() {
        IntentFile.SubscriptionEntry digest = new IntentFile.SubscriptionEntry(ChannelKind.TELEGRAM, 20, 7);
        IntentEntry intent = new IntentEntry("bucharest-onsite", "onsite", 21, null, BUCHAREST, List.of(digest));
        intentImport.importFile(withChannel("42", intent), profiles);
        long delivered = new RadarRows(jdbc).run().value();
        jdbc.sql("UPDATE person.subscription SET last_delivered_run_id = :run")
                .param("run", delivered)
                .update();

        IntentImport.Summary moved = intentImport.importFile(withChannel("77", intent), profiles);

        assertThat(moved.subscriptions()).isEqualTo(1);
        // A new address is a new channel; the subscription follows it with what it delivered (ADR-0015 addendum).
        String active = """
                SELECT c.address FROM person.subscription s
                JOIN person.delivery_channel c ON c.id = s.channel_id WHERE s.active""";
        assertThat(jdbc.sql(active).query(String.class).list()).containsExactly("77");
        assertThat(jdbc.sql("SELECT last_delivered_run_id FROM person.subscription")
                        .query(Long.class)
                        .single())
                .isEqualTo(delivered);
        assertThat(jdbc.sql("SELECT address FROM person.delivery_channel")
                        .query(String.class)
                        .list())
                .as("the old address, used by nothing, is gone")
                .containsExactly("77");
    }

    @Test
    void stopsASubscriptionTheFileNoLongerLists() {
        IntentFile.SubscriptionEntry digest = new IntentFile.SubscriptionEntry(ChannelKind.TELEGRAM, 20, 7);
        intentImport.importFile(
                withChannel("42", new IntentEntry("bucharest-onsite", "onsite", 21, null, BUCHAREST, List.of(digest))),
                profiles);

        intentImport.importFile(
                withChannel("42", new IntentEntry("bucharest-onsite", "onsite", 21, null, BUCHAREST)), profiles);

        assertThat(jdbc.sql("SELECT active FROM person.subscription")
                        .query(Boolean.class)
                        .single())
                .isFalse();
    }

    @Test
    void refusesASubscriptionToAChannelThePersonHasNot() {
        IntentEntry intent = new IntentEntry(
                "bucharest-onsite",
                "onsite",
                21,
                null,
                BUCHAREST,
                List.of(new IntentFile.SubscriptionEntry(ChannelKind.EMAIL, 20, 7)));

        assertThatThrownBy(() -> withChannel("42", intent))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("delivers to email");
    }

    @Test
    void refusesAnIntentThatRanksByAnUndefinedProfile() {
        IntentFile file = file(new IntentEntry("bucharest-onsite", "missing", 21, null, BUCHAREST));

        assertThat(IntentImport.problems(file, Set.of("onsite")))
                .singleElement()
                .asString()
                .contains("ranks by profile missing");
    }

    @Test
    void acceptsEverySourceSelectionTheEnumNames() {
        List<IntentEntry> intents = Arrays.stream(SourceSelection.values())
                .map(selection -> new IntentEntry(
                        "by-" + selection.name().toLowerCase(Locale.ROOT).replace('_', '-'),
                        "onsite",
                        21,
                        selection,
                        BUCHAREST))
                .toList();

        assertThat(intentImport
                        .importFile(new IntentFile(OWNER, intents), profiles)
                        .inserted())
                .isEqualTo(SourceSelection.values().length);
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void refusesToImportOutsideATransaction() {
        assertThatThrownBy(() -> intentImport.importFile(file(intent("bucharest-onsite", 21)), profiles))
                .isInstanceOf(IllegalTransactionStateException.class);
    }

    private static IntentFile file(IntentEntry... intents) {
        return new IntentFile(OWNER, List.of(intents));
    }

    private static IntentFile withChannel(String chat, IntentEntry... intents) {
        return new IntentFile(
                new PersonEntry("owner", "Owner", List.of(new IntentFile.ChannelEntry(ChannelKind.TELEGRAM, chat))),
                List.of(intents));
    }

    private static IntentEntry intent(String name, int freshnessDays) {
        return new IntentEntry(name, "onsite", freshnessDays, SourceSelection.BY_SCOPE, BUCHAREST);
    }

    private static IntentEntry remote(String yieldsTo) {
        Criteria remote = new Criteria(null, null, List.of(WorkArrangement.REMOTE), List.of("RO"), null, null, null);
        return new IntentEntry("remote-romania", "onsite", 30, SourceSelection.BY_SCOPE, remote, List.of(), yieldsTo);
    }

    private RuleSetVersionId profile(String content) {
        return ruleSets.register(RuleSetKind.SCORING_PROFILE, Map.of("test-profile", content))
                .version();
    }

    private String rowVersions() {
        String sql = """
                SELECT (SELECT string_agg(ctid::text, ',' ORDER BY id) FROM person.person) || ' / '
                       || (SELECT string_agg(ctid::text, ',' ORDER BY id) FROM person.intent)""";
        return jdbc.sql(sql).query(String.class).single();
    }
}
