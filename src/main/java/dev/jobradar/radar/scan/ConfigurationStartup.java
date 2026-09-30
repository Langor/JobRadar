package dev.jobradar.radar.scan;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/**
 * Imports the configuration when the application starts, so editing a file and restarting is the whole workflow
 * (ADR-0009). An invalid configuration stops the start with every problem listed; a run must never poll sources
 * the owner did not mean to declare.
 */
@Component
@Order(1)
class ConfigurationStartup implements ApplicationRunner {

    private static final Logger LOG = LoggerFactory.getLogger(ConfigurationStartup.class);

    private final ConfigurationImport configurationImport;
    private final ConfigurationImportProperties properties;

    ConfigurationStartup(ConfigurationImport configurationImport, ConfigurationImportProperties properties) {
        this.configurationImport = configurationImport;
        this.properties = properties;
    }

    @Override
    public void run(ApplicationArguments arguments) {
        if (!properties.importOnStartup()) {
            LOG.info("Configuration import on startup is switched off");
            return;
        }
        LOG.info("Importing the configuration from {}", properties.directory().toAbsolutePath());
        ConfigurationImport.Report report = configurationImport.importFrom(properties.directory());
        report.lines().forEach(line -> LOG.info("{}", line));
        report.warnings().forEach(warning -> LOG.warn("{}", warning));
        if (report.changedNothing()) {
            LOG.info("The configuration is as it was imported last time");
        }
    }
}
