package dev.jobradar.radar.company;

import dev.jobradar.harvest.source.HostPolicy;
import dev.jobradar.harvest.source.SourceDeclaration;
import dev.jobradar.harvest.source.SourceId;
import dev.jobradar.harvest.source.SourceRegistration;
import dev.jobradar.harvest.source.SourceRegistry;
import dev.jobradar.harvest.source.SourceState;
import dev.jobradar.radar.company.CompanyFile.BoardEntry;
import dev.jobradar.radar.company.CompanyFile.Careers;
import dev.jobradar.radar.company.CompanyFile.CompanyEntry;
import dev.jobradar.radar.company.CompanyFile.Placed;
import dev.jobradar.radar.company.CompanyFile.SourceEntry;
import dev.jobradar.radar.interpretation.Normaliser;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeMap;
import java.util.stream.Stream;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/**
 * Imports the company list idempotently by key (ADR-0009): it inserts and updates companies, boards, their scope
 * and the sources behind them, and never deletes. What is in the database and missing from the file stays, and is
 * reported, because silently dropping history is worse than a stale row; a board is switched off by declaring it
 * disabled, not by leaving it out.
 */
@Component
public class CompanyImport {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final JdbcClient jdbc;
    private final Clock clock;
    private final SourceRegistry registry;
    private final BoardScopes scopes;
    private final Providers providers;

    public CompanyImport(
            JdbcClient jdbc, Clock clock, SourceRegistry registry, BoardScopes scopes, Providers providers) {
        this.jdbc = jdbc;
        this.clock = clock;
        this.registry = registry;
        this.scopes = scopes;
        this.providers = providers;
    }

    /**
     * What is wrong with the file that only the adapters and the rows already stored can tell: a board the design
     * cannot read declared active, a completeness a board cannot have, a board whose identity or company changed.
     * Empty when the file can be imported.
     */
    public List<String> problems(CompanyFile file) {
        List<String> problems = new ArrayList<>();
        Map<String, StoredBoard> stored = storedBoards();
        for (Placed<BoardEntry> placed : file.placedBoards()) {
            BoardEntry board = placed.entry();
            String reading = describe(board.kind(), board.provider());
            Optional<Providers.Traits> traits = providers.traits(board.kind(), board.provider());
            if (traits.isEmpty() && board.state() == SourceState.ACTIVE) {
                problems.add("board " + board.key() + " is active, but nothing reads " + reading
                        + "; declare it a candidate with a verdict, or name one of " + providers.known());
            }
            if (Boolean.TRUE.equals(board.complete())
                    && !traits.map(Providers.Traits::declaresComplete).orElse(false)) {
                problems.add("board " + board.key() + " declares itself complete, but " + reading
                        + " cannot enumerate every vacancy; a board may be declared less complete than its kind,"
                        + " never more (invariant 3)");
            }
            StoredBoard old = stored.get(board.key());
            if (old == null) {
                continue;
            }
            String companyKey =
                    placed.company() == null ? null : placed.company().key();
            if (!old.identity().equals(identityOf(board))) {
                problems.add("board " + board.key() + " is stored as " + old.identity() + " and the file now says "
                        + identityOf(board) + "; kind, provider and slug are a board's identity, so give the new"
                        + " board a new key and disable the old one");
            }
            if (!Objects.equals(old.companyKey(), companyKey)) {
                problems.add("board " + board.key() + " belongs to " + describeCompany(old.companyKey())
                        + " in the database and to " + describeCompany(companyKey) + " in the file; a board does"
                        + " not move between companies");
            }
        }
        return problems;
    }

    /**
     * Names that two companies go by, compared as the linking compares them: such a name could not say whose a
     * vacancy is. Empty when every name belongs to one company.
     */
    public static List<String> nameProblems(CompanyFile file, Normaliser normaliser) {
        Map<String, List<String>> companiesByName = new TreeMap<>();
        Map<String, String> written = new HashMap<>();
        for (CompanyEntry company : file.companies()) {
            for (String name : company.names()) {
                String compared = normaliser.employer(name);
                written.putIfAbsent(compared, name);
                List<String> claimants = companiesByName.computeIfAbsent(compared, any -> new ArrayList<>());
                if (!claimants.contains(company.key())) {
                    claimants.add(company.key());
                }
            }
        }
        List<String> problems = new ArrayList<>();
        companiesByName.forEach((compared, claimants) -> {
            if (claimants.size() > 1) {
                problems.add("the name '" + written.get(compared) + "' belongs to " + String.join(" and ", claimants)
                        + "; a name an employer goes by must say which company a vacancy is");
            }
        });
        return problems;
    }

