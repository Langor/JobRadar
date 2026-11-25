package dev.jobradar.radar.adapter;

import dev.jobradar.radar.posting.PostingDraft;
import dev.jobradar.radar.posting.PostingField;
import java.net.URI;
import java.net.URISyntaxException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import tools.jackson.core.JacksonException;
import tools.jackson.core.json.JsonReadFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

/**
 * schema.org {@code JobPosting} on a page, as JSON-LD or as microdata (ADR-0013 §1): one reader for any site that
 * publishes it. Microdata is turned into the same tree JSON-LD gives, so both are read by one set of rules.
 */
public final class JobPostingMarkup {

    // Sites write JSON-LD by hand often enough that raw line breaks inside strings are common.
    private static final JsonMapper LENIENT = JsonMapper.builder()
            .enable(JsonReadFeature.ALLOW_UNESCAPED_CONTROL_CHARS)
            .enable(JsonReadFeature.ALLOW_TRAILING_COMMA)
            .build();

    // Where a posting's text may stand beside its description (ADR-0021 addendum of 2026-11-16). Most sites write all
    // of it into the description. One board of many employers keeps the employer's introduction there and the job
    // under these, and one employer lists its skills apart. The requirements of experience and of education are left
    // out: where the archive holds them they repeat one of these behind a label of the site's own.
    private static final List<String> TEXT_BESIDE_THE_DESCRIPTION =
            List.of("responsibilities", "qualifications", "skills");

    private static final Pattern NOT_A_LETTER_OR_DIGIT = Pattern.compile("[^\\p{L}\\p{N}]+");

    // That board's markup holds the text with its tags taken out and nothing put in their place: the last word of a
    // list item runs into the first of the next, and neither is a word any more. Its pages hold the same text whole in
    // this element, which is read in the markup's place. Another board's markup holds one sentence of its own instead
    // of the text, which its pages hold whole in the second element (ADR-0024 addendum of 2026-11-25).
    private static final String TEXT_OF_THE_PAGE = "#anunt-content, #fastedit_html_oglas";

    private JobPostingMarkup() {}

    /** The page's JobPosting, from JSON-LD first and microdata otherwise; empty when the page has neither. */
    public static Optional<Marked> read(Document page) {
        return jsonLd(page)
                .or(() -> microdata(page))
                .map(node -> marked(node, page.location()))
                .map(marked -> withTheTextOfThePage(marked, page));
    }

    private static Marked withTheTextOfThePage(Marked marked, Document page) {
        Element whole = page.selectFirst(TEXT_OF_THE_PAGE);
        if (whole == null) {
            return marked;
        }
        String text = Html.text(whole);
        return text.isBlank()
                ? marked
                : new Marked(marked.draft().withDescription(text), marked.identifier(), marked.validThrough());
    }

    /** A JobPosting given as a JSON tree already, as a feed that embeds the page's markup gives it. */
    public static Marked fromTree(JsonNode posting, String address) {
        return marked(posting, address);
    }

    /**
     * A posting read from markup, with what identifies it on its site and the moment it is valid through, when the
     * markup says.
     */
    public record Marked(PostingDraft draft, Optional<String> identifier, Optional<Instant> validThrough) {}

    private static Optional<JsonNode> jsonLd(Document page) {
        for (Element script : page.select("script[type=application/ld+json]")) {
            JsonNode tree;
            try {
                tree = LENIENT.readTree(Mojibake.repaired(script.data()));
            } catch (JacksonException e) {
                continue;
            }
            Optional<JsonNode> posting = findPosting(tree);
            if (posting.isPresent()) {
                return posting;
            }
        }
        return Optional.empty();
    }

    private static Optional<JsonNode> findPosting(JsonNode node) {
        if (node.isArray()) {
            for (JsonNode item : node.values()) {
                Optional<JsonNode> found = findPosting(item);
                if (found.isPresent()) {
                    return found;
                }
            }
            return Optional.empty();
        }
        if (!node.isObject()) {
            return Optional.empty();
        }
        if (isPosting(node.path("@type"))) {
            return Optional.of(node);
        }
        return findPosting(node.path("@graph"));
    }

    private static boolean isPosting(JsonNode type) {
        if (type.isArray()) {
            return type.values().stream().anyMatch(JobPostingMarkup::isPosting);
        }
        return type.isString() && type.asString().replaceFirst(".*/", "").equals("JobPosting");
    }

    private static Optional<JsonNode> microdata(Document page) {
        Element scope = page.selectFirst("[itemscope][itemtype~=(?i)schema\\.org/JobPosting]");
        return Optional.ofNullable(scope).map(JobPostingMarkup::item);
    }

