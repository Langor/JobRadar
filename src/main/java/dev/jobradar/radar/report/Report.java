package dev.jobradar.radar.report;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * A report as a model, before it is Markdown: one part per intent and the coverage of the run behind it.
 *
 * @param origin one line on what the report was built from
 * @param notes what the reader should know about how complete it is
 * @param followed what following the links of copies did on each host (ADR-0026)
 * @param proposals boards copies point to that the configuration does not have
 * @param market the market slice of the run, when one was asked for
 */
record Report(
        Instant generatedAt,
        String origin,
        List<String> notes,
        List<IntentReport> intents,
        List<Coverage> coverage,
        List<Followed> followed,
        List<Reports.UnprocessedHost> unprocessed,
        List<Proposal> proposals,
        Optional<Reports.Market> market) {

    Report {
        Objects.requireNonNull(generatedAt, "generatedAt");
        Objects.requireNonNull(origin, "origin");
        notes = List.copyOf(notes);
        intents = List.copyOf(intents);
        coverage = List.copyOf(coverage);
        followed = List.copyOf(followed);
        unprocessed = List.copyOf(unprocessed);
        proposals = List.copyOf(proposals);
        Objects.requireNonNull(market, "market");
    }

    Report(
            Instant generatedAt,
            String origin,
            List<String> notes,
            List<IntentReport> intents,
            List<Coverage> coverage) {
        this(generatedAt, origin, notes, intents, coverage, List.of(), List.of(), List.of(), Optional.empty());
    }

    /**
     * How one board fared.
     *
     * @param unreadPages the posting pages it read that described no posting
     * @param unread those pages by name, as many as the report names of one board
     */
    record Coverage(
            String board,
            String employer,
            String outcome,
            int postings,
            int unreadPages,
            List<Reports.UnreadPage> unread) {

        Coverage {
            unread = List.copyOf(unread);
        }
    }

    /**
     * The pages of one host a run followed links to.
     *
     * @param closing pages that ended their copy or gave a sign of closing
     * @param unanswered requests refused by robots.txt or failed
     */
    record Followed(String host, String robots, int pages, int described, int closing, int unanswered) {}

    /**
     * A board the copies point to that is not configured: worth adding to the company list.
     *
     * @param example one address that led to it
     */
    record Proposal(String provider, String slug, int copies, String example) {}
}
