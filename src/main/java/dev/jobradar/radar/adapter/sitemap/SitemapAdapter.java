package dev.jobradar.radar.adapter.sitemap;

import dev.jobradar.harvest.run.AttemptOutcome;
import dev.jobradar.radar.adapter.ArchivedExchange;
import dev.jobradar.radar.adapter.BoardAdapter;
import dev.jobradar.radar.adapter.BoardRequests;
import dev.jobradar.radar.adapter.Collected;
import dev.jobradar.radar.adapter.Fetched;
import dev.jobradar.radar.adapter.Listing;
import dev.jobradar.radar.adapter.UnreadPages;
import dev.jobradar.radar.adapter.UnreadableListing;
import dev.jobradar.radar.company.Board;
import dev.jobradar.radar.posting.PostingDraft;
import dev.jobradar.radar.posting.Postings;
import dev.jobradar.radar.posting.SeenPosting;
import java.net.URI;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * A sitemap-indexed source (ADR-0021): the listing is the sitemap, and a posting's page is read when it is new or
 * its {@code lastmod} moved, the freshest first, up to the run's cap; the rest follow in later runs. Absence from
 * a whole sitemap is evidence of disappearance, so a sitemap child that failed makes the listing truncated.
 *
 * <p>What a posting page says is template knowledge, not vendor knowledge (ADR-0021 §5): the generic reader takes
 * schema.org markup, the labelled-pairs reader takes labels and their values.
 */
abstract class SitemapAdapter implements BoardAdapter {

    private static final Logger LOG = LoggerFactory.getLogger(SitemapAdapter.class);

    private static final int MAX_CHILD_SITEMAPS = 60;
    private static final String NO_POSTING = "the page carries no posting";
    // Posting pages sit under a path segment that names them; a listing page ends there, a posting goes on.
    private static final Pattern POSTING_PATH = Pattern.compile(
            "(?i)/(job|jobs|job-offers?|jobdetail|vacanc(y|ies)|positions?|locuri-de-munca|oferte?)/[^/?#]+");

    @Override
    public Collected collect(BoardRequests requests) {
        Board board = requests.board();
        Fetched root = requests.get(board.address(), Map.of(), BoardRequests.LARGE);
        if (!(root instanceof Fetched.Received received)) {
            return stopped(root);
        }
        Sitemap sitemap = Sitemap.read(received.body());
        List<Sitemap.Entry> entries = new ArrayList<>();
        if (sitemap.index()) {
            for (Sitemap.Entry child :
                    sitemap.entries().stream().limit(MAX_CHILD_SITEMAPS).toList()) {
                Fetched fetched = requests.get(child.location(), Map.of(), BoardRequests.LARGE);
                if (fetched instanceof Fetched.Received childSitemap) {
                    Sitemap read = Sitemap.read(childSitemap.body());
                    if (!read.index()) {
                        entries.addAll(read.entries());
                    }
                } else if (fetched instanceof Fetched.Refused refused && refused.outcome() == AttemptOutcome.SKIPPED) {
                    break;
                }
            }
        } else {
            entries.addAll(sitemap.entries());
        }
        Map<String, Postings.Known> known = requests.known();
        ElsewhereByUrl elsewhere = ElsewhereByUrl.learn(known.values(), requests.scopeCountries());
        long excluded = entries.stream()
                .filter(entry -> board.excludes(entry.location().getRawPath()))
                .count();
        if (excluded > 0) {
            LOG.info("{}: {} address(es) under the paths the board excludes are not read", board.key(), excluded);
        }
        List<Sitemap.Entry> worth = postings(board, entries).values().stream()
                .filter(entry -> worthReading(entry, known.get(externalId(entry.location()))))
                .toList();
        List<Sitemap.Entry> toRead = worth.stream()
                .filter(entry -> !elsewhere.test(entry.location()))
                .sorted(Comparator.comparing(
                        (Sitemap.Entry entry) -> entry.lastmod().orElse(Instant.EPOCH), Comparator.reverseOrder()))
                .toList();
        if (toRead.size() < worth.size()) {
            LOG.info(
                    "{}: {} posting page(s) not fetched, their address names a place outside the scope",
                    board.key(),
                    worth.size() - toRead.size());
        }
        for (Sitemap.Entry entry : toRead) {
            if (!requests.mayReadPostingPage()) {
                break;
            }
            Fetched page = requests.postingPage(pageRequest(entry.location()), Map.of("Accept", "text/html"));
            if (page instanceof Fetched.Refused refused && refused.outcome() == AttemptOutcome.SKIPPED) {
                break;
            }
        }
        return Collected.READY;
    }

