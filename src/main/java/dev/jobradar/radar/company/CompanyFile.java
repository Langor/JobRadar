package dev.jobradar.radar.company;

import dev.jobradar.harvest.source.HostPolicy;
import dev.jobradar.harvest.source.SourceState;
import dev.jobradar.radar.interpretation.Names;
import java.net.URI;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * The company list: where to look, as the owner declares it (ADR-0009). It is an import source, not the truth:
 * the import inserts and updates by key and never deletes, so accumulated history always keeps its parent.
 *
 * <p>Companies carry their boards and the addresses examined without a known way to read them. Boards of many
 * employers — job boards, remote boards — stand on their own, because the vacancy matters more than whom it
 * belongs to (ADR-0024).
 */
public record CompanyFile(
        Defaults defaults, List<CompanyEntry> companies, List<BoardEntry> boards, List<SourceEntry> sources) {

    private static final Pattern SOURCE_KEY = Pattern.compile("[a-z0-9][a-z0-9.-]*:[a-z0-9][a-z0-9._/-]*");

    public CompanyFile {
        defaults = defaults == null ? new Defaults(null) : defaults;
        companies = companies == null ? List.of() : List.copyOf(companies);
        boards = boards == null ? List.of() : List.copyOf(boards);
        sources = sources == null ? List.of() : List.copyOf(sources);
        Set<String> companyKeys = new HashSet<>();
        for (CompanyEntry company : companies) {
            if (!companyKeys.add(Objects.requireNonNull(company, "company").key())) {
                throw new IllegalArgumentException("Company " + company.key() + " is listed twice");
            }
        }
        Set<String> sourceKeys = new HashSet<>();
        for (String key : allSourceKeys(companies, boards, sources)) {
            if (!sourceKeys.add(key)) {
                throw new IllegalArgumentException("Source key " + key + " is used twice");
            }
        }
    }

    /** Every board with the company it belongs to, or none for a board of many employers. */
    public List<Placed<BoardEntry>> placedBoards() {
        List<Placed<BoardEntry>> placed = new ArrayList<>();
        companies.forEach(company -> company.boards().forEach(board -> placed.add(new Placed<>(company, board))));
        boards.forEach(board -> placed.add(new Placed<>(null, board)));
        return placed;
    }

    /** Every address examined without a known way to read it, with the company it belongs to, if any. */
    public List<Placed<SourceEntry>> placedSources() {
        List<Placed<SourceEntry>> placed = new ArrayList<>();
        companies.forEach(company -> company.sources().forEach(source -> placed.add(new Placed<>(company, source))));
        sources.forEach(source -> placed.add(new Placed<>(null, source)));
        return placed;
    }

    private static List<String> allSourceKeys(
            List<CompanyEntry> companies, List<BoardEntry> boards, List<SourceEntry> sources) {
        return Stream.of(
                        companies.stream()
                                .flatMap(company -> company.boards().stream())
                                .map(BoardEntry::key),
                        companies.stream()
                                .flatMap(company -> company.sources().stream())
                                .map(SourceEntry::key),
                        boards.stream().map(BoardEntry::key),
                        sources.stream().map(SourceEntry::key))
                .flatMap(keys -> keys)
                .toList();
    }

    private static String requireSourceKey(String key) {
        if (key == null || !SOURCE_KEY.matcher(key).matches()) {
            throw new IllegalArgumentException(
                    "A source key is kind-or-provider:address in lower case, such as sitemap:careers.example.org,"
                            + " was '" + key + "'");
        }
        return key;
    }

    private static URI requireWebAddress(String what, URI url) {
        if (url == null
                || url.getHost() == null
                || !("http".equalsIgnoreCase(url.getScheme()) || "https".equalsIgnoreCase(url.getScheme()))) {
            throw new IllegalArgumentException(what + " must be an http or https address, was " + url);
        }
        return url;
    }

    private static String blankToNull(String text) {
        return text == null || text.isBlank() ? null : text.strip();
    }

    private static void requireVerdictWhereNeeded(String key, SourceState state, String verdict) {
        if ((state == SourceState.CANDIDATE || state == SourceState.BLOCKED_BY_ROBOTS) && verdict == null) {
            throw new IllegalArgumentException(
                    key + " is " + state.name().toLowerCase(Locale.ROOT) + " and must say why in its verdict");
        }
    }

    /** An entry with the company it was listed under; the company is absent for a board of many employers. */
    public record Placed<T>(CompanyEntry company, T entry) {}

    /** Settings every source takes unless it says otherwise. */
    public record Defaults(Politeness politeness) {

        /** Three seconds between requests to a host and one at a time: the pace of the source research. */
        public static final Politeness POLITENESS = new Politeness(3000, 1);

        public Defaults {
            politeness = politeness == null ? POLITENESS : politeness;
        }
    }

    /**
     * How politely a source's host is treated. A host shared by several sources gets the strictest of their
     * policies, and a crawl delay in its robots.txt is a floor on the delay (data-model.md).
     */
    public record Politeness(int delayMs, int maxConcurrency) {

        public Politeness {
            if (delayMs < 0 || maxConcurrency < 1) {
                throw new IllegalArgumentException("Politeness needs a delay of zero or more and at least one"
                        + " request at a time, was " + delayMs + " ms and " + maxConcurrency);
            }
        }

        public HostPolicy toPolicy() {
            return new HostPolicy(Duration.ofMillis(delayMs), maxConcurrency);
        }
    }

    /** Whether the company still has a careers page at all. */
    public enum Careers {
        OPEN,
        CLOSED
    }

    /**
     * One employer. The key is its identity and never changes; the name is how it is shown and may (ADR-0004).
     *
     * @param country where the employing entity that is tracked sits, as an ISO 3166 alpha-2 code
     * @param flags informational marks with no weight in any score, such as bank-screening (ADR-0010)
     * @param alsoKnownAs the names the employer goes by on boards of many employers — a legal entity, a brand, an
     *     entity whose postings its board lists — as they are written there; how they are compared is the
     *     normalisation rules' (ADR-0004 addendum of 2026-10-05)
     */
    public record CompanyEntry(
            String key,
            String name,
            String country,
            URI careersUrl,
            String sector,
            List<String> flags,
            Careers careers,
            List<BoardEntry> boards,
            List<SourceEntry> sources,
            List<String> alsoKnownAs) {

        public CompanyEntry {
            Names.requireKey("A company key", key);
            name = blankToNull(name);
            if (name == null) {
                throw new IllegalArgumentException("Company " + key + " needs a name");
            }
            if (country != null) {
                Names.requireCountry(country);
            }
            if (careersUrl != null) {
                requireWebAddress("The careers address of " + key, careersUrl);
            }
            if (sector != null) {
                Names.requireKey("The sector of " + key, sector);
            }
            flags = List.copyOf(
                    Names.asSet(flags, flag -> Names.requireKey("A flag of " + key, flag), String::compareTo));
            careers = careers == null ? Careers.OPEN : careers;
            boards = boards == null ? List.of() : List.copyOf(boards);
            sources = sources == null ? List.of() : List.copyOf(sources);
            alsoKnownAs = List.copyOf(Names.asSet(
                    alsoKnownAs,
                    alias -> {
                        if (alias.isBlank()) {
                            throw new IllegalArgumentException("A name company " + key + " goes by is empty");
                        }
                        return alias.strip();
                    },
                    String::compareTo));
        }

        /** Every name the employer goes by: the one it is shown under, then the others. */
        public List<String> names() {
            return Stream.concat(Stream.of(name), alsoKnownAs.stream()).toList();
        }
    }

    /**
     * A board: a source whose listing the design knows how to read, with the scope it claims to cover.
     *
     * @param provider the provider or page template that reads it, as the adapters name it; absent for the
     *     generic reader of its kind
     * @param slug the provider's name for the employer's board, taken from a pointer the employer or the board
     *     publishes, never guessed (invariant 13)
     * @param complete absent to take what the kind of listing allows; false to declare a listing that is less
     *     complete than its kind, such as a sitemap capped at a hundred entries
     * @param evidence the pointer the board rests on, kept with the board
     * @param excludedPaths for a sitemap, the path prefixes under which its addresses are not posting pages, such as
     *     the pages a careers site keeps about its professions; a filter by address may only exclude (invariant 5)
     */
    public record BoardEntry(
            String key,
            ExtractionKind kind,
            String provider,
            String slug,
            URI url,
            Scope scope,
            SourceState state,
            String verdict,
            Boolean complete,
            Politeness politeness,
            String terms,
            String evidence,
            List<String> excludedPaths) {

        public BoardEntry {
            requireSourceKey(key);
            Objects.requireNonNull(kind, "Board " + key + " needs a kind");
            provider = blankToNull(provider);
            slug = blankToNull(slug);
            if (provider != null) {
                Names.requireKey("The provider of " + key, provider);
            }
            if (kind == ExtractionKind.ATS_FEED && (provider == null || slug == null)) {
                throw new IllegalArgumentException("Board " + key + " is a feed and must name its provider and slug");
            }
            requireWebAddress("The address of " + key, url);
            Objects.requireNonNull(scope, "Board " + key + " must declare its scope; {} covers everything");
            state = state == null ? SourceState.ACTIVE : state;
            verdict = blankToNull(verdict);
            requireVerdictWhereNeeded(key, state, verdict);
            terms = blankToNull(terms);
            evidence = blankToNull(evidence);
            excludedPaths = excludedPaths == null ? List.of() : List.copyOf(excludedPaths);
            if (!excludedPaths.isEmpty() && kind != ExtractionKind.SITEMAP) {
                throw new IllegalArgumentException("Board " + key + " excludes paths, which only a sitemap can:"
                        + " no other listing chooses its posting pages by their addresses");
            }
            for (String path : excludedPaths) {
                // A bare "/" would exclude the whole site, and a prefix without it could match inside a segment.
                if (!path.startsWith("/") || path.length() < 2 || !path.equals(path.strip())) {
                    throw new IllegalArgumentException("An excluded path of " + key
                            + " is the start of a path, such as /en/professions/, was '" + path + "'");
                }
            }
        }
    }

    /**
     * An address examined without a known way to read it — blocked, or its listing not found. It is kept in the
     * registry with its verdict, so what was examined and why it is not read stays visible (ADR-0014).
     */
    public record SourceEntry(String key, URI url, SourceState state, String verdict, Politeness politeness) {

        public SourceEntry {
            requireSourceKey(key);
            requireWebAddress("The address of " + key, url);
            state = state == null ? SourceState.CANDIDATE : state;
            if (state == SourceState.ACTIVE) {
                throw new IllegalArgumentException(
                        key + " has no known way to be read, so it cannot be active; declare it as a board");
            }
            verdict = blankToNull(verdict);
            requireVerdictWhereNeeded(key, state, verdict);
        }
    }
}
