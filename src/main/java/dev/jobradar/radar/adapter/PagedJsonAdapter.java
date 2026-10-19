package dev.jobradar.radar.adapter;

import dev.jobradar.harvest.run.AttemptOutcome;
import dev.jobradar.radar.company.Board;
import dev.jobradar.radar.company.ExtractionKind;
import dev.jobradar.radar.posting.PostingDraft;
import dev.jobradar.radar.posting.Postings;
import dev.jobradar.radar.posting.SeenPosting;
import java.net.URI;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import tools.jackson.databind.JsonNode;

/**
 * A listing that is a search answering JSON a page at a time, with a total: the shape of most job search APIs an
 * employer's own site calls. Pages are read until the total is reached or a page adds nothing new; a posting whose
 * listing entry lacks the description has it read from its own detail, once, within the run's cap.
 */
public abstract class PagedJsonAdapter implements BoardAdapter {

    private static final int MAX_PAGES = 60;

    private final String provider;

    protected PagedJsonAdapter(String provider) {
        this.provider = Objects.requireNonNull(provider, "provider");
    }

    @Override
    public boolean reads(ExtractionKind kind, Optional<String> named) {
        return kind == ExtractionKind.ATS_FEED && named.filter(provider::equals).isPresent();
    }

    @Override
    public Collected collect(BoardRequests requests) {
        Board board = requests.board();
        Map<String, JsonNode> listed = new LinkedHashMap<>();
        long total = -1;
        for (int index = 0; index < Math.min(pagesReadable(), MAX_PAGES); index++) {
            Fetched fetched = requests.get(page(board, index), headers(), BoardRequests.LARGE);
            if (!(fetched instanceof Fetched.Received received)) {
                if (index == 0) {
                    return stopped(fetched);
                }
                break;
            }
            JsonNode page = received.body().json();
            if (index == 0) {
                total = total(page);
            }
            List<JsonNode> items = items(page);
            int before = listed.size();
            items.forEach(item -> listed.putIfAbsent(id(item), item));
            // Some searches drop an item from a page mid-way, so a short page ends the listing only when the listing
            // states no total; with one, reading goes on until it is reached or a page adds nothing.
            boolean reached = total >= 0 ? listed.size() >= total : items.size() < pageSize();
            if (items.isEmpty() || listed.size() == before || reached) {
                break;
            }
        }
        Map<String, Postings.Known> known = requests.known();
        for (Map.Entry<String, JsonNode> entry : listed.entrySet()) {
            Optional<URI> detail = detail(board, entry.getValue());
            Postings.Known already = known.get(entry.getKey());
            if (detail.isEmpty() || (already != null && already.described())) {
                continue;
            }
            if (!requests.mayReadPostingPage()) {
                break;
            }
            Fetched fetched = requests.postingPage(detail.get(), detailHeaders());
            if (fetched instanceof Fetched.Refused refused && refused.outcome() == AttemptOutcome.SKIPPED) {
                break;
            }
        }
        return Collected.READY;
    }

