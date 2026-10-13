package dev.jobradar.radar.posting;

import dev.jobradar.radar.company.Employers;
import dev.jobradar.radar.interpretation.Normaliser;
import dev.jobradar.radar.interpretation.RuleSetVersionId;
import dev.jobradar.radar.posting.CrossSourceLinks.Candidate;
import dev.jobradar.radar.posting.CrossSourceLinks.Recorded;
import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectWriter;
import tools.jackson.databind.json.JsonMapper;

/**
 * Links the postings that are one position seen in several sources, after every board of a run or a rebuild is read
 * (ADR-0004 addendum of 2026-10-05): it computes each posting's similarity key under the normalisation rules in force,
 * records the links the evidence supports, and puts linked postings in one vacancy group. A link is a recorded fact, so
 * a later change of the rules does not dissolve it (ADR-0008); groups are a projection of the links, and no posting is
 * changed or removed by being grouped (invariant 8).
 */
@Component
public class Linking {

    private final JdbcClient jdbc;
    private final Employers employers;
    private final Clock clock;
    private final ObjectWriter json;

    public Linking(JdbcClient jdbc, Employers employers, Clock clock, JsonMapper json) {
        this.jdbc = jdbc;
        this.employers = employers;
        this.clock = clock;
        this.json = json.writer();
    }

    /**
     * Links what the postings show to be one position, and regroups them, as one unit.
     *
     * @param normalisation the version of the rules the normaliser applies
     * @param attributes the version of the attribute rules whose cities are compared
     */
    @Transactional
    public Linked link(Normaliser normaliser, RuleSetVersionId normalisation, RuleSetVersionId attributes) {
        Employers.Names names = employers.named(normaliser);
        Map<Long, Set<String>> cities = cities(attributes);
        Map<Long, String> titleArrangements = titleArrangements(attributes);
        List<Candidate> candidates = new ArrayList<>();
        Map<Long, Optional<String>> keys = new LinkedHashMap<>();
        Map<Long, Long> groups = new HashMap<>();
        Set<Long> listed = new HashSet<>();
        for (Read posting : postings()) {
            Optional<String> employer = employer(posting, names);
            Optional<String> key = similarityKey(employer, posting.title(), normaliser);
            keys.put(posting.id(), key);
            groups.put(posting.id(), posting.group());
            // Listed now: active, and shown by its board's latest complete listing if it has one.
            if (posting.active() && !(posting.boardComplete() && posting.missing())) {
                listed.add(posting.id());
            }
            Candidate candidate = new Candidate(
                    posting.id(),
                    posting.board(),
                    posting.company().isEmpty(),
                    posting.externalId(),
                    posting.url(),
                    key,
                    cities.getOrDefault(posting.content(), Set.of()),
                    posting.active());
            if (employer.isPresent()) {
                candidate = candidate.withEmployer(
                        employer.get(), posting.statedIdentifier().orElse(null));
            }
            String arrangement = titleArrangements.get(posting.content());
            if (arrangement != null) {
                candidate = candidate.withTitleArrangement(arrangement);
            }
            // Only a complete listing's absence says a posting left its board (invariant 3).
            if (posting.boardComplete()) {
                candidate = candidate.withListing(
                        new CrossSourceLinks.Listed(posting.missing(), posting.firstSeen(), posting.lastConfirmed()));
            }
            candidates.add(candidate);
        }
        int rekeyed = storeKeys(keys, normalisation);
        List<Recorded> recorded = recorded();
        List<CrossSourceLinks.Link> found = CrossSourceLinks.find(candidates, recorded);
        OffsetDateTime now = OffsetDateTime.now(clock);
        for (CrossSourceLinks.Link link : found) {
            record(link, normalisation, now);
        }
        List<Recorded> all = new ArrayList<>(recorded);
        found.forEach(link -> all.add(
                new Recorded(link.from(), link.to(), link.evidence() == CrossSourceLinks.Evidence.CONTINUATION)));
        int regrouped = regroup(groups, CrossSourceLinks.groups(groups, all, listed), now);
        return new Linked(
                count(found, CrossSourceLinks.Evidence.ADDRESS),
                count(found, CrossSourceLinks.Evidence.IDENTIFIER),
                count(found, CrossSourceLinks.Evidence.SIMILARITY),
                count(found, CrossSourceLinks.Evidence.CONTINUATION),
                rekeyed,
                regrouped);
    }

    // The employer — the board's company, the company a name on a board of many employers belongs to, or that name
    // itself — as the rules compare it.
    private static Optional<String> employer(Read posting, Employers.Names names) {
        Optional<String> employer = posting.company().isPresent()
                ? names.byId(posting.company().get()).map(company -> "company:" + company.key())
                : posting.employer()
                        .map(name -> names.of(name)
                                .map(company -> "company:" + company.key())
                                .orElse("name:" + names.compared(name)));
        return employer.filter(key -> !key.endsWith(":"));
    }

