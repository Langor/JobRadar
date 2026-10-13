package dev.jobradar.migration;

import static dev.jobradar.migration.Constraints.CLOSED_VOCABULARIES;
import static dev.jobradar.migration.Constraints.assertViolates;
import static dev.jobradar.migration.MarketRows.NOON;
import static org.assertj.core.api.Assertions.assertThat;

import dev.jobradar.migration.MarketRows.Market;
import dev.jobradar.radar.presence.PageVerdict;
import dev.jobradar.testing.DatabaseTest;
import java.time.LocalDate;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;

/**
 * Each constraint of the radar schema that holds an invariant, tested by a row it accepts and a row it
 * refuses. A refused statement aborts the transaction, so it always comes last in a test.
 */
@DatabaseTest
@Transactional
class RadarSchemaTest {

    @Autowired
    private JdbcClient jdbc;

    private MarketRows rows;

    @BeforeEach
    void rows() {
        rows = new MarketRows(jdbc);
    }

    @Test
    void acceptsEveryVerdictACheckCanReachAndNoOther() {
        Market market = rows.market();
        for (PageVerdict verdict : PageVerdict.values()) {
            insertCheck(market.posting(), rows.fetchAttempt(market.run(), rows.source()), verdict.name());
        }

        assertViolates(
                "posting_check_verdict_check",
                () -> insertCheck(market.posting(), rows.fetchAttempt(market.run(), rows.source()), "closed"));
    }

    @Test
    void refusesABlankStatedIdentifier() {
        Market market = rows.market();

        assertViolates(
                "posting_stated_identifier_not_blank",
                () -> updatePosting(market.posting(), "stated_identifier = ''", Map.of()));
    }

    @Test
    void refusesARuleSetHashThatIsNotASha256() {
        rows.ruleSet("dictionary");

        String sql = """
                INSERT INTO radar.rule_set_version (kind, content_hash, content, registered_at)
                VALUES ('dictionary', 'v7', '{}', :registeredAt)""";
        assertViolates(
                "rule_set_version_hash_is_sha256",
                () -> jdbc.sql(sql).param("registeredAt", NOON).update());
    }

    @Test
    void refusesARuleSetOfTheWrongKind() {
        Market market = rows.market();
        long dictionary = rows.ruleSet("dictionary");
        rows.score(market.content(), rows.ruleSet("scoring_profile"), dictionary);

        // The dictionary where the profile belongs: a plain foreign key would accept it.
        assertViolates(
                "score_profile_version_id_profile_kind_fkey",
                () -> rows.score(market.content(), dictionary, dictionary));
    }

    @Test
    void namesTheExpectedKindInEveryReferenceToARuleSet() {
        String sql = """
                SELECT conrelid::regclass::text || ' ' || conname
                FROM pg_constraint
                WHERE contype = 'f' AND confrelid = 'radar.rule_set_version'::regclass
                  AND cardinality(conkey) <> 2""";

        assertThat(jdbc.sql(sql).query(String.class).list())
                .as("references to radar.rule_set_version without the kind column")
                .isEmpty();
        String all = """
                SELECT count(*) FROM pg_constraint
                WHERE contype = 'f' AND confrelid = 'radar.rule_set_version'::regclass""";
        assertThat(jdbc.sql(all).query(Integer.class).single())
                .as("references to radar.rule_set_version, so the check above is not vacuous")
                .isEqualTo(9);
    }

    @Test
    void refusesAFeedBoardWithoutItsSlug() {
        long company = rows.company();
        insertBoard(company, rows.source(), "ats_feed", "'feedvendor'", "'amdaris'", "confirmed", "NULL");

        assertViolates(
                "board_feed_names_its_provider",
                () -> insertBoard(company, rows.source(), "ats_feed", "'feedvendor'", "NULL", "confirmed", "NULL"));
    }

    @Test
    void refusesExcludedPathsOnABoardThatIsNoSitemap() {
        long company = rows.company();
        long sitemap = rows.source();
        insertBoard(company, sitemap, "sitemap", "NULL", "NULL", "confirmed", "NULL");
        String exclude = "UPDATE radar.board SET excluded_paths = ARRAY['/jobs/'] WHERE harvest_source_id = :source";
        jdbc.sql(exclude).param("source", sitemap).update();
        long feed = rows.source();
        insertBoard(company, feed, "ats_feed", "'feedvendor'", "'amdaris'", "confirmed", "NULL");

        assertViolates(
                "board_excludes_paths_of_a_sitemap_only",
                () -> jdbc.sql(exclude).param("source", feed).update());
    }

