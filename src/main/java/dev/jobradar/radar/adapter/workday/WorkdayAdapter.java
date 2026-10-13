package dev.jobradar.radar.adapter.workday;

import dev.jobradar.harvest.fetch.HttpMethod;
import dev.jobradar.harvest.run.AttemptOutcome;
import dev.jobradar.radar.adapter.ArchivedExchange;
import dev.jobradar.radar.adapter.BoardAdapter;
import dev.jobradar.radar.adapter.BoardRequests;
import dev.jobradar.radar.adapter.Collected;
import dev.jobradar.radar.adapter.Countries;
import dev.jobradar.radar.adapter.Dates;
import dev.jobradar.radar.adapter.Fetched;
import dev.jobradar.radar.adapter.Html;
import dev.jobradar.radar.adapter.Json;
import dev.jobradar.radar.adapter.Links;
import dev.jobradar.radar.adapter.Listing;
import dev.jobradar.radar.adapter.UnreadableListing;
import dev.jobradar.radar.adapter.Withheld;
import dev.jobradar.radar.company.Board;
import dev.jobradar.radar.company.ExtractionKind;
import dev.jobradar.radar.posting.PostingDraft;
import dev.jobradar.radar.posting.PostingField;
import dev.jobradar.radar.posting.Postings;
import dev.jobradar.radar.posting.SeenPosting;
import java.net.URI;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * Workday's own job search: a POST paged by {@code offset} in steps of at most twenty — more is refused with HTTP
 * 400 (ADR-0022 addendum) — narrowed to the country of the board's scope by the search's own country facet. The
 * facet is found in the first answer by its name rather than assumed, and each posting's detail comes from the same
 * JSON service. Paging stops on a short page, since one tenant's total reads exactly 2000, a display cap. A posting
 * the search counts but does not show is skipped and named as withheld by what the record still says of it: the
 * listing is whole for the others once that names one posting of the board (ADR-0022 addendum of 2026-10-13).
 */
@Component
class WorkdayAdapter implements BoardAdapter {

    private static final int PAGE = 20;
    private static final int MAX_PAGES = 100;
    private static final Map<String, String> JSON =
            Map.of("Content-Type", "application/json", "Accept", "application/json");
    private static final JsonMapper MAPPER = JsonMapper.builder().build();

    @Override
    public boolean reads(ExtractionKind kind, Optional<String> provider) {
        return kind == ExtractionKind.ATS_FEED
                && provider.filter("workday"::equals).isPresent();
    }

    @Override
    public Collected collect(BoardRequests requests) {
        Board board = requests.board();
        Tenant tenant = Tenant.of(board);
        Fetched first = requests.post(tenant.jobs(), JSON, query(Map.of(), 0), BoardRequests.ORDINARY);
        if (!(first instanceof Fetched.Received received)) {
            return stopped(first);
        }
        Map<String, List<String>> facets = countryFacet(received.body().json(), requests.scopeCountries());
        List<JsonNode> listed = new ArrayList<>();
        JsonNode page = received.body().json();
        if (!facets.isEmpty()) {
            Fetched faceted = requests.post(tenant.jobs(), JSON, query(facets, 0), BoardRequests.ORDINARY);
            if (!(faceted instanceof Fetched.Received answer)) {
                return stopped(faceted);
            }
            page = answer.body().json();
        }
        for (int offset = 0, pages = 0; ; pages++) {
            List<JsonNode> postings = Json.array(page, "jobPostings");
            listed.addAll(postings);
            offset += PAGE;
            if (postings.size() < PAGE || pages >= MAX_PAGES) {
                break;
            }
            Fetched next = requests.post(tenant.jobs(), JSON, query(facets, offset), BoardRequests.ORDINARY);
            if (!(next instanceof Fetched.Received answer)) {
                break;
            }
            page = answer.body().json();
        }
        Map<String, Postings.Known> known = requests.known();
        for (JsonNode posting : listed) {
            // Collecting judges nothing: it archives every page a later parse may read, so a posting without one is
            // passed over here and called hidden or unreadable by the parse alone.
            Optional<String> path = Json.text(posting, "externalPath");
            if (path.isEmpty()
                    || (known.containsKey(path.get()) && known.get(path.get()).described())) {
                continue;
            }
            if (!requests.mayReadPostingPage()) {
                break;
            }
            Fetched detail = requests.postingPage(tenant.detail(path.get()), Map.of("Accept", "application/json"));
            if (detail instanceof Fetched.Refused refused && refused.outcome() == AttemptOutcome.SKIPPED) {
                break;
            }
        }
        return Collected.READY;
    }

