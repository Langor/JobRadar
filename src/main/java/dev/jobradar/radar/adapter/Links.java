package dev.jobradar.radar.adapter;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.Optional;

/** Addresses as providers write them, some with spaces or other characters a URI does not allow unescaped. */
public final class Links {

    private Links() {}

    /** An absolute address, escaped where the provider left it raw; empty for anything that is not one. */
    public static Optional<URI> absolute(String text) {
        if (text == null || text.isBlank()) {
            return Optional.empty();
        }
        String value = text.strip().replace(" ", "%20");
        try {
            URI uri = new URI(value);
            return uri.isAbsolute() && uri.getHost() != null ? Optional.of(uri) : Optional.empty();
        } catch (URISyntaxException e) {
            return Optional.empty();
        }
    }

    /** An address relative to another, as a link on a page is. */
    public static Optional<URI> resolve(URI base, String text) {
        if (text == null || text.isBlank()) {
            return Optional.empty();
        }
        try {
            return absolute(
                    base.resolve(new URI(text.strip().replace(" ", "%20"))).toString());
        } catch (URISyntaxException | IllegalArgumentException e) {
            return Optional.empty();
        }
    }
}