    @Test
    void acceptsABoardOfManyEmployersWithoutACompany() {
        assertThat(insertBoard(null, rows.source(), "sitemap", "NULL", "NULL", "confirmed", "NULL"))
                .as("a job board, whose employer is an attribute of each vacancy (ADR-0024)")
                .isEqualTo(1);
    }

    @Test
    void refusesADiscoveryProposalWithoutEvidence() {
        long company = rows.company();
        insertBoard(company, rows.source(), "schema_org", "NULL", "NULL", "proposal", "'{\"probe\":200}'");

        assertViolates(
                "board_discovery_keeps_its_evidence",
                () -> insertBoard(company, rows.source(), "schema_org", "NULL", "NULL", "auto_confirmed", "NULL"));
    }

    @Test
    void refusesAnEmptyScopeRestriction() {
        long board = rows.board(rows.company(), rows.source());
        insertScope(board, null, "NULL");
        insertScope(board, rows.run(), "ARRAY['remote']");

        assertViolates(
                "board_scope_restrictions_are_not_empty", () -> insertScope(board, rows.run(), "ARRAY[]::text[]"));
    }

    @Test
    void refusesTwoScopesForABoardFromTheSameRun() {
        long board = rows.board(rows.company(), rows.source());
        insertScope(board, null, "NULL");

        // Null means from the beginning, and there is only one beginning.
        assertViolates("board_scope_changes_once_per_run", () -> insertScope(board, null, "ARRAY['onsite']"));
    }

    @Test
    void refusesASimilarityKeyWithoutTheRulesThatProducedIt() {
        Market market = rows.market();
        long rules = rows.ruleSet("normalisation");
        updatePosting(
                market.posting(),
                "similarity_key = 'example|senior java developer|bucharest', normalisation_version_id = :rules",
                Map.of("rules", rules));

        assertViolates(
                "posting_similarity_key_has_its_rules",
                () -> updatePosting(market.posting(), "normalisation_version_id = NULL", Map.of()));
    }

    @Test
    void refusesAGonePostingWithoutADate() {
        Market market = rows.market();
        updatePosting(market.posting(), "presence_state = 'gone', gone_at = :at", Map.of("at", NOON.plusDays(3)));
        updatePosting(market.posting(), "presence_state = 'active', gone_at = NULL", Map.of());

        assertViolates(
                "posting_gone_has_a_date",
                () -> updatePosting(market.posting(), "presence_state = 'gone', gone_at = NULL", Map.of()));
    }

    @Test
    void refusesAnActivePostingWithADate() {
        Market market = rows.market();

        assertViolates(
                "posting_gone_has_a_date",
                () -> updatePosting(market.posting(), "gone_at = :at", Map.of("at", NOON.plusDays(3))));
    }

    @Test
    void refusesAPostingGoneBeforeItWasLastConfirmed() {
        Market market = rows.market();

        assertViolates(
                "posting_gone_after_last_confirmed",
                () -> updatePosting(
                        market.posting(), "presence_state = 'gone', gone_at = :at", Map.of("at", NOON.minusDays(1))));
    }

    @Test
    void refusesALinkFromAPostingToItself() {
        Market market = rows.market();
        long other = rows.posting(market.board(), market.run());
        insertLink(market.posting(), other);

        assertViolates("posting_link_joins_two_postings", () -> insertLink(market.posting(), market.posting()));
    }

    @Test
    void refusesADisappearanceThatNamesAContentVersion() {
        Market market = rows.market();
        long attempt = rows.fetchAttempt(market.run(), rows.source());
        insertEvent(market.posting(), attempt, "appeared", market.content());
        insertEvent(market.posting(), attempt, "disappeared", null);

        // What disappears is the posting, not one of its versions.
        assertViolates(
                "presence_event_content_fits_its_kind",
                () -> insertEvent(market.posting(), attempt, "reappeared", market.content()));
    }

