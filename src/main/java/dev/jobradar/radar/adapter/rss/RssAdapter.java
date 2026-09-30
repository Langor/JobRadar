package dev.jobradar.radar.adapter.rss;

import dev.jobradar.harvest.run.AttemptOutcome;
import dev.jobradar.radar.adapter.ArchivedExchange;
import dev.jobradar.radar.adapter.BoardAdapter;
import dev.jobradar.radar.adapter.BoardRequests;
import dev.jobradar.radar.adapter.Collected;
import dev.jobradar.radar.adapter.Dates;
import dev.jobradar.radar.adapter.Fetched;
import dev.jobradar.radar.adapter.Html;
import dev.jobradar.radar.adapter.Links;
import dev.jobradar.radar.adapter.Listing;
import dev.jobradar.radar.adapter.UnreadableListing;
import dev.jobradar.radar.company.Board;
import dev.jobradar.radar.company.ExtractionKind;
import dev.jobradar.radar.posting.PostingDraft;
import dev.jobradar.radar.posting.PostingField;
import dev.jobradar.radar.posting.SeenPosting;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.parser.Parser;
import org.springframework.stereotype.Component;

/**
 * Any RSS channel of postings (ADR-0013 §1). A channel carries the latest ten or twenty items, never a board, so it
 * is never evidence of absence. A title written as {@code Employer: Role}, as job boards write them, names the
 * employer; region and country elements, where a board adds them, say where a remote posting may be taken from.
 */
@Component
class RssAdapter implements BoardAdapter {

    @Override
    public boolean reads(ExtractionKind kind, Optional<String> provider) {
        return kind == ExtractionKind.RSS && provider.isEmpty();
    }

    @Override
    public Collected collect(BoardRequests requests) {
        Fetched fetched = requests.get(
                requests.board().address(), Map.of("Accept", "application/rss+xml"), BoardRequests.ORDINARY);
        return switch (fetched) {
            case Fetched.Received received -> Collected.READY;
            case Fetched.Absent absent ->
                Collected.stopped(
                        new Fetched.Refused(AttemptOutcome.NOT_FOUND, "the feed answered " + absent.status()));
            case Fetched.Refused refused -> Collected.stopped(refused);
        };
    }

    @Override
    public Listing parse(Board board, List<ArchivedExchange> exchanges) {
        ArchivedExchange feed = exchanges.stream()
                .filter(ArchivedExchange::hasBody)
                .reduce((a, b) -> b)
                .orElseThrow(() -> new UnreadableListing("No feed of " + board.key() + " in the archive"));
        Document xml = Jsoup.parse(feed.body().text(), "", Parser.xmlParser());
        if (xml.selectFirst("rss > channel") == null) {
            throw new UnreadableListing(
                    "Not an RSS channel at " + board.key() + ": " + feed.body().describe());
        }
        List<SeenPosting> postings = new ArrayList<>();
        for (Element item : xml.select("channel > item")) {
            String title = text(item, "title").orElseThrow(() -> new UnreadableListing("An RSS item without title"));
            String link = text(item, "link")
                    .or(() -> text(item, "guid"))
                    .orElseThrow(() -> new UnreadableListing("An RSS item without a link: " + title));
            int colon = title.indexOf(": ");
            List<String> scope = new ArrayList<>();
            text(item, "region").ifPresent(scope::add);
            text(item, "country").map(RssAdapter::withoutFlags).ifPresent(scope::add);
            PostingDraft draft = PostingDraft.titled(colon > 0 ? title.substring(colon + 2) : title)
                    .withUrl(Links.absolute(link).orElse(null))
                    .withEmployer(colon > 0 ? title.substring(0, colon) : null)
                    .withDescription(text(item, "description").map(Html::text).orElse(null))
                    .withPublished(text(item, "pubDate").flatMap(Dates::parse), PostingDraft.DateSource.PROVIDER_FIELD)
                    .withField(PostingField.EMPLOYMENT_TYPE, text(item, "type").orElse(null))
                    .withField(PostingField.REMOTE_SCOPE, scope.isEmpty() ? null : String.join("; ", scope));
            postings.add(SeenPosting.read(
                    text(item, "guid").orElse(link), draft, feed.requireSnapshot(), feed.receivedAt()));
        }
        return Listing.structurallyPartial(postings);
    }

    private static Optional<String> text(Element parent, String child) {
        Element element = parent.selectFirst("> " + child);
        return Optional.ofNullable(element)
                .map(Element::text)
                .map(String::strip)
                .filter(text -> !text.isEmpty());
    }

    // Flag emoji before each country name are decoration, and they are not word characters to match against.
    private static String withoutFlags(String countries) {
        return countries
                .replaceAll("[\\x{1F1E6}-\\x{1F1FF}]", "")
                .replaceAll("\\s+", " ")
                .strip();
    }
}
