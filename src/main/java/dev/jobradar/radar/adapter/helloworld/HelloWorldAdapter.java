package dev.jobradar.radar.adapter.helloworld;

import dev.jobradar.harvest.run.AttemptOutcome;
import dev.jobradar.radar.adapter.ArchivedExchange;
import dev.jobradar.radar.adapter.BoardAdapter;
import dev.jobradar.radar.adapter.BoardRequests;
import dev.jobradar.radar.adapter.Collected;
import dev.jobradar.radar.adapter.Fetched;
import dev.jobradar.radar.adapter.Html;
import dev.jobradar.radar.adapter.JobPostingMarkup;
import dev.jobradar.radar.adapter.Links;
import dev.jobradar.radar.adapter.Listing;
import dev.jobradar.radar.adapter.UnreadableListing;
import dev.jobradar.radar.company.Board;
import dev.jobradar.radar.company.ExtractionKind;
import dev.jobradar.radar.posting.PostingDraft;
import dev.jobradar.radar.posting.PostingField;
import dev.jobradar.radar.posting.Postings;
import dev.jobradar.radar.posting.SeenPosting;
import java.net.URI;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.springframework.stereotype.Component;

/**
 * HelloWorld, a board of technology postings in Serbia, through its server-rendered search: thirty cards a page, paged
 * by an offset in the path, under a heading that states how many postings the search holds. The posting page carries
 * schema.org JSON-LD whose description is one sentence of the board's own, and the text whole in an element the markup
 * reader takes in its place (source-research.md, 25 November 2026). The board's sitemap stopped in October 2025.
 *
 * <p>A remote posting's markup names no place; its card says where the employer is. "Inostranstvo", abroad, is an
 * employer outside Serbia hiring through a Serbian board, taken as open to anyone as a remote board's posting that
 * names no country is, unless its own text narrows it; any other remote card is the Serbian market's, open to Serbia
 * (the owner's decision of 2026-11-25, ADR-0024 addendum of that date).
 */
@Component
class HelloWorldAdapter implements BoardAdapter {

    private static final int PAGE = 30;
    private static final int MAX_PAGES = 20;
    private static final Pattern TOTAL = Pattern.compile("\\((\\d{1,6})\\s+oglas[a-z]*\\)");
    private static final Pattern POSTING_PATH = Pattern.compile("^/posao/[^/]+/[^/]+/(\\d+)$");
    private static final String ABROAD = "inostranstvo";
    private static final Pattern REMOTE = Pattern.compile("\\b(?:rad od kuce|remote)\\b");

    @Override
    public boolean reads(ExtractionKind kind, Optional<String> provider) {
        return kind == ExtractionKind.CSS
                && provider.filter("helloworld"::equals).isPresent();
    }