    // The employer and the title, as the rules compare them.
    private static Optional<String> similarityKey(Optional<String> employer, String title, Normaliser normaliser) {
        String normalised = normaliser.title(title);
        if (employer.isEmpty() || normalised.isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(employer.get() + "|" + normalised);
    }

    // Every posting with what its latest content says; a row is read whole before anything else is asked.
    private List<Read> postings() {
        String sql = """
                WITH latest AS (
                    SELECT DISTINCT ON (posting_id) id, posting_id, title, url, employer_name
                    FROM radar.posting_content
                    ORDER BY posting_id, observed_at DESC, id DESC)
                SELECT p.id, p.board_id, p.external_id, p.vacancy_group_id, p.presence_state, b.company_id,
                       l.id AS content_id, l.title, l.url, l.employer_name, p.stated_identifier,
                       b.declares_complete, p.missing_streak, p.last_confirmed_at, r.started_at AS first_seen
                FROM radar.posting p
                JOIN radar.board b ON b.id = p.board_id
                JOIN latest l ON l.posting_id = p.id
                JOIN harvest.run r ON r.id = p.first_observed_run_id
                ORDER BY p.id""";
        return jdbc.sql(sql)
                .query((row, n) -> {
                    // wasNull speaks of the column read last, so the company is read on its own.
                    long company = row.getLong("company_id");
                    Optional<Long> ofCompany = row.wasNull() ? Optional.empty() : Optional.of(company);
                    return new Read(
                            row.getLong("id"),
                            row.getLong("board_id"),
                            ofCompany,
                            row.getString("external_id"),
                            row.getLong("vacancy_group_id"),
                            row.getString("presence_state").equals("active"),
                            row.getLong("content_id"),
                            row.getString("title"),
                            Optional.ofNullable(row.getString("url")),
                            Optional.ofNullable(row.getString("employer_name")),
                            Optional.ofNullable(row.getString("stated_identifier")),
                            row.getBoolean("declares_complete"),
                            row.getInt("missing_streak") > 0
                                    || row.getString("presence_state").equals("gone"),
                            row.getObject("first_seen", OffsetDateTime.class).toInstant(),
                            row.getObject("last_confirmed_at", OffsetDateTime.class)
                                    .toInstant());
                })
                .list();
    }

    // The places of each content version, under the attribute rules in force; unknown is no place.
    private Map<Long, Set<String>> cities(RuleSetVersionId attributes) {
        String sql = """
                SELECT posting_content_id, value FROM radar.attribute
                WHERE rules_version_id = :rules AND attribute = 'city' AND is_effective AND value <> 'unknown'""";
        Map<Long, Set<String>> cities = new HashMap<>();
        jdbc.sql(sql)
                .param("rules", attributes.value())
                .query((row, n) -> cities.computeIfAbsent(row.getLong("posting_content_id"), any -> new HashSet<>())
                        .add(row.getString("value")))
                .list();
        return cities;
    }

    // The arrangement each content version's title or location names, under the attribute rules in force.
    private Map<Long, String> titleArrangements(RuleSetVersionId attributes) {
        String sql = """
                SELECT posting_content_id, value FROM radar.attribute
                WHERE rules_version_id = :rules AND attribute = 'work_arrangement'
                  AND evidence ->> 'in' = 'title or location'""";
        Map<Long, String> arrangements = new HashMap<>();
        jdbc.sql(sql)
                .param("rules", attributes.value())
                .query((row, n) -> arrangements.put(row.getLong("posting_content_id"), row.getString("value")))
                .list();
        return arrangements;
    }

    // Writes the keys that differ from the stored ones; a posting with no key has no rules version either.
    private int storeKeys(Map<Long, Optional<String>> keys, RuleSetVersionId normalisation) {
        String sql = """
                UPDATE radar.posting p
                SET similarity_key = k.key,
                    normalisation_version_id = CASE WHEN k.key IS NULL THEN NULL ELSE :version END
                FROM unnest(CAST(:ids AS bigint[]), CAST(:keys AS text[])) AS k (id, key)
                WHERE p.id = k.id
                  AND (p.similarity_key, p.normalisation_version_id)
                      IS DISTINCT FROM (k.key, CASE WHEN k.key IS NULL THEN NULL ELSE :version END)""";
        return jdbc.sql(sql)
                .param("version", normalisation.value())
                .param("ids", keys.keySet().toArray(Long[]::new))
                .param(
                        "keys",
                        keys.values().stream().map(key -> key.orElse(null)).toArray(String[]::new))
                .update();
    }

    private List<Recorded> recorded() {
        return jdbc.sql("SELECT from_posting_id, to_posting_id, kind FROM radar.posting_link")
                .query((row, n) -> new Recorded(
                        row.getLong("from_posting_id"),
                        row.getLong("to_posting_id"),
                        row.getString("kind").equals("continuation")))
                .list();
    }

    private void record(CrossSourceLinks.Link link, RuleSetVersionId normalisation, OffsetDateTime now) {
        Map<String, Object> evidence = new LinkedHashMap<>();
        evidence.put("by", link.evidence().name().toLowerCase(Locale.ROOT));
        evidence.putAll(link.detail());
        if (link.evidence() == CrossSourceLinks.Evidence.SIMILARITY
                || link.evidence() == CrossSourceLinks.Evidence.CONTINUATION) {
            evidence.put("normalisation_version", normalisation.value());
        }
        String sql = """
                INSERT INTO radar.posting_link (from_posting_id, to_posting_id, kind, evidence, created_at)
                VALUES (:from, :to, :kind, CAST(:evidence AS jsonb), :createdAt)
                ON CONFLICT (from_posting_id, to_posting_id, kind) DO NOTHING""";
        jdbc.sql(sql)
                .param(
                        "kind",
                        link.evidence() == CrossSourceLinks.Evidence.CONTINUATION ? "continuation" : "cross_source")
                .param("from", link.from())
                .param("to", link.to())
                .param("evidence", json.writeValueAsString(evidence))
                .param("createdAt", now)
                .update();
    }

    // Moves each posting to the group of its set of linked postings, creates the groups a set needs, and removes the
    // groups no posting is left in.
    private int regroup(Map<Long, Long> current, Map<Long, Long> wanted, OffsetDateTime now) {
        Map<Long, Long> created = new HashMap<>();
        List<Long> moved = new ArrayList<>();
        List<Long> movedTo = new ArrayList<>();
        for (Map.Entry<Long, Long> posting : wanted.entrySet()) {
            long group = posting.getValue();
            if (group < 0) {
                group = created.computeIfAbsent(
                        group,
                        placeholder -> jdbc.sql(
                                        "INSERT INTO radar.vacancy_group (created_at) VALUES (:createdAt) RETURNING id")
                                .param("createdAt", now)
                                .query(Long.class)
                                .single());
            }
            if (!Objects.equals(current.get(posting.getKey()), group)) {
                moved.add(posting.getKey());
                movedTo.add(group);
            }
        }
        if (moved.isEmpty()) {
            return 0;
        }
        String move = """
                UPDATE radar.posting p SET vacancy_group_id = g.group_id
                FROM unnest(CAST(:ids AS bigint[]), CAST(:groups AS bigint[])) AS g (id, group_id)
                WHERE p.id = g.id""";
        jdbc.sql(move)
                .param("ids", moved.toArray(Long[]::new))
                .param("groups", movedTo.toArray(Long[]::new))
                .update();
        String empty = """
                DELETE FROM radar.vacancy_group g
                WHERE g.id = ANY(:left)
                  AND NOT EXISTS (SELECT 1 FROM radar.posting p WHERE p.vacancy_group_id = g.id)""";
        jdbc.sql(empty)
                .param("left", moved.stream().map(current::get).distinct().toArray(Long[]::new))
                .update();
        return moved.size();
    }

    private static int count(List<CrossSourceLinks.Link> links, CrossSourceLinks.Evidence evidence) {
        return (int) links.stream().filter(link -> link.evidence() == evidence).count();
    }

    private record Read(
            long id,
            long board,
            Optional<Long> company,
            String externalId,
            long group,
            boolean active,
            long content,
            String title,
            Optional<String> url,
            Optional<String> employer,
            Optional<String> statedIdentifier,
            boolean boardComplete,
            boolean missing,
            Instant firstSeen,
            Instant lastConfirmed) {}

    /**
     * What one pass of linking did.
     *
     * @param byAddress links recorded because an address led from one posting to another
     * @param byIdentifier links recorded because a page stated an identifier another posting holds
     * @param bySimilarity links recorded because two postings were alike on two boards that had one such each
     * @param continued postings recorded as continuing one their board published before
     * @param rekeyed postings whose similarity key was written for the first time or changed: every new posting is
     *     one, so a run without a change of rules still counts its new postings here
     * @param regrouped postings moved to another vacancy group
     */
    public record Linked(
            int byAddress, int byIdentifier, int bySimilarity, int continued, int rekeyed, int regrouped) {}
}
