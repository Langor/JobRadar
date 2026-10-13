package dev.jobradar.radar.adapter.sitemap;

import dev.jobradar.radar.adapter.ArchivedExchange;
import dev.jobradar.radar.adapter.Countries;
import dev.jobradar.radar.adapter.Dates;
import dev.jobradar.radar.adapter.Html;
import dev.jobradar.radar.company.ExtractionKind;
import dev.jobradar.radar.posting.PostingDraft;
import dev.jobradar.radar.posting.PostingField;
import java.net.URI;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.springframework.stereotype.Component;

/**
 * Posting pages that state their facts as labels and values instead of schema.org (ADR-0021 §5): the label's text
 * is found and the value beside it taken. Labels are content, which a redesign changes less often than class names.
 * They are localised, so the page is requested in English (§6); a posting published in another language answers in
 * that language whatever was asked, and is read by the labels of that language (addendum of 2026-10-13). A page with
 * the labels of no language known here is not read as a posting.
 */
@Component
class LabelledPairsSitemapAdapter extends SitemapAdapter {

    // The labels as the pages state them, one set for each language a posting was seen published in. A set is told
    // by the label of the request's number, and the day and month of a date stand in that language's order: nothing
    // in "9/4/26" says which is which.
    private static final List<Labels> LANGUAGES = List.of(
            new Labels(
                    "Request ID",
                    "Posting Start Date",
                    "Job Area",
                    "Work Site",
                    "Contract Type",
                    "Brand",
                    "Job Location",
                    false),
            new Labels(
                    "Anfrage ID",
                    "Startdatum der Ausschreibung",
                    "Job-Bereich",
                    "Arbeitsort",
                    "Vertragsart",
                    "Marke",
                    "Stellenstandort",
                    true),
            new Labels(
                    "Identifiant de la demande",
                    "Date de début de publication",
                    "Domaine d’emploi",
                    "Site de travail",
                    "Type de contrat",
                    "Marque",
                    "Site de l’emploi",
                    true));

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
        Optional<Labels> language = LANGUAGES.stream()
                .filter(labels -> label(document, labels.requestId()).isPresent())
                .findFirst();
        if (title.isEmpty() || language.isEmpty()) {
            return Optional.empty();
        }
        Labels labels = language.get();
        // "Romania - Bucharest": country first, then the city; the country is named in English in every language.
        Optional<String> location = label(document, labels.jobLocation());
        List<String> locations = location.map(List::of).orElse(List.of());
        Optional<String> country = location.map(text -> text.split(" - ")[0]).flatMap(Countries::iso2);
        Optional<String> started = label(document, labels.startDate());
        Optional<Instant> published =
                labels.dayFirst() ? started.flatMap(Dates::parseDayFirst) : started.flatMap(Dates::parseMonthFirst);
        PostingDraft draft = PostingDraft.titled(title.get())
                .withUrl(URI.create(page.requested().toString().replaceFirst("[?&]locale=en_US$", "")))
                .withLocations(locations)
                .withCountry(country.orElse(null))
                .withDescription(property(document, "description").orElse(null))
                .withEmployer(label(document, labels.brand()).orElse(null))
                .withPublished(published, PostingDraft.DateSource.MARKUP)
                .withField(
                        PostingField.EMPLOYMENT_TYPE,
                        label(document, labels.contractType()).orElse(null))
                .withField(
                        PostingField.WORKPLACE,
                        label(document, labels.workSite()).orElse(null))
                .withField(
                        PostingField.DEPARTMENT,
                        label(document, labels.jobArea()).orElse(null));
        return Optional.of(draft);
    }

    private static Optional<String> property(Document document, String name) {
        String text = document.select("[itemprop=" + name + "]").stream()
                .map(Html::text)
                .filter(value -> !value.isBlank())
                .collect(Collectors.joining("\n\n"));
        return text.isBlank() ? Optional.empty() : Optional.of(text);
    }

    /**
     * The labels of one language.
     *
     * @param dayFirst whether a date in that language is written day first, as {@code 02.09.26} and
     *     {@code 17/09/2026} are, rather than month first
     */
    private record Labels(
            String requestId,
            String startDate,
            String jobArea,
            String workSite,
            String contractType,
            String brand,
            String jobLocation,
            boolean dayFirst) {}
}
