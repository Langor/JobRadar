package dev.jobradar.radar.adapter.smartrecruiters;

import dev.jobradar.harvest.run.AttemptOutcome;
import dev.jobradar.radar.adapter.ArchivedExchange;
import dev.jobradar.radar.adapter.BoardAdapter;
import dev.jobradar.radar.adapter.BoardRequests;
import dev.jobradar.radar.adapter.Collected;
import dev.jobradar.radar.adapter.Countries;
import dev.jobradar.radar.adapter.Dates;
import dev.jobradar.radar.adapter.Fetched;
import dev.jobradar.radar.adapter.Html;
import dev.jobradar.radar.adapter.JobPostingMarkup;
import dev.jobradar.radar.adapter.Json;
import dev.jobradar.radar.adapter.Listing;
import dev.jobradar.radar.adapter.UnreadableListing;
import dev.jobradar.radar.company.Board;
import dev.jobradar.radar.company.ExtractionKind;
import dev.jobradar.radar.posting.PostingDraft;
import dev.jobradar.radar.posting.PostingField;
import dev.jobradar.radar.posting.Postings;
import dev.jobradar.radar.posting.SeenPosting;
import java.net.URI;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/**
 * SmartRecruiters through its job search's own JSON listing, narrowed to the board's scope by keyword, and the
 * HTML posting page for the description: {@code api.smartrecruiters.com} is closed to us by robots.txt (ADR-0013
 * addendum). The listing answers at most a hundred postings and ignores {@code offset}, so it is complete only while
 * its total fits in one page; above that it is refused rather than read as a board that shrank.
 */
@Component
class SmartRecruitersAdapter implements BoardAdapter {

    private static final int CAP = 100;
    private static final Map<String, String> HTML = Map.of("Accept", "text/html");

    @Override
    public boolean reads(ExtractionKind kind, Optional<String> provider) {
        return kind == ExtractionKind.ATS_FEED
                && provider.filter("smartrecruiters"::equals).isPresent();
    }

    @Override
    public Collected collect(BoardRequests requests) {
        Board board = requests.board();
        Fetched fetched = requests.get(board.address(), Map.of("Accept", "application/json"), BoardRequests.LARGE);
        if (!(fetched instanceof Fetched.Received received)) {
            return stopped(fetched);
        }
        Map<String, Postings.Known> known = requests.known();
        for (JsonNode job : jobs(board, received.body().json())) {
            Postings.Known already = known.get(Json.require(job, "id"));
            // A posting's page is read once; the listing carries what changes, and a new id is a new posting.
            if (already != null && already.described()) {
                continue;
            }
            if (!requests.mayReadPostingPage()) {
                break;
            }
            Fetched page = requests.postingPage(page(board, job), HTML);
            if (page instanceof Fetched.Refused refused && refused.outcome() == AttemptOutcome.SKIPPED) {
                break;
            }
        }
        return Collected.READY;
    }

    @Override
    public Listing parse(Board board, List<ArchivedExchange> exchanges) {
        ArchivedExchange listing = exchanges.stream()
                .filter(exchange -> exchange.requested().equals(board.address()) && exchange.hasBody())
                .findFirst()
                .orElseThrow(() -> new UnreadableListing("No listing of " + board.key() + " in the archive"));
        Map<URI, ArchivedExchange> pages = new HashMap<>();
        exchanges.stream()
                .filter(ArchivedExchange::hasBody)
                .forEach(exchange -> pages.put(exchange.requested(), exchange));
        List<SeenPosting> postings = new ArrayList<>();
        for (JsonNode job : jobs(board, listing.body().json())) {
            String id = Json.require(job, "id");
            PostingDraft summary = summary(board, job);
            ArchivedExchange page = pages.get(page(board, job));
            if (page == null) {
                // Listed but its page not read in this attempt: what was read of it before still stands, and a posting
                // never read before is known by its summary until its page is.
                postings.add(SeenPosting.provisional(id, summary, listing.requireSnapshot(), listing.receivedAt()));
                continue;
            }
            postings.add(SeenPosting.read(id, described(summary, page), page.requireSnapshot(), page.receivedAt()));
        }
        // A total of exactly the cap may itself be the cap: read, but no evidence of absence.
        long total = listing.body().json().path("totalFound").asLong();
        return total < CAP ? Listing.complete(postings) : Listing.truncated(postings);
    }

