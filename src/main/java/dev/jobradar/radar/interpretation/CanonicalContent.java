package dev.jobradar.radar.interpretation;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import tools.jackson.databind.PropertyNamingStrategies;
import tools.jackson.databind.cfg.EnumFeature;
import tools.jackson.databind.json.JsonMapper;

/**
 * A rule set in the one form its version is identified by: JSON with every object's keys sorted, no insignificant
 * whitespace and no absent fields, hashed with SHA-256. The hash covers meaning, not a file's bytes, so reformatting
 * or reordering a file registers no new version (ADR-0008 addendum). Lists keep their order, because some are
 * ordered by meaning; a rule set whose list is a set sorts it before it gets here.
 */
public record CanonicalContent(String json, String sha256) {

    private static final JsonMapper MAPPER = JsonMapper.builder()
            .propertyNamingStrategy(PropertyNamingStrategies.KEBAB_CASE)
            .enable(EnumFeature.WRITE_ENUMS_TO_LOWERCASE)
            .changeDefaultPropertyInclusion(inclusion -> inclusion.withValueInclusion(JsonInclude.Include.NON_NULL))
            .build();

    public CanonicalContent {
        Objects.requireNonNull(json, "json");
        Objects.requireNonNull(sha256, "sha256");
    }

    public static CanonicalContent of(Object rules) {
        Object plain = MAPPER.convertValue(Objects.requireNonNull(rules, "rules"), Object.class);
        String json = MAPPER.writeValueAsString(sorted(plain));
        return new CanonicalContent(json, sha256Of(json));
    }

    private static Object sorted(Object node) {
        if (node instanceof Map<?, ?> object) {
            Map<String, Object> keys = new TreeMap<>();
            object.forEach((key, value) -> keys.put(String.valueOf(key), sorted(value)));
            return keys;
        }
        if (node instanceof List<?> list) {
            return list.stream().map(CanonicalContent::sorted).toList();
        }
        return node;
    }

    private static String sha256Of(String json) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(json.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("Every JDK provides SHA-256", e);
        }
    }
}
