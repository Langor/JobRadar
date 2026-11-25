package dev.jobradar.radar.report;

import dev.jobradar.radar.interpretation.RuleSetVersionId;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Every vacancy there is, as the report would show it: one per vacancy group, the employer's own posting leading,
 * what it leaves unknown filled from the group's other postings (ADR-0004 addendum of 2026-10-05). The search index is
 * built from this and from nothing else, so a vacancy found by a search and the same vacancy in a report cannot
 * disagree, as the digest and the report cannot (ADR-0016). Nothing of a person is read here (invariant 14).
 */
@Component
public class Catalogue {

    private final JdbcClient jdbc;
    private final ReportData data;

    Catalogue(JdbcClient jdbc, ReportData data) {
        this.jdbc = jdbc;
        this.data = data;
    }

    /** Every vacancy under the rule versions in force, the ones that went among them, without its description. */
    public List<Entry> entries(RuleSetVersionId dictionary, RuleSetVersionId attributes) {
        Map<Long, Leading> leadingOf = leading();
        Map<Long, List<Skill>> skillsOf = skills(dictionary);
        List<Entry> entries = new ArrayList<>();
        for (Vacancy vacancy : data.everyVacancy(dictionary, attributes)) {
            Leading leading = leadingOf.get(vacancy.posting().value());
            if (leading == null) {
                // A posting recorded between the two reads; the next pass of the index holds it.
                continue;
            }
            List<Skill> skills = skillsOf.getOrDefault(leading.content(), List.of());
            Map<RuleSetVersionId, Score> scores = new HashMap<>();
            vacancy.scores()
                    .forEach((profile, scored) -> scores.put(profile, new Score(scored.exclusion(), scored.total())));
            entries.add(new Entry(
                    leading.group(),
                    leading.content(),
                    vacancy.title(),
                    vacancy.url(),
                    vacancy.employer(),
                    leading.company(),
                    vacancy.board(),
                    vacancy.locations(),
                    vacancy.attributes(),
                    // The market's flow places a vacancy dated by its first listing as it places one with no date.
                    vacancy.publishedOnFirstReading() ? Optional.empty() : vacancy.published(),
                    vacancy.firstSeen(),
                    vacancy.lastConfirmed(),
                    vacancy.goneAt(),
                    scores,
                    vacancy.flags(),
                    skills.stream().map(Skill::key).toList(),
                    skills.stream().filter(Skill::inTitle).map(Skill::key).toList(),
                    vacancy.alsoOn().stream().map(Vacancy.Elsewhere::source).toList()));
        }
        return entries;
    }

    /**
     * The descriptions of these content versions, where they have one. Asked for a batch at a time: every description
     * at once is tens of megabytes of text, more than the process should hold for an index it writes in batches.
     */
    public Map<Long, String> descriptions(Collection<Long> contents) {
        Map<Long, String> descriptions = new HashMap<>();
        if (contents.isEmpty()) {
            return descriptions;
        }
        String sql = """
                SELECT id, description FROM radar.posting_content
                WHERE id = ANY (:contents) AND description IS NOT NULL""";
        jdbc.sql(sql)
                .param("contents", contents.toArray(Long[]::new))
                .query((row, n) -> descriptions.put(row.getLong("id"), row.getString("description")))
                .list();
        return descriptions;
    }

    // Each posting's group, the content version it shows and the company of its board, by posting.
    private Map<Long, Leading> leading() {
        String sql = """
                WITH latest AS (
                    SELECT DISTINCT ON (posting_id) posting_id, id
                    FROM radar.posting_content
                    ORDER BY posting_id, observed_at DESC, id DESC)
                SELECT p.id AS posting_id, p.vacancy_group_id, l.id AS content_id, b.company_id
                FROM radar.posting p
                JOIN latest l ON l.posting_id = p.id
                JOIN radar.board b ON b.id = p.board_id""";
        Map<Long, Leading> byPosting = new HashMap<>();
        jdbc.sql(sql)
                .query((row, n) -> {
                    long company = row.getLong("company_id");
                    Optional<Long> ofCompany = row.wasNull() ? Optional.empty() : Optional.of(company);
                    return byPosting.put(
                            row.getLong("posting_id"),
                            new Leading(row.getLong("vacancy_group_id"), row.getLong("content_id"), ofCompany));
                })
                .list();
        return byPosting;
    }

    private Map<Long, List<Skill>> skills(RuleSetVersionId dictionary) {
        String sql = """
                SELECT posting_content_id, skill_key, in_title FROM radar.skill_mention
                WHERE dictionary_version_id = :dictionary
                ORDER BY posting_content_id, skill_key""";
        Map<Long, List<Skill>> byContent = new HashMap<>();
        jdbc.sql(sql)
                .param("dictionary", dictionary.value())
                .query((row, n) -> byContent
                        .computeIfAbsent(row.getLong("posting_content_id"), content -> new ArrayList<>())
                        .add(new Skill(row.getString("skill_key"), row.getBoolean("in_title"))))
                .list();
        return byContent;
    }

    private record Leading(long group, long content, Optional<Long> company) {}

    private record Skill(String key, boolean inTitle) {}

    /**
     * One vacancy.
     *
     * @param vacancy its vacancy group, which is what a vacancy is known by
     * @param content the content version of its leading posting, whose description {@link #descriptions} gives
     * @param employer the company of its board, or the employer the posting names on a board of many employers
     * @param company the company of its board, when the board is an employer's own
     * @param board the key of the board its leading posting is on
     * @param locations the places as the posting wrote them
     * @param attributes effective values by attribute, several for a multi-valued one, filled from the group
     * @param published the earliest publication date the employer's own postings state, else any of the group's
     * @param firstSeen when the group's first posting was first seen
     * @param goneAt when it went; empty while a listing that is evidence still shows it
     * @param scores by profile version, under the dictionary and attribute rules in force
     * @param skills the canonical skills its leading posting names
     * @param alsoOn the other sources the vacancy is listed on
     */
    public record Entry(
            long vacancy,
            long content,
            String title,
            Optional<String> url,
            Optional<String> employer,
            Optional<Long> company,
            String board,
            List<String> locations,
            Map<String, List<String>> attributes,
            Optional<Instant> published,
            Instant firstSeen,
            Instant lastConfirmed,
            Optional<Instant> goneAt,
            Map<RuleSetVersionId, Score> scores,
            List<String> flags,
            List<String> skills,
            List<String> skillsInTitle,
            List<String> alsoOn) {

        public Entry {
            Objects.requireNonNull(title, "title");
            locations = List.copyOf(locations);
            attributes = Map.copyOf(attributes);
            scores = Map.copyOf(scores);
            flags = List.copyOf(flags);
            skills = List.copyOf(skills);
            skillsInTitle = List.copyOf(skillsInTitle);
            alsoOn = List.copyOf(alsoOn);
        }

        /** The effective value of a single-valued attribute, or unknown. */
        public String attribute(String name) {
            List<String> values = attributes.getOrDefault(name, List.of());
            return values.isEmpty() ? "unknown" : values.getFirst();
        }

        public List<String> values(String name) {
            return attributes.getOrDefault(name, List.of());
        }
    }

    /** A vacancy's score under one profile: excluded with a reason, or a total. */
    public record Score(Optional<String> exclusion, int total) {}
}
