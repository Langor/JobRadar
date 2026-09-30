package dev.jobradar.radar.adapter.beesite;

import dev.jobradar.radar.adapter.ArchivedExchange;
import dev.jobradar.radar.adapter.Countries;
import dev.jobradar.radar.adapter.Dates;
import dev.jobradar.radar.adapter.Html;
import dev.jobradar.radar.adapter.Json;
import dev.jobradar.radar.adapter.PagedJsonAdapter;
import dev.jobradar.radar.adapter.UnreadableListing;
import dev.jobradar.radar.company.Board;
import dev.jobradar.radar.posting.PostingDraft;
import dev.jobradar.radar.posting.PostingField;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/**
 * Deutsche Bank's job API, which its careers site's own script calls: a GET whose query is a JSON document. The
 * listing states the count of every match; each posting's text is a document of its own.
 */
@Component
class BeeSiteAdapter extends PagedJsonAdapter {

    private static final int PAGE = 100;
    // Romania, as the vendor's country lookup numbers it (source-research.md); the board is the Romanian search.
    private static final int ROMANIA = 176;
    private static final String FIELDS =
            "\"PositionID\",\"PositionTitle\",\"PositionURI\",\"PositionLocation.CountryName\","
                    + "\"PositionLocation.CityName\",\"PublicationStartDate\",\"PositionOfferingType.Name\","
                    + "\"PositionSchedule.Name\"";

    BeeSiteAdapter() {
        super("beesite");
    }

    @Override
    protected URI page(Board board, int index) {
        String query = "{\"LanguageCode\":\"EN\",\"SearchParameters\":{\"FirstItem\":" + (index * PAGE + 1)
                + ",\"CountItem\":" + PAGE + ",\"MatchedObjectDescriptor\":[" + FIELDS + "],"
                + "\"Sort\":[{\"Criterion\":\"PublicationStartDate\",\"Direction\":\"DESC\"}]},"
                + "\"SearchCriteria\":[{\"CriterionName\":\"PositionLocation.Country\",\"CriterionValue\":[" + ROMANIA
                + "]}]}";
        return URI.create(board.address() + "?data=" + URLEncoder.encode(query, StandardCharsets.UTF_8));
    }

    @Override
    protected int pageSize() {
        return PAGE;
    }

    @Override
    protected long total(JsonNode page) {
        JsonNode count = page.path("SearchResult").path("SearchResultCountAll");
        if (!count.isNumber()) {
            throw new UnreadableListing("A job search without SearchResultCountAll: " + Json.excerpt(page));
        }
        return count.asLong();
    }

    @Override
    protected List<JsonNode> items(JsonNode page) {
        return Json.array(page, "SearchResult", "SearchResultItems");
    }

    @Override
    protected String id(JsonNode item) {
        return Json.require(item, "MatchedObjectId");
    }

    @Override
    protected PostingDraft draft(Board board, JsonNode item) {
        JsonNode position = item.path("MatchedObjectDescriptor");
        List<String> locations = new ArrayList<>();
        Optional<String> country = Optional.empty();
        for (JsonNode place : Json.optionalArray(position, "PositionLocation")) {
            List<String> parts = new ArrayList<>();
            Json.text(place, "CityName").ifPresent(parts::add);
            Json.text(place, "CountryName").ifPresent(parts::add);
            locations.add(String.join(", ", parts));
            country = country.or(() -> Json.text(place, "CountryName").flatMap(Countries::iso2));
        }
        String id = id(item);
        return PostingDraft.titled(Json.require(position, "PositionTitle"))
                .withUrl(URI.create("https://careers.db.com/professionals/search-roles/#/professional/job/" + id))
                .withLocations(locations)
                .withCountry(country.orElse(null))
                .withEmployer("Deutsche Bank")
                .withPublished(
                        Json.text(position, "PublicationStartDate").flatMap(Dates::parse),
                        PostingDraft.DateSource.PROVIDER_FIELD)
                .withField(PostingField.EMPLOYMENT_TYPE, first(position, "PositionOfferingType"));
    }

    @Override
    protected Optional<URI> detail(Board board, JsonNode item) {
        return Optional.of(board.address().resolve("/jobhtml/" + id(item) + ".json"));
    }

    @Override
    protected PostingDraft described(PostingDraft summary, ArchivedExchange detail) {
        String html = Json.text(detail.body().json(), "html")
                .orElseThrow(() -> new UnreadableListing("A job document without its html: " + detail.requested()));
        return summary.withDescription(Html.text(html));
    }

    private static String first(JsonNode position, String field) {
        List<JsonNode> values = Json.optionalArray(position, field);
        return values.isEmpty() ? null : Json.text(values.getFirst(), "Name").orElse(null);
    }
}
