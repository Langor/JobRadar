package dev.jobradar.radar.adapter.teamtailor;

import dev.jobradar.radar.adapter.ArchivedExchange;
import dev.jobradar.radar.adapter.Dates;
import dev.jobradar.radar.adapter.FeedAdapter;
import dev.jobradar.radar.adapter.Html;
import dev.jobradar.radar.adapter.JobPostingMarkup;
import dev.jobradar.radar.adapter.Json;
import dev.jobradar.radar.adapter.Links;
import dev.jobradar.radar.adapter.Listing;
import dev.jobradar.radar.company.Board;
import dev.jobradar.radar.posting.PostingDraft;
import dev.jobradar.radar.posting.SeenPosting;
import java.util.ArrayList;
import java.util.List;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/**
 * Teamtailor's public JSON feed, which carries each posting's schema.org markup beside it. The feed holds only the
 * top of a board — four of thirty-four at one employer — so it is never evidence of absence (ADR-0005 rule 2).
 */
@Component
class TeamtailorAdapter extends FeedAdapter {

    TeamtailorAdapter() {
        super("teamtailor");
    }

    @Override
    protected Listing read(Board board, ArchivedExchange listing) {
        JsonNode root = listing.body().json();
        List<SeenPosting> postings = new ArrayList<>();
        for (JsonNode item : Json.array(root, "items")) {
            String url = Json.text(item, "url").orElse(board.address().toString());
            JsonNode markup = item.path("_jobposting");
            PostingDraft draft = markup.isObject()
                    ? JobPostingMarkup.fromTree(markup, url).draft()
                    : PostingDraft.titled(Json.require(item, "title"))
                            .withDescription(Json.text(item, "content_html")
                                    .map(Html::text)
                                    .orElse(null));
            draft = draft.withUrl(Links.absolute(url).orElse(null))
                    .withPublished(
                            Json.text(item, "date_published").flatMap(Dates::parse),
                            PostingDraft.DateSource.PROVIDER_FIELD);
            postings.add(
                    SeenPosting.read(Json.require(item, "id"), draft, listing.requireSnapshot(), listing.receivedAt()));
        }
        return Listing.structurallyPartial(postings);
    }
}
