package dev.jobradar.radar.adapter.luxoft;

import dev.jobradar.harvest.run.AttemptOutcome;
import dev.jobradar.radar.adapter.ArchivedExchange;
import dev.jobradar.radar.adapter.BoardAdapter;
import dev.jobradar.radar.adapter.BoardRequests;
import dev.jobradar.radar.adapter.Collected;
import dev.jobradar.radar.adapter.Fetched;
import dev.jobradar.radar.adapter.JobPostingMarkup;
import dev.jobradar.radar.adapter.Json;
import dev.jobradar.radar.adapter.Links;
import dev.jobradar.radar.adapter.Listing;
import dev.jobradar.radar.adapter.UnreadableListing;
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
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Luxoft's server-rendered listing, where each card carries its posting as a JSON {@code data-job} attribute, paged
 * by {@code page}; the posting page carries schema.org JSON-LD with the description and the publication date
 * (source-research.md). The listing states no total, so it ends at a page that adds no posting, or at a 404 for the
 * page after one that held cards: that is how the site answers past its last page, in every run archived. Any other
 * answer there leaves the listing truncated, and so does a 404 the last page read contradicts by linking a later page.
 */
@Component
class LuxoftAdapter implements BoardAdapter {

    private static final int MAX_PAGES = 20;
    private static final int NO_SUCH_PAGE = 404;
    private static final Pattern PAGE_OF_A_LINK = Pattern.compile("[?&]page=(\\d{1,4})(?:&|$)");
    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Override
    public boolean reads(ExtractionKind kind, Optional<String> provider) {
        return kind == ExtractionKind.EMBEDDED_JSON
                && provider.filter("luxoft"::equals).isPresent();
    }

    @Override
    public Collected collect(BoardRequests requests) {
        Board board = requests.board();
        Map<String, Card> cards = new LinkedHashMap<>();
        for (int index = 1; index <= MAX_PAGES; index++) {
            Fetched fetched = requests.get(page(board, index), Map.of("Accept", "text/html"), BoardRequests.LARGE);
            if (!(fetched instanceof Fetched.Received received)) {
                if (index == 1) {
                    return fetched instanceof Fetched.Refused refused
                            ? Collected.stopped(refused)
                            : Collected.stopped(new Fetched.Refused(AttemptOutcome.NOT_FOUND, "no listing"));
                }
                break;
            }
            int before = cards.size();
            cards(received.body().html()).forEach(card -> cards.putIfAbsent(card.id(), card));
            if (cards.size() == before) {
                break;
            }
        }
        Map<String, Postings.Known> known = requests.known();
        for (Card card : cards.values()) {
            Postings.Known already = known.get(card.id());
            if (already != null && already.described()) {
                continue;
            }
            if (!requests.mayReadPostingPage()) {
                break;
            }
            Fetched page = requests.postingPage(card.url(), Map.of("Accept", "text/html"));
            if (page instanceof Fetched.Refused refused && refused.outcome() == AttemptOutcome.SKIPPED) {
                break;
            }
        }
        return Collected.READY;
    }

    @Override
    public Listing parse(Board board, List<ArchivedExchange> exchanges) {
        Map<URI, ArchivedExchange> byRequest = new HashMap<>();
        exchanges.forEach(exchange -> byRequest.putIfAbsent(exchange.requested(), exchange));
        Map<String, Card> cards = new LinkedHashMap<>();
        Map<String, ArchivedExchange> pageOf = new HashMap<>();
        boolean ended = false;
        Document lastWithCards = null;
        for (int index = 1; index <= MAX_PAGES; index++) {
            ArchivedExchange listing = byRequest.get(page(board, index));
            if (listing == null) {
                break;
            }
            if (!listing.hasBody()) {
                ended = listing.status() == NO_SUCH_PAGE
                        && lastWithCards != null
                        && !linksPageAfter(lastWithCards, index - 1);
                break;
            }
            Document html = listing.body().html();
            int before = cards.size();
            for (Card card : cards(html)) {
                cards.putIfAbsent(card.id(), card);
                pageOf.putIfAbsent(card.id(), listing);
            }
            if (cards.size() == before) {
                ended = true;
                break;
            }
            lastWithCards = html;
        }
        if (cards.isEmpty()) {
            throw new UnreadableListing("No posting cards on the listing of " + board.key());
        }
        List<SeenPosting> postings = new ArrayList<>();
        for (Card card : cards.values()) {
            ArchivedExchange page = byRequest.get(card.url());
            ArchivedExchange listing = pageOf.get(card.id());
            Optional<JobPostingMarkup.Marked> marked = page == null || !page.hasBody()
                    ? Optional.empty()
                    : JobPostingMarkup.read(page.body().html());
            if (marked.isEmpty()) {
                postings.add(SeenPosting.provisional(
                        card.id(), card.summary(), listing.requireSnapshot(), listing.receivedAt()));
                continue;
            }
            PostingDraft draft = marked.get().draft().withUrl(card.url());
            if (draft.locations().isEmpty()) {
                draft = draft.withLocations(card.summary().locations());
            }
            postings.add(SeenPosting.read(card.id(), draft, page.requireSnapshot(), page.receivedAt()));
        }
        return ended ? Listing.complete(postings) : Listing.truncated(postings);
    }

    private static URI page(Board board, int index) {
        return URI.create(board.address() + "&page=" + index);
    }

    /**
     * Whether a page's own pagination links a page past this number. It is read only to refuse an end: a page whose
     * pagination is gone or renamed links nothing, and the 404 stands by itself as it did before the guard.
     */
    private static boolean linksPageAfter(Document listing, int number) {
        for (Element link : listing.select(".pagination a[href]")) {
            Matcher page = PAGE_OF_A_LINK.matcher(link.attr("href"));
            if (page.find() && Integer.parseInt(page.group(1)) > number) {
                return true;
            }
        }
        return false;
    }

    private static List<Card> cards(Document listing) {
        List<Card> cards = new ArrayList<>();
        for (Element element : listing.select("[data-job]")) {
            JsonNode job;
            try {
                job = JSON.readTree(element.attr("data-job"));
            } catch (JacksonException e) {
                throw new UnreadableListing("A Luxoft card whose data-job is not JSON: " + element.attr("data-job"), e);
            }
            String path = Json.require(job, "url");
            URI url = Links.resolve(URI.create(listing.location()), path)
                    .orElseThrow(() -> new UnreadableListing("A Luxoft card with an unusable address: " + path));
            List<String> locations = new ArrayList<>();
            Json.text(job, "city").ifPresent(locations::add);
            Json.text(job, "location")
                    .filter(country -> !locations.contains(country))
                    .ifPresent(locations::add);
            PostingDraft summary = PostingDraft.titled(Json.require(job, "title"))
                    .withUrl(url)
                    .withLocations(List.of(String.join(", ", locations)))
                    .withEmployer("Luxoft");
            cards.add(new Card(path, url, summary));
        }
        return cards;
    }

    private record Card(String id, URI url, PostingDraft summary) {}
}
