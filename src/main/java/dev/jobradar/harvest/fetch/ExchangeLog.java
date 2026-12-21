package dev.jobradar.harvest.fetch;

import dev.jobradar.harvest.archive.SnapshotId;
import dev.jobradar.harvest.run.AttemptId;
import dev.jobradar.harvest.source.SourceId;
import java.net.URI;
import java.net.http.HttpHeaders;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.TreeMap;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectReader;
import tools.jackson.databind.ObjectWriter;
import tools.jackson.databind.json.JsonMapper;

/**
 * The exchanges of each attempt, as {@code harvest.fetch_page} rows, and the transport's part of the attempt
 * row: what went wrong last and how long the exchanges took. The verdict on the attempt is the adapter's and
 * is written by {@code harvest.run}.
 */
@Component
public class ExchangeLog {

    private final JdbcClient jdbc;
    private final ObjectWriter headersWriter;
    private final ObjectReader headersReader;

    public ExchangeLog(JdbcClient jdbc, JsonMapper json) {
        this.jdbc = jdbc;
        this.headersWriter = json.writer();
        this.headersReader = json.readerFor(new TypeReference<Map<String, List<String>>>() {});
    }

    /**
     * Every exchange of an attempt, in the order it happened: what an adapter parses, from the archive rather than
     * from the network (ADR-0002, invariant 2).
     */
    public List<RecordedPage> pages(AttemptId attempt) {
        String sql = """
                SELECT page_no, url, method, request_body, http_status, response_headers::text AS headers,
                       received_at, snapshot_id
                FROM harvest.fetch_page
                WHERE fetch_attempt_id = :attempt
                ORDER BY page_no""";
        return jdbc.sql(sql)
                .param("attempt", attempt.value())
                .query((row, n) -> {
                    byte[] requestBody = row.getBytes("request_body");
                    long snapshot = row.getLong("snapshot_id");
                    Optional<SnapshotId> archived =
                            row.wasNull() ? Optional.empty() : Optional.of(new SnapshotId(snapshot));
                    Map<String, List<String>> headers = headersReader.readValue(row.getString("headers"));
                    return new RecordedPage(
                            row.getInt("page_no"),
                            URI.create(row.getString("url")),
                            HttpMethod.valueOf(row.getString("method")),
                            requestBody == null ? new byte[0] : requestBody,
                            row.getInt("http_status"),
                            headers,
                            row.getObject("received_at", OffsetDateTime.class).toInstant(),
                            archived);
                })
                .list();
    }

    /**
     * For each of these addresses, in how many of the source's latest attempts in a row it was asked for, the latest
     * first: a page asked for run after run is one that never read, since a page that did is asked for again only
     * when its listing says it changed. Looks no further back than {@code attempts}.
     */
    public Map<URI, Integer> askedInARow(SourceId source, Collection<URI> addresses, int attempts) {
        if (addresses.isEmpty()) {
            return Map.of();
        }
        String sql = """
                WITH latest AS (
                    SELECT a.id, row_number() OVER (ORDER BY a.id DESC) AS back
                    FROM harvest.fetch_attempt a
                    WHERE a.source_id = :source
                      AND EXISTS (SELECT 1 FROM harvest.fetch_page p WHERE p.fetch_attempt_id = a.id))
                SELECT DISTINCT p.url, l.back
                FROM harvest.fetch_page p
                JOIN latest l ON l.id = p.fetch_attempt_id
                WHERE l.back <= :attempts AND p.url = ANY (:urls)""";
        Map<URI, Set<Integer>> asked = new HashMap<>();
        jdbc.sql(sql)
                .param("source", source.value())
                .param("attempts", attempts)
                .param("urls", addresses.stream().map(URI::toString).toArray(String[]::new))
                .query((row, n) -> Map.entry(URI.create(row.getString("url")), row.getInt("back")))
                .list()
                .forEach(entry -> asked.computeIfAbsent(entry.getKey(), url -> new HashSet<>())
                        .add(entry.getValue()));
        Map<URI, Integer> inARow = new HashMap<>();
        for (URI address : addresses) {
            Set<Integer> backs = asked.getOrDefault(address, Set.of());
            int row = 0;
            while (backs.contains(row + 1)) {
                row++;
            }
            inARow.put(address, row);
        }
        return inARow;
    }

    /**
     * The validators of the last successful response to the same request by this source, for an adapter to put
     * into its next request. The same request means the same method, address and body.
     */
    public ConditionalValidators validatorsFor(SourceId source, HttpMethod method, URI url, byte[] body) {
        return lastArchived(source, method, url, body)
                .map(ArchivedPage::validators)
                .orElse(ConditionalValidators.none());
    }