    /**
     * Imports the file, which must hold no problems. It is one part of the caller's transaction and refuses to run
     * outside one, so a refusal halfway through leaves the database as it was instead of half imported.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Summary importFile(CompanyFile file) {
        List<String> problems = problems(file);
        if (!problems.isEmpty()) {
            throw new IllegalArgumentException("The company list cannot be imported: " + problems);
        }
        HostPolicy defaultPoliteness = file.defaults().politeness().toPolicy();
        Counter companies = new Counter();
        Counter boards = new Counter();
        Counter sources = new Counter();
        int scopesDeclared = 0;
        Map<String, Long> companyIds = new HashMap<>();
        for (CompanyEntry company : file.companies()) {
            companyIds.put(company.key(), upsertCompany(company, companies));
        }
        for (Placed<BoardEntry> placed : file.placedBoards()) {
            BoardEntry board = placed.entry();
            HostPolicy politeness = board.politeness() == null
                    ? defaultPoliteness
                    : board.politeness().toPolicy();
            SourceRegistration source = registry.register(new SourceDeclaration(
                    board.key(), board.url(), politeness, board.state(), board.verdict(), board.terms()));
            sources.count(source.change());
            Long companyId = placed.company() == null
                    ? null
                    : companyIds.get(placed.company().key());
            BoardId boardId = upsertBoard(companyId, source.source(), board, boards);
            if (scopes.declare(boardId, board.scope())) {
                scopesDeclared++;
            }
        }
        for (Placed<SourceEntry> placed : file.placedSources()) {
            SourceEntry source = placed.entry();
            HostPolicy politeness = source.politeness() == null
                    ? defaultPoliteness
                    : source.politeness().toPolicy();
            sources.count(registry.register(new SourceDeclaration(
                            source.key(), source.url(), politeness, source.state(), source.verdict(), null))
                    .change());
        }
        return new Summary(
                companies.tally(),
                boards.tally(),
                sources.tally(),
                scopesDeclared,
                sourcesByState(file),
                missing("SELECT canonical_key FROM radar.company", "canonical_key", companyIds.keySet().stream()),
                // A source a run registered by following a copy's link was never the file's to list (ADR-0026).
                missing("SELECT key FROM harvest.source WHERE origin = 'declared'", "key", sourceKeys(file)),
                jdbc.sql("SELECT count(*) FROM harvest.source WHERE origin = 'followed'")
                        .query(Integer.class)
                        .single());
    }

    private long upsertCompany(CompanyEntry company, Counter tally) {
        String upsert = """
                INSERT INTO radar.company AS existing (canonical_key, display_name, normalised_name, country,
                                                       careers_url, sector, informational_flags, state, also_known_as,
                                                       created_at)
                VALUES (:key, :name, :normalised, :country, :careersUrl, :sector, CAST(:flags AS jsonb), :state,
                        :alsoKnownAs, :createdAt)
                ON CONFLICT (canonical_key) DO UPDATE
                SET display_name = excluded.display_name, normalised_name = excluded.normalised_name,
                    country = excluded.country, careers_url = excluded.careers_url, sector = excluded.sector,
                    informational_flags = excluded.informational_flags, state = excluded.state,
                    also_known_as = excluded.also_known_as
                WHERE (existing.display_name, existing.normalised_name, existing.country, existing.careers_url,
                       existing.sector, existing.informational_flags, existing.state, existing.also_known_as)
                      IS DISTINCT FROM
                      (excluded.display_name, excluded.normalised_name, excluded.country, excluded.careers_url,
                       excluded.sector, excluded.informational_flags, excluded.state, excluded.also_known_as)
                RETURNING id, xmax = 0 AS inserted""";
        Map<String, Boolean> flags = new TreeMap<>();
        company.flags().forEach(flag -> flags.put(flag, true));
        Optional<long[]> written = jdbc.sql(upsert)
                .param("key", company.key())
                .param("name", company.name())
                .param("normalised", CompanyNames.fold(company.name()))
                .param("country", company.country())
                .param(
                        "careersUrl",
                        company.careersUrl() == null
                                ? null
                                : company.careersUrl().toString())
                .param("sector", company.sector())
                .param("flags", JSON.writeValueAsString(flags))
                .param("state", stateOf(company))
                .param("alsoKnownAs", company.alsoKnownAs().toArray(String[]::new))
                .param("createdAt", OffsetDateTime.now(clock))
                .query((row, n) -> new long[] {row.getLong("id"), row.getBoolean("inserted") ? 1 : 0})
                .optional();
        if (written.isPresent()) {
            tally.count(written.get()[1] == 1 ? SourceRegistration.Change.INSERTED : SourceRegistration.Change.UPDATED);
            return written.get()[0];
        }
        tally.count(SourceRegistration.Change.UNCHANGED);
        return jdbc.sql("SELECT id FROM radar.company WHERE canonical_key = :key")
                .param("key", company.key())
                .query(Long.class)
                .single();
    }

    private BoardId upsertBoard(Long companyId, SourceId source, BoardEntry board, Counter tally) {
        boolean complete = providers
                        .traits(board.kind(), board.provider())
                        .map(Providers.Traits::declaresComplete)
                        .orElse(false)
                && !Boolean.FALSE.equals(board.complete());
        String upsert = """
                INSERT INTO radar.board AS existing (company_id, harvest_source_id, extraction_kind, provider, slug,
                                                     declares_complete, discovery_state, discovery_evidence,
                                                     excluded_paths)
                VALUES (:company, :source, :kind, :provider, :slug, :complete, 'confirmed', CAST(:evidence AS jsonb),
                        :excludedPaths)
                ON CONFLICT (harvest_source_id) DO UPDATE
                SET declares_complete = excluded.declares_complete, discovery_state = excluded.discovery_state,
                    discovery_evidence = excluded.discovery_evidence, excluded_paths = excluded.excluded_paths
                WHERE (existing.declares_complete, existing.discovery_state, existing.discovery_evidence,
                       existing.excluded_paths)
                      IS DISTINCT FROM
                      (excluded.declares_complete, excluded.discovery_state, excluded.discovery_evidence,
                       excluded.excluded_paths)
                RETURNING id, xmax = 0 AS inserted""";
        Optional<long[]> written = jdbc.sql(upsert)
                .param("company", companyId)
                .param("source", source.value())
                .param("kind", board.kind().name().toLowerCase(Locale.ROOT))
                .param("provider", board.provider())
                .param("slug", board.slug())
                .param("complete", complete)
                .param(
                        "evidence",
                        board.evidence() == null ? null : JSON.writeValueAsString(Map.of("note", board.evidence())))
                .param("excludedPaths", board.excludedPaths().toArray(String[]::new))
                .query((row, n) -> new long[] {row.getLong("id"), row.getBoolean("inserted") ? 1 : 0})
                .optional();
        if (written.isPresent()) {
            tally.count(written.get()[1] == 1 ? SourceRegistration.Change.INSERTED : SourceRegistration.Change.UPDATED);
            return new BoardId(written.get()[0]);
        }
        tally.count(SourceRegistration.Change.UNCHANGED);
        return new BoardId(jdbc.sql("SELECT id FROM radar.board WHERE harvest_source_id = :source")
                .param("source", source.value())
                .query(Long.class)
                .single());
    }

    private static String stateOf(CompanyEntry company) {
        if (company.careers() == Careers.CLOSED) {
            return "board_closed";
        }
        return company.boards().stream().anyMatch(board -> board.state() == SourceState.ACTIVE)
                ? "active"
                : "unresolved";
    }

    private Map<String, StoredBoard> storedBoards() {
        String sql = """
                SELECT source.key, board.extraction_kind, board.provider, board.slug, company.canonical_key
                FROM radar.board board
                JOIN harvest.source source ON source.id = board.harvest_source_id
                LEFT JOIN radar.company company ON company.id = board.company_id""";
        Map<String, StoredBoard> boards = new HashMap<>();
        jdbc.sql(sql)
                .query((row, n) -> {
                    String identity = identityOf(
                            row.getString("extraction_kind"), row.getString("provider"), row.getString("slug"));
                    return new StoredBoard(row.getString("key"), identity, row.getString("canonical_key"));
                })
                .list()
                .forEach(board -> boards.put(board.key(), board));
        return boards;
    }

    private List<String> missing(String select, String column, Stream<String> present) {
        String sql = select + (select.contains(" WHERE ") ? " AND" : " WHERE") + " NOT (" + column
                + " = ANY(:present)) ORDER BY " + column;
        return jdbc.sql(sql)
                .param("present", present.toArray(String[]::new))
                .query(String.class)
                .list();
    }

    private static Stream<String> sourceKeys(CompanyFile file) {
        return Stream.concat(
                file.placedBoards().stream().map(placed -> placed.entry().key()),
                file.placedSources().stream().map(placed -> placed.entry().key()));
    }

    private static Map<String, Integer> sourcesByState(CompanyFile file) {
        Map<String, Integer> states = new LinkedHashMap<>();
        for (SourceState state : SourceState.values()) {
            states.put(state.name().toLowerCase(Locale.ROOT), 0);
        }
        Stream.concat(
                        file.placedBoards().stream()
                                .map(placed -> placed.entry().state()),
                        file.placedSources().stream()
                                .map(placed -> placed.entry().state()))
                .forEach(state -> states.merge(state.name().toLowerCase(Locale.ROOT), 1, Integer::sum));
        return states;
    }

    private static String identityOf(BoardEntry board) {
        return identityOf(board.kind().name().toLowerCase(Locale.ROOT), board.provider(), board.slug());
    }

    private static String identityOf(String kind, String provider, String slug) {
        return kind + (provider == null ? "" : " by " + provider) + (slug == null ? "" : " for " + slug);
    }

    private static String describe(ExtractionKind kind, String provider) {
        String kindName = kind.name().toLowerCase(Locale.ROOT);
        return provider == null ? "a generic " + kindName + " listing" : "a " + kindName + " listing by " + provider;
    }

    private static String describeCompany(String key) {
        return key == null ? "no company" : "company " + key;
    }

    private record StoredBoard(String key, String identity, String companyKey) {}

    /** How many rows of one kind the import inserted, updated or left as they were. */
    public record Tally(int inserted, int updated, int unchanged) {

