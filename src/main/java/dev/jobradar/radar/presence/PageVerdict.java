package dev.jobradar.radar.presence;

import java.util.Locale;

/**
 * What a targeted check of a posting's own page found (ADR-0005 rule 3, ADR-0026). A definite answer ends the posting
 * at once; a sign ends it when the check before said the same; anything else ends nothing (invariant 3). Mirrors
 * radar.posting_check.verdict.
 */
public enum PageVerdict {
    /** The page carries the posting's markup: it is there, and says what it is. */
    DESCRIBED,
    /** The page answered without markup and without a sign of closing: nothing either way. */
    PRESENT,
    /** 404 or 410. */
    ABSENT,
    /** The markup says the posting was valid through a moment already past when the page answered. */
    EXPIRED,
    /** Sent on to the site's home or its search instead of a posting. A sign, not proof. */
    MOVED_AWAY,
    /** A page without markup that says in words the posting is closed. A sign, not proof. */
    CLOSED_TEXT,
    /** No answer to judge: robots.txt refused, the request failed, the host was given up on. */
    REFUSED;

    /** Whether the posting is there, as its own page shows it. */
    public boolean confirms() {
        return this == DESCRIBED;
    }

    /** Whether this alone ends the posting. */
    public boolean ends() {
        return this == ABSENT || this == EXPIRED;
    }

    /** Whether this ends the posting when the check before it found a sign too. */
    public boolean suggestsEnd() {
        return this == MOVED_AWAY || this == CLOSED_TEXT;
    }

    String column() {
        return name().toLowerCase(Locale.ROOT);
    }
}