    // An item scope as a tree: each property is the nested item, or the value the element carries. A value the scope
    // already holds under the same name is not another one: SuccessFactors pages render the title once for the desktop
    // layout and once for the mobile one, and as an array it would read as no title at all.
    private static ObjectNode item(Element scope) {
        ObjectNode node = JsonNodeFactory.instance.objectNode();
        for (Element property : properties(scope)) {
            JsonNode value = property.hasAttr("itemscope")
                    ? item(property)
                    : JsonNodeFactory.instance.stringNode(valueOf(property));
            for (String name : property.attr("itemprop").trim().split("\\s+")) {
                JsonNode existing = node.get(name);
                if (existing == null) {
                    node.set(name, value);
                } else if (existing.isArray()) {
                    if (!existing.values().contains(value)) {
                        ((ArrayNode) existing).add(value);
                    }
                } else if (!existing.equals(value)) {
                    ArrayNode both = JsonNodeFactory.instance.arrayNode();
                    both.add(existing);
                    both.add(value);
                    node.set(name, both);
                }
            }
        }
        return node;
    }

    // The properties of this scope, not of the scopes nested inside it.
    private static List<Element> properties(Element scope) {
        List<Element> found = new ArrayList<>();
        for (Element child : scope.children()) {
            collect(child, found);
        }
        return found;
    }

    private static void collect(Element element, List<Element> found) {
        if (element.hasAttr("itemprop")) {
            found.add(element);
            if (element.hasAttr("itemscope")) {
                return;
            }
        } else if (element.hasAttr("itemscope")) {
            return;
        }
        for (Element child : element.children()) {
            collect(child, found);
        }
    }

    private static String valueOf(Element property) {
        return switch (property.normalName()) {
            case "meta" -> property.attr("content");
            case "a", "link", "area" -> property.absUrl("href");
            case "time" -> property.hasAttr("datetime") ? property.attr("datetime") : property.text();
            case "img" -> property.absUrl("src");
            default -> property.hasAttr("content") ? property.attr("content") : Html.text(property);
        };
    }

    private static Marked marked(JsonNode posting, String pageAddress) {
        String title = Json.text(posting, "title")
                .or(() -> Json.text(posting, "name"))
                .orElseThrow(() -> new UnreadableListing("A JobPosting without a title on " + pageAddress));
        PostingDraft draft = PostingDraft.titled(Html.text(title));
        Optional<URI> url =
                Json.text(posting, "url").flatMap(JobPostingMarkup::uri).or(() -> uri(pageAddress));
        if (url.isPresent()) {
            draft = draft.withUrl(url.get());
        }
        Optional<String> description = text(posting);
        if (description.isPresent()) {
            draft = draft.withDescription(description.get());
        }
        Optional<Instant> posted = Json.text(posting, "datePosted").flatMap(Dates::parse);
        if (posted.isPresent()) {
            draft = draft.withPublished(new PostingDraft.Publication(posted.get(), PostingDraft.DateSource.MARKUP));
        }
        Optional<String> employer = organisation(posting.path("hiringOrganization"));
        if (employer.isPresent()) {
            draft = draft.withEmployer(employer.get());
        }
        Places places = places(posting.path("jobLocation"));
        draft = draft.withLocations(places.locations());
        if (places.countries().size() == 1) {
            draft = draft.withCountry(places.countries().iterator().next());
        }
        draft = draft.withField(PostingField.EMPLOYMENT_TYPE, joined(posting.path("employmentType")));
        String locationType = joined(posting.path("jobLocationType"));
        if (locationType != null && locationType.toUpperCase(Locale.ROOT).contains("TELECOMMUTE")) {
            draft = draft.withField(PostingField.WORKPLACE, "remote");
        }
        draft = draft.withField(
                PostingField.REMOTE_SCOPE, applicantLocations(posting.path("applicantLocationRequirements")));
        draft = draft.withField(PostingField.DEPARTMENT, joined(posting.path("occupationalCategory")));
        Optional<String> identifier = identifier(posting.path("identifier"));
        draft = draft.withField(PostingField.IDENTIFIER, identifier.orElse(null));
        return new Marked(draft, identifier, Json.text(posting, "validThrough").flatMap(Dates::parse));
    }

    /**
     * The posting's text: its description, then what the other text properties add. A value a part already holds is
     * left out, and a part a later value holds whole gives way to it, so text a site repeats under several properties
     * is read once. They are compared by their letters and digits: the same sentences come with other markup.
     */
    private static Optional<String> text(JsonNode posting) {
        List<String> parts = new ArrayList<>();
        List<String> bare = new ArrayList<>();
        Json.text(posting, "description").map(Html::text).ifPresent(description -> {
            parts.add(description);
            bare.add(bare(description));
        });
        for (String property : TEXT_BESIDE_THE_DESCRIPTION) {
            String stated = joined(posting.path(property));
            if (stated == null) {
                continue;
            }
            String text = Html.text(stated);
            String letters = bare(text);
            if (letters.isEmpty() || bare.stream().anyMatch(held -> held.contains(letters))) {
                continue;
            }
            for (int held = bare.size() - 1; held >= 0; held--) {
                if (letters.contains(bare.get(held))) {
                    bare.remove(held);
                    parts.remove(held);
                }
            }
            parts.add(text);
            bare.add(letters);
        }
        return parts.isEmpty() ? Optional.empty() : Optional.of(String.join("\n\n", parts));
    }

