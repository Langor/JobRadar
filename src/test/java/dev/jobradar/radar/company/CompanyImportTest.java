package dev.jobradar.radar.company;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.jobradar.harvest.run.RunId;
import dev.jobradar.harvest.source.HostPolicy;
import dev.jobradar.harvest.source.SourceRegistry;
import dev.jobradar.harvest.source.SourceState;
import dev.jobradar.radar.company.CompanyFile.BoardEntry;
import dev.jobradar.radar.company.CompanyFile.Careers;
import dev.jobradar.radar.company.CompanyFile.CompanyEntry;
import dev.jobradar.radar.company.CompanyFile.SourceEntry;
import dev.jobradar.radar.interpretation.CommittedRules;
import dev.jobradar.radar.interpretation.Normaliser;
import dev.jobradar.testing.DatabaseTest;
import dev.jobradar.testing.HarvestRows;
import java.net.URI;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@DatabaseTest
@Transactional
class CompanyImportTest {

    private static final Scope ROMANIA = new Scope(List.of("RO"), null, null, null);

    @Autowired
    private CompanyImport companyImport;

    @Autowired
    private BoardScopes scopes;

    @Autowired
    private Boards boards;

    @Autowired
    private SourceRegistry registry;

    @Autowired
    private JdbcClient jdbc;

    private HarvestRows harvest;

    @BeforeEach
    void rows() {
        harvest = new HarvestRows(jdbc);
    }

    @Test
    void importsCompaniesBoardsTheirScopeAndTheSourcesLeftUnconnected() {
        CompanyImport.Summary summary = companyImport.importFile(file(
                bank("Exâmple  Bank", "https://careers.bank.example.org/", ROMANIA),
                jobBoard(ROMANIA),
                blockedSource()));

        assertThat(summary.companies()).isEqualTo(new CompanyImport.Tally(1, 0, 0));
        assertThat(summary.boards()).isEqualTo(new CompanyImport.Tally(2, 0, 0));
        assertThat(summary.sources()).isEqualTo(new CompanyImport.Tally(4, 0, 0));
        assertThat(summary.scopesDeclared()).isEqualTo(2);
        assertThat(summary.sourcesByState())
                .containsEntry("active", 2)
                .containsEntry("candidate", 1)
                .containsEntry("blocked_by_robots", 1);
        assertThat(row("SELECT normalised_name, state, informational_flags::text AS flags, country"
                        + " FROM radar.company WHERE canonical_key = 'example-bank'"))
                .containsEntry("normalised_name", "example bank")
                .containsEntry("state", "active")
                .containsEntry("flags", "{\"bank-screening\": true}")
                .containsEntry("country", "RO");
        assertThat(row("SELECT board.company_id, board.declares_complete, board.discovery_state FROM radar.board board"
                        + " JOIN harvest.source source ON source.id = board.harvest_source_id"
                        + " WHERE source.key = 'sitemap:jobs.board.example.org'"))
                .containsEntry("company_id", null)
                .containsEntry("declares_complete", true)
                .containsEntry("discovery_state", "confirmed");
        String unconnected =
                "SELECT state, candidate_verdict FROM harvest.source" + " WHERE key = 'site:cariere.bank.example.org'";
        assertThat(row(unconnected))
                .containsEntry("state", "candidate")
                .containsEntry("candidate_verdict", "the listing is rendered in the browser; no endpoint found");
    }

    @Test
    void keepsTheNamesACompanyGoesByAsWritten() {
        companyImport.importFile(file(bank("Example Bank", "https://careers.bank.example.org/", ROMANIA)));

        assertThat(jdbc.sql("SELECT also_known_as FROM radar.company WHERE canonical_key = 'example-bank'")
                        .query((row, n) ->
                                List.of((String[]) row.getArray("also_known_as").getArray()))
                        .single())
                .containsExactly("EXAMPLE BANK ROMANIA S.A.", "Example Bank Services");
    }

