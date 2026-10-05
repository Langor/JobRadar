package dev.jobradar.radar.posting;

import dev.jobradar.harvest.run.RunId;
import dev.jobradar.radar.company.BoardId;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectReader;
import tools.jackson.databind.ObjectWriter;
import tools.jackson.databind.json.JsonMapper;

/**
 * Posting identity and content versions (ADR-0004). A posting is its board and the provider's identifier, and
 * nothing else; a content version is recorded only when what the posting says has changed, so an unchanged board
 * adds no rows however often it is read.
 */
@Component
public class Postings {

    private static final TypeReference<Map<String, String>> FIELDS = new TypeReference<>() {};

    private final JdbcClient jdbc;
    private final ObjectWriter json;
    private final ObjectReader fieldsReader;
    private final Clock clock;

    public Postings(JdbcClient jdbc, JsonMapper json, Clock clock) {
        this.jdbc = jdbc;
        this.json = json.writer();
        this.fieldsReader = json.readerFor(FIELDS);
        this.clock = clock;
    }

    /** What is already known about each posting of a board, by external id, for an adapter deciding what to read. */
    public Map<String, Known> known(BoardId board) {
        String sql = """
                SELECT p.id, p.external_id, p.index_lastmod,
                       EXISTS (SELECT 1 FROM radar.posting_content c
                               WHERE c.posting_id = p.id AND c.description IS NOT NULL) AS described,
                       (SELECT c.country FROM radar.posting_content c WHERE c.posting_id = p.id
                        ORDER BY c.observed_at DESC, c.id DESC LIMIT 1) AS country
                FROM radar.posting p
                WHERE p.board_id = :board""";
        return jdbc
                .sql(sql)
                .param("board", board.value())
                .query((row, n) -> new Known(
                        new PostingId(row.getLong("id")),
                        row.getString("external_id"),
                        Optional.ofNullable(row.getObject("index_lastmod", OffsetDateTime.class))
                                .map(OffsetDateTime::toInstant),
                        row.getBoolean("described"),
                        Optional.ofNullable(row.getString("country"))))
                .list()
                .stream()
                .collect(Collectors.toMap(Known::externalId, known -> known));
    }

    /**
     * Records what a listing showed: new postings with their group, new content versions, and the sitemap
     * {@code lastmod} each page was read under. Part of the source's interpretation commit (ADR-0006), never a unit
     * of its own. A posting listed without content and never read before is left for a later run to read.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public List<Recorded> record(BoardId board, RunId run, List<SeenPosting> seen) {
        Map<String, Known> known = known(board);
        List<Recorded> recorded = new ArrayList<>();
        for (SeenPosting posting : seen) {
            Known existing = known.get(posting.externalId());
            if (existing == null && posting.content().isEmpty()) {
                continue;
            }
            PostingId id = existing != null ? existing.id() : insert(board, run, posting);
            // A listing that names one posting twice, as some do across pages, still makes one posting.
            known.putIfAbsent(
                    posting.externalId(),
                    new Known(id, posting.externalId(), posting.indexLastmod(), false, Optional.empty()));
            posting.indexLastmod().ifPresent(lastmod -> recordLastmod(id, lastmod));
            Optional<ContentId> added = posting.content()
                    .filter(content -> existing == null || !posting.provisional())
                    .flatMap(content -> addContent(id, posting, content));
            // A posting listed before its page was read gets its description later: a fuller read, not a change.
            boolean completed = existing != null
                    && !existing.described()
                    && posting.content().flatMap(PostingDraft::description).isPresent();
            recorded.add(
                    new Recorded(id, posting.externalId(), existing == null, added, added.isPresent() && completed));
        }
        return recorded;
    }

    /** The content version read last, which is the one interpretation and the report work on. */
    public Optional<ContentId> latestContent(PostingId posting) {
        String sql = """
                SELECT id FROM radar.posting_content
                WHERE posting_id = :posting
                ORDER BY observed_at DESC, id DESC
                LIMIT 1""";
        return jdbc.sql(sql)
                .param("posting", posting.value())
                .query(Long.class)
                .optional()
                .map(ContentId::new);
    }