        @Override
        public String toString() {
            return inserted + " inserted, " + updated + " updated, " + unchanged + " unchanged";
        }
    }

    private static final class Counter {

        private int inserted;
        private int updated;
        private int unchanged;

        void count(SourceRegistration.Change change) {
            switch (change) {
                case INSERTED -> inserted++;
                case UPDATED -> updated++;
                case UNCHANGED -> unchanged++;
            }
        }

        Tally tally() {
            return new Tally(inserted, updated, unchanged);
        }
    }

    /**
     * What an import did, and what the database holds that the file no longer lists.
     *
     * @param sourcesByState how many sources the file declares in each state, boards and plain sources together
     * @param sourcesNotInFile the declared sources the file no longer lists
     * @param sourcesFollowed how many sources the runs registered themselves, the hosts the links of copies led to:
     *     the file never listed them, so they are no difference from it
     */
    public record Summary(
            Tally companies,
            Tally boards,
            Tally sources,
            int scopesDeclared,
            Map<String, Integer> sourcesByState,
            List<String> companiesNotInFile,
            List<String> sourcesNotInFile,
            int sourcesFollowed) {

        public Summary {
            sourcesByState = Map.copyOf(sourcesByState);
            companiesNotInFile = List.copyOf(companiesNotInFile);
            sourcesNotInFile = List.copyOf(sourcesNotInFile);
        }

        /** Whether the import changed any row at all. */
        public boolean changedNothing() {
            return Stream.of(companies, boards, sources).allMatch(tally -> tally.inserted() + tally.updated() == 0)
                    && scopesDeclared == 0;
        }
    }
}
