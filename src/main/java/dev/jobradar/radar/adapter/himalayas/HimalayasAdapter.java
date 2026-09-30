package dev.jobradar.radar.adapter.himalayas;

import dev.jobradar.radar.adapter.Html;
import dev.jobradar.radar.adapter.Json;
import dev.jobradar.radar.adapter.Links;
import dev.jobradar.radar.adapter.PagedJsonAdapter;
import dev.jobradar.radar.adapter.UnreadableListing;
import dev.jobradar.radar.company.Board;
import dev.jobradar.radar.posting.PostingDraft;
import dev.jobradar.radar.posting.PostingField;
import java.net.URI;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/**
 * Himalayas, a board of remote postings, through its documented search API: the site's terms forbid scraping the
 * site, and the API is the channel they offer (ADR-0024). Its terms ask for a link back to the posting on Himalayas
 * and a mention of Himalayas as the source; the report gives both. Twenty postings a page, a total per query.
 */
@Component
class HimalayasAdapter extends PagedJsonAdapter {

    private static final int PAGE = 20;

    HimalayasAdapter() {
        super("himalayas");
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
        if (!page.has("totalCount")) {
            throw new UnreadableListing("A Himalayas search without totalCount: " + Json.excerpt(page));
        }
        return page.path("totalCount").asLong();
    }

    @Override
    protected List<JsonNode> items(JsonNode page) {
        return Json.array(page, "jobs");
    }

    @Override
    protected String id(JsonNode item) {
        return Json.require(item, "guid");
    }

    @Override
    protected PostingDraft draft(Board board, JsonNode item) {
        List<String> openTo = Json.texts(item, "locationRestrictions");
        Optional<Instant> published = Json.text(item, "pubDate")
                .filter(text -> text.chars().allMatch(Character::isDigit))
                .map(seconds -> Instant.ofEpochSecond(Long.parseLong(seconds)));
        return PostingDraft.titled(Json.require(item, "title"))
                .withUrl(Json.text(item, "guid")
                        .or(() -> Json.text(item, "applicationLink"))
                        .flatMap(Links::absolute)
                        .orElse(null))
                .withDescription(Json.text(item, "description").map(Html::text).orElse(null))
                .withEmployer(Json.text(item, "companyName").orElse(null))
                .withPublished(published, PostingDraft.DateSource.PROVIDER_FIELD)
                .withField(PostingField.WORKPLACE, "remote")
                .withField(PostingField.REMOTE_SCOPE, openTo.isEmpty() ? "Worldwide" : String.join(", ", openTo))
                .withField(
                        PostingField.EMPLOYMENT_TYPE,
                        Json.text(item, "employmentType").orElse(null))
                .withField(PostingField.SENIORITY, String.join(", ", Json.texts(item, "seniority")));
    }
}
