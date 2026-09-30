package dev.jobradar.radar.adapter.greenhouse;

import dev.jobradar.radar.adapter.ArchivedExchange;
import dev.jobradar.radar.adapter.Countries;
import dev.jobradar.radar.adapter.Dates;
import dev.jobradar.radar.adapter.FeedAdapter;
import dev.jobradar.radar.adapter.Html;
import dev.jobradar.radar.adapter.Json;
import dev.jobradar.radar.adapter.Links;
import dev.jobradar.radar.adapter.Listing;
import dev.jobradar.radar.adapter.UnreadableListing;
import dev.jobradar.radar.company.Board;
import dev.jobradar.radar.posting.PostingDraft;
import dev.jobradar.radar.posting.PostingField;
import dev.jobradar.radar.posting.SeenPosting;
import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/**
 * Greenhouse's job board API, the whole board with descriptions in one response. Its {@code updated_at} moves
 * whenever a recruiter edits a posting, so it is never read as the publication date — the prototype's defect
 * (ADR-0016 rule 4); {@code first_published} is.
 */
@Component
class GreenhouseAdapter extends FeedAdapter {

    GreenhouseAdapter() {
        super("greenhouse");
    }

    @Override
    protected URI listing(Board board) {
        return withQuery(board.address(), "content=true");
    }

    @Override
    protected Listing read(Board board, ArchivedExchange listing) {
        JsonNode root = listing.body().json();
        List<JsonNode> jobs = Json.array(root, "jobs");
        List<SeenPosting> postings = new ArrayList<>();
        for (JsonNode job : jobs) {
            PostingDraft draft = PostingDraft.titled(Json.require(job, "title"));
            draft = draft.withUrl(
                    Json.text(job, "absolute_url").flatMap(Links::absolute).orElse(null));
            List<String> locations = new ArrayList<>();
            Json.text(job, "location", "name").ifPresent(locations::add);
            for (JsonNode office : Json.optionalArray(job, "offices")) {
                Json.text(office, "location")
                        .or(() -> Json.text(office, "name"))
                        .ifPresent(locations::add);
            }
            draft = draft.withLocations(locations);
            draft = draft.withCountry(Countries.single(locations).orElse(null));
            draft = draft.withDescription(
                    Json.text(job, "content").map(Html::text).orElse(null));
            draft = draft.withPublished(
                    Json.text(job, "first_published").flatMap(Dates::parse), PostingDraft.DateSource.PROVIDER_FIELD);
            draft = draft.withEmployer(Json.text(job, "company_name").orElse(null));
            List<String> departments = new ArrayList<>();
            Json.optionalArray(job, "departments")
                    .forEach(department -> Json.text(department, "name").ifPresent(departments::add));
            draft = draft.withField(
                    PostingField.DEPARTMENT, departments.isEmpty() ? null : String.join(", ", departments));
            postings.add(
                    SeenPosting.read(Json.require(job, "id"), draft, listing.requireSnapshot(), listing.receivedAt()));
        }
        // The board states its size; a listing shorter than that was cut, and is no evidence of absence.
        long total = root.path("meta").path("total").asLong(-1);
        if (total < 0) {
            throw new UnreadableListing("Greenhouse board " + board.key() + " states no total");
        }
        return total == jobs.size() ? Listing.complete(postings) : Listing.truncated(postings);
    }
}