    private static List<JsonNode> jobs(Board board, JsonNode root) {
        long total = root.path("totalFound").asLong(-1);
        List<JsonNode> jobs = Json.array(root, "content");
        if (total < 0) {
            throw new UnreadableListing("SmartRecruiters listing of " + board.key() + " states no total");
        }
        if (total > CAP) {
            throw new UnreadableListing("SmartRecruiters listing of " + board.key() + " holds " + total
                    + " postings, more than one page of " + CAP + " can show: narrow the board's query");
        }
        if (jobs.size() != total) {
            throw new UnreadableListing("SmartRecruiters listing of " + board.key() + " states " + total
                    + " postings and shows " + jobs.size());
        }
        return jobs;
    }

    private static URI page(Board board, JsonNode job) {
        String company = Json.text(job, "company", "identifier").orElse(board.requireSlug());
        return URI.create("https://jobs.smartrecruiters.com/" + company + "/" + Json.require(job, "id"));
    }

    private static PostingDraft summary(Board board, JsonNode job) {
        JsonNode location = job.path("location");
        String place = Json.text(location, "fullLocation")
                .orElseGet(() -> String.join(
                                ", ",
                                List.of(
                                        Json.text(location, "city").orElse(""),
                                        Json.text(location, "country").orElse("")))
                        .replaceAll("^, |, $", ""));
        String workplace = location.path("remote").asBoolean(false)
                ? "remote"
                : location.path("hybrid").asBoolean(false) ? "hybrid" : null;
        return PostingDraft.titled(Json.require(job, "name"))
                .withUrl(page(board, job))
                .withLocations(place.isBlank() ? List.of() : List.of(place))
                .withCountry(Json.text(location, "country")
                        .map(code -> code.toUpperCase(Locale.ROOT))
                        .flatMap(Countries::iso2)
                        .orElse(null))
                .withEmployer(Json.text(job, "company", "name").orElse(null))
                .withPublished(
                        Json.text(job, "releasedDate").flatMap(Dates::parse), PostingDraft.DateSource.PROVIDER_FIELD)
                .withField(PostingField.WORKPLACE, workplace)
                .withField(
                        PostingField.EMPLOYMENT_TYPE,
                        Json.text(job, "typeOfEmployment", "label").orElse(null))
                .withField(
                        PostingField.SENIORITY,
                        Json.text(job, "experienceLevel", "label").orElse(null))
                .withField(
                        PostingField.DEPARTMENT,
                        Json.text(job, "department", "label").orElse(null));
    }

    // The posting page: schema.org when it carries it, otherwise the job's own sections.
    private static PostingDraft described(PostingDraft summary, ArchivedExchange page) {
        Document document = page.body().html();
        Optional<JobPostingMarkup.Marked> marked = JobPostingMarkup.read(document);
        Optional<String> description =
                marked.flatMap(found -> found.draft().description()).or(() -> sections(document));
        if (description.isEmpty()) {
            throw new UnreadableListing("A SmartRecruiters posting page without its description: " + page.requested()
                    + ", " + page.body().describe());
        }
        PostingDraft draft = summary.withDescription(description.get());
        Optional<String> type = marked.flatMap(
                found -> Optional.ofNullable(found.draft().fields().get(PostingField.EMPLOYMENT_TYPE)));
        return type.isPresent() && !summary.fields().containsKey(PostingField.EMPLOYMENT_TYPE)
                ? draft.withField(PostingField.EMPLOYMENT_TYPE, type.get())
                : draft;
    }

    private static Optional<String> sections(Document document) {
        Element sections = document.selectFirst("[itemprop=description], .job-sections, main");
        return Optional.ofNullable(sections).map(Html::text).filter(text -> !text.isBlank());
    }

    private static Collected stopped(Fetched fetched) {
        return switch (fetched) {
            case Fetched.Refused refused -> Collected.stopped(refused);
            case Fetched.Absent absent ->
                Collected.stopped(
                        new Fetched.Refused(AttemptOutcome.NOT_FOUND, "the listing answered " + absent.status()));
            case Fetched.Received received -> Collected.READY;
        };
    }
}
