package dev.jobradar.radar.adapter;

import dev.jobradar.harvest.run.AttemptOutcome;
import dev.jobradar.radar.company.Board;
import dev.jobradar.radar.company.ExtractionKind;
import java.net.URI;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * An adapter whose listing is one request: the whole board, or the board's scope, in one response. The shared
 * part is the collecting and the loud failure; reading the response is each provider's.
 */
public abstract class FeedAdapter implements BoardAdapter {

    private final String provider;

    protected FeedAdapter(String provider) {
        this.provider = Objects.requireNonNull(provider, "provider");
    }

    @Override
    public boolean reads(ExtractionKind kind, Optional<String> named) {
        return kind == ExtractionKind.ATS_FEED && named.filter(provider::equals).isPresent();
    }

    @Override
    public Collected collect(BoardRequests requests) {
        Fetched fetched = requests.get(listing(requests.board()), headers(), BoardRequests.LARGE);
        return switch (fetched) {
            case Fetched.Received received -> Collected.READY;
            case Fetched.Absent absent ->
                Collected.stopped(
                        new Fetched.Refused(AttemptOutcome.NOT_FOUND, "the listing answered " + absent.status()));
            case Fetched.Refused refused -> Collected.stopped(refused);
        };
    }

    @Override
    public Listing parse(Board board, List<ArchivedExchange> exchanges) {
        ArchivedExchange listing = exchanges.stream()
                .filter(ArchivedExchange::hasBody)
                .reduce((first, second) -> second)
                .orElseThrow(() -> new UnreadableListing("No listing of " + board.key() + " in the archive"));
        return read(board, listing);
    }

    /** The one address the listing is at, built from the board's address. */
    protected URI listing(Board board) {
        return board.address();
    }

    protected Map<String, String> headers() {
        return Map.of("Accept", "application/json");
    }

    /** Reads the listing's body into postings; a structure not recognised is an {@link UnreadableListing}. */
    protected abstract Listing read(Board board, ArchivedExchange listing);

    /** Adds a query parameter the board's address does not carry already. */
    protected static URI withQuery(URI address, String parameter) {
        String name = parameter.substring(0, parameter.indexOf('='));
        String query = address.getRawQuery();
        if (query != null && (query.startsWith(name + "=") || query.contains("&" + name + "="))) {
            return address;
        }
        String joined = query == null ? parameter : query + "&" + parameter;
        return URI.create(
                address.getScheme() + "://" + address.getRawAuthority() + address.getRawPath() + "?" + joined);
    }
}
