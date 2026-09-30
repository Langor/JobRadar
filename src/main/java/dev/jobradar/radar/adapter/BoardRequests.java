package dev.jobradar.radar.adapter;

import dev.jobradar.harvest.fetch.ConditionalValidators;
import dev.jobradar.harvest.fetch.ExchangeLog;
import dev.jobradar.harvest.fetch.FetchContext;
import dev.jobradar.harvest.fetch.FetchRequest;
import dev.jobradar.harvest.fetch.FetchResult;
import dev.jobradar.harvest.fetch.FetchTimeouts;
import dev.jobradar.harvest.fetch.Fetcher;
import dev.jobradar.harvest.fetch.HttpMethod;
import dev.jobradar.harvest.run.AttemptOutcome;
import dev.jobradar.radar.company.Board;
import dev.jobradar.radar.company.Scope;
import dev.jobradar.radar.posting.Postings;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * The requests of one board in one run: every request an adapter makes goes through here to Harvesting, and every
 * body it plans from is read back from the archive, never from the response in flight (invariant 2). It also
 * counts posting pages against the run's cap, so a first encounter with a large sitemap spreads over several runs
 * (ADR-0021 §4).
 */
public class BoardRequests {

    /** Enough for a feed or a posting page from a live host. */
    public static final FetchTimeouts ORDINARY =
            new FetchTimeouts(Duration.ofSeconds(10), Duration.ofSeconds(30), Duration.ofSeconds(90));

    /** For a whole-board feed of a large employer, which streams megabytes. */
    public static final FetchTimeouts LARGE =
            new FetchTimeouts(Duration.ofSeconds(10), Duration.ofSeconds(60), Duration.ofSeconds(240));

    private final Board board;
    private final FetchContext context;
    private final Fetcher fetcher;
    private final ExchangeLog log;
    private final AttemptArchive archive;
    private final Postings postings;
    private final int postingPageCap;
    private final Optional<Scope> scope;
    private int postingPagesRead;
    private Map<String, Postings.Known> known;

    BoardRequests(
            Board board,
            FetchContext context,
            Fetcher fetcher,
            ExchangeLog log,
            AttemptArchive archive,
            Postings postings,
            int postingPageCap,
            Optional<Scope> scope) {
        this.board = Objects.requireNonNull(board, "board");
        this.context = Objects.requireNonNull(context, "context");
        this.fetcher = fetcher;
        this.log = log;
        this.archive = archive;
        this.postings = postings;
        this.postingPageCap = postingPageCap;
        this.scope = Objects.requireNonNull(scope, "scope");
    }

    public Board board() {
        return board;
    }

    /**
     * The countries the board's scope in force for this run names, which a listing that is a query narrows to;
     * empty when the scope does not restrict countries.
     */
    public List<String> scopeCountries() {
        return scope.map(Scope::countries).orElse(List.of());
    }

    /** A GET, conditional when the archive holds an earlier answer to the same request. */
    public Fetched get(URI url, Map<String, String> headers, FetchTimeouts timeouts) {
        ConditionalValidators validators = log.validatorsFor(context.source(), HttpMethod.GET, url, new byte[0]);
        return send(new FetchRequest(HttpMethod.GET, url, headers, new byte[0], timeouts, validators, true));
    }

    public Fetched get(URI url) {
        return get(url, Map.of(), ORDINARY);
    }

    /** A POST that only queries, and so is safe to repeat (ADR-0022 addendum). */
    public Fetched post(URI url, Map<String, String> headers, String body, FetchTimeouts timeouts) {
        return send(new FetchRequest(
                HttpMethod.POST,
                url,
                headers,
                body.getBytes(StandardCharsets.UTF_8),
                timeouts,
                ConditionalValidators.none(),
                true));
    }

    /**
     * A posting's own page, counted against the run's cap. Returns empty-handed once the cap is reached; the
     * page is read in a later run.
     */
    public Fetched postingPage(URI url, Map<String, String> headers) {
        if (!mayReadPostingPage()) {
            throw new IllegalStateException("The cap on posting pages is reached; ask mayReadPostingPage first");
        }
        postingPagesRead++;
        return get(url, headers, ORDINARY);
    }

    public boolean mayReadPostingPage() {
        return postingPagesRead < postingPageCap;
    }

    /** What is already recorded for this board, by the provider's posting identifier. */
    public Map<String, Postings.Known> known() {
        if (known == null) {
            known = Map.copyOf(postings.known(board.id()));
        }
        return known;
    }

    private Fetched send(FetchRequest request) {
        FetchResult result = fetcher.fetch(request, context);
        return switch (result) {
            case FetchResult.Archived archived ->
                new Fetched.Received(archive.body(archived.snapshot(), request.url()), false);
            case FetchResult.NotModified notModified ->
                new Fetched.Received(archive.body(notModified.previousSnapshot(), request.url()), true);
            case FetchResult.NotFound notFound -> new Fetched.Absent(notFound.httpStatus());
            case FetchResult.BlockedByRobots blocked ->
                new Fetched.Refused(AttemptOutcome.BLOCKED_BY_ROBOTS, "robots.txt disallows " + request.url());
            case FetchResult.Failed failed ->
                new Fetched.Refused(
                        AttemptOutcome.TRANSIENT_ERROR,
                        failed.kind().name().toLowerCase(Locale.ROOT) + ": " + failed.detail());
            case FetchResult.Skipped skipped ->
                new Fetched.Refused(AttemptOutcome.SKIPPED, "the host failed too often in this run");
        };
    }
}