    /** A stored content version. */
    public Content content(ContentId id) {
        String sql = """
                SELECT id, posting_id, title, description, city_raw, country, url, published_at, employer_name,
                       parsed_item -> 'fields' AS fields, observed_at
                FROM radar.posting_content WHERE id = :id""";
        return jdbc.sql(sql)
                .param("id", id.value())
                .query((row, n) -> {
                    String cityRaw = row.getString("city_raw");
                    String fields = row.getString("fields");
                    Map<String, String> read = fields == null ? Map.of() : fieldsReader.readValue(fields);
                    return new Content(
                            new ContentId(row.getLong("id")),
                            new PostingId(row.getLong("posting_id")),
                            row.getString("title"),
                            Optional.ofNullable(row.getString("description")),
                            cityRaw == null ? List.of() : List.of(cityRaw.split(" \\| ")),
                            Optional.ofNullable(row.getString("country")),
                            Optional.ofNullable(row.getString("url")),
                            Optional.ofNullable(row.getObject("published_at", OffsetDateTime.class))
                                    .map(OffsetDateTime::toInstant),
                            Optional.ofNullable(row.getString("employer_name")),
                            read,
                            row.getObject("observed_at", OffsetDateTime.class).toInstant());
                })
                .single();
    }

    private PostingId insert(BoardId board, RunId run, SeenPosting posting) {
        long group = jdbc.sql("INSERT INTO radar.vacancy_group (created_at) VALUES (:createdAt) RETURNING id")
                .param("createdAt", OffsetDateTime.now(clock))
                .query(Long.class)
                .single();
        String sql = """
                INSERT INTO radar.posting (board_id, external_id, vacancy_group_id, first_observed_run_id,
                                           last_confirmed_at)
                VALUES (:board, :externalId, :group, :run, :confirmedAt)
                RETURNING id""";
        return new PostingId(jdbc.sql(sql)
                .param("board", board.value())
                .param("externalId", posting.externalId())
                .param("group", group)
                .param("run", run.value())
                .param("confirmedAt", utc(posting.observedAt()))
                .query(Long.class)
                .single());
    }

    private void recordLastmod(PostingId posting, Instant lastmod) {
        String sql = """
                UPDATE radar.posting SET index_lastmod = :lastmod
                WHERE id = :posting AND index_lastmod IS DISTINCT FROM :lastmod""";
        jdbc.sql(sql)
                .param("lastmod", utc(lastmod))
                .param("posting", posting.value())
                .update();
    }