    @Override
    public Listing parse(Board board, List<ArchivedExchange> exchanges) {
        Map<URI, ArchivedExchange> byRequest = new HashMap<>();
        exchanges.forEach(exchange -> byRequest.putIfAbsent(exchange.requested(), exchange));
        Map<String, JsonNode> listed = new LinkedHashMap<>();
        Map<String, ArchivedExchange> pageOf = new HashMap<>();
        long total = -1;
        boolean cut = false;
        int pagesSeen = 0;
        for (int index = 0; index < MAX_PAGES; index++) {
            ArchivedExchange page = archivedPages(board, index).stream()
                    .map(byRequest::get)
                    .filter(Objects::nonNull)
                    .findFirst()
                    .orElse(null);
            if (page == null) {
                break;
            }
            pagesSeen++;
            if (!page.hasBody()) {
                cut = true;
                break;
            }
            JsonNode json = page.body().json();
            if (index == 0) {
                total = total(json);
            }
            for (JsonNode item : items(json)) {
                String id = id(item);
                listed.putIfAbsent(id, item);
                pageOf.putIfAbsent(id, page);
            }
        }
        if (pageOf.isEmpty() && total != 0) {
            throw new UnreadableListing("No listing page of " + board.key() + " could be read, total " + total);
        }
        List<SeenPosting> postings = new ArrayList<>();
        for (Map.Entry<String, JsonNode> entry : listed.entrySet()) {
            PostingDraft summary = draft(board, entry.getValue());
            ArchivedExchange page = pageOf.get(entry.getKey());
            Optional<URI> detailAddress = detail(board, entry.getValue());
            if (detailAddress.isEmpty()) {
                postings.add(
                        summarisesAPage()
                                ? SeenPosting.provisional(
                                        entry.getKey(), summary, page.requireSnapshot(), page.receivedAt())
                                : SeenPosting.read(entry.getKey(), summary, page.requireSnapshot(), page.receivedAt()));
                continue;
            }
            ArchivedExchange detail = byRequest.get(detailAddress.get());
            postings.add(
                    detail == null || !detail.hasBody()
                            ? SeenPosting.provisional(
                                    entry.getKey(), summary, page.requireSnapshot(), page.receivedAt())
                            : SeenPosting.read(
                                    entry.getKey(),
                                    described(summary, detail),
                                    detail.requireSnapshot(),
                                    detail.receivedAt()));
        }
        if (total < 0) {
            throw new UnreadableListing("The listing of " + board.key() + " states no total");
        }
        if (!cut && listed.size() >= total) {
            return whole(postings);
        }
        // Every page the source lets be read was read, and the total lies beyond them: the listing is a part of the
        // board by the source's own rule, not one cut short by a failure.
        boolean byRule = !cut && pagesReadable() < MAX_PAGES && pagesSeen == pagesReadable();
        return byRule ? Listing.structurallyPartial(postings) : Listing.truncated(postings);
    }

    /** The address of the listing's page with this index, counting from zero. */
    protected abstract URI page(Board board, int index);

    /**
     * How many pages the source lets be read: all of them unless its robots.txt or its terms close the rest. A listing
     * that stops there is partial by the source's rule, and its absences prove nothing (invariant 3).
     */
    protected int pagesReadable() {
        return MAX_PAGES;
    }

    /**
     * The addresses this page may have been asked under, the current one first: an attempt archived before an
     * adapter changed how it asks is still read back (invariant 2).
     */
    protected List<URI> archivedPages(Board board, int index) {
        return List.of(page(board, index));
    }

    /** How many postings a full page holds; a shorter page is the last. */
    protected abstract int pageSize();

    /** The listing's own statement of its size; an unrecognised page is an {@link UnreadableListing}. */
    protected abstract long total(JsonNode page);

    protected abstract List<JsonNode> items(JsonNode page);

    protected abstract String id(JsonNode item);

    protected abstract PostingDraft draft(Board board, JsonNode item);

    /** Where a posting's full description is, when its listing entry does not carry it. */
    protected Optional<URI> detail(Board board, JsonNode item) {
        return Optional.empty();
    }

    protected PostingDraft described(PostingDraft summary, ArchivedExchange detail) {
        throw new UnsupportedOperationException("This listing carries its postings whole");
    }

    /**
     * Whether an entry only summarises a posting whose page is elsewhere — on a site the listing links to, read by
     * following the link (ADR-0026) — so the summary never replaces what that page described.
     */
    protected boolean summarisesAPage() {
        return false;
    }

    /** A whole listing: complete for its query, unless the source republishes others and says it is not. */
    protected Listing whole(List<SeenPosting> postings) {
        return Listing.complete(postings);
    }

    protected Map<String, String> headers() {
        return Map.of("Accept", "application/json");
    }

    protected Map<String, String> detailHeaders() {
        return headers();
    }

    private static Collected stopped(Fetched fetched) {
        return switch (fetched) {
            case Fetched.Refused refused -> Collected.stopped(refused);
            case Fetched.Absent absent ->
                Collected.stopped(
                        new Fetched.Refused(AttemptOutcome.NOT_FOUND, "the listing answered " + absent.status()));
            case Fetched.Received received -> Collected.READY;
        };
    }
}
