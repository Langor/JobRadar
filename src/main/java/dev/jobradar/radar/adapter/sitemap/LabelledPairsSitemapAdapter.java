package dev.jobradar.radar.adapter.sitemap;

import dev.jobradar.radar.adapter.ArchivedExchange;
import dev.jobradar.radar.adapter.Countries;
import dev.jobradar.radar.adapter.Dates;
import dev.jobradar.radar.adapter.Html;
import dev.jobradar.radar.company.ExtractionKind;
import dev.jobradar.radar.posting.PostingDraft;
import dev.jobradar.radar.posting.PostingField;
import java.net.URI;
import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.springframework.stereotype.Component;

/**
 * Posting pages that state their facts as labels and values instead of schema.org (ADR-0021 §5): the label's text
 * is found and the value beside it taken. Labels are content, which a redesign changes less often than class names.
 * They are localised, so the page is requested in English (§6), and a page without them is not read as a posting.
 */
@Component
class LabelledPairsSitemapAdapter extends SitemapAdapter {

    @Override
    public boolean reads(ExtractionKind kind, Optional<String> provider) {
        return kind == ExtractionKind.SITEMAP
                && provider.filter("labelled-pairs"::equals).isPresent();
    }

    @Override
    protected URI pageRequest(URI location) {
        String query = location.getRawQuery();
        if (query != null && query.contains("locale=")) {
            return location;
        }
        return URI.create(location + (query == null ? "?" : "&") + "locale=en_US");
    }

    @Override
    protected Optional<PostingDraft> readPage(ArchivedExchange page) {
        Document document = page.body().html();
        Optional<String> title = property(document, "title")
                .or(() -> Optional.ofNullable(document.selectFirst("h1")).map(Element::text));
        Optional<String> location = label(document, "Job Location");
        if (title.isEmpty() || label(document, "Request ID").isEmpty()) {
            return Optional.empty();
        }
        // "Romania - Bucharest": country first, then the city.
        List<String> locations = location.map(List::of).orElse(List.of());
        Optional<String> country = location.map(text -> text.split(" - ")[0]).flatMap(Countries::iso2);
        PostingDraft draft = PostingDraft.titled(title.get())
                .withUrl(URI.create(page.requested().toString().replaceFirst("[?&]locale=en_US$", "")))
                .withLocations(locations)
                .withCountry(country.orElse(null))
                .withDescription(property(document, "description").orElse(null))
                .withEmployer(label(document, "Brand").orElse(null))
                .withPublished(
                        label(document, "Posting Start Date").flatMap(Dates::parseMonthFirst),
                        PostingDraft.DateSource.MARKUP)
                .withField(
                        PostingField.EMPLOYMENT_TYPE,
                        label(document, "Contract Type").orElse(null))
                .withField(PostingField.WORKPLACE, label(document, "Work Site").orElse(null))
                .withField(PostingField.DEPARTMENT, label(document, "Job Area").orElse(null));
        return Optional.of(draft);
    }

    private static Optional<String> property(Document document, String name) {
        String text = document.select("[itemprop=" + name + "]").stream()
                .map(Html::text)
                .filter(value -> !value.isBlank())
                .collect(Collectors.joining("\n\n"));
        return text.isBlank() ? Optional.empty() : Optional.of(text);
    }

    // The element whose own text is the label, and the value in the element after it.
    private static Optional<String> label(Document document, String label) {
        for (Element element : document.getElementsMatchingOwnText("^\\s*" + label + "\\s*:?\\s*$")) {
            Element value = element.nextElementSibling();
            if (value != null && !value.text().isBlank()) {
                return Optional.of(value.text().strip());
            }
        }
        return Optional.empty();
    }
}