    @Test
    void refusesANameTwoCompaniesGoBy() {
        Normaliser normaliser = new Normaliser(CommittedRules.normalisation());
        CompanyEntry bank = bank("Example Bank", "https://careers.bank.example.org/", ROMANIA);
        CompanyEntry other = new CompanyEntry(
                "other-bank",
                "Other Bank",
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                List.of("Example Bank Romania S.R.L."));
        CompanyFile both = new CompanyFile(null, List.of(bank, other), null, null);

        // Compared as the linking compares them: without the legal form, the two names are one.
        assertThat(CompanyImport.nameProblems(both, normaliser))
                .singleElement()
                .asString()
                .contains("example-bank and other-bank");
        assertThat(CompanyImport.nameProblems(file(bank), normaliser)).isEmpty();
    }

    @Test
    void changesNoRowWhenTheSameFileIsImportedAgain() {
        CompanyFile file = file(
                bank("Example Bank", "https://careers.bank.example.org/", ROMANIA), jobBoard(ROMANIA), blockedSource());
        companyImport.importFile(file);
        Map<String, Object> before = rowVersions();

        CompanyImport.Summary again = companyImport.importFile(file);

        assertThat(again.changedNothing()).isTrue();
        assertThat(again.companies()).isEqualTo(new CompanyImport.Tally(0, 0, 1));
        assertThat(rowVersions()).isEqualTo(before);
    }

    @Test
    void updatesChangedRowsAndKeepsTheScopeARunWasPolledUnder() {
        companyImport.importFile(file(bank("Example Bank", "https://careers.bank.example.org/", ROMANIA)));
        BoardId board = boardOf("greenhouse:examplebank");
        RunId run = harvest.run();

        CompanyImport.Summary summary = companyImport.importFile(
                file(bank("Example Bank Romania", "https://careers.bank.example.org/ro", Scope.EVERYTHING)));

        assertThat(summary.companies()).isEqualTo(new CompanyImport.Tally(0, 1, 0));
        assertThat(summary.scopesDeclared()).isEqualTo(1);
        assertThat(scopes.inForce(board, run)).contains(ROMANIA);
        assertThat(scopes.inForce(board, harvest.run())).contains(Scope.EVERYTHING);
        assertThat(count("SELECT count(*) FROM radar.board_scope WHERE board_id = " + board.value()))
                .isEqualTo(2);
    }

    @Test
    void correctsAScopeInPlaceWhenNoRunHasReadItYet() {
        companyImport.importFile(file(bank("Example Bank", "https://careers.bank.example.org/", ROMANIA)));
        BoardId board = boardOf("greenhouse:examplebank");

        companyImport.importFile(file(bank("Example Bank", "https://careers.bank.example.org/", Scope.EVERYTHING)));

        assertThat(count("SELECT count(*) FROM radar.board_scope WHERE board_id = " + board.value()))
                .isEqualTo(1);
        assertThat(scopes.current(board)).contains(Scope.EVERYTHING);
    }

    @Test
    void keepsACompanyTheFileNoLongerListsAndSaysSo() {
        companyImport.importFile(
                file(bank("Example Bank", "https://careers.bank.example.org/", ROMANIA), jobBoard(ROMANIA)));

        CompanyImport.Summary summary = companyImport.importFile(file(null, jobBoard(ROMANIA)));

        assertThat(count("SELECT count(*) FROM radar.company WHERE canonical_key = 'example-bank'"))
                .isEqualTo(1);
        assertThat(summary.companiesNotInFile()).contains("example-bank");
        assertThat(summary.sourcesNotInFile()).contains("greenhouse:examplebank", "site:cariere.bank.example.org");
    }

    @Test
    void doesNotCallAHostARunFollowedMissingFromTheFile() {
        int followedBefore = count("SELECT count(*) FROM harvest.source WHERE origin = 'followed'");
        registry.registerFollowed(
                URI.create("https://careers.employer.example.org/jobs/42"), new HostPolicy(Duration.ofSeconds(1), 1));

        CompanyImport.Summary summary = companyImport.importFile(file(null, jobBoard(ROMANIA)));

        assertThat(summary.sourcesNotInFile())
                .as("the file never listed it: a run registered it by following a copy's link (ADR-0026)")
                .doesNotContain("page:careers.employer.example.org");
        assertThat(summary.sourcesFollowed()).isEqualTo(followedBefore + 1);
    }