    @Test
    void refusesAChangeWithoutItsContentVersion() {
        Market market = rows.market();

        assertViolates(
                "presence_event_content_fits_its_kind",
                () -> insertEvent(market.posting(), rows.fetchAttempt(market.run(), rows.source()), "changed", null));
    }

    @Test
    void refusesAnEventOnAnotherPostingsContent() {
        Market market = rows.market();
        long other = rows.posting(market.board(), market.run());

        assertViolates(
                "presence_event_content_is_its_postings",
                () -> insertEvent(other, rows.fetchAttempt(market.run(), rows.source()), "changed", market.content()));
    }

    @Test
    void refusesContentThatWasNotParsedFromASnapshot() {
        Market market = rows.market();

        // Invariant 2: an adapter parses from a stored snapshot, never from the live response.
        String sql = """
                INSERT INTO radar.posting_content (posting_id, fingerprint, observed_at, title, parsed_item)
                VALUES (:posting, 'live', :observedAt, 'Senior Java Developer', '{}')""";
        assertViolates(
                "snapshot_id",
                () -> jdbc.sql(sql)
                        .param("posting", market.posting())
                        .param("observedAt", NOON)
                        .update());
    }

    @Test
    void refusesAPublicationDateWithoutItsProvenance() {
        Market market = rows.market();
        updateContent(market.content(), "published_at = :at, published_at_provenance = 'estimated'");

        assertViolates(
                "posting_content_date_has_a_provenance",
                () -> updateContent(market.content(), "published_at_provenance = NULL"));
    }

    @Test
    void acceptsEveryValueOfTheClosedVocabulariesIncludingUnknown() {
        Market market = rows.market();
        long rules = rows.ruleSet("attribute_precedence");

        for (Map.Entry<String, List<String>> vocabulary : CLOSED_VOCABULARIES.entrySet()) {
            for (String value : vocabulary.getValue()) {
                assertThat(insertAttribute(
                                market.content(), vocabulary.getKey(), value, "text_inference", rules, false))
                        .as(vocabulary.getKey() + " " + value)
                        .isEqualTo(1);
            }
        }
        assertThat(insertAttribute(market.content(), "remote_scope", "RO", "text_inference", rules, false))
                .as("an open vocabulary")
                .isEqualTo(1);
    }

    @Test
    void refusesAValueOutsideAClosedVocabulary() {
        Market market = rows.market();
        long rules = rows.ruleSet("attribute_precedence");

        assertViolates(
                "attribute_value_is_in_its_vocabulary",
                () -> insertAttribute(market.content(), "seniority", "medior", "text_inference", rules, false));
    }

    @Test
    void refusesAManualAttributeInTheMarket() {
        Market market = rows.market();
        long rules = rows.ruleSet("attribute_precedence");

        // Overrides are authored, so they live in person.annotation (ADR-0018 addendum).
        assertViolates(
                "attribute_provenance_check",
                () -> insertAttribute(market.content(), "seniority", "senior", "manual", rules, true));
    }

    @Test
    void refusesASecondEffectiveValueUnderOneRuleVersion() {
        Market market = rows.market();
        long first = rows.ruleSet("attribute_precedence");
        long second = rows.ruleSet("attribute_precedence");
        insertAttribute(market.content(), "seniority", "senior", "provider_field", first, true);
        insertAttribute(market.content(), "seniority", "unknown", "text_inference", first, false);
        // Results of an earlier version are kept, each version with its own effective value (ADR-0008).
        insertAttribute(market.content(), "seniority", "senior", "provider_field", second, true);

        assertViolates(
                "attribute_has_one_effective_value",
                () -> insertAttribute(market.content(), "seniority", "unknown", "markup", first, true));
    }

    @Test
    void keepsEveryValueOfAMultiValuedAttribute() {
        Market market = rows.market();
        long rules = rows.ruleSet("attribute_precedence");

        // A posting in two cities, open to two regions and asking for two languages: every value holds at once.
        assertThat(insertAttribute(market.content(), "city", "bucharest", "provider_field", rules, true)
                        + insertAttribute(market.content(), "city", "cluj-napoca", "provider_field", rules, true)
                        + insertAttribute(market.content(), "remote_scope", "RO", "text_inference", rules, true)
                        + insertAttribute(market.content(), "remote_scope", "EU", "text_inference", rules, true)
                        + insertAttribute(market.content(), "language_requirement", "en", "text_inference", rules, true)
                        + insertAttribute(
                                market.content(), "language_requirement", "de", "text_inference", rules, true))
                .isEqualTo(6);
    }

