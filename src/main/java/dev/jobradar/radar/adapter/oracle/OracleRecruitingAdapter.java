package dev.jobradar.radar.adapter.oracle;

import dev.jobradar.radar.adapter.ArchivedExchange;
import dev.jobradar.radar.adapter.Countries;
import dev.jobradar.radar.adapter.Dates;
import dev.jobradar.radar.adapter.Html;
import dev.jobradar.radar.adapter.Json;
import dev.jobradar.radar.adapter.PagedJsonAdapter;
import dev.jobradar.radar.adapter.UnreadableListing;
import dev.jobradar.radar.company.Board;
import dev.jobradar.radar.posting.PostingDraft;
import dev.jobradar.radar.posting.PostingField;
import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/**
 * Oracle Recruiting Cloud's candidate REST API, one reader for every tenant: a search by location name — the
 * location facet lists only the top locations — and each requisition's detail for its description. The slug is the
 * site number.
 */
@Component
class OracleRecruitingAdapter extends PagedJsonAdapter {

    private static final int PAGE = 25;
    // The boards are Romanian searches, and the search matches a location by its name.
    private static final String LOCATION = "Romania";

    OracleRecruitingAdapter() {
        super("oracle-recruiting");
    }

    @Override
    protected URI page(Board board, int index) {
        return URI.create(board.address() + "?onlyData=true&expand=requisitionList.secondaryLocations"
                + "&finder=findReqs;siteNumber=" + board.requireSlug() + ",facetsList=LOCATIONS,limit=" + PAGE
                + ",offset=" + index * PAGE + ",location=" + LOCATION);
    }

    @Override
    protected int pageSize() {
        return PAGE;
    }

    @Override
    protected long total(JsonNode page) {
        List<JsonNode> items = Json.array(page, "items");
        if (items.isEmpty() || !items.getFirst().path("TotalJobsCount").isNumber()) {
            throw new UnreadableListing("A requisition search without TotalJobsCount: " + Json.excerpt(page));
        }
        return items.getFirst().path("TotalJobsCount").asLong();
    }

    @Override
    protected List<JsonNode> items(JsonNode page) {
        List<JsonNode> items = Json.array(page, "items");
        return items.isEmpty() ? List.of() : Json.array(items.getFirst(), "requisitionList");
    }

    @Override
    protected String id(JsonNode item) {
        return Json.require(item, "Id");
    }

    @Override
    protected PostingDraft draft(Board board, JsonNode item) {
        List<String> locations = new ArrayList<>();
        Json.text(item, "PrimaryLocation").ifPresent(locations::add);
        Json.optionalArray(item, "secondaryLocations")
                .forEach(place -> Json.text(place, "Name").ifPresent(locations::add));
        URI site =
                URI.create(board.address().getScheme() + "://" + board.address().getRawAuthority());
        return PostingDraft.titled(Json.require(item, "Title"))
                .withUrl(
                        site.resolve("/hcmUI/CandidateExperience/en/sites/" + board.requireSlug() + "/job/" + id(item)))
                .withLocations(locations)
                .withCountry(Json.text(item, "PrimaryLocationCountry")
                        .flatMap(Countries::iso2)
                        .orElse(null))
                .withPublished(
                        Json.text(item, "PostedDate").flatMap(Dates::parse), PostingDraft.DateSource.PROVIDER_FIELD)
                .withField(
                        PostingField.WORKPLACE, Json.text(item, "WorkplaceType").orElse(null))
                .withField(
                        PostingField.EMPLOYMENT_TYPE,
                        Json.text(item, "ContractType").orElse(null))
                .withField(PostingField.DEPARTMENT, Json.text(item, "JobFamily").orElse(null));
    }

    @Override
    protected Optional<URI> detail(Board board, JsonNode item) {
        String path = board.address()
                .getRawPath()
                .replace("recruitingCEJobRequisitions", "recruitingCEJobRequisitionDetails");
        return Optional.of(URI.create(board.address().getScheme() + "://"
                + board.address().getRawAuthority() + path + "?expand=all&onlyData=true&finder=ById;Id=%22" + id(item)
                + "%22,siteNumber=" + board.requireSlug()));
    }

    @Override
    protected PostingDraft described(PostingDraft summary, ArchivedExchange detail) {
        List<JsonNode> items = Json.array(detail.body().json(), "items");
        if (items.isEmpty()) {
            throw new UnreadableListing("A requisition detail without items: " + detail.requested());
        }
        JsonNode requisition = items.getFirst();
        List<String> sections = new ArrayList<>();
        for (String field : List.of(
                "ExternalDescriptionStr",
                "ExternalResponsibilitiesStr",
                "ExternalQualificationsStr",
                "CorporateDescriptionStr")) {
            Json.text(requisition, field).map(Html::text).ifPresent(sections::add);
        }
        return summary.withDescription(String.join("\n\n", sections))
                .withPublished(
                        Json.text(requisition, "ExternalPostedStartDate").flatMap(Dates::parse),
                        PostingDraft.DateSource.PROVIDER_FIELD);
    }
}
