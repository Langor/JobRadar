package dev.jobradar.radar.scan;

import java.nio.file.Path;
import java.util.Objects;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Where the private configuration files are and whether they are imported when the application starts
 * (docs/design/configuration.md).
 *
 * @param dir the directory holding companies.yml, scoring-profile.yml and intents.yml
 * @param importOnStartup false only where the files are deliberately absent, such as the test suite
 */
@ConfigurationProperties("jobradar.configuration")
public record ConfigurationImportProperties(
        @DefaultValue(".") Path dir, @DefaultValue("true") boolean importOnStartup) {

    public ConfigurationImportProperties {
        Objects.requireNonNull(dir, "dir");
    }
}