    record Page(
            URI url,
            HttpMethod method,
            byte[] requestBody,
            int status,
            HttpHeaders headers,
            Instant requestedAt,
            Instant receivedAt,
            Optional<SnapshotId> snapshot) {

        Page {
            requestBody = requestBody.clone();
        }

        @Override
        public byte[] requestBody() {
            return requestBody.clone();
        }
    }

    record ArchivedPage(SnapshotId snapshot, ConditionalValidators validators) {}

    /** Numbers the page after the attempt's last one; the attempt row is locked so numbers cannot collide. */
    void recordPage(AttemptId attempt, Page page) {
        jdbc.sql("SELECT id FROM harvest.fetch_attempt WHERE id = :attempt FOR UPDATE")
                .param("attempt", attempt.value())
                .query(Long.class)
                .single();
        String sql = """
                INSERT INTO harvest.fetch_page (fetch_attempt_id, page_no, snapshot_id, url, method, request_body,
                                                http_status, response_headers, requested_at, received_at)
                SELECT :attempt, coalesce(max(page_no) + 1, 0), CAST(:snapshot AS bigint), :url, :method,
                       CAST(:requestBody AS bytea), :status, CAST(:headers AS jsonb), :requestedAt, :receivedAt
                FROM harvest.fetch_page
                WHERE fetch_attempt_id = :attempt""";
        byte[] requestBody = page.requestBody();
        jdbc.sql(sql)
                .param("attempt", attempt.value())
                .param("snapshot", page.snapshot().map(SnapshotId::value).orElse(null))
                .param("url", page.url().toString())
                .param("method", page.method().name())
                .param("requestBody", requestBody.length == 0 ? null : requestBody)
                .param("status", page.status())
                .param("headers", headersWriter.writeValueAsString(headersOf(page.headers())))
                .param("requestedAt", OffsetDateTime.ofInstant(page.requestedAt(), ZoneOffset.UTC))
                .param("receivedAt", OffsetDateTime.ofInstant(page.receivedAt(), ZoneOffset.UTC))
                .update();
    }

    void recordFailure(AttemptId attempt, FetchErrorKind kind, OptionalInt status, String detail) {
        String sql = """
                UPDATE harvest.fetch_attempt SET error_kind = :kind, http_status = :status, error_message = :detail
                WHERE id = :attempt""";
        jdbc.sql(sql)
                .param("kind", kind.name().toLowerCase(Locale.ROOT))
                .param("status", status.isPresent() ? status.getAsInt() : null)
                .param("detail", detail)
                .param("attempt", attempt.value())
                .update();
    }

    void addDuration(AttemptId attempt, Duration took) {
        String sql = """
                UPDATE harvest.fetch_attempt SET duration_ms = coalesce(duration_ms, 0) + :millis
                WHERE id = :attempt""";
        jdbc.sql(sql)
                .param("millis", took.toMillis())
                .param("attempt", attempt.value())
                .update();
    }

    /**
     * The last successful response to the same request by this source: a 304 points at its snapshot, and its
     * validators are the ones to send next. A response whose body was pruned does not count: a 304 sends no body,
     * so with nothing kept the request has to go unconditional and get the page again.
     */
    Optional<ArchivedPage> lastArchived(SourceId source, HttpMethod method, URI url, byte[] body) {
        String sql = """
                SELECT p.snapshot_id,
                       p.response_headers -> 'etag' ->> 0 AS etag,
                       p.response_headers -> 'last-modified' ->> 0 AS last_modified
                FROM harvest.fetch_page p
                JOIN harvest.fetch_attempt a ON a.id = p.fetch_attempt_id
                JOIN harvest.snapshot s ON s.id = p.snapshot_id AND s.body IS NOT NULL
                WHERE a.source_id = :source AND p.method = :method AND p.url = :url
                  AND p.request_body IS NOT DISTINCT FROM CAST(:body AS bytea)
                  AND p.http_status BETWEEN 200 AND 299
                ORDER BY p.received_at DESC, a.id DESC, p.page_no DESC
                LIMIT 1""";
        return jdbc.sql(sql)
                .param("source", source.value())
                .param("method", method.name())
                .param("url", url.toString())
                .param("body", body.length == 0 ? null : body)
                .query((row, n) -> new ArchivedPage(
                        new SnapshotId(row.getLong("snapshot_id")),
                        new ConditionalValidators(
                                usable(row.getString("etag")), usable(row.getString("last_modified")))))
                .optional();
    }

    private static Optional<String> usable(String validator) {
        return Optional.ofNullable(validator).filter(value -> !value.isBlank());
    }

    // Header names in lower case, as the JDK gives them; HTTP/2 pseudo-headers are not headers of the response.
    private static Map<String, List<String>> headersOf(HttpHeaders headers) {
        Map<String, List<String>> named = new TreeMap<>();
        headers.map().forEach((name, values) -> {
            if (!name.startsWith(":")) {
                named.put(name.toLowerCase(Locale.ROOT), values);
            }
        });
        return named;
    }
}
