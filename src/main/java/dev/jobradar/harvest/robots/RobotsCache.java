package dev.jobradar.harvest.robots;

import dev.jobradar.harvest.source.Host;
import java.time.OffsetDateTime;
import java.util.Locale;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;

/** One robots.txt per host, with the RFC 9309 state it was read in. */
final class RobotsCache {

    enum Availability {
        AVAILABLE,
        UNAVAILABLE,
        UNREACHABLE
    }

    record Entry(String body, Availability availability, OffsetDateTime fetchedAt, OffsetDateTime expiresAt) {}

    private final JdbcClient jdbc;

    RobotsCache(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    Optional<Entry> find(Host host) {
        String sql = """
                SELECT body, availability, fetched_at, expires_at FROM harvest.robots_cache
                WHERE host = :host""";
        return jdbc.sql(sql)
                .param("host", host.name())
                .query((row, n) -> new Entry(
                        row.getString("body"),
                        Availability.valueOf(row.getString("availability").toUpperCase(Locale.ROOT)),
                        row.getObject("fetched_at", OffsetDateTime.class),
                        row.getObject("expires_at", OffsetDateTime.class)))
                .optional();
    }

    void save(Host host, Entry entry) {
        String sql = """
                INSERT INTO harvest.robots_cache (host, body, availability, fetched_at, expires_at)
                VALUES (:host, :body, :availability, :fetchedAt, :expiresAt)
                ON CONFLICT (host) DO UPDATE
                    SET body = excluded.body, availability = excluded.availability,
                        fetched_at = excluded.fetched_at, expires_at = excluded.expires_at""";
        jdbc.sql(sql)
                .param("host", host.name())
                .param("body", entry.body())
                .param("availability", entry.availability().name().toLowerCase(Locale.ROOT))
                .param("fetchedAt", entry.fetchedAt())
                .param("expiresAt", entry.expiresAt())
                .update();
    }
}
