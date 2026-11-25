package dev.jobradar.radar.adapter;

import dev.jobradar.radar.company.ExtractionKind;
import dev.jobradar.radar.company.Providers;
import java.net.URI;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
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
class KnownProviders implements Providers {

    private record Entry(ExtractionKind kind, boolean complete, boolean datedByFirstReading) {

        Entry(ExtractionKind kind, boolean complete) {
            this(kind, complete, false);
        }
    }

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
            // The whole board, read every run, and no publication date anywhere in it: a posting is dated by the run
            // that first listed it (ADR-0016 addendum of 2026-11-25).
            Map.entry("joberty", new Entry(ExtractionKind.ATS_FEED, true, true)),
            // The latest hundred postings or so, not the board.
            Map.entry("remoteok", feed(false)),
            // Server-rendered listing pages with a data attribute on every card.
            Map.entry("luxoft", new Entry(ExtractionKind.EMBEDDED_JSON, true)),
            // Server-rendered listing pages of a search that states its total, posting pages with schema.org.
            Map.entry("helloworld", new Entry(ExtractionKind.CSS, true)),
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
        return Optional.of(new Traits(entry.complete(), entry.datedByFirstReading()));
    }

    @Override
    public Set<String> known() {
        return new TreeSet<>(PROVIDERS.keySet());
    }

    // Where each provider puts a posting, and which part of the address names its board.
    private record Address(String provider, Pattern host, Pattern path) {}

    private static final List<Address> ADDRESSES = List.of(
            // tenant.wd3.myworkdayjobs.com/en-US/SITE/job/...: the slug is the tenant and the site.
            new Address(
                    "workday",
                    Pattern.compile("([a-z0-9-]+)\\.wd\\d+\\.myworkdayjobs\\.com"),
                    Pattern.compile("^/(?:[a-z]{2}-[A-Z]{2}/)?([^/]+)/job/.+")),
            new Address(
                    "greenhouse",
                    Pattern.compile("(?:job-boards|boards)(?:\\.eu)?\\.greenhouse\\.io"),
                    Pattern.compile("^/([^/]+)/jobs/.+")),
            new Address("lever", Pattern.compile("jobs(?:\\.eu)?\\.lever\\.co"), Pattern.compile("^/([^/]+)/.+")),
            new Address("ashby", Pattern.compile("jobs\\.ashbyhq\\.com"), Pattern.compile("^/([^/]+)/.+")),
            new Address("workable", Pattern.compile("apply\\.workable\\.com"), Pattern.compile("^/([^/]+)/j/.+")),
            new Address(
                    "smartrecruiters",
                    Pattern.compile("(?:jobs|www|careers)\\.smartrecruiters\\.com"),
                    Pattern.compile("^/([^/]+)/\\d+.*")),
            new Address(
                    "teamtailor", Pattern.compile("([a-z0-9-]+)\\.teamtailor\\.com"), Pattern.compile("^/jobs/.+")));

    @Override
    public Optional<BoardAt> boardAt(URI address) {
        String host = Optional.ofNullable(address.getHost()).orElse("").toLowerCase(Locale.ROOT);
        String path = Optional.ofNullable(address.getRawPath()).orElse("");
        for (Address known : ADDRESSES) {
            Matcher onHost = known.host().matcher(host);
            Matcher onPath = known.path().matcher(path);
            if (!onHost.matches() || !onPath.matches()) {
                continue;
            }
            String slug =
                    switch (known.provider()) {
                        case "workday" -> onHost.group(1) + "/" + onPath.group(1);
                        case "teamtailor" -> onHost.group(1);
                        default -> onPath.group(1);
                    };
            return Optional.of(new BoardAt(known.provider(), slug));
        }
        return Optional.empty();
    }

    private static Entry feed(boolean complete) {
        return new Entry(ExtractionKind.ATS_FEED, complete);
    }
}
