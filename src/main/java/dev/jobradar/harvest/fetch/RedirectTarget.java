package dev.jobradar.harvest.fetch;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Optional;

/**
 * Where a redirect leads: its {@code Location} resolved against the address that answered. One rule for the fetcher
 * that follows a redirect and for the archive that reads the hops back, so the two cannot disagree on which page
 * continues a redirect (ADR-0022 addendum of 2026-10-13).
 */
final class RedirectTarget {

    // A Location is written less strictly than a URI allows: one careers site sends a path with raw spaces where the
    // address it redirects from had an encoded plus sign, and raw UTF-8 where it had an encoded letter. A browser
    // follows such a redirect by encoding what may not stand in an address, and so does this.
    private static final String NOT_ALLOWED = " \"<>\\^`{|}";

    private RedirectTarget() {}

    /** The address to ask next; empty when the header names nothing an address can be made of. */
    static Optional<URI> of(URI from, String location) {
        try {
            return Optional.of(from.resolve(encoded(location.strip())));
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
    }

    // Only a Location a URI refuses is changed, and one it accepts not at all: the archive holds the addresses of the
    // redirects followed so far, written as they were asked, and reading them back must give the same addresses. A
    // header's bytes arrive as Latin-1 characters, so a character up to 0xFF is the byte the host sent — the second
    // byte of a UTF-8 "É" is a control character, of "à" a no-break space. Where one such byte must be encoded, every
    // byte above ASCII is: half a letter encoded and half not is no UTF-8 at all, and the host answers 400 to it.
    private static String encoded(String location) {
        boolean rawBytes = location.chars().anyMatch(c -> c >= 0x80 && c <= 0xFF && refused((char) c));
        StringBuilder address = new StringBuilder(location.length());
        for (int i = 0; i < location.length(); i++) {
            char c = location.charAt(i);
            boolean encode = c >= 0x80 && c <= 0xFF ? rawBytes : NOT_ALLOWED.indexOf(c) >= 0 || refused(c);
            if (!encode) {
                address.append(c);
            } else if (c <= 0xFF) {
                address.append(String.format(Locale.ROOT, "%%%02X", (int) c));
            } else {
                for (byte b : String.valueOf(c).getBytes(StandardCharsets.UTF_8)) {
                    address.append(String.format(Locale.ROOT, "%%%02X", b & 0xFF));
                }
            }
        }
        return address.toString();
    }

    private static boolean refused(char c) {
        return Character.isISOControl(c) || Character.isSpaceChar(c);
    }
}
