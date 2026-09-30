package dev.jobradar.harvest.source;

import java.net.URI;
import java.util.Objects;

/**
 * A source as the configuration declares it: its stable key, the address it is read from, how politely its host
 * is treated, and whether it is polled. A candidate says why it was left unconnected, which is the research log
 * kept as data (ADR-0014).
 *
 * @param verdict why the source is not polled; required for a candidate, empty otherwise
 * @param termsOfUse an obligation the source's terms place on whoever shows its data, such as a followed backlink
 *     (ADR-0013); empty when there is none
 */
public record SourceDeclaration(
        String key, URI baseUrl, HostPolicy politeness, SourceState state, String verdict, String termsOfUse) {

    public SourceDeclaration {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(baseUrl, "baseUrl");
        Objects.requireNonNull(politeness, "politeness");
        Objects.requireNonNull(state, "state");
        if (key.isBlank() || key.chars().anyMatch(Character::isWhitespace)) {
            throw new IllegalArgumentException("A source key is one word without spaces, was '" + key + "'");
        }
        String scheme = baseUrl.getScheme();
        if (!"http".equalsIgnoreCase(scheme) && !"https".equalsIgnoreCase(scheme)) {
            throw new IllegalArgumentException("A source is read over HTTP or HTTPS, was " + baseUrl);
        }
        Host.of(baseUrl);
        verdict = blankToNull(verdict);
        termsOfUse = blankToNull(termsOfUse);
        if (state == SourceState.CANDIDATE && verdict == null) {
            throw new IllegalArgumentException("Candidate source " + key + " must say why it is not connected");
        }
    }

    /** The unit of politeness and of failure the source belongs to. */
    public Host host() {
        return Host.of(baseUrl);
    }

    private static String blankToNull(String text) {
        return text == null || text.isBlank() ? null : text.strip();
    }
}