    @Test
    void refusesToChangeABoardsIdentityUnderTheSameKey() {
        companyImport.importFile(file(bank("Example Bank", "https://careers.bank.example.org/", ROMANIA)));
        CompanyFile renamedTenant = file(new CompanyEntry(
                "example-bank",
                "Example Bank",
                "RO",
                null,
                "bank",
                null,
                null,
                List.of(feed("greenhouse:examplebank", "greenhouse", "example-bank-ro", null)),
                null,
                null));

        assertThat(companyImport.problems(renamedTenant))
                .singleElement()
                .asString()
                .contains("kind, provider and slug are a board's identity");
        assertThatThrownBy(() -> companyImport.importFile(renamedTenant)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void refusesToMoveABoardToAnotherCompany() {
        companyImport.importFile(file(bank("Example Bank", "https://careers.bank.example.org/", ROMANIA)));
        CompanyFile moved = file(new CompanyEntry(
                "other-bank",
                "Other Bank",
                null,
                null,
                null,
                null,
                null,
                List.of(feed("greenhouse:examplebank", "greenhouse", "examplebank", null)),
                null,
                null));

        assertThat(companyImport.problems(moved))
                .singleElement()
                .asString()
                .contains("does not move between companies");
    }

    @Test
    void refusesAnActiveBoardNothingReadsButKeepsItAsACandidate() {
        BoardEntry unknownVendor = feed("vendor:examplebank", "nosuchvendor", "examplebank", null);
        BoardEntry asCandidate = new BoardEntry(
                "vendor:examplebank",
                ExtractionKind.ATS_FEED,
                "nosuchvendor",
                "examplebank",
                URI.create("https://jobs.vendor.example.org/"),
                Scope.EVERYTHING,
                SourceState.CANDIDATE,
                "tier 2: needs its adapter",
                null,
                null,
                null,
                null,
                null);

        assertThat(companyImport.problems(file(company(unknownVendor))))
                .singleElement()
                .asString()
                .contains("nothing reads a ats_feed listing by nosuchvendor");
        assertThat(companyImport.problems(file(company(asCandidate)))).isEmpty();
    }

    @Test
    void refusesACompletenessTheKindOfListingCannotHaveButAcceptsLess() {
        BoardEntry topOfBoard = feed("teamtailor:examplebank", "teamtailor", "examplebank", true);
        BoardEntry cappedFeed = feed("greenhouse:examplebank", "greenhouse", "examplebank", false);

        assertThat(companyImport.problems(file(company(topOfBoard))))
                .singleElement()
                .asString()
                .contains("never more (invariant 3)");
        companyImport.importFile(file(company(cappedFeed)));
        assertThat(row("SELECT declares_complete FROM radar.board WHERE id = "
                        + boardOf("greenhouse:examplebank").value()))
                .containsEntry("declares_complete", false);
    }

    @Test
    void keepsThePathsASitemapExcludesAndCountsAChangeOfThem() {
        companyImport.importFile(file(null, jobBoard(ROMANIA)));

        CompanyImport.Summary changed =
                companyImport.importFile(file(null, jobBoard(ROMANIA, "/en/professions/", "/en/teams/")));

        assertThat(changed.boards()).isEqualTo(new CompanyImport.Tally(0, 1, 0));
        assertThat(boards.find(boardOf("sitemap:jobs.board.example.org"))
                        .orElseThrow()
                        .excludedPaths())
                .containsExactly("/en/professions/", "/en/teams/");
        assertThat(companyImport
                        .importFile(file(null, jobBoard(ROMANIA, "/en/professions/", "/en/teams/")))
                        .boards())
                .as("the same paths again change nothing")
                .isEqualTo(new CompanyImport.Tally(0, 0, 1));
    }

    @Test
    void refusesExcludedPathsOnAFeedAndAPathThatIsNoStartOfOne() {
        assertThatThrownBy(() -> new BoardEntry(
                        "greenhouse:examplebank",
                        ExtractionKind.ATS_FEED,
                        "greenhouse",
                        "examplebank",
                        URI.create("https://feeds.example.org/"),
                        Scope.EVERYTHING,
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        List.of("/jobs/")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("only a sitemap can");
        // The whole site, and a prefix that could match in the middle of a segment.
        assertThatThrownBy(() -> jobBoard(ROMANIA, "/")).hasMessageContaining("the start of a path");
        assertThatThrownBy(() -> jobBoard(ROMANIA, "en/professions/")).hasMessageContaining("the start of a path");
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void refusesToImportOutsideATransactionRatherThanLeaveHalfAnImport() {
        CompanyFile file = file(company(feed("greenhouse:examplebank", "greenhouse", "examplebank", null)));

        assertThatThrownBy(() -> companyImport.importFile(file)).isInstanceOf(IllegalTransactionStateException.class);
    }

    private static CompanyFile file(CompanyEntry company, Object... others) {
        List<BoardEntry> boards = new ArrayList<>();
        List<SourceEntry> sources = new ArrayList<>();
        for (Object other : others) {
            if (other instanceof BoardEntry board) {
                boards.add(board);
            } else {
                sources.add((SourceEntry) other);
            }
        }
        return new CompanyFile(null, company == null ? List.of() : List.of(company), boards, sources);
    }

    private static CompanyEntry bank(String name, String careersUrl, Scope scope) {
        BoardEntry feed = new BoardEntry(
                "greenhouse:examplebank",
                ExtractionKind.ATS_FEED,
                "greenhouse",
                "examplebank",
                URI.create("https://boards-api.greenhouse.example.org/v1/boards/examplebank/jobs"),
                scope,
                null,
                null,
                null,
                null,
                null,
                "the careers page script fetches this board",
                null);
        SourceEntry unconnected = new SourceEntry(
                "site:cariere.bank.example.org",
                URI.create("https://cariere.bank.example.org/"),
                null,
                "the listing is rendered in the browser; no endpoint found",
                null);
        return new CompanyEntry(
                "example-bank",
                name,
                "RO",
                URI.create(careersUrl),
                "bank",
                List.of("bank-screening"),
                Careers.OPEN,
                List.of(feed),
                List.of(unconnected),
                List.of("EXAMPLE BANK ROMANIA S.A.", "Example Bank Services"));
    }

    private static CompanyEntry company(BoardEntry board) {
        return new CompanyEntry(
                "example-bank", "Example Bank", "RO", null, null, null, null, List.of(board), null, null);
    }

    private static BoardEntry feed(String key, String provider, String slug, Boolean complete) {
        return new BoardEntry(
                key,
                ExtractionKind.ATS_FEED,
                provider,
                slug,
                URI.create("https://feeds.example.org/"),
                Scope.EVERYTHING,
                null,
                null,
                complete,
                null,
                null,
                null,
                null);
    }

    private static BoardEntry jobBoard(Scope scope, String... excludedPaths) {
        return new BoardEntry(
                "sitemap:jobs.board.example.org",
                ExtractionKind.SITEMAP,
                null,
                null,
                URI.create("https://jobs.board.example.org/sitemap.xml"),
                scope,
                null,
                null,
                null,
                null,
                null,
                null,
                List.of(excludedPaths));
    }

    private static SourceEntry blockedSource() {
        return new SourceEntry(
                "site:closed.board.example.org",
                URI.create("https://closed.board.example.org/"),
                SourceState.BLOCKED_BY_ROBOTS,
                "robots.txt: User-agent * Disallow /",
                null);
    }

    private BoardId boardOf(String sourceKey) {
        return new BoardId(jdbc.sql("SELECT board.id FROM radar.board board"
                        + " JOIN harvest.source source ON source.id = board.harvest_source_id WHERE source.key = :key")
                .param("key", sourceKey)
                .query(Long.class)
                .single());
    }

    /** Every row the import may write, by where it is stored; an update moves a row even inside one transaction. */
    private Map<String, Object> rowVersions() {
        return row("""
                SELECT (SELECT string_agg(ctid::text, ',' ORDER BY id) FROM radar.company) AS companies,
                       (SELECT string_agg(ctid::text, ',' ORDER BY id) FROM radar.board) AS boards,
                       (SELECT string_agg(ctid::text, ',' ORDER BY id) FROM radar.board_scope) AS scopes,
                       (SELECT string_agg(ctid::text, ',' ORDER BY id) FROM harvest.source) AS sources""");
    }

    private Map<String, Object> row(String sql) {
        return jdbc.sql(sql).query().singleRow();
    }

    private int count(String sql) {
        return jdbc.sql(sql).query(Integer.class).single();
    }
}
