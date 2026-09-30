package dev.jobradar.radar.adapter;

import dev.jobradar.harvest.fetch.ExchangeLog;
import dev.jobradar.harvest.fetch.FetchContext;
import dev.jobradar.harvest.fetch.Fetcher;
import dev.jobradar.harvest.run.RunId;
import dev.jobradar.radar.company.Board;
import dev.jobradar.radar.company.BoardScopes;
import dev.jobradar.radar.posting.Postings;
import java.util.List;
import java.util.Optional;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Finds the adapter that reads a board, and opens the requests of one board in one run. */
@Component
public class Adapters {

    private final List<BoardAdapter> adapters;
    private final Fetcher fetcher;
    private final ExchangeLog log;
    private final AttemptArchive archive;
    private final Postings postings;
    private final int postingPageCap;
    private final BoardScopes scopes;

    public Adapters(
            List<BoardAdapter> adapters,
            Fetcher fetcher,
            ExchangeLog log,
            AttemptArchive archive,
            Postings postings,
            BoardScopes scopes,
            @Value("${jobradar.scan.posting-pages-per-board:200}") int postingPageCap) {
        this.adapters = List.copyOf(adapters);
        this.fetcher = fetcher;
        this.log = log;
        this.archive = archive;
        this.postings = postings;
        this.postingPageCap = postingPageCap;
        this.scopes = scopes;
    }

    /** The adapter for this board; empty for a board the design can read but nobody has written the reader of. */
    public Optional<BoardAdapter> of(Board board) {
        List<BoardAdapter> matching = adapters.stream()
                .filter(adapter -> adapter.reads(board.kind(), board.provider()))
                .toList();
        if (matching.size() > 1) {
            throw new IllegalStateException("Several adapters claim board " + board.key() + ": " + matching);
        }
        return matching.stream().findFirst();
    }

    public BoardRequests requests(Board board, RunId run) {
        return new BoardRequests(
                board,
                new FetchContext(board.source(), run),
                fetcher,
                log,
                archive,
                postings,
                postingPageCap,
                scopes.inForce(board.id(), run));
    }
}
