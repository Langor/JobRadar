package dev.jobradar.radar.adapter.remoteok;

import dev.jobradar.radar.adapter.ArchivedExchange;
import dev.jobradar.radar.adapter.Dates;
import dev.jobradar.radar.adapter.FeedAdapter;
import dev.jobradar.radar.adapter.Html;
import dev.jobradar.radar.adapter.Json;
import dev.jobradar.radar.adapter.Links;
import dev.jobradar.radar.adapter.Listing;
import dev.jobradar.radar.adapter.Mojibake;
import dev.jobradar.radar.adapter.UnreadableListing;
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
 * RemoteOK's public API: the latest hundred or so postings of every employer, not a board, so never evidence of
 * absence. Its terms ask for a followed link back and a mention of RemoteOK as the source (ADR-0013 §5); the
 * report links every posting to its RemoteOK page and names the board.
 */
@Component
class RemoteOkAdapter extends FeedAdapter {

    RemoteOkAdapter() {
        super("remoteok");
    }

    @Override
    protected Listing read(Board board, ArchivedExchange listing) {
        JsonNode root = listing.body().json();
        if (!root.isArray() || root.isEmpty() || !root.get(0).has("legal")) {
            throw new UnreadableListing("Not the RemoteOK feed: " + Json.excerpt(root));
        }
        List<SeenPosting> postings = new ArrayList<>();
        for (JsonNode job : root.values()) {
            if (job.has("legal")) {
                continue;
            }
            PostingDraft draft = PostingDraft.titled(Mojibake.repaired(Json.require(job, "position")))
                    .withUrl(Json.text(job, "url").flatMap(Links::absolute).orElse(null))
                    .withLocations(text(job, "location").map(List::of).orElse(List.of()))
                    .withDescription(text(job, "description").map(Html::text).orElse(null))
                    .withEmployer(text(job, "company").orElse(null))
                    .withPublished(Json.text(job, "date").flatMap(Dates::parse), PostingDraft.DateSource.PROVIDER_FIELD)
                    .withField(PostingField.WORKPLACE, "remote")
                    .withField(PostingField.REMOTE_SCOPE, text(job, "location").orElse(null));
            postings.add(
                    SeenPosting.read(Json.require(job, "id"), draft, listing.requireSnapshot(), listing.receivedAt()));
        }
        return Listing.structurallyPartial(postings);
    }

    // The feed escapes UTF-8 that was taken for Latin-1 once, field by field: "Mecánico" arrives as "MecÃ¡nico".
    private static Optional<String> text(JsonNode job, String field) {
        return Json.text(job, field).map(Mojibake::repaired);
    }
}
