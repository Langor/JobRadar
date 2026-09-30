package dev.jobradar.radar.scan;

import java.nio.file.Path;
import java.util.Objects;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Where the private configuration files are and whether they are imported when the application starts
 * (docs/design/configuration.md).
 *
 * <p>The directory is bound as text and made a path here. Bound as a path, Spring resolves it as a resource, and in
 * a web application a relative one lands in the servlet container's temporary document root instead of the working
 * directory.
 *
 * @param dir the directory holding companies.yml, scoring-profile.yml and intents.yml, relative to the working
 *     directory unless absolute
 * @param importOnStartup false only where the files are deliberately absent, such as the test suite
 */
@ConfigurationProperties("jobradar.configuration")
public record ConfigurationImportProperties(
        @DefaultValue(".") String dir, @DefaultValue("true") boolean importOnStartup) {

    public ConfigurationImportProperties {
        Objects.requireNonNull(dir, "dir");
    }

    public Path directory() {
        return Path.of(dir);
    }
}
