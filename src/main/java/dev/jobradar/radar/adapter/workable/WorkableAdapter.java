package dev.jobradar.radar.adapter.workable;

import dev.jobradar.radar.adapter.ArchivedExchange;
import dev.jobradar.radar.adapter.Countries;
import dev.jobradar.radar.adapter.Dates;
import dev.jobradar.radar.adapter.FeedAdapter;
import dev.jobradar.radar.adapter.Html;
import dev.jobradar.radar.adapter.Json;
import dev.jobradar.radar.adapter.Links;
import dev.jobradar.radar.adapter.Listing;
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
 * Workable's widget API with details: the whole account's board, descriptions included. A posting may be open in
 * several cities at once; each is one of its locations, not a posting of its own.
 */
@Component
class WorkableAdapter extends FeedAdapter {

    WorkableAdapter() {
        super("workable");
    }

    @Override
    protected URI listing(Board board) {
        return withQuery(board.address(), "details=true");
    }

    @Override
    protected Listing read(Board board, ArchivedExchange listing) {
        JsonNode root = listing.body().json();
        String account = Json.text(root, "name").orElse(null);
        List<SeenPosting> postings = new ArrayList<>();
        for (JsonNode job : Json.array(root, "jobs")) {
            List<String> locations = new ArrayList<>();
            List<String> countries = new ArrayList<>();
            for (JsonNode place : Json.optionalArray(job, "locations")) {
                if (place.path("hidden").asBoolean(false)) {
                    continue;
                }
                locations.add(place(place, "city", "region", "country"));
                Json.text(place, "countryCode").ifPresent(countries::add);
            }
            if (locations.isEmpty()) {
                locations.add(place(job, "city", "state", "country"));
            }
            String description = String.join(
                    "\n\n",
                    List.of(
                            Json.text(job, "description").map(Html::text).orElse(""),
                            Json.text(job, "requirements").map(Html::text).orElse(""),
                            Json.text(job, "benefits").map(Html::text).orElse("")));
            PostingDraft draft = PostingDraft.titled(Json.require(job, "title"))
                    .withUrl(Json.text(job, "url")
                            .or(() -> Json.text(job, "shortlink"))
                            .flatMap(Links::absolute)
                            .orElse(null))
                    .withLocations(locations)
                    .withCountry(
                            countries.stream().distinct().count() == 1
                                    ? countries.getFirst()
                                    : Countries.single(locations).orElse(null))
                    .withDescription(description)
                    .withEmployer(account)
                    .withPublished(
                            Json.text(job, "published_on").flatMap(Dates::parse),
                            PostingDraft.DateSource.PROVIDER_FIELD)
                    .withField(
                            PostingField.EMPLOYMENT_TYPE,
                            Json.text(job, "employment_type").orElse(null))
                    .withField(PostingField.WORKPLACE, job.path("telecommuting").asBoolean(false) ? "remote" : null)
                    .withField(
                            PostingField.SENIORITY, Json.text(job, "experience").orElse(null))
                    .withField(
                            PostingField.DEPARTMENT,
                            Json.text(job, "department").orElse(null));
            postings.add(SeenPosting.read(
                    Json.require(job, "shortcode"), draft, listing.requireSnapshot(), listing.receivedAt()));
        }
        return Listing.complete(postings);
    }

    private static String place(JsonNode node, String... fields) {
        List<String> parts = new ArrayList<>();
        for (String field : fields) {
            Json.text(node, field).filter(part -> !parts.contains(part)).ifPresent(parts::add);
        }
        return String.join(", ", parts);
    }
}