    @Test
    void refusesAnAttributeTheModelDoesNotKnow() {
        Market market = rows.market();
        long rules = rows.ruleSet("attribute_precedence");
        insertAttribute(market.content(), "city", "bucharest", "provider_field", rules, true);

        assertViolates(
                "attribute_is_known",
                () -> insertAttribute(market.content(), "salary", "high", "provider_field", rules, true));
    }

    @Test
    void refusesAnExclusionWithoutAReason() {
        Market market = rows.market();
        long profile = rows.ruleSet("scoring_profile");
        long dictionary = rows.ruleSet("dictionary");
        insertScore(market.content(), profile, dictionary, "excluded", "'seniority below target'", "NULL");

        assertViolates(
                "score_exclusion_has_a_reason",
                () -> insertScore(market.content(), profile, rows.ruleSet("dictionary"), "excluded", "NULL", "NULL"));
    }

    @Test
    void refusesATotalOnAnExcludedPosting() {
        Market market = rows.market();

        assertViolates(
                "score_total_only_when_scored",
                () -> insertScore(
                        market.content(),
                        rows.ruleSet("scoring_profile"),
                        rows.ruleSet("dictionary"),
                        "excluded",
                        "'seniority below target'",
                        "12"));
    }

    @Test
    void keepsTheScoreAFunctionOfContentAndRuleVersionsAlone() {
        String sql = """
                SELECT column_name FROM information_schema.columns
                WHERE table_schema = 'radar' AND table_name = 'score'""";

        // Invariant 6: a column for a person, an intent or presence here would make the score depend on it.
        assertThat(jdbc.sql(sql).query(String.class).list())
                .containsExactlyInAnyOrder(
                        "id",
                        "posting_content_id",
                        "profile_version_id",
                        "profile_kind",
                        "dictionary_version_id",
                        "dictionary_kind",
                        "attributes_version_id",
                        "attributes_kind",
                        "outcome",
                        "exclusion_reason",
                        "total",
                        "computed_at");
    }

    @Test
    void refusesAPenaltyThatAddsPoints() {
        Market market = rows.market();
        long score = rows.score(market.content(), rows.ruleSet("scoring_profile"), rows.ruleSet("dictionary"));
        insertTerm(score, "core", 3);
        insertTerm(score, "cap", -3);

        assertViolates("score_term_sign_follows_kind", () -> insertTerm(score, "penalty", 5));
    }

    @Test
    void refusesAStockSliceOverAPeriod() {
        long gate = rows.ruleSet("market_gate");
        long dictionary = rows.ruleSet("dictionary");
        LocalDate date = LocalDate.of(2026, 9, 1);
        insertSlice("flow", date, date.plusMonths(3), gate, dictionary);
        insertSlice("stock", date, date, gate, dictionary);

        assertViolates(
                "market_snapshot_period_fits_its_mode",
                () -> insertSlice("stock", date, date.plusMonths(3), gate, dictionary));
    }

    private int insertBoard(
            Long company, long source, String kind, String provider, String slug, String state, String evidence) {
        String template = """
                INSERT INTO radar.board (company_id, harvest_source_id, extraction_kind, provider, slug,
                                         declares_complete, discovery_state, discovery_evidence)
                VALUES (:company, :source, :kind, %s, %s, true, :state, %s::jsonb)""";
        String sql = template.formatted(provider, slug, evidence);
        return jdbc.sql(sql)
                .param("company", company)
                .param("source", source)
                .param("kind", kind)
                .param("state", state)
                .update();
    }

    private void insertScope(long board, Long run, String workArrangements) {
        String sql = """
                INSERT INTO radar.board_scope (board_id, effective_after_run_id, work_arrangements, declared_at)
                VALUES (:board, :run, %s, :declaredAt)""".formatted(workArrangements);
        jdbc.sql(sql)
                .param("board", board)
                .param("run", run)
                .param("declaredAt", NOON)
                .update();
    }

