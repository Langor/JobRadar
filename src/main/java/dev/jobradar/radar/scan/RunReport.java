package dev.jobradar.radar.scan;

import dev.jobradar.radar.report.Reports;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/** Writes the report of a run or a rebuild, under the rule versions the run interpreted and scored with. */
@Component
public class RunReport {

    private static final Logger LOG = LoggerFactory.getLogger(RunReport.class);

    private final Reports reports;
    private final RulesInForce rules;

    public RunReport(Reports reports, RulesInForce rules) {
        this.reports = reports;
        this.rules = rules;
    }

    /**
     * @param review whether the report marks what it shows as reviewed; only a report after a run does (ADR-0016)
     */
    public Reports.Written write(Scan.Result result, boolean review) {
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
        List<String> notes = new ArrayList<>();
        long failed = result.outcomes().stream()
                .filter(outcome -> outcome.outcome()
                        .filter(verdict -> !verdict.succeeded())
                        .isPresent())
                .count();
        if (failed > 0) {
            notes.add(
                    failed + " board(s) could not be read in this run; their postings are as last seen. See Coverage.");
        }
        long partly = result.outcomes().stream()
                .filter(outcome -> outcome.unreadPages() > 0)
                .count();
        if (partly > 0) {
            notes.add(partly + " board(s) read pages that described no posting; those postings keep what was read"
                    + " of them before, or stay undescribed. See Pages unread in Coverage.");
        }
        Reports.Written written = reports.write(
                new Reports.Request(result.run(), inForce.dictionary(), inForce.attributes(), boards, notes, review));
        LOG.info("Report written to {}", written.markdown().toAbsolutePath());
        return written;
    }
}
