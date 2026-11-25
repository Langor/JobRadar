package dev.jobradar.radar.adapter.joberty;

import dev.jobradar.radar.adapter.ArchivedExchange;
import dev.jobradar.radar.adapter.Countries;
import dev.jobradar.radar.adapter.Html;
import dev.jobradar.radar.adapter.Json;
import dev.jobradar.radar.adapter.PagedJsonAdapter;
import dev.jobradar.radar.adapter.UnreadableListing;
import dev.jobradar.radar.company.Board;
import dev.jobradar.radar.posting.PostingDraft;
import dev.jobradar.radar.posting.PostingField;
import java.net.URI;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/**
 * Joberty, a board of technology postings in Serbia, Romania, Croatia, North Macedonia and Slovenia, through the JSON
 * its own single-page site calls: the whole board in pages with a total, and each posting's text from its own detail
 * (source-research.md, 25 November 2026). A place is written "Belgrade (Serbia)", and "Remote (Serbia)" or "Hybrid
 * (Romania)" where the arrangement stands in the city's place; the interpretation reads both from the place as it
 * reads any other board's. The board states when a posting expires, never when it was published.
 */
@Component
class JobertyAdapter extends PagedJsonAdapter {

    private static final int PAGE = 100;
    private static final String SITE = "https://www.joberty.com/job/";
    // "Belgrade (Serbia)", and "Oradea(Romania)" without the space.
    private static final Pattern COUNTRY_IN_BRACKETS = Pattern.compile("\\(\\s*([^()]+?)\\s*\\)\\s*$");
    private static final Pattern NOT_A_LETTER_OR_DIGIT = Pattern.compile("[^a-z0-9]+");

    JobertyAdapter() {
        super("joberty");
    }

    @Override
    protected URI page(Board board, int index) {
        String address = board.address().toString();
        return URI.create(address + (address.contains("?") ? "&" : "?") + "page=" + index);
    }

    @Override
    protected int pageSize() {
        return PAGE;
    }

    @Override
    protected long total(JsonNode page) {
        if (!page.has("totalElements")) {
            throw new UnreadableListing("A listing of the board without totalElements: " + Json.excerpt(page));
        }
        return page.path("totalElements").asLong();
    }

    @Override
    protected List<JsonNode> items(JsonNode page) {
        return Json.array(page, "items");
    }

    @Override
    protected String id(JsonNode item) {
        return Json.require(item, "id");
    }

    @Override
    protected PostingDraft draft(Board board, JsonNode item) {
        List<String> places =
                Json.texts(item, "cities").stream().map(String::strip).toList();
        List<String> countries = new ArrayList<>();
        for (String place : places) {
            Matcher country = COUNTRY_IN_BRACKETS.matcher(place);
            if (country.find()) {
                Countries.iso2(country.group(1))
                        .filter(code -> !countries.contains(code))
                        .ifPresent(countries::add);
            }
        }
        String title = Json.require(item, "jobTitle").strip();
        PostingDraft draft = PostingDraft.titled(title)
                .withUrl(posting(item, title))
                .withLocations(places)
                .withEmployer(Json.text(item, "companyName").map(String::strip).orElse(null))
                .withField(PostingField.SENIORITY, Json.text(item, "seniority").orElse(null))
                .withField(PostingField.DEPARTMENT, String.join(", ", Json.texts(item, "domains")));
        return countries.size() == 1 ? draft.withCountry(countries.getFirst()) : draft;
    }

    @Override
    protected Optional<URI> detail(Board board, JsonNode item) {
        return Optional.of(URI.create(board.address().getScheme() + "://"
                + board.address().getRawAuthority() + board.address().getRawPath() + "/" + id(item)));
    }

    // The technologies are the tags the posting's page shows beside its text, and often the only place its stack is
    // named: they are read as part of the text.
    @Override
    protected PostingDraft described(PostingDraft summary, ArchivedExchange detail) {
        JsonNode job = detail.body().json();
        String text = Json.text(job, "text")
                .map(Html::text)
                .orElseThrow(() -> new UnreadableListing("A posting of the board without text: " + Json.excerpt(job)));
        List<String> technologies = Json.texts(job, "technologies");
        String described =
                technologies.isEmpty() ? text : text + "\n\nTechnologies: " + String.join(", ", technologies);
        return summary.withDescription(described);
    }

    // The site's own address for a posting, as its pages link it; the page finds the posting by the number at its end.
    private static URI posting(JsonNode item, String title) {
        String company = Json.text(item, "companyUrlName").orElse("company");
        return URI.create(SITE + slug(company) + "/" + slug(title) + "/" + Json.require(item, "id"));
    }

    private static String slug(String text) {
        String folded = Normalizer.normalize(text, Normalizer.Form.NFD)
                .replaceAll("\\p{M}", "")
                .toLowerCase(Locale.ROOT);
        String slug = NOT_A_LETTER_OR_DIGIT.matcher(folded).replaceAll("-").replaceAll("^-+|-+$", "");
        return slug.isEmpty() ? "-" : slug;
    }
}
