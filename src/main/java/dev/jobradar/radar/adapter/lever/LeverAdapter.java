package dev.jobradar.radar.adapter.lever;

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
import java.util.ArrayList;
import java.util.List;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/**
 * Lever's postings API: the whole board as one JSON array. Requirements sit in separate lists beside the
 * description (ADR-0002's example of provider knowledge), so the description is assembled from all of them.
 */
@Component
class LeverAdapter extends FeedAdapter {

    LeverAdapter() {
        super("lever");
    }

    @Override
    protected Listing read(Board board, ArchivedExchange listing) {
        JsonNode root = listing.body().json();
        if (!root.isArray()) {
            throw new UnreadableListing("Lever board " + board.key() + " is not an array: " + Json.excerpt(root));
        }
        List<SeenPosting> postings = new ArrayList<>();
        for (JsonNode job : root.values()) {
            PostingDraft draft = PostingDraft.titled(Json.require(job, "text"))
                    .withUrl(
                            Json.text(job, "hostedUrl").flatMap(Links::absolute).orElse(null));
            List<String> locations = new ArrayList<>(Json.texts(job, "categories", "allLocations"));
            Json.text(job, "categories", "location")
                    .filter(location -> !locations.contains(location))
                    .ifPresent(location -> locations.addFirst(location));
            draft = draft.withLocations(locations)
                    .withCountry(Json.text(job, "country")
                            .flatMap(Countries::iso2)
                            .or(() -> Countries.single(locations))
                            .orElse(null))
                    .withDescription(description(job))
                    .withField(
                            PostingField.EMPLOYMENT_TYPE,
                            Json.text(job, "categories", "commitment").orElse(null))
                    .withField(
                            PostingField.WORKPLACE,
                            Json.text(job, "workplaceType")
                                    .filter(type -> !type.equals("unspecified"))
                                    .orElse(null))
                    .withField(
                            PostingField.DEPARTMENT,
                            Json.text(job, "categories", "team").orElse(null))
                    // createdAt is when the posting was made, which on Lever is when it was published.
                    .withPublished(
                            Json.text(job, "createdAt").flatMap(Dates::parse), PostingDraft.DateSource.PROVIDER_FIELD);
            postings.add(
                    SeenPosting.read(Json.require(job, "id"), draft, listing.requireSnapshot(), listing.receivedAt()));
        }
        return Listing.complete(postings);
    }

    private static String description(JsonNode job) {
        StringBuilder text = new StringBuilder();
        Json.text(job, "descriptionPlain")
                .or(() -> Json.text(job, "description").map(Html::text))
                .ifPresent(text::append);
        for (JsonNode list : Json.optionalArray(job, "lists")) {
            Json.text(list, "text")
                    .ifPresent(heading -> text.append("\n\n").append(heading).append('\n'));
            Json.text(list, "content").map(Html::text).ifPresent(text::append);
        }
        Json.text(job, "additionalPlain").ifPresent(more -> text.append("\n\n").append(more));
        return text.toString();
    }
}
