package dev.jobradar.radar.scan;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Objects;
import java.util.stream.Collectors;
import org.springframework.core.io.ClassPathResource;
import tools.jackson.core.JacksonException;
import tools.jackson.core.TokenStreamLocation;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.MapperFeature;
import tools.jackson.databind.PropertyNamingStrategies;
import tools.jackson.dataformat.yaml.YAMLMapper;

/**
 * Reads the configuration files into the records their owners define. Keys are kebab-case and exact, an unknown
 * key is refused rather than ignored, and vocabulary values are spelled as they are stored. A failure names the
 * file, the line and column, and the path of the entry at fault, such as {@code companies[12].boards[0].provider}.
 */
final class ConfigurationFiles {

    private static final YAMLMapper YAML = YAMLMapper.builder()
            .propertyNamingStrategy(PropertyNamingStrategies.KEBAB_CASE)
            .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .enable(MapperFeature.ACCEPT_CASE_INSENSITIVE_ENUMS)
            .build();

    private ConfigurationFiles() {}

    /** A private file from the configuration directory; its committed example says how to start one. */
    static <T> T read(Path file, Class<T> type, String example) {
        if (!Files.isRegularFile(file)) {
            throw new InvalidConfigurationException(file.toAbsolutePath() + " does not exist; start from " + example
                    + " in the repository, or switch the import off with jobradar.configuration.import-on-startup");
        }
        try (Reader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            return read(
                    reader, Objects.requireNonNullElse(file.getFileName(), file).toString(), type);
        } catch (IOException e) {
            throw new InvalidConfigurationException(file + " cannot be read: " + e.getMessage());
        }
    }

    /** A committed rule file from the classpath. */
    static <T> T readResource(String location, Class<T> type) {
        try (InputStream in = new ClassPathResource(location).getInputStream();
                Reader reader = new InputStreamReader(in, StandardCharsets.UTF_8)) {
            return read(reader, location, type);
        } catch (IOException e) {
            throw new InvalidConfigurationException(location + " cannot be read from the classpath: " + e.getMessage());
        }
    }

    private static <T> T read(Reader reader, String name, Class<T> type) {
        T value;
        try {
            value = YAML.readValue(reader, type);
        } catch (JacksonException e) {
            throw new InvalidConfigurationException(describe(name, e));
        }
        if (value == null) {
            throw new InvalidConfigurationException(name + " is empty");
        }
        return value;
    }

    static String describe(String name, JacksonException e) {
        StringBuilder where = new StringBuilder(name);
        TokenStreamLocation location = e.getLocation();
        if (location != null && location.getLineNr() > 0) {
            where.append(", line ")
                    .append(location.getLineNr())
                    .append(", column ")
                    .append(location.getColumnNr());
        }
        String path = pathOf(e.getPath());
        if (!path.isEmpty()) {
            where.append(", at ").append(path);
        }
        // A record that refuses its values says why in its own words; Jackson's wrapping adds nothing to that.
        Throwable cause = e.getCause();
        String reason = cause instanceof IllegalArgumentException || cause instanceof NullPointerException
                ? cause.getMessage()
                : e.getOriginalMessage();
        return where + ": " + reason;
    }

    private static String pathOf(List<JacksonException.Reference> references) {
        return references.stream()
                .map(reference -> reference.getIndex() >= 0
                        ? "[" + reference.getIndex() + "]"
                        : "." + reference.getPropertyName())
                .collect(Collectors.joining())
                .replaceFirst("^\\.", "");
    }
}
