package dev.jobradar.radar.adapter.peviitor;

import dev.jobradar.radar.adapter.Countries;
import dev.jobradar.radar.adapter.Json;
import dev.jobradar.radar.adapter.Links;
import dev.jobradar.radar.adapter.Listing;
import dev.jobradar.radar.adapter.PagedJsonAdapter;
import dev.jobradar.radar.adapter.UnreadableListing;
import dev.jobradar.radar.company.Board;
import dev.jobradar.radar.posting.PostingDraft;
import dev.jobradar.radar.posting.PostingField;
import dev.jobradar.radar.posting.SeenPosting;
import java.net.URI;
import java.util.List;
import org.jsoup.parser.Parser;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/**
 * peviitor.ro's search API, an aggregator of other boards and company sites: a posting is known by the address it
 * points at, and carries no description and no publication date — its date is when peviitor scraped it, never when
 * the posting was published (ADR-0016 rule 4), so it is not read as one. It republishes others, so it is never
 * evidence of absence (ADR-0024 §4).
 */
@Component
class PeviitorAdapter extends PagedJsonAdapter {

    private static final int PAGE = 12;

    PeviitorAdapter() {
        super("peviitor");
    }

    @Override
    protected URI page(Board board, int index) {
        String address = board.address().toString();
        return URI.create(address + (address.contains("?") ? "&" : "?") + "page=" + (index + 1));
    }

    @Override
    protected int pageSize() {
        return PAGE;
    }

    @Override
    protected long total(JsonNode page) {
        JsonNode found = page.path("response").path("numFound");
        if (!found.isNumber()) {
            throw new UnreadableListing("A peviitor search without numFound: " + Json.excerpt(page));
        }
        return found.asLong();
    }

    @Override
    protected List<JsonNode> items(JsonNode page) {
        return Json.array(page, "response", "docs");
    }

    @Override
    protected String id(JsonNode item) {
        return Json.require(item, "url");
    }

    @Override
    protected PostingDraft draft(Board board, JsonNode item) {
        List<String> locations =
                Json.texts(item, "location").isEmpty() ? Json.texts(item, "city") : Json.texts(item, "location");
        return PostingDraft.titled(Parser.unescapeEntities(Json.require(item, "title"), false))
                .withUrl(Json.text(item, "url").flatMap(Links::absolute).orElse(null))
                .withLocations(locations)
                .withCountry(Countries.single(locations).orElse(null))
                .withEmployer(Json.text(item, "company").orElse(null))
                .withField(
                        PostingField.WORKPLACE,
                        Json.text(item, "workmode")
                                .or(() -> Json.text(item, "remote"))
                                .orElse(null));
    }

    // Its entries are the employers' and other boards' postings in brief: the page each links to says the rest.
    @Override
    protected boolean summarisesAPage() {
        return true;
    }

    @Override
    protected Listing whole(List<SeenPosting> postings) {
        return Listing.structurallyPartial(postings);
    }
}