    @Override
    public Listing parse(Board board, List<ArchivedExchange> exchanges) {
        Tenant tenant = Tenant.of(board);
        List<ArchivedExchange> searches = exchanges.stream()
                .filter(exchange -> exchange.method() == HttpMethod.POST
                        && exchange.requested().equals(tenant.jobs()))
                .toList();
        if (searches.isEmpty() || !searches.getFirst().hasBody()) {
            throw new UnreadableListing("No Workday search of " + board.key() + " in the archive");
        }
        // With a country facet, the first unfaceted search only found the facet; the faceted pages are the listing.
        List<ArchivedExchange> faceted =
                searches.stream().filter(WorkdayAdapter::isFaceted).toList();
        List<ArchivedExchange> listingPages = faceted.isEmpty() ? searches : faceted;
        long total = -1;
        Map<String, JsonNode> listed = new LinkedHashMap<>();
        Map<String, ArchivedExchange> pageOf = new HashMap<>();
        boolean cut = false;
        List<Withheld> withheld = new ArrayList<>();
        for (ArchivedExchange search : listingPages) {
            if (!search.hasBody()) {
                cut = true;
                continue;
            }
            JsonNode page = search.body().json();
            if (total < 0) {
                total = page.path("total").asLong(-1);
            }
            for (JsonNode posting : Json.array(page, "jobPostings")) {
                if (hidden(posting)) {
                    // One of the postings the total counts. The listing proves nothing of it (invariant 3); which one
                    // it is, the record says only by its bullet fields, and those are each tenant's choice, so they
                    // are offered as endings of a path and matched to a posting the board is known to hold, never
                    // read as a requisition number here.
                    withheld.add(new Withheld(Json.texts(posting, "bulletFields").stream()
                            .filter(field -> !field.isBlank())
                            .map(field -> "_" + field.strip())
                            .toList()));
                    continue;
                }
                String path = Json.require(posting, "externalPath");
                listed.putIfAbsent(path, posting);
                pageOf.putIfAbsent(path, search);
            }
        }
        if (total < 0) {
            throw new UnreadableListing("Workday search of " + board.key() + " states no total");
        }
        if (total > 0 && listed.isEmpty()) {
            throw new UnreadableListing("Workday search of " + board.key() + " states " + total + " and shows none");
        }
        Map<URI, ArchivedExchange> details = new HashMap<>();
        exchanges.stream()
                .filter(exchange -> exchange.method() == HttpMethod.GET && exchange.hasBody())
                .forEach(exchange -> details.put(exchange.requested(), exchange));
        List<SeenPosting> postings = new ArrayList<>();
        listed.forEach((path, posting) -> {
            PostingDraft summary = summary(tenant, path, posting);
            ArchivedExchange detail = details.get(tenant.detail(path));
            ArchivedExchange page = pageOf.get(path);
            postings.add(
                    detail == null
                            ? SeenPosting.provisional(path, summary, page.requireSnapshot(), page.receivedAt())
                            : SeenPosting.read(
                                    path, described(summary, detail), detail.requireSnapshot(), detail.receivedAt()));
        });
        boolean whole = !cut && (listed.size() + withheld.size() >= total || total >= 2000);
        if (!whole) {
            return Listing.truncated(postings);
        }
        return withheld.isEmpty() ? Listing.complete(postings) : Listing.completeButFor(postings, withheld);
    }

    // A posting the search counts but does not show: neither a title nor a page, which seems to be how it answers for
    // a posting being withdrawn or edited. Anything else without a page is a structure the adapter does not know.
    private static boolean hidden(JsonNode posting) {
        return posting.isObject()
                && Json.text(posting, "externalPath").isEmpty()
                && Json.text(posting, "title").isEmpty();
    }

    private static boolean isFaceted(ArchivedExchange search) {
        JsonNode facets = MAPPER.readTree(search.requestBody()).path("appliedFacets");
        return facets.isObject() && !facets.isEmpty();
    }

