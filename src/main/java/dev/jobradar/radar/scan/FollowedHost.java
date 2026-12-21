package dev.jobradar.radar.scan;

import dev.jobradar.harvest.run.AttemptId;
import dev.jobradar.harvest.run.AttemptOutcome;
import dev.jobradar.harvest.run.Completeness;
import dev.jobradar.harvest.run.FetchAttempts;
import dev.jobradar.harvest.run.RunId;
import dev.jobradar.harvest.source.SourceId;
import dev.jobradar.radar.adapter.ArchivedExchange;
import dev.jobradar.radar.adapter.PostingPages;
import dev.jobradar.radar.company.Board;
import dev.jobradar.radar.company.Boards;
import dev.jobradar.radar.posting.PostingDraft;
import dev.jobradar.radar.posting.PostingId;
import dev.jobradar.radar.posting.Postings;
import dev.jobradar.radar.posting.SeenPosting;
import dev.jobradar.radar.presence.PageVerdict;
import dev.jobradar.radar.presence.Presence;
import java.net.URI;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * The commit of one followed host in one run (ADR-0026): the attempt's verdict, each page judged from the archive, what
 * a page described added to its copy and interpreted, and each check recorded with what it proves. A component of its
 * own because each host's commit must be its own transaction, which a call inside the caller's class would not get.
 */
@Component
public class FollowedHost {

    private final FetchAttempts attempts;
    private final PostingPages pages;
    private final Postings postings;
    private final Presence presence;
    private final Understanding understanding;
    private final Boards boards;
    private final Clock clock;

    public FollowedHost(
            FetchAttempts attempts,
            PostingPages pages,
            Postings postings,
            Presence presence,
            Understanding understanding,
            Boards boards,
            Clock clock) {
        this.attempts = attempts;
        this.pages = pages;
        this.postings = postings;
        this.presence = presence;
        this.understanding = understanding;
        this.boards = boards;
        this.clock = clock;
    }

    /** Applies what a run read of one host's pages. */
    @Transactional
    public Tally apply(RunId run, SourceId source, List<Visit> visits, AttemptOutcome outcome) {
        attempts.recordVerdict(
                run,
                source,
                outcome,
                outcome == AttemptOutcome.OK_PARTIAL ? Optional.of(Completeness.PARTIAL_STRUCTURAL) : Optional.empty());
        AttemptId attempt = attempts.find(run, source).orElseThrow();
        Map<URI, ArchivedExchange> answers = pages.answers(attempt);
        Tally tally = Tally.NONE;
        for (Visit visit : visits) {
            ArchivedExchange answer = answers.get(visit.page());
            PostingPages.Reading reading = answer == null
                    ? new PostingPages.Reading(PageVerdict.REFUSED, Optional.empty())
                    : pages.read(answer);
            Instant at = answer == null ? clock.instant() : answer.receivedAt();
            boolean described = false;
            if (reading.posting().isPresent()) {
                described = describe(visit, reading.posting().get(), answer, run);
            }
            boolean ended = presence.checked(visit.posting(), attempt, visit.page(), at, reading.verdict());
            tally = tally.plus(reading.verdict(), described, ended);
        }
        return tally;
    }

    /**
     * Reads an earlier attempt's pages again, after the page reader changed: what they described is added to the
     * copies again; presence is not touched, since the checks were counted when they ran.
     */
    @Transactional
    public int replay(AttemptId attempt, RunId run) {
        Map<URI, ArchivedExchange> answers = pages.answers(attempt);
        int described = 0;
        for (Presence.Check check : presence.checks(attempt)) {
            ArchivedExchange answer = answers.get(check.page());
            if (answer == null) {
                continue;
            }
            Optional<PostingDraft> page = pages.read(answer).posting();
            Optional<Postings.Copy> copy =
                    postings.copies(List.of(check.posting())).stream().findFirst();
            if (page.isPresent() && copy.isPresent() && describe(new Visit(copy.get()), page.get(), answer, run)) {
                described++;
            }
        }
        return described;
    }

    // What the page says goes into the copy when the copy has no description of its own, or has the one a page gave
    // it: a board that describes its postings keeps its own words, and the page is only its check.
    private boolean describe(Visit visit, PostingDraft page, ArchivedExchange answer, RunId run) {
        Optional<Postings.Latest> latest = postings.latestDraft(visit.posting());
        if (latest.isEmpty()) {
            return false;
        }
        boolean fromPage = latest.get().draft().description().isEmpty()
                || presence.describedAt(visit.posting(), latest.get().observedAt());
        if (!fromPage) {
            return false;
        }
        Board board = boards.find(visit.copy().board()).orElseThrow();
        PostingDraft described = latest.get().draft().describedBy(page);
        List<Postings.Recorded> recorded = postings.record(
                board.id(),
                run,
                List.of(SeenPosting.read(
                        visit.copy().externalId(), described, answer.requireSnapshot(), answer.receivedAt())));
        understanding.understand(board, recorded);
        return recorded.stream().anyMatch(posting -> posting.addedContent().isPresent());
    }

    /** A copy whose page a run reads. */
    public record Visit(Postings.Copy copy) {

        public Visit {
            Objects.requireNonNull(copy, "copy");
        }

        PostingId posting() {
            return copy.posting();
        }

        URI page() {
            return copy.page();
        }
    }

    /** A host a run followed links to and could not process, and why, for the report to say. */
    public record Failure(String host, String reason) {}

    /** What a host's pages came to. */
    public record Tally(int pages, int described, int ended, int refused, List<Failure> failures) {

        static final Tally NONE = new Tally(0, 0, 0, 0, List.of());

        public Tally {
            failures = List.copyOf(failures);
        }

        static Tally failed(Failure failure) {
            return new Tally(0, 0, 0, 0, List.of(failure));
        }

        Tally plus(PageVerdict verdict, boolean addedTo, boolean endedOne) {
            return new Tally(
                    pages + 1,
                    described + (addedTo ? 1 : 0),
                    ended + (endedOne ? 1 : 0),
                    refused + (verdict == PageVerdict.REFUSED ? 1 : 0),
                    failures);
        }

        Tally plus(Tally other) {
            List<Failure> both = new ArrayList<>(failures);
            both.addAll(other.failures);
            return new Tally(
                    pages + other.pages,
                    described + other.described,
                    ended + other.ended,
                    refused + other.refused,
                    both);
        }
    }
}
