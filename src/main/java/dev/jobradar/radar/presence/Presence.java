package dev.jobradar.radar.presence;

import dev.jobradar.harvest.run.AttemptId;
import dev.jobradar.radar.company.BoardId;
import dev.jobradar.radar.posting.PostingId;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Collection;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * What one attempt says about which postings are there (ADR-0005). Presence is recorded; absence is derived, and
 * only from a complete listing: an error, a partial listing or a skipped fetch neither counts a posting missing
 * nor clears the count (invariant 3). A posting is gone after enough complete listings in a row without it, and
 * one that comes back is the same posting, active again.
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
     * postings as missing once more. Part of the source's interpretation commit (ADR-0006).
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void observe(
            BoardId board, AttemptId attempt, Instant observedAt, Collection<PostingId> seen, boolean complete) {
        OffsetDateTime at = OffsetDateTime.ofInstant(observedAt, ZoneOffset.UTC);
        Long[] ids = seen.stream().map(PostingId::value).distinct().toArray(Long[]::new);
        String observe = """
                INSERT INTO radar.observation (posting_id, fetch_attempt_id, observed_at)
                SELECT id, :attempt, :at FROM unnest(CAST(:ids AS bigint[])) AS id
                ON CONFLICT (posting_id, fetch_attempt_id) DO NOTHING""";
        jdbc.sql(observe)
                .param("attempt", attempt.value())
                .param("at", at)
                .param("ids", ids)
                .update();
        String confirm = """
                UPDATE radar.posting
                SET last_confirmed_at = greatest(last_confirmed_at, :at), missing_streak = 0,
                    presence_state = 'active', gone_at = NULL
                WHERE id = ANY (CAST(:ids AS bigint[]))""";
        jdbc.sql(confirm).param("at", at).param("ids", ids).update();
        if (!complete) {
            return;
        }
        String miss = """
                UPDATE radar.posting
                SET missing_streak = missing_streak + 1,
                    presence_state = CASE WHEN missing_streak + 1 >= :goneAfter THEN 'gone' ELSE presence_state END,
                    gone_at = CASE WHEN missing_streak + 1 >= :goneAfter THEN greatest(:at, last_confirmed_at) END
                WHERE board_id = :board AND presence_state = 'active' AND id <> ALL (CAST(:ids AS bigint[]))""";
        jdbc.sql(miss)
                .param("goneAfter", goneAfter)
                .param("at", at)
                .param("board", board.value())
                .param("ids", ids)
                .update();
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
}
