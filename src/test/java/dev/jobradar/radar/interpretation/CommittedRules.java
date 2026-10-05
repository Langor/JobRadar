package dev.jobradar.radar.interpretation;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.MapperFeature;
import tools.jackson.databind.PropertyNamingStrategies;
import tools.jackson.dataformat.yaml.YAMLMapper;

/** The committed rule files, read the way the configuration import reads them, for tests of the rules themselves. */
public final class CommittedRules {

    private static final YAMLMapper YAML = YAMLMapper.builder()
            .propertyNamingStrategy(PropertyNamingStrategies.KEBAB_CASE)
            .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .enable(MapperFeature.ACCEPT_CASE_INSENSITIVE_ENUMS)
            .build();

    private CommittedRules() {}

    public static AttributeRules attributes() {
        return read("rules/attributes.yml", AttributeRules.class);
    }

    public static SkillDictionary dictionary() {
        return read("rules/skill-dictionary.yml", SkillDictionary.class);
    }

    public static NormalisationRules normalisation() {
        return read("rules/normalisation.yml", NormalisationRules.class);
    }

    private static <T> T read(String location, Class<T> type) {
        try (InputStream in = CommittedRules.class.getClassLoader().getResourceAsStream(location)) {
            return YAML.readValue(in, type);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