    private void updatePosting(long posting, String assignments, Map<String, ?> params) {
        jdbc.sql("UPDATE radar.posting SET " + assignments + " WHERE id = :posting")
                .param("posting", posting)
                .params(params)
                .update();
    }

    private void updateContent(long content, String assignments) {
        String sql = "UPDATE radar.posting_content SET " + assignments + " WHERE id = :content";
        var statement = jdbc.sql(sql).param("content", content);
        if (sql.contains(":at")) {
            statement = statement.param("at", NOON);
        }
        statement.update();
    }

    private void insertCheck(long posting, long attempt, String verdict) {
        String sql = """
                INSERT INTO radar.posting_check (posting_id, fetch_attempt_id, url, checked_at, verdict)
                VALUES (:posting, :attempt, 'https://employer.example.org/jobs/42', :at, :verdict)""";
        jdbc.sql(sql)
                .param("posting", posting)
                .param("attempt", attempt)
                .param("at", NOON)
                .param("verdict", verdict.toLowerCase(Locale.ROOT))
                .update();
    }

    private void insertLink(long from, long to) {
        String sql = """
                INSERT INTO radar.posting_link (from_posting_id, to_posting_id, kind, evidence, created_at)
                VALUES (:from, :to, 'continuation', '{}', :createdAt)""";
        jdbc.sql(sql)
                .param("from", from)
                .param("to", to)
                .param("createdAt", NOON)
                .update();
    }

    private void insertEvent(long posting, long attempt, String kind, Long content) {
        String sql = """
                INSERT INTO radar.presence_event (posting_id, fetch_attempt_id, kind, content_id, occurred_at)
                VALUES (:posting, :attempt, :kind, :content, :occurredAt)""";
        jdbc.sql(sql)
                .param("posting", posting)
                .param("attempt", attempt)
                .param("kind", kind)
                .param("content", content)
                .param("occurredAt", NOON)
                .update();
    }

    private int insertAttribute(
            long content, String attribute, String value, String provenance, long rules, boolean effective) {
        String sql = """
                INSERT INTO radar.attribute (posting_content_id, attribute, value, provenance, confidence, evidence,
                                             rules_version_id, is_effective)
                VALUES (:content, :attribute, :value, :provenance, 'high', '{}', :rules, :effective)""";
        return jdbc.sql(sql)
                .param("content", content)
                .param("attribute", attribute)
                .param("value", value)
                .param("provenance", provenance)
                .param("rules", rules)
                .param("effective", effective)
                .update();
    }

    private void insertScore(long content, long profile, long dictionary, String outcome, String reason, String total) {
        String template = """
                INSERT INTO radar.score (posting_content_id, profile_version_id, dictionary_version_id,
                                         attributes_version_id, outcome, exclusion_reason, total, computed_at)
                VALUES (:content, :profile, :dictionary, :attributes, :outcome, %s, %s, :computedAt)""";
        String sql = template.formatted(reason, total);
        jdbc.sql(sql)
                .param("content", content)
                .param("attributes", rows.ruleSet("attribute_precedence"))
                .param("profile", profile)
                .param("dictionary", dictionary)
                .param("outcome", outcome)
                .param("computedAt", NOON)
                .update();
    }

    private void insertTerm(long score, String kind, int points) {
        String sql = """
                INSERT INTO radar.score_term (score_id, kind, rule_key, label, points, evidence)
                VALUES (:score, :kind, 'rule', 'label', :points, '{}')""";
        jdbc.sql(sql)
                .param("score", score)
                .param("kind", kind)
                .param("points", points)
                .update();
    }

    private void insertSlice(String mode, LocalDate from, LocalDate to, long gate, long dictionary) {
        String sql = """
                INSERT INTO radar.market_snapshot (filters, mode, period_from, period_to, gate_version_id,
                                                   dictionary_version_id, result, computed_at)
                VALUES ('{}', :mode, :from, :to, :gate, :dictionary, '{}', :computedAt)""";
        jdbc.sql(sql)
                .param("mode", mode)
                .param("from", from)
                .param("to", to)
                .param("gate", gate)
                .param("dictionary", dictionary)
                .param("computedAt", NOON)
                .update();
    }
}
