package dev.jobradar.radar.adapter.amazon;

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
import java.util.ArrayList;
import java.util.List;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/**
 * amazon.jobs' own search, narrowed to a country by its normalised country code — a location query alone is
 * ignored and answers US postings (source-research.md). Descriptions and qualifications come with the listing.
 */
@Component
class AmazonJobsAdapter extends PagedJsonAdapter {

    private static final int PAGE = 100;

    AmazonJobsAdapter() {
        super("amazon-jobs");
    }

    @Override
    protected URI page(Board board, int index) {
        return URI.create(board.address() + "&offset=" + index * PAGE);
    }

    @Override
    protected int pageSize() {
        return PAGE;
    }

    @Override
    protected long total(JsonNode page) {
        if (!page.path("hits").isNumber()) {
            throw new UnreadableListing("An amazon.jobs search without hits: " + Json.excerpt(page));
        }
        return page.path("hits").asLong();
    }

    @Override
    protected List<JsonNode> items(JsonNode page) {
        return Json.array(page, "jobs");
    }

    @Override
    protected String id(JsonNode item) {
        return Json.text(item, "id_icims").orElseGet(() -> Json.require(item, "id"));
    }

    @Override
    protected PostingDraft draft(Board board, JsonNode item) {
        List<String> sections = new ArrayList<>();
        Json.text(item, "description").map(Html::text).ifPresent(sections::add);
        Json.text(item, "basic_qualifications")
                .map(Html::text)
                .ifPresent(text -> sections.add("Basic qualifications\n" + text));
        Json.text(item, "preferred_qualifications")
                .map(Html::text)
                .ifPresent(text -> sections.add("Preferred qualifications\n" + text));
        return PostingDraft.titled(Json.require(item, "title"))
                .withUrl(Json.text(item, "job_path")
                        .map(path -> URI.create("https://www.amazon.jobs" + path))
                        .orElse(null))
                .withLocations(
                        Json.text(item, "normalized_location").map(List::of).orElse(List.of()))
                .withCountry(
                        Json.text(item, "country_code").flatMap(Countries::iso2).orElse(null))
                .withDescription(String.join("\n\n", sections))
                .withEmployer(Json.text(item, "company_name").orElse(null))
                .withPublished(
                        Json.text(item, "posted_date").flatMap(Dates::parse), PostingDraft.DateSource.PROVIDER_FIELD)
                .withField(
                        PostingField.EMPLOYMENT_TYPE,
                        Json.text(item, "job_schedule_type").orElse(null))
                .withField(
                        PostingField.DEPARTMENT, Json.text(item, "job_category").orElse(null));
    }
}
