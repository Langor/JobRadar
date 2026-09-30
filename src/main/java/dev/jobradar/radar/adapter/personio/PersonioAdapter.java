package dev.jobradar.radar.adapter.personio;

import dev.jobradar.radar.adapter.ArchivedExchange;
import dev.jobradar.radar.adapter.Countries;
import dev.jobradar.radar.adapter.Dates;
import dev.jobradar.radar.adapter.FeedAdapter;
import dev.jobradar.radar.adapter.Html;
import dev.jobradar.radar.adapter.Listing;
import dev.jobradar.radar.adapter.UnreadableListing;
import dev.jobradar.radar.company.Board;
import dev.jobradar.radar.posting.PostingDraft;
import dev.jobradar.radar.posting.PostingField;
import dev.jobradar.radar.posting.SeenPosting;
import java.net.URI;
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
 * Personio's XML feed: the whole board, descriptions as HTML sections. A subsidiary sits where a country might be
 * expected — the prototype's example of provider knowledge (ADR-0002) — so it is read as the employer, not a place.
 */
@Component
class PersonioAdapter extends FeedAdapter {

    PersonioAdapter() {
        super("personio");
    }

    @Override
    protected URI listing(Board board) {
        return withQuery(board.address(), "language=en");
    }

    @Override
    protected Map<String, String> headers() {
        return Map.of("Accept", "application/xml");
    }

    @Override
    protected Listing read(Board board, ArchivedExchange listing) {
        Document xml = Jsoup.parse(listing.body().text(), "", Parser.xmlParser());
        if (xml.selectFirst("workzag-jobs") == null) {
            throw new UnreadableListing("Not a Personio feed for " + board.key() + ": "
                    + listing.body().describe());
        }
        List<SeenPosting> postings = new ArrayList<>();
        for (Element position : xml.select("position")) {
            String id = text(position, "id").orElseThrow(() -> new UnreadableListing("A Personio position without id"));
            List<String> locations = new ArrayList<>();
            text(position, "office").ifPresent(locations::add);
            position.select("additionalOffices > office").forEach(office -> locations.add(office.text()));
            StringBuilder description = new StringBuilder();
            for (Element section : position.select("jobDescriptions > jobDescription")) {
                text(section, "name").ifPresent(name -> description.append(name).append('\n'));
                text(section, "value")
                        .map(Html::text)
                        .ifPresent(value -> description.append(value).append("\n\n"));
            }
            PostingDraft draft = PostingDraft.titled(text(position, "name")
                            .orElseThrow(() -> new UnreadableListing("A Personio position without a name")))
                    .withUrl(URI.create("https://" + board.address().getHost() + "/job/" + id + "?language=en"))
                    .withLocations(locations)
                    .withCountry(Countries.single(locations).orElse(null))
                    .withDescription(description.toString())
                    .withEmployer(text(position, "subcompany").orElse(null))
                    .withPublished(
                            text(position, "createdAt").flatMap(Dates::parse), PostingDraft.DateSource.PROVIDER_FIELD)
                    .withField(
                            PostingField.EMPLOYMENT_TYPE,
                            text(position, "employmentType").orElse(null))
                    .withField(
                            PostingField.SENIORITY, text(position, "seniority").orElse(null))
                    .withField(
                            PostingField.DEPARTMENT,
                            text(position, "department").orElse(null));
            postings.add(SeenPosting.read(id, draft, listing.requireSnapshot(), listing.receivedAt()));
        }
        return Listing.complete(postings);
    }

    private static Optional<String> text(Element parent, String child) {
        Element element = parent.selectFirst("> " + child);
        return Optional.ofNullable(element)
                .map(Element::text)
                .map(String::strip)
                .filter(text -> !text.isEmpty());
    }
}
