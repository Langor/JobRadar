package dev.jobradar.radar.scan;

import dev.jobradar.radar.notify.Deliveries;
import dev.jobradar.radar.notify.Digests;
import dev.jobradar.radar.notify.RunSummary;
import dev.jobradar.radar.report.Reports;
import java.time.Clock;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Queues the digest of a run and delivers what is due (ADR-0016), after the report: under the rule versions the run
 * scored with, so the digest calls a match exactly what the report does. A rebuild never comes here — calibrating the
 * rules must not message anyone — and the queue keeps what a failed delivery left for the next one.
 */
@Component
public class RunDigest {

    private static final Logger LOG = LoggerFactory.getLogger(RunDigest.class);

    private final Digests digests;
    private final Deliveries deliveries;
    private final RulesInForce rules;
    private final Clock clock;

    public RunDigest(Digests digests, Deliveries deliveries, RulesInForce rules, Clock clock) {
        this.digests = digests;
        this.deliveries = deliveries;
        this.rules = rules;
        this.clock = clock;
    }

    /**
     * Queues the run's digest and delivers; whether everything due was delivered.
     *
     * @param report the run's report, whose files go with a digest that has vacancies in it
     */
    public boolean queueAndDeliver(Scan.Result result, Reports.Written report) {
        RulesInForce.Rules inForce = rules.current();
        List<String> failed = result.outcomes().stream()
                .filter(outcome -> outcome.outcome()
                        .filter(verdict -> !verdict.succeeded())
                        .isPresent())
                .map(outcome -> outcome.board().key())
                .sorted()
                .toList();
        result.run().ifPresent(run -> {
            int queued = digests.prepare(
                    new RunSummary(run, clock.instant(), result.outcomes().size(), failed, report.files()),
                    inForce.dictionary(),
                    inForce.attributes());
            LOG.info("Run {} queued {} vacancy notification(s)", run.value(), queued);
        });
        return deliver();
    }

    /** Delivers what is due; whether everything due was delivered. */
    public boolean deliver() {
        Deliveries.Result delivered = deliveries.deliver();
        LOG.info("Delivery: {} sent, {} failed or waiting", delivered.sent(), delivered.failed());
        return delivered.succeeded();
    }
}