    private Optional<ContentId> addContent(PostingId posting, SeenPosting seen, PostingDraft given) {
        // A publication date later than the moment the posting was read is not one: one site stamps every posting
        // with tomorrow's date. Four hours allow for a site a few time zones east writing its own today as a date.
        // The posting then has no date, which the report says, rather than a false one.
        PostingDraft content = given.published()
                .filter(date -> date.at().isAfter(seen.observedAt().plus(Duration.ofHours(4))))
                .map(date -> new PostingDraft(
                        given.title(),
                        given.url(),
                        given.locations(),
                        given.country(),
                        Optional.empty(),
                        given.description(),
                        given.employer(),
                        given.fields()))
                .orElse(given);
        Map<String, Object> item = parsedItem(content);
        String fingerprint = fingerprint(item, content.description());
        // A read that says what the latest version says, with a later date or none, or its places in another order,
        // is not a change: some boards stamp every page with the day it was served, one lists a posting's cities in
        // a new order each time, and a version per run would fill the archive and the changes section with nothing.
        // A date that appears, or an earlier one, is news and makes a version.
        String sql = """
                INSERT INTO radar.posting_content (posting_id, fingerprint, snapshot_id, observed_at, title, city_raw,
                                                   country, url, published_at, published_at_provenance,
                                                   description, employer_name, parsed_item)
                SELECT :posting, :fingerprint, :snapshot, :observedAt, :title, :cityRaw, :country, :url,
                       :publishedAt, :provenance, :description, :employer, CAST(:parsedItem AS jsonb)
                WHERE NOT EXISTS (
                    SELECT 1
                    FROM (SELECT description, published_at, parsed_item FROM radar.posting_content
                          WHERE posting_id = :posting
                          ORDER BY observed_at DESC, id DESC
                          LIMIT 1) AS latest
                    WHERE latest.description IS NOT DISTINCT FROM :description
                      AND latest.parsed_item - 'published_at' - 'published_from' - 'locations'
                          = CAST(:parsedItem AS jsonb) - 'published_at' - 'published_from' - 'locations'
                      AND (SELECT array_agg(place ORDER BY place)
                           FROM jsonb_array_elements_text(latest.parsed_item -> 'locations') AS place)
                          IS NOT DISTINCT FROM
                          (SELECT array_agg(place ORDER BY place)
                           FROM jsonb_array_elements_text(CAST(:parsedItem AS jsonb) -> 'locations') AS place)
                      AND (CAST(:publishedAt AS timestamptz) IS NULL
                           OR latest.published_at <= CAST(:publishedAt AS timestamptz)))
                ON CONFLICT (posting_id, fingerprint) DO NOTHING
                RETURNING id""";
        return jdbc.sql(sql)
                .param("posting", posting.value())
                .param("fingerprint", fingerprint)
                .param("snapshot", seen.snapshot().value())
                .param("observedAt", utc(seen.observedAt()))
                .param("title", content.title())
                .param("cityRaw", content.locations().isEmpty() ? null : String.join(" | ", content.locations()))
                .param("country", content.country().orElse(null))
                .param("url", content.url().map(Object::toString).orElse(null))
                .param(
                        "publishedAt",
                        content.published().map(date -> utc(date.at())).orElse(null))
                .param(
                        "provenance",
                        content.published()
                                .map(date -> date.source().name().toLowerCase(Locale.ROOT))
                                .orElse(null))
                .param("description", content.description().orElse(null))
                .param("employer", content.employer().orElse(null))
                .param("parsedItem", json.writeValueAsString(item))
                .query(Long.class)
                .optional()
                .map(ContentId::new);
    }

    // What the adapter extracted, for debugging a schema change and for interpretation to read the provider's
    // fields from. The description has a column of its own and is left out rather than stored twice.
    private static Map<String, Object> parsedItem(PostingDraft content) {
        Map<String, Object> item = new TreeMap<>();
        item.put("title", content.title());
        content.url().ifPresent(url -> item.put("url", url.toString()));
        item.put("locations", content.locations());
        content.country().ifPresent(country -> item.put("country", country));
        content.published().ifPresent(date -> {
            item.put("published_at", date.at().toString());
            item.put("published_from", date.source().name().toLowerCase(Locale.ROOT));
        });
        content.employer().ifPresent(employer -> item.put("employer", employer));
        Map<String, String> fields = new TreeMap<>();
        content.fields().forEach((field, value) -> fields.put(field.name().toLowerCase(Locale.ROOT), value));
        item.put("fields", fields);
        return item;
    }

    private String fingerprint(Map<String, Object> item, Optional<String> description) {
        Map<String, Object> whole = new TreeMap<>(item);
        description.ifPresent(text -> whole.put("description", text));
        byte[] canonical = json.writeValueAsString(whole).getBytes(StandardCharsets.UTF_8);
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(canonical));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("Every Java platform provides SHA-256", e);
        }
    }

    private static OffsetDateTime utc(Instant instant) {
        return OffsetDateTime.ofInstant(instant, ZoneOffset.UTC);
    }

    /**
     * A posting already recorded for a board.
     *
     * @param described whether any content version of it has a description, i.e. whether its page was ever read
     * @param country the country its latest content states
     */
    public record Known(
            PostingId id,
            String externalId,
            Optional<Instant> indexLastmod,
            boolean described,
            Optional<String> country) {}

    /**
     * A posting a listing showed and the content version this read added, if it added one.
     *
     * @param completed whether the added version is the posting's first with a description, read from its own page
     *     after a listing named it: more of the same posting rather than a change to it
     */
    public record Recorded(
            PostingId id, String externalId, boolean isNew, Optional<ContentId> addedContent, boolean completed) {

        /** Whether what the posting says has changed since it was last read (ADR-0016 point 3). */
        public boolean changed() {
            return !isNew && addedContent.isPresent() && !completed;
        }
    }
}