    @Override
    public Listing parse(Board board, List<ArchivedExchange> exchanges) {
        Map<URI, ArchivedExchange> byRequest = new HashMap<>();
        exchanges.forEach(exchange -> byRequest.putIfAbsent(exchange.requested(), exchange));
        ArchivedExchange root = byRequest.get(board.address());
        if (root == null || !root.hasBody()) {
            throw new UnreadableListing("No sitemap of " + board.key() + " in the archive");
        }
        Sitemap sitemap = Sitemap.read(root.body());
        List<Sitemap.Entry> entries = new ArrayList<>();
        Map<URI, ArchivedExchange> listedBy = new HashMap<>();
        boolean cut = false;
        if (sitemap.index()) {
            for (Sitemap.Entry child :
                    sitemap.entries().stream().limit(MAX_CHILD_SITEMAPS).toList()) {
                ArchivedExchange childSitemap = byRequest.get(child.location());
                if (childSitemap == null || !childSitemap.hasBody()) {
                    cut = true;
                    continue;
                }
                Sitemap read = Sitemap.read(childSitemap.body());
                if (!read.index()) {
                    read.entries().forEach(entry -> listedBy.put(entry.location(), childSitemap));
                    entries.addAll(read.entries());
                }
            }
        } else {
            sitemap.entries().forEach(entry -> listedBy.put(entry.location(), root));
            entries.addAll(sitemap.entries());
        }
        Map<String, Sitemap.Entry> postings = postings(board, entries);
        if (postings.isEmpty()) {
            throw new UnreadableListing(
                    "The sitemap of " + board.key() + " lists no posting pages among " + entries.size() + " addresses");
        }
        List<SeenPosting> seen = new ArrayList<>();
        int pagesRead = 0;
        List<UnreadPages.UnreadPage> unread = new ArrayList<>();
        List<UnreadPages.UnreadPage> unanswered = new ArrayList<>();
        for (Map.Entry<String, Sitemap.Entry> posting : postings.entrySet()) {
            Sitemap.Entry entry = posting.getValue();
            ArchivedExchange page = byRequest.get(pageRequest(entry.location()));
            ArchivedExchange listing = listedBy.get(entry.location());
            if (page == null || !page.hasBody()) {
                // Listed, and its page not read in this attempt: present, with what was read before still standing.
                // A page that was asked for and answered with nothing to read is named with the pages that
                // described no posting: an address the host answers 400 to in every run is a posting never read,
                // and nothing else would say so. A 404 or a 410 is an answer, that the posting is gone.
                if (page != null && page.status() != 404 && page.status() != 410) {
                    unanswered.add(new UnreadPages.UnreadPage(
                            page.requested(), "the page answered " + page.status() + " and nothing to read"));
                }
                seen.add(SeenPosting.listed(
                        posting.getKey(), listing.requireSnapshot(), listing.receivedAt(), Optional.empty()));
                continue;
            }
            pagesRead++;
            Optional<PostingDraft> draft;
            String reason = NO_POSTING;
            try {
                draft = readPage(page);
            } catch (UnreadableListing e) {
                // One page that does not read is one posting not described; the board fails only when no page reads.
                draft = Optional.empty();
                reason = UnreadPages.withoutAddress(e.getMessage(), page.requested(), page.answeredBy());
            }
            if (draft.isEmpty()) {
                // Listed, not described; the page may also not be a posting any more, such as a redirect to the search.
                unread.add(new UnreadPages.UnreadPage(page.requested(), reason));
                seen.add(SeenPosting.listed(
                        posting.getKey(), listing.requireSnapshot(), listing.receivedAt(), Optional.empty()));
                continue;
            }
            seen.add(new SeenPosting(
                    posting.getKey(), draft, page.requireSnapshot(), page.receivedAt(), entry.lastmod(), false));
        }
        // The board fails only by pages that answered and described nothing: a few postings closed between the
        // sitemap and the read answer 404, and that is no template that changed.
        if (pagesRead >= 3 && unread.size() == pagesRead) {
            UnreadPages.UnreadPage first = unread.getFirst();
            throw new UnreadableListing("None of the " + pagesRead + " posting pages of " + board.key()
                    + " could be read; the first, " + first.address() + ": " + first.reason());
        }
        unread.addAll(unanswered);
        UnreadPages pages = new UnreadPages(pagesRead + unanswered.size(), unread);
        Listing read;
        if (cut) {
            read = Listing.truncated(seen);
        } else {
            read = board.declaresComplete() ? Listing.complete(seen) : Listing.structurallyPartial(seen);
        }
        return read.withUnreadPages(pages);
    }

    /** The posting read from its page; empty when the page carries no posting. */
    protected abstract Optional<PostingDraft> readPage(ArchivedExchange page);

    /** The request that reads a posting's page, which may pin the locale (ADR-0021 §6). */
    protected URI pageRequest(URI location) {
        return location;
    }

    // One entry per posting, however many locales or duplicates the sitemap lists it under. An address under a path
    // the board's owner excluded is no posting page, whatever it reads like: one careers site keeps the pages about
    // its professions under /jobs/ and its postings under /job-offers/.
    private static Map<String, Sitemap.Entry> postings(Board board, List<Sitemap.Entry> entries) {
        Map<String, Sitemap.Entry> postings = new LinkedHashMap<>();
        for (Sitemap.Entry entry : entries) {
            String path = entry.location().getRawPath();
            if (POSTING_PATH.matcher(path).find() && !board.excludes(path)) {
                postings.putIfAbsent(externalId(entry.location()), entry);
            }
        }
        return postings;
    }

    private static boolean worthReading(Sitemap.Entry entry, Postings.Known known) {
        if (known == null || !known.described()) {
            return true;
        }
        return entry.lastmod().isPresent() && !entry.lastmod().equals(known.indexLastmod());
    }

    // The page's address without its query: a posting's identity must not change with a tracking parameter.
    static String externalId(URI location) {
        return (location.getRawAuthority() + location.getRawPath()).toLowerCase(Locale.ROOT);
    }

    private static Collected stopped(Fetched fetched) {
        return switch (fetched) {
            case Fetched.Refused refused -> Collected.stopped(refused);
            case Fetched.Absent absent ->
                Collected.stopped(
                        new Fetched.Refused(AttemptOutcome.NOT_FOUND, "the sitemap answered " + absent.status()));
            case Fetched.Received received -> Collected.READY;
        };
    }

    // The element whose own text is the label, and the value in the element after it.
    protected static Optional<String> label(Document document, String label) {
        for (Element element : document.getElementsMatchingOwnText("^\\s*" + label + "\\s*:?\\s*$")) {
            Element value = element.nextElementSibling();
            if (value != null && !value.text().isBlank()) {
                return Optional.of(value.text().strip());
            }
        }
        return Optional.empty();
    }
}
