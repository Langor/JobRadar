package dev.jobradar.radar.adapter.sitemap;

import dev.jobradar.radar.adapter.Countries;
import dev.jobradar.radar.adapter.Dates;
import dev.jobradar.radar.adapter.Html;
import dev.jobradar.radar.adapter.Json;
import dev.jobradar.radar.adapter.UnreadableListing;
import dev.jobradar.radar.posting.PostingDraft;
import dev.jobradar.radar.posting.PostingField;
import java.net.URI;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import tools.jackson.core.JacksonException;
import tools.jackson.core.JsonParser;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The posting a Phenom page carries in its own state, {@code phApp.ddo}, which its scripts render from. Adobe's
 * newest pages carry it with the JobPosting markup left empty, so a page without markup is read from here; and the
 * state tracks every date a posting was posted on, where the markup shows one that moves with each repost.
 */
final class PhenomPageState {

    private static final String STATE = "phApp.ddo = ";
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private PhenomPageState() {}

    /** The posting in the page's state; empty for a page that is not a Phenom posting page. */
    static Optional<JsonNode> job(Document page) {
        for (Element script : page.select("script:not([src])")) {
            String code = script.data();
            int start = code.indexOf(STATE);
            if (start < 0) {
                continue;
            }
            // The state is one object literal followed by more script; only that object is read.
            try (JsonParser parser = JSON.createParser(code.substring(start + STATE.length()))) {
                JsonNode state = parser.readValueAsTree();
                JsonNode job = state.path("jobDetail").path("data").path("job");
                return job.isObject() ? Optional.of(job) : Optional.empty();
            } catch (JacksonException e) {
                // A page state that is there but cannot be read: the template changed, and the board says so.
                throw new UnreadableListing("The page state of " + page.location() + " does not parse", e);
            }
        }
        return Optional.empty();
    }

    /** The posting as its page state describes it, for a page whose markup is empty. */
    static Optional<PostingDraft> draft(JsonNode job, URI page) {
        Optional<String> title = Json.text(job, "title");
        if (title.isEmpty()) {
            return Optional.empty();
        }
        List<String> locations = Json.optionalArray(job, "multi_location").stream()
                .map(place -> Json.text(place, "location"))
                .flatMap(Optional::stream)
                .toList();
        if (locations.isEmpty()) {
            locations = Json.text(job, "location").map(List::of).orElse(List.of());
        }
        List<String> countries = Json.optionalArray(job, "multi_location").stream()
                .map(place -> Json.text(place, "country").flatMap(Countries::iso2))
                .flatMap(Optional::stream)
                .distinct()
                .toList();
        if (countries.isEmpty()) {
            countries =
                    Json.text(job, "country").flatMap(Countries::iso2).stream().toList();
        }
        PostingDraft draft = PostingDraft.titled(Html.text(title.get()))
                .withUrl(page)
                .withLocations(locations)
                .withCountry(countries.size() == 1 ? countries.getFirst() : null)
                .withDescription(Json.text(job, "description").map(Html::text).orElse(null))
                .withEmployer(Json.text(job, "companyName").orElse(null))
                .withField(PostingField.EMPLOYMENT_TYPE, Json.text(job, "type").orElse(null))
                .withField(PostingField.DEPARTMENT, Json.text(job, "category").orElse(null));
        // "No" says only that the posting is not remote, not whether it is in an office or hybrid.
        if (Json.text(job, "remote").filter("Yes"::equalsIgnoreCase).isPresent()) {
            draft = draft.withField(PostingField.WORKPLACE, "remote");
        }
        return Optional.of(draft);
    }

    /**
     * The day the posting was first posted: the earliest date the state tracks, or the one it shows when it tracks
     * none. A repost moves the shown date, and an old posting reposted is not a new one (ADR-0016 point 4).
     */
    static Optional<Instant> firstPosted(JsonNode job) {
        return Json.optionalArray(job, "postedDateTrack").stream()
                .map(date -> Json.text(date).flatMap(Dates::parse))
                .flatMap(Optional::stream)
                .min(Instant::compareTo)
                .or(() -> Json.text(job, "postedDate").flatMap(Dates::parse));
    }
}
