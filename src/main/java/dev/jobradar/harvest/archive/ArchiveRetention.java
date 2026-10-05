package dev.jobradar.harvest.archive;

import java.time.Clock;
import java.time.Duration;
import java.time.OffsetDateTime;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Bounds the archive (ADR-0003 addendum of 2026-10-01). A body is kept while it is the latest answer to its request —
 * what the next conditional request and the next re-parse need — or while any page referred to it within the window;
 * after that only its metadata and hash stay. The archive then holds one copy of what is live plus the recent past,
 * instead of every version ever received. A page of a host reached by following a link is kept for the window only
 * (ADR-0003 addendum of 2026-10-05): what it said is in the posting it described, and the latest answer to each such
 * address would otherwise be kept for every posting ever followed.
 */
@Component
public class ArchiveRetention {

    private final JdbcClient jdbc;
    private final Clock clock;
    private final Duration window;

    public ArchiveRetention(
            JdbcClient jdbc, Clock clock, @Value("${jobradar.archive.keep-bodies-for:P30D}") Duration window) {
        this.jdbc = jdbc;
        this.clock = clock;
        if (window.isNegative() || window.isZero()) {
            throw new IllegalArgumentException("The retention window is positive, was " + window);
        }
        this.window = window;
    }

    /** Removes the bodies past the window, and says how many. */
    @Transactional
    public int prune() {
        OffsetDateTime now = OffsetDateTime.now(clock);
        String sql = """
                WITH latest AS (
                    SELECT DISTINCT ON (a.source_id, p.method, p.url, p.request_body) p.snapshot_id
                    FROM harvest.fetch_page p
                    JOIN harvest.fetch_attempt a ON a.id = p.fetch_attempt_id
                    JOIN harvest.source s ON s.id = a.source_id
                    WHERE p.snapshot_id IS NOT NULL AND s.origin = 'declared'
                    ORDER BY a.source_id, p.method, p.url, p.request_body, p.received_at DESC)
                UPDATE harvest.snapshot s SET body = NULL, pruned_at = :now
                WHERE s.body IS NOT NULL
                  AND s.id NOT IN (SELECT snapshot_id FROM latest)
                  AND NOT EXISTS (SELECT 1 FROM harvest.fetch_page p
                                  WHERE p.snapshot_id = s.id AND p.received_at >= :cutoff)""";
        return jdbc.sql(sql)
                .param("now", now)
                .param("cutoff", now.minus(window))
                .update();
    }
}