    // The facet whose values name countries, and in it the values for the scope's countries, by their English names.
    private static Map<String, List<String>> countryFacet(JsonNode root, List<String> countries) {
        if (countries.isEmpty()) {
            return Map.of();
        }
        // A facet is flat, or a group of facets each with its own parameter, as country and city under location.
        List<JsonNode> facets = new ArrayList<>();
        for (JsonNode facet : Json.optionalArray(root, "facets")) {
            facets.add(facet);
            Json.optionalArray(facet, "values").stream()
                    .filter(value -> value.has("facetParameter"))
                    .forEach(facets::add);
        }
        boolean countryFacet = false;
        for (JsonNode facet : facets) {
            String parameter = Json.text(facet, "facetParameter").orElse("");
            if (!parameter.toLowerCase(Locale.ROOT).contains("country")) {
                continue;
            }
            countryFacet = true;
            List<String> ids = Json.optionalArray(facet, "values").stream()
                    .filter(value -> Json.text(value, "descriptor")
                            .flatMap(Countries::iso2)
                            .filter(countries::contains)
                            .isPresent())
                    .map(value -> Json.require(value, "id"))
                    .toList();
            if (!ids.isEmpty()) {
                return Map.of(parameter, ids);
            }
        }
        if (countryFacet) {
            // The tenant has no posting in these countries today: the first, unnarrowed page is all there is to read,
            // and it is only a part of the board, so its absences count for nothing.
            return Map.of();
        }
        throw new UnreadableListing("A Workday search with no country facet for " + countries);
    }

    private static String query(Map<String, List<String>> facets, int offset) {
        ObjectNode body = MAPPER.createObjectNode();
        ObjectNode applied = body.putObject("appliedFacets");
        facets.forEach((parameter, ids) -> ids.forEach(applied.putArray(parameter)::add));
        body.put("limit", PAGE);
        body.put("offset", offset);
        body.put("searchText", "");
        return MAPPER.writeValueAsString(body);
    }

    private static PostingDraft summary(Tenant tenant, String path, JsonNode posting) {
        return PostingDraft.titled(Json.require(posting, "title"))
                .withUrl(tenant.page(path))
                .withLocations(Json.text(posting, "locationsText").map(List::of).orElse(List.of()))
                .withField(
                        PostingField.WORKPLACE, Json.text(posting, "remoteType").orElse(null));
    }

    private static PostingDraft described(PostingDraft summary, ArchivedExchange detail) {
        JsonNode info = detail.body().json().path("jobPostingInfo");
        if (!info.isObject()) {
            throw new UnreadableListing("A Workday posting without jobPostingInfo: " + detail.requested());
        }
        List<String> locations = new ArrayList<>();
        Json.text(info, "location").ifPresent(locations::add);
        locations.addAll(Json.texts(info, "additionalLocations"));
        return PostingDraft.titled(Json.text(info, "title").orElse(summary.title()))
                .withUrl(Json.text(info, "externalUrl")
                        .flatMap(Links::absolute)
                        .orElse(summary.url().orElse(null)))
                .withLocations(locations.isEmpty() ? summary.locations() : locations)
                .withCountry(Json.text(info, "country", "descriptor")
                        .flatMap(Countries::iso2)
                        .orElse(null))
                .withDescription(
                        Json.text(info, "jobDescription").map(Html::text).orElse(null))
                .withEmployer(Json.text(detail.body().json(), "hiringOrganization", "name")
                        .orElse(null))
                .withPublished(
                        Json.text(info, "startDate").flatMap(Dates::parse), PostingDraft.DateSource.PROVIDER_FIELD)
                .withField(
                        PostingField.EMPLOYMENT_TYPE,
                        Json.text(info, "timeType").orElse(null))
                .withField(
                        PostingField.WORKPLACE,
                        Json.text(info, "remoteType").orElse(summary.fields().get(PostingField.WORKPLACE)));
    }

    private static Collected stopped(Fetched fetched) {
        return switch (fetched) {
            case Fetched.Refused refused -> Collected.stopped(refused);
            case Fetched.Absent absent ->
                Collected.stopped(
                        new Fetched.Refused(AttemptOutcome.NOT_FOUND, "the search answered " + absent.status()));
            case Fetched.Received received -> Collected.READY;
        };
    }

    /** A tenant and its site, from a slug such as {@code lseg/Careers}, on the host the board's address names. */
    private record Tenant(URI host, String tenant, String site) {

        static Tenant of(Board board) {
            String[] parts = board.requireSlug().split("/");
            if (parts.length != 2) {
                throw new UnreadableListing("A Workday slug is tenant/site, was " + board.requireSlug());
            }
            return new Tenant(
                    URI.create(board.address().getScheme() + "://"
                            + board.address().getRawAuthority()),
                    parts[0],
                    parts[1]);
        }

        URI jobs() {
            return host.resolve("/wday/cxs/" + tenant + "/" + site + "/jobs");
        }

        URI detail(String path) {
            return host.resolve("/wday/cxs/" + tenant + "/" + site + path);
        }

        URI page(String path) {
            return host.resolve("/en-US/" + site + path);
        }
    }
}
