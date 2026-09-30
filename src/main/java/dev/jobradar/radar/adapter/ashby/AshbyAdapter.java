package dev.jobradar.radar.adapter.ashby;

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
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/**
 * Ashby's public job board API: the whole board in one response. A posting the employer keeps unlisted is not
 * part of the public board, so it is not read.
 */
@Component
class AshbyAdapter extends FeedAdapter {

    AshbyAdapter() {
        super("ashby");
    }

    @Override
    protected Listing read(Board board, ArchivedExchange listing) {
        JsonNode root = listing.body().json();
        List<SeenPosting> postings = new ArrayList<>();
        for (JsonNode job : Json.array(root, "jobs")) {
            if (!job.path("isListed").asBoolean(true)) {
                continue;
            }
            List<String> locations = new ArrayList<>();
            Json.text(job, "location").ifPresent(locations::add);
            for (JsonNode secondary : Json.optionalArray(job, "secondaryLocations")) {
                Json.text(secondary, "location").ifPresent(locations::add);
            }
            Optional<String> country =
                    Json.text(job, "address", "postalAddress", "addressCountry").flatMap(Countries::iso2);
            String workplace =
                    Json.text(job, "workplaceType").orElse(job.path("isRemote").asBoolean(false) ? "remote" : null);
            PostingDraft draft = PostingDraft.titled(Json.require(job, "title"))
                    .withUrl(Json.text(job, "jobUrl").flatMap(Links::absolute).orElse(null))
                    .withLocations(locations)
                    .withCountry(
                            locations.size() > 1 ? Countries.single(locations).orElse(null) : country.orElse(null))
                    .withDescription(Json.text(job, "descriptionPlain")
                            .or(() -> Json.text(job, "descriptionHtml").map(Html::text))
                            .orElse(null))
                    .withPublished(
                            Json.text(job, "publishedAt").flatMap(Dates::parse), PostingDraft.DateSource.PROVIDER_FIELD)
                    .withField(
                            PostingField.EMPLOYMENT_TYPE,
                            Json.text(job, "employmentType").orElse(null))
                    .withField(PostingField.WORKPLACE, workplace)
                    .withField(
                            PostingField.DEPARTMENT,
                            Json.text(job, "department").orElse(null));
            postings.add(
                    SeenPosting.read(Json.require(job, "id"), draft, listing.requireSnapshot(), listing.receivedAt()));
        }
        return Listing.complete(postings);
    }
}