    private static String bare(String text) {
        return NOT_A_LETTER_OR_DIGIT.matcher(text.toLowerCase(Locale.ROOT)).replaceAll("");
    }

    private static Optional<String> organisation(JsonNode node) {
        if (node.isString()) {
            return Json.text(node);
        }
        if (node.isArray()) {
            return node.values().stream()
                    .map(JobPostingMarkup::organisation)
                    .flatMap(Optional::stream)
                    .findFirst();
        }
        return Json.text(node, "name");
    }

    private static Optional<String> identifier(JsonNode node) {
        if (node.isString() || node.isNumber()) {
            return Json.text(node);
        }
        if (node.isArray()) {
            return node.values().stream()
                    .map(JobPostingMarkup::identifier)
                    .flatMap(Optional::stream)
                    .findFirst();
        }
        return Json.text(node, "value").or(() -> Json.text(node, "@id"));
    }

    private record Places(List<String> locations, Set<String> countries) {}

    private static Places places(JsonNode node) {
        List<String> locations = new ArrayList<>();
        Set<String> countries = new LinkedHashSet<>();
        List<JsonNode> each = node.isArray() ? new ArrayList<>(node.values()) : List.of(node);
        for (JsonNode place : each) {
            if (place.isString()) {
                Json.text(place).ifPresent(locations::add);
                continue;
            }
            // One place may carry several addresses: SuccessFactors lists every city of a posting that way.
            JsonNode given = place.path("address");
            List<JsonNode> addresses = given.isArray() ? new ArrayList<>(given.values()) : List.of(given);
            boolean named = false;
            for (JsonNode address : addresses) {
                if (address.isString()) {
                    Json.text(address).ifPresent(locations::add);
                    named = true;
                    continue;
                }
                Optional<String> country =
                        Json.text(address, "addressCountry").or(() -> Json.text(address, "addressCountry", "name"));
                List<String> parts = new ArrayList<>();
                // SuccessFactors pages put the whole place in the street address, as "Cluj, RO".
                Json.text(address, "streetAddress").ifPresent(parts::add);
                Json.text(address, "addressLocality")
                        .filter(locality -> !parts.contains(locality))
                        .ifPresent(parts::add);
                Json.text(address, "addressRegion")
                        .filter(region -> !parts.contains(region))
                        .ifPresent(parts::add);
                country.filter(code -> !parts.contains(code)).ifPresent(parts::add);
                if (!parts.isEmpty()) {
                    locations.add(String.join(", ", parts));
                    named = true;
                }
                country.flatMap(Countries::iso2).or(() -> placeAndCode(address)).ifPresent(countries::add);
            }
            if (!named) {
                Json.text(place, "name").ifPresent(locations::add);
            }
        }
        return new Places(locations, countries);
    }

    // SuccessFactors pages name a place only as "Pune, IN" in the street address, the country's code after the city.
    // Read only in that shape: with a locality or a region beside it, two letters are too often a state.
    private static Optional<String> placeAndCode(JsonNode address) {
        if (Json.text(address, "addressLocality").isPresent()
                || Json.text(address, "addressRegion").isPresent()) {
            return Optional.empty();
        }
        return Json.text(address, "streetAddress")
                .filter(street -> street.matches("[^,]+,\\s*[A-Z]{2}"))
                .map(street -> street.substring(street.lastIndexOf(',') + 1).strip())
                .flatMap(Countries::iso2);
    }

    private static String applicantLocations(JsonNode node) {
        List<String> names = new ArrayList<>();
        List<JsonNode> each = node.isArray() ? new ArrayList<>(node.values()) : List.of(node);
        for (JsonNode place : each) {
            Json.text(place, "name").or(() -> Json.text(place)).ifPresent(names::add);
        }
        return names.isEmpty() ? null : String.join(", ", names);
    }

    private static String joined(JsonNode node) {
        if (node.isArray()) {
            List<String> values = new ArrayList<>();
            node.values().forEach(value -> Json.text(value).ifPresent(values::add));
            return values.isEmpty() ? null : String.join(", ", values);
        }
        return Json.text(node).orElse(null);
    }

    // Some sites write the address into their markup escaped as HTML, "&amp;" for the "&" of a query or of a title:
    // followed as written it asks for another page, or for none.
    private static Optional<URI> uri(String text) {
        try {
            URI uri = new URI(text.strip().replace("&amp;", "&"));
            return uri.isAbsolute() ? Optional.of(uri) : Optional.empty();
        } catch (URISyntaxException e) {
            return Optional.empty();
        }
    }
}
