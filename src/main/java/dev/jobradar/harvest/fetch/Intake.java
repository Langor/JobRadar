package dev.jobradar.harvest.fetch;

import dev.jobradar.harvest.archive.SnapshotId;
import dev.jobradar.harvest.archive.SnapshotStore;
import dev.jobradar.harvest.fetch.Exchange.Answered;
import dev.jobradar.harvest.fetch.ExchangeLog.Page;
import dev.jobradar.harvest.run.AttemptId;
import dev.jobradar.harvest.run.FetchAttempts;
import dev.jobradar.harvest.source.Host;
import java.net.URI;
import java.time.Duration;
import java.util.Optional;
import java.util.OptionalInt;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.InvalidMimeTypeException;
import org.springframework.util.MimeType;
import org.springframework.util.MimeTypeUtils;

/**
 * Records one settled exchange in one short transaction, opened after the network has answered and never held
 * across it. The fetcher runs outside any transaction, so each exchange commits on its own: the pages of a
 * listing that fails part-way are in the archive when the failure is reported, and no later parse can roll
 * them back (ADR-0006).
 *
 * <p>A component of its own rather than private methods of the fetcher, because Spring opens the transaction
 * only for a call that reaches this class through its proxy; a call from inside the same class would get none.
 */
@Component
class Intake {

    private final FetchAttempts attempts;
    private final ExchangeLog log;
    private final SnapshotStore snapshots;

    Intake(FetchAttempts attempts, ExchangeLog log, SnapshotStore snapshots) {
        this.attempts = attempts;
        this.log = log;
        this.snapshots = snapshots;
    }

    @Transactional
    SnapshotId archived(FetchContext context, URI attemptUrl, FetchRequest hop, Answered answered, Duration spent) {
        AttemptId attempt = attempts.open(context.run(), context.source(), attemptUrl);
        ContentType type = ContentType.of(answered.header("Content-Type"));
        SnapshotId snapshot = snapshots.store(answered.body(), type.mediaType(), type.charset(), Host.of(hop.url()));
        log.recordPage(attempt, page(hop, answered, Optional.of(snapshot)));
        log.addDuration(attempt, spent);
        return snapshot;
    }

    @Transactional
    void notModified(
            FetchContext context,
            URI attemptUrl,
            FetchRequest hop,
            Answered answered,
            SnapshotId previous,
            Duration spent) {
        AttemptId attempt = attempts.open(context.run(), context.source(), attemptUrl);
        log.recordPage(attempt, page(hop, answered, Optional.of(previous)));
        log.addDuration(attempt, spent);
    }

    /** An answer with no body to keep: a redirect hop, a 404, or an error status. */
    @Transactional
    void answered(FetchContext context, URI attemptUrl, FetchRequest hop, Answered answered, Duration spent) {
        AttemptId attempt = attempts.open(context.run(), context.source(), attemptUrl);
        log.recordPage(attempt, page(hop, answered, Optional.empty()));
        log.addDuration(attempt, spent);
    }

    /** An error status: the answer is kept as a page, and the attempt records why it failed. */
    @Transactional
    void refused(
            FetchContext context,
            URI attemptUrl,
            FetchRequest hop,
            Answered answered,
            FetchErrorKind kind,
            String detail,
            Duration spent) {
        AttemptId attempt = attempts.open(context.run(), context.source(), attemptUrl);
        log.recordPage(attempt, page(hop, answered, Optional.empty()));
        log.recordFailure(attempt, kind, OptionalInt.of(answered.status()), detail);
        log.addDuration(attempt, spent);
    }

    @Transactional
    void failed(
            FetchContext context,
            URI attemptUrl,
            FetchErrorKind kind,
            OptionalInt httpStatus,
            String detail,
            Duration spent) {
        AttemptId attempt = attempts.open(context.run(), context.source(), attemptUrl);
        log.recordFailure(attempt, kind, httpStatus, detail);
        log.addDuration(attempt, spent);
    }

    private static Page page(FetchRequest hop, Answered answered, Optional<SnapshotId> snapshot) {
        return new Page(
                hop.url(),
                hop.method(),
                hop.body(),
                answered.status(),
                answered.headers(),
                answered.requestedAt(),
                answered.receivedAt(),
                snapshot);
    }

    /** The media type and charset a response declared; a value that does not parse is kept as it came. */
    private record ContentType(Optional<String> mediaType, Optional<String> charset) {

        static ContentType of(Optional<String> header) {
            if (header.isEmpty()) {
                return new ContentType(Optional.empty(), Optional.empty());
            }
            try {
                MimeType type = MimeTypeUtils.parseMimeType(header.get());
                return new ContentType(
                        Optional.of(type.getType() + "/" + type.getSubtype()),
                        Optional.ofNullable(type.getParameter("charset")));
            } catch (InvalidMimeTypeException e) {
                return new ContentType(Optional.of(header.get().strip()), Optional.empty());
            }
        }
    }
}
