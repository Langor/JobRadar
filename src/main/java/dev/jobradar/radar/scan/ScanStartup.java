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
 * Runs once and exits when asked to: {@code --jobradar.scan.mode=run} polls the boards and writes the report,
 * {@code rebuild} recomputes from the archive. Ordered after the configuration import, and application runners run
 * one after another, so a run never starts on a configuration that is still being imported.
 */
@Component
@Order(2)
class ScanStartup implements ApplicationRunner {

    private static final Logger LOG = LoggerFactory.getLogger(ScanStartup.class);

    private final Scan scan;
    private final ScanProperties properties;
    private final RunReport report;
    private final ConfigurableApplicationContext context;

    ScanStartup(Scan scan, ScanProperties properties, RunReport report, ConfigurableApplicationContext context) {
        this.scan = scan;
        this.properties = properties;
        this.report = report;
        this.context = context;
    }

    @Override
    public void run(ApplicationArguments arguments) {
        switch (properties.mode()) {
            case OFF -> {
                return;
            }
            case RUN -> report.write(scan.run(), true);
            case REBUILD -> report.write(scan.rebuild(), false);
        }
        LOG.info("Done; exiting");
        // Closing the context stops everything it started; with nothing left running, the process ends.
        SpringApplication.exit(context, () -> 0);
    }
}
