package dev.jobradar.radar.presence;

import dev.jobradar.harvest.run.AttemptId;
import dev.jobradar.radar.company.BoardId;
import dev.jobradar.radar.posting.ContentId;
import dev.jobradar.radar.posting.PostingId;
import dev.jobradar.radar.posting.Postings;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * What one attempt says about which postings are there (ADR-0005). Presence is recorded; absence is derived, and
 * only from a complete listing: an error, a partial listing or a skipped fetch neither counts a posting missing
 * nor clears the count (invariant 3). A posting is gone after enough complete listings in a row without it, and
 * one that comes back is the same posting, active again. Each of these steps, and each change of content, is kept
 * as an event of the attempt that showed it, for the delta (ADR-0016 point 3).
 */
@Component
public class Presence {

    private final JdbcClient jdbc;
    private final int goneAfter;

    public Presence(JdbcClient jdbc, @Value("${jobradar.scan.gone-after-missing:3}") int goneAfter) {
        this.jdbc = jdbc;
        if (goneAfter < 1) {
            throw new IllegalArgumentException("A posting is gone after at least one complete listing without it");
        }
        this.goneAfter = goneAfter;
    }

    /**
     * Records the postings an attempt saw and, when its listing was complete, counts the board's other active
     * postings as missing once more. Part of the source's interpretation commit (ADR-0006), and only of a live
     * attempt: an attempt parsed again from the archive was counted when it ran.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void observe(
            BoardId board, AttemptId attempt, Instant observedAt, List<Postings.Recorded> seen, boolean complete) {
        OffsetDateTime at = OffsetDateTime.ofInstant(observedAt, ZoneOffset.UTC);
        Long[] ids =
                seen.stream().map(posting -> posting.id().value()).distinct().toArray(Long[]::new);
        String observe = """
                INSERT INTO radar.observation (posting_id, fetch_attempt_id, observed_at)
                SELECT id, :attempt, :at FROM unnest(CAST(:ids AS bigint[])) AS id
                ON CONFLICT (posting_id, fetch_attempt_id) DO NOTHING""";
        jdbc.sql(observe)
                .param("attempt", attempt.value())
                .param("at", at)
                .param("ids", ids)
                .update();
        List<Event> events = new ArrayList<>();
        Set<PostingId> shown = new HashSet<>();
        for (Postings.Recorded posting : seen) {
            // A listing that names a new posting twice changes nothing it has not just shown.
            if (!shown.add(posting.id())) {
                continue;
            }
            if (posting.isNew() && posting.addedContent().isPresent()) {
                events.add(new Event(posting.id(), Kind.APPEARED, posting.addedContent()));
            } else if (posting.changed()) {
                events.add(new Event(posting.id(), Kind.CHANGED, posting.addedContent()));
            }
        }
        String reappear = """
                UPDATE radar.posting SET presence_state = 'active', gone_at = NULL
                WHERE id = ANY (CAST(:ids AS bigint[])) AND presence_state = 'gone'
                RETURNING id""";
        jdbc.sql(reappear)
                .param("ids", ids)
                .query(Long.class)
                .list()
                .forEach(id -> events.add(new Event(new PostingId(id), Kind.REAPPEARED, Optional.empty())));
        String confirm = """
                UPDATE radar.posting
                SET last_confirmed_at = greatest(last_confirmed_at, :at), missing_streak = 0
                WHERE id = ANY (CAST(:ids AS bigint[]))""";
        jdbc.sql(confirm).param("at", at).param("ids", ids).update();
        if (complete) {
            countMissing(board, at, ids)
                    .forEach(id -> events.add(new Event(new PostingId(id), Kind.DISAPPEARED, Optional.empty())));
        }
        record(attempt, at, events);
    }

    /** The postings of a board that are active now, for a report deciding what still stands. */
    public List<PostingId> active(BoardId board) {
        return jdbc
                .sql("SELECT id FROM radar.posting WHERE board_id = :board AND presence_state = 'active'")
                .param("board", board.value())
                .query(Long.class)
                .list()
                .stream()
                .map(PostingId::new)
                .toList();
    }

    // Counts every other active posting of the board missing once more, and returns the ones this made gone.
    private List<Long> countMissing(BoardId board, OffsetDateTime at, Long[] seen) {
        String miss = """
                WITH counted AS (
                    UPDATE radar.posting
                    SET missing_streak = missing_streak + 1,
                        presence_state = CASE WHEN missing_streak + 1 >= :goneAfter THEN 'gone' ELSE presence_state END,
                        gone_at = CASE WHEN missing_streak + 1 >= :goneAfter THEN greatest(:at, last_confirmed_at) END
                    WHERE board_id = :board AND presence_state = 'active' AND id <> ALL (CAST(:ids AS bigint[]))
                    RETURNING id, presence_state)
                SELECT id FROM counted WHERE presence_state = 'gone'""";
        return jdbc.sql(miss)
                .param("goneAfter", goneAfter)
                .param("at", at)
                .param("board", board.value())
                .param("ids", seen)
                .query(Long.class)
                .list();
    }

    private void record(AttemptId attempt, OffsetDateTime at, List<Event> events) {
        if (events.isEmpty()) {
            return;
        }
        String sql = """
                INSERT INTO radar.presence_event (posting_id, fetch_attempt_id, kind, content_id, occurred_at)
                SELECT posting, :attempt, kind, content, :at
                FROM unnest(CAST(:postings AS bigint[]), CAST(:kinds AS text[]), CAST(:contents AS bigint[]))
                     AS event (posting, kind, content)
                ON CONFLICT (posting_id, fetch_attempt_id, kind) DO NOTHING""";
        jdbc.sql(sql)
                .param("attempt", attempt.value())
                .param("at", at)
                .param(
                        "postings",
                        events.stream().map(event -> event.posting().value()).toArray(Long[]::new))
                .param(
                        "kinds",
                        events.stream().map(event -> event.kind().column()).toArray(String[]::new))
                .param(
                        "contents",
                        events.stream()
                                .map(event ->
                                        event.content().map(ContentId::value).orElse(null))
                                .toArray(Long[]::new))
                .update();
    }

    /** Mirrors radar.presence_event.kind. */
    public enum Kind {
        APPEARED,
        REAPPEARED,
        CHANGED,
        DISAPPEARED;

        String column() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    private record Event(PostingId posting, Kind kind, Optional<ContentId> content) {}
}
