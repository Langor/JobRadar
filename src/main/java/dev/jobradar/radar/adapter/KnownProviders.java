package dev.jobradar.radar.adapter;

import dev.jobradar.radar.company.ExtractionKind;
import dev.jobradar.radar.company.Providers;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import org.springframework.stereotype.Component;

/**
 * The providers and page templates whose request and response shapes are settled — by an ADR or by the source
 * research — so that each can be read by an adapter plus fixtures. An entry says the design knows how to read the
 * listing; it does not say the adapter is written yet (docs/design/source-research.md).
 *
 * <p>Completeness is a property of how a listing is built (ADR-0013 §4 and its addendum): a whole-board feed or a
 * sitemap enumerates everything, a top-of-board feed or an RSS channel does not. A listing that is a query with a
 * total — a country facet, a keyword search — is complete for its query, and each attempt still checks what it got
 * against the total it was told.
 */
@Component
final class KnownProviders implements Providers {

    private record Entry(ExtractionKind kind, boolean complete) {}

    private static final Map<String, Entry> PROVIDERS = Map.ofEntries(
            // Whole-board feeds of applicant tracking systems.
            Map.entry("greenhouse", feed(true)),
            Map.entry("lever", feed(true)),
            Map.entry("ashby", feed(true)),
            Map.entry("workable", feed(true)),
            Map.entry("recruitee", feed(true)),
            Map.entry("personio", feed(true)),
            // Teamtailor's public feed is the top of the board only: four of thirty-four at one employer.
            Map.entry("teamtailor", feed(false)),
            // The JSON listing is capped at a hundred per query; an attempt above the cap is truncated.
            Map.entry("smartrecruiters", feed(true)),
            // A POST with a JSON body, paged by offset up to its total (ADR-0022).
            Map.entry("workday", feed(true)),
            // Job search APIs with a total, each found in the employer's or the board's own page code.
            Map.entry("beesite", feed(true)),
            Map.entry("jobstream", feed(true)),
            Map.entry("amazon-jobs", feed(true)),
            Map.entry("oracle-recruiting", feed(true)),
            Map.entry("himalayas", feed(true)),
            Map.entry("peviitor", feed(true)),
            // The latest hundred postings or so, not the board.
            Map.entry("remoteok", feed(false)),
            // Server-rendered listing pages with a data attribute on every card.
            Map.entry("luxoft", new Entry(ExtractionKind.EMBEDDED_JSON, true)),
            // A sitemap whose posting pages carry labelled pairs instead of schema.org (ADR-0021).
            Map.entry("labelled-pairs", new Entry(ExtractionKind.SITEMAP, true)));

    // The readers that need no provider: a sitemap enumerates every posting (ADR-0021), an RSS channel caps at ten
    // or twenty items, and a single page with schema.org markup is not a listing at all.
    private static final Map<ExtractionKind, Boolean> GENERIC = Map.of(
            ExtractionKind.SITEMAP, true,
            ExtractionKind.RSS, false,
            ExtractionKind.SCHEMA_ORG, false);

    @Override
    public Optional<Traits> traits(ExtractionKind kind, String provider) {
        if (provider == null) {
            return Optional.ofNullable(GENERIC.get(kind)).map(Traits::new);
        }
        Entry entry = PROVIDERS.get(provider);
        if (entry == null || entry.kind() != kind) {
            return Optional.empty();
        }
        return Optional.of(new Traits(entry.complete()));
    }

    @Override
    public Set<String> known() {
        return new TreeSet<>(PROVIDERS.keySet());
    }

    private static Entry feed(boolean complete) {
        return new Entry(ExtractionKind.ATS_FEED, complete);
    }
}
