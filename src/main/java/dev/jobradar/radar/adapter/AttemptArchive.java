package dev.jobradar.radar.adapter;

import dev.jobradar.harvest.archive.SnapshotId;
import dev.jobradar.harvest.archive.SnapshotStore;
import dev.jobradar.harvest.archive.StoredSnapshot;
import dev.jobradar.harvest.fetch.ExchangeLog;
import dev.jobradar.harvest.fetch.RecordedPage;
import dev.jobradar.harvest.run.AttemptId;
import dev.jobradar.harvest.source.SourceId;
import java.net.URI;
import java.nio.charset.Charset;
import java.nio.charset.IllegalCharsetNameException;
import java.nio.charset.UnsupportedCharsetException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import org.springframework.stereotype.Component;

/**
 * An attempt's exchanges as the archive holds them: what every adapter parses, whether the attempt ran a minute
 * ago or a month ago (ADR-0002, invariant 2).
 */
@Component
public class AttemptArchive {

    private final ExchangeLog log;
    private final SnapshotStore snapshots;

    public AttemptArchive(ExchangeLog log, SnapshotStore snapshots) {
        this.log = log;
        this.snapshots = snapshots;
    }

    /** The attempt's requests in the order they were made, each with its final answer. */
    public List<ArchivedExchange> exchanges(AttemptId attempt) {
        return exchanges(log.pages(attempt), this::body);
    }

    /**
     * The requests behind an attempt's pages. A page continues a request only when the redirect before it leads to
     * it: a redirect whose next hop was refused ends its request there, that redirect is the answer it got, and the
     * page after it starts another request. Without that test the next request's answer was read as this one's, and a
     * posting was described by another posting's page (ADR-0022 addendum of 2026-10-13).
     */
    static List<ArchivedExchange> exchanges(List<RecordedPage> pages, Function<RecordedPage, Body> reader) {
        List<ArchivedExchange> exchanges = new ArrayList<>();
        RecordedPage first = null;
        RecordedPage last = null;
        for (RecordedPage page : pages) {
            if (first != null && !last.leadsTo(page)) {
                exchanges.add(exchange(first, last, reader));
                first = null;
            }
            if (first == null) {
                first = page;
            }
            last = page;
            if (!page.isRedirect()) {
                exchanges.add(exchange(first, page, reader));
                first = null;
            }
        }
        if (first != null) {
            exchanges.add(exchange(first, last, reader));
        }
        return exchanges;
    }

    /**
     * In how many of the source's latest attempts in a row each of these pages was asked for: a page asked for run
     * after run never described its posting, since one that did is asked for again only when its listing says it
     * changed (ADR-0021 addendum of 2026-10-13).
     */
    public Map<URI, Integer> askedInARow(SourceId source, Collection<URI> pages, int attempts) {
        return log.askedInARow(source, pages, attempts);
    }

    private static ArchivedExchange exchange(
            RecordedPage first, RecordedPage answer, Function<RecordedPage, Body> reader) {
        return new ArchivedExchange(first.url(), first.method(), first.requestBody(), answer, reader);
    }

    /** The body of an answered page, decoded by that page's own Content-Type, then by the snapshot's. */
    Body body(RecordedPage page) {
        StoredSnapshot stored = snapshots.read(page.snapshot().orElseThrow());
        Optional<Charset> charset =
                page.charset().or(() -> stored.declaredCharset().flatMap(AttemptArchive::known));
        return new Body(stored.body(), charset, page.url());
    }

    /** The body a fetch just archived, for an adapter planning its next requests from it. */
    Body body(SnapshotId snapshot, URI address) {
        StoredSnapshot stored = snapshots.read(snapshot);
        return new Body(stored.body(), stored.declaredCharset().flatMap(AttemptArchive::known), address);
    }

    private static Optional<Charset> known(String name) {
        try {
            return Optional.of(Charset.forName(name));
        } catch (IllegalCharsetNameException | UnsupportedCharsetException e) {
            return Optional.empty();
        }
    }
}