    @Override
    public Collected collect(BoardRequests requests) {
        Board board = requests.board();
        Map<String, Card> cards = new LinkedHashMap<>();
        for (int index = 0; index < MAX_PAGES; index++) {
            Fetched fetched = requests.get(page(board, index), Map.of("Accept", "text/html"), BoardRequests.LARGE);
            if (!(fetched instanceof Fetched.Received received)) {
                if (index == 0) {
                    return fetched instanceof Fetched.Refused refused
                            ? Collected.stopped(refused)
                            : Collected.stopped(new Fetched.Refused(AttemptOutcome.NOT_FOUND, "no listing"));
                }
                break;
            }
            Document html = received.body().html();
            int before = cards.size();
            cards(html).forEach(card -> cards.putIfAbsent(card.id(), card));
            if (cards.size() == before || cards.size() >= total(html)) {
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
        int total = -1;
        boolean cut = true;
        for (int index = 0; index < MAX_PAGES; index++) {
            ArchivedExchange listing = byRequest.get(page(board, index));
            if (listing == null || !listing.hasBody()) {
                break;
            }
            Document html = listing.body().html();
            if (index == 0) {
                total = total(html);
            }
            int before = cards.size();
            for (Card card : cards(html)) {
                cards.putIfAbsent(card.id(), card);
                pageOf.putIfAbsent(card.id(), listing);
            }
            if (cards.size() >= total) {
                cut = false;
                break;
            }
            if (cards.size() == before) {
                break;
            }
        }
        if (total < 0) {
            throw new UnreadableListing("The first listing page of " + board.key() + " was not read");
        }
        if (cards.isEmpty() && total > 0) {
            throw new UnreadableListing("No posting cards on the listing of " + board.key() + ", total " + total);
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
            PostingDraft draft = remote(marked.get().draft().withUrl(card.url()), card.place());
            postings.add(SeenPosting.read(card.id(), draft, page.requireSnapshot(), page.receivedAt()));
        }
        return cut ? Listing.truncated(postings) : Listing.complete(postings);
    }

    // The first page is the board's own address; the next ones put the offset of their first card in the path.
    private static URI page(Board board, int index) {
        if (index == 0) {
            return board.address();
        }
        URI first = board.address();
        String query = first.getRawQuery() == null ? "" : "?" + first.getRawQuery();
        return URI.create(first.getScheme() + "://" + first.getRawAuthority() + first.getRawPath() + "/stranica/"
                + index * PAGE + query);
    }

    private static int total(Document listing) {
        for (Element heading : listing.select("h2")) {
            Matcher total = TOTAL.matcher(heading.text());
            if (total.find()) {
                return Integer.parseInt(total.group(1));
            }
        }
        throw new UnreadableListing("A listing page without the number of postings: " + listing.location());
    }

    private static List<Card> cards(Document listing) {
        List<Card> cards = new ArrayList<>();
        for (Element title : listing.select("h3 > a[data-job-id][href]")) {
            String href = title.attr("href");
            URI url = Links.resolve(URI.create(listing.location()), href.replaceFirst("[?#].*$", ""))
                    .orElseThrow(() -> new UnreadableListing("A card with an unusable address: " + href));
            Matcher path = POSTING_PATH.matcher(url.getRawPath());
            if (!path.matches()) {
                throw new UnreadableListing("A card whose address is not a posting's: " + href);
            }
            Element card = container(title);
            String place = Optional.ofNullable(card.selectFirst("i.la-map-marker + p"))
                    .map(Html::text)
                    .orElseThrow(() -> new UnreadableListing("A card without its place: " + href));
            PostingDraft summary = remote(
                    PostingDraft.titled(Html.text(title))
                            .withUrl(url)
                            .withEmployer(Optional.ofNullable(card.selectFirst("h4 a"))
                                    .map(Html::text)
                                    .filter(name -> !name.isBlank())
                                    .orElse(null)),
                    place);
            cards.add(new Card(path.group(1), url, place, summary));
        }
        return cards;
    }

    // The card is the nearest element around the title that also holds the place.
    private static Element container(Element title) {
        Element around = title.parent();
        while (around != null && around.selectFirst("i.la-map-marker") == null) {
            around = around.parent();
        }
        if (around == null) {
            throw new UnreadableListing("A card without its place: " + title.attr("href"));
        }
        return around;
    }

    // The card's place says whether the posting is remote, "Rad od kuće" or "Remote", and where it may be taken from.
    private static PostingDraft remote(PostingDraft draft, String place) {
        PostingDraft placed = draft.locations().isEmpty() ? draft.withLocations(List.of(place)) : draft;
        String folded = Normalizer.normalize(place, Normalizer.Form.NFD)
                .replaceAll("\\p{M}", "")
                .toLowerCase(Locale.ROOT);
        if (!REMOTE.matcher(folded).find()) {
            return placed;
        }
        boolean abroad = folded.contains(ABROAD);
        placed = placed.withField(PostingField.WORKPLACE, "remote")
                .withField(PostingField.REMOTE_SCOPE, abroad ? "Worldwide" : "Serbia");
        return abroad || placed.country().isPresent() ? placed : placed.withCountry("RS");
    }

    private record Card(String id, URI url, String place, PostingDraft summary) {}
}
