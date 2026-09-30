package dev.jobradar.radar.adapter.jobstream;

import dev.jobradar.radar.adapter.Html;
import dev.jobradar.radar.adapter.Json;
import dev.jobradar.radar.adapter.Links;
import dev.jobradar.radar.adapter.PagedJsonAdapter;
import dev.jobradar.radar.adapter.UnreadableListing;
import dev.jobradar.radar.company.Board;
import dev.jobradar.radar.posting.PostingDraft;
import dev.jobradar.radar.posting.PostingField;
import java.net.URI;
import java.util.List;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/**
 * Capgemini's job search API, whose address its careers page itself declares. Full descriptions come with the
 * listing. It states when a posting was indexed and updated, never when it was published, so the date is unknown
 * rather than an update taken for a publication (ADR-0016 rule 4).
 */
@Component
class JobstreamAdapter extends PagedJsonAdapter {

    private static final int PAGE = 100;

    JobstreamAdapter() {
        super("jobstream");
    }

    @Override
    protected URI page(Board board, int index) {
        return URI.create(board.address() + "&page=" + (index + 1) + "&size=" + PAGE);
    }

    @Override
    protected int pageSize() {
        return PAGE;
    }

    @Override
    protected long total(JsonNode page) {
        if (!page.path("total").isNumber()) {
            throw new UnreadableListing("A job search without its total: " + Json.excerpt(page));
        }
        return page.path("total").asLong();
    }

    @Override
    protected List<JsonNode> items(JsonNode page) {
        return Json.array(page, "data");
    }

    @Override
    protected String id(JsonNode item) {
        return Json.text(item, "ref").orElseGet(() -> Json.require(item, "id"));
    }

    @Override
    protected PostingDraft draft(Board board, JsonNode item) {
        return PostingDraft.titled(Json.require(item, "title"))
                .withUrl(Json.text(item, "apply_job_url")
                        .flatMap(Links::absolute)
                        .orElse(null))
                .withLocations(Json.text(item, "location").map(List::of).orElse(List.of()))
                .withDescription(Json.text(item, "description")
                        .map(Html::text)
                        .or(() -> Json.text(item, "description_stripped"))
                        .orElse(null))
                .withEmployer(Json.text(item, "brand").orElse(null))
                .withField(
                        PostingField.EMPLOYMENT_TYPE,
                        Json.text(item, "contract_type").orElse(null))
                .withField(
                        PostingField.SENIORITY,
                        Json.text(item, "experience_level").orElse(null))
                .withField(
                        PostingField.DEPARTMENT,
                        Json.text(item, "professional_communities").orElse(null));
    }
}
