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
 *
 * <p>Its robots.txt closes every address under {@code /jobs} that carries {@code page=}, the search's only way to
 * page, so only the first page is read, the newest first: a part of the board by the source's rule, whose absences
 * prove nothing (ADR-0024 addendum of 2026-10-19). Runs a day apart see what was published between them.
 */
@Component
class HimalayasAdapter extends PagedJsonAdapter {

    private static final int PAGE = 20;

    HimalayasAdapter() {
        super("himalayas");
    }

    @Override
    protected URI page(Board board, int index) {
        if (index > 0) {
            throw new IllegalArgumentException("Himalayas' robots.txt closes every page after the first");
        }
        String address = board.address().toString();
        return address.contains("sort=") ? board.address() : URI.create(address + joiner(address) + "sort=recent");
    }

    @Override
    protected int pagesReadable() {
        return 1;
    }

    // Until 19 October each page was asked with page=N, the first page too, and those attempts are still read back.
    @Override
    protected List<URI> archivedPages(Board board, int index) {
        String address = board.address().toString();
        URI paged = URI.create(address + joiner(address) + "page=" + (index + 1));
        return index == 0 ? List.of(page(board, 0), paged) : List.of(paged);
    }

    private static String joiner(String address) {
        return address.contains("?") ? "&" : "?";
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
