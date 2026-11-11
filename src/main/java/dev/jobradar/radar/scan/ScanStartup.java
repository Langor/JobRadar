package dev.jobradar.radar.scan;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.SpringApplication;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/**
 * Runs once and exits when asked to: {@code --jobradar.scan.mode=run} polls the boards, writes the report and
 * delivers the digest, {@code rebuild} recomputes from the archive, {@code deliver} sends what waits in the queue,
 * {@code reindex} writes the search index from the database. A run and a rebuild write the index too, after the
 * boards and before the report; the search engine being down stops neither (ADR-0007).
 * Ordered after the configuration import, and application runners run one after another, so a run never starts on a
 * configuration that is still being imported. A delivery that failed ends the process with a non-zero status, so
 * whatever started it — a person, later a schedule — sees that the digest did not go.
 */
@Component
@Order(2)
class ScanStartup implements ApplicationRunner {

    private static final Logger LOG = LoggerFactory.getLogger(ScanStartup.class);

    private final Scan scan;
    private final ScanProperties properties;
    private final RunReport report;
    private final RunDigest digest;
    private final Indexing indexing;
    private final ConfigurableApplicationContext context;

    ScanStartup(
            Scan scan,
            ScanProperties properties,
            RunReport report,
            RunDigest digest,
            Indexing indexing,
            ConfigurableApplicationContext context) {
        this.scan = scan;
        this.properties = properties;
        this.report = report;
        this.digest = digest;
        this.indexing = indexing;
        this.context = context;
    }

    @Override
    public void run(ApplicationArguments arguments) {
        if (properties.mode() == ScanProperties.Mode.OFF) {
            return;
        }
        boolean delivered =
                switch (properties.mode()) {
                    case OFF -> true;
                    case RUN -> {
                        Scan.Result result = scan.run();
                        Indexing.Outcome indexed = indexing.index();
                        yield digest.queueAndDeliver(result, report.write(result, true, indexed.note()));
                    }
                    case REBUILD -> {
                        Scan.Result result = scan.rebuild();
                        report.write(result, false, indexing.index().note());
                        yield true;
                    }
                    case DELIVER -> digest.deliver();
                    case REINDEX -> indexing.index().written();
                };
        LOG.info(delivered ? "Done; exiting" : "Done, but not everything asked for was done; exiting with status 1");
        // Closing the context stops everything it started; the status is the process's, for whoever started it.
        int status = SpringApplication.exit(context, () -> delivered ? 0 : 1);
        if (status != 0) {
            System.exit(status);
        }
    }
}
