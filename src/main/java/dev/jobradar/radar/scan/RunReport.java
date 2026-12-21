package dev.jobradar.radar.scan;

import dev.jobradar.radar.report.Reports;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/** Writes the report of a run or a rebuild, under the rule versions the run interpreted and scored with. */
@Component
public class RunReport {

    private static final Logger LOG = LoggerFactory.getLogger(RunReport.class);
    // A week of weekday runs: long enough that a host's bad days are over, short enough to be seen within the week.
    private static final int TRUNCATED_RUNS_TO_NOTE = 5;

    private final Reports reports;
    private final RulesInForce rules;
    private final MarketSection market;

    public RunReport(Reports reports, RulesInForce rules, MarketSection market) {
        this.reports = reports;
        this.rules = rules;
        this.market = market;
    }

    /**
     * @param review whether the report marks what it shows as reviewed; only a report after a run does (ADR-0016)
     * @param indexed whether this run brought the search index up to date; the market section is read from it
     */
    public Reports.Written write(Scan.Result result, boolean review, Indexing.Outcome indexed) {
        RulesInForce.Rules inForce = rules.current();
        List<Reports.BoardOutcome> boards = result.outcomes().stream()
                .sorted(Comparator.comparing(outcome -> outcome.board().key()))
                .map(outcome -> new Reports.BoardOutcome(
                        outcome.board().key(),
                        outcome.board().company().orElse("many employers"),
                        outcome.outcome()
                                .map(verdict ->
                                        verdict.name().toLowerCase(Locale.ROOT).replace('_', ' ')
                                                + (outcome.detail().isBlank() ? "" : ": " + outcome.detail()))
                                .orElse(outcome.detail()),
                        outcome.postings(),
                        outcome.unreadPages(),
                        outcome.unread().stream()
                                .map(page -> new Reports.UnreadPage(
                                        page.address().toString(), page.reason(), page.runsInARow()))
                                .toList()))
                .toList();
        List<String> notes = notes(result.outcomes(), result.unprocessed());
        indexed.note().ifPresent(notes::add);
        // The slice is read from the index, so only an index this run wrote can speak for this run.
        Reports.Market market = indexed.written() ? this.market.write() : MarketSection.unavailable();
        List<Reports.UnprocessedHost> unprocessed = result.unprocessed().stream()
                .sorted(Comparator.comparing(FollowedHost.Failure::host))
                .map(failure -> new Reports.UnprocessedHost(failure.host(), failure.reason()))
                .toList();
        Reports.Written written = reports.write(new Reports.Request(
                result.run(),
                inForce.dictionary(),
                inForce.attributes(),
                boards,
                notes,
                review,
                Optional.of(market),
                unprocessed));
        LOG.info("Report written to {}", written.markdown().toAbsolutePath());
        return written;
    }

    /** What a reader should know before the vacancies: the boards this run could not rely on, and why. */
    static List<String> notes(List<SourceOutcome> outcomes, List<FollowedHost.Failure> unprocessed) {
        List<String> notes = new ArrayList<>();
        long failed = outcomes.stream()
                .filter(outcome -> outcome.outcome()
                        .filter(verdict -> !verdict.succeeded())
                        .isPresent())
                .count();
        if (failed > 0) {
            notes.add(
                    failed + " board(s) could not be read in this run; their postings are as last seen. See Coverage.");
        }
        long partly =
                outcomes.stream().filter(outcome -> outcome.unreadPages() > 0).count();
        if (partly > 0) {
            notes.add(partly + " board(s) read pages that described no posting; those postings keep what was read"
                    + " of them before, or stay undescribed. See Pages unread in Coverage.");
        }
        // A truncated listing is no evidence of absence, and that is right for one read. Run after run it means the
        // listing's end is not recognised: one board read so for thirty-one runs, its closed postings shown as open,
        // with nothing failing. The table alone did not say it, since a partial listing is normal for other boards.
        List<String> cutShort = outcomes.stream()
                .filter(outcome -> outcome.truncatedInARow() >= TRUNCATED_RUNS_TO_NOTE)
                .map(outcome -> outcome.board().key())
                .sorted()
                .toList();
        if (!cutShort.isEmpty()) {
            notes.add(cutShort.size() + " board(s) had their listing cut short in each of their last "
                    + TRUNCATED_RUNS_TO_NOTE + " runs or more, so no posting of theirs can be found gone and closed"
                    + " ones stay as open: " + String.join(", ", cutShort) + ". See Coverage.");
        }
        if (!unprocessed.isEmpty()) {
            String hosts = unprocessed.stream()
                    .map(FollowedHost.Failure::host)
                    .sorted()
                    .collect(Collectors.joining(", "));
            notes.add(
                    unprocessed.size() + " host(s) the copies link to could not be processed in this run; their copies"
                            + " are as before and are read again in the next one: " + hosts
                            + ". See Pages the copies link to.");
        }
        return notes;
    }
}
