package dev.jobradar.radar.scan;

import dev.jobradar.harvest.archive.ArchiveRetention;
import dev.jobradar.harvest.archive.SnapshotId;
import dev.jobradar.harvest.archive.SnapshotStore;
import dev.jobradar.harvest.run.RunId;
import dev.jobradar.harvest.run.RunStatus;
import dev.jobradar.harvest.run.RunTrigger;
import dev.jobradar.harvest.run.Runs;
import dev.jobradar.radar.adapter.Adapters;
import dev.jobradar.radar.adapter.BoardAdapter;
import dev.jobradar.radar.company.Board;
import dev.jobradar.radar.company.Boards;
import dev.jobradar.radar.posting.Linking;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.Supplier;
import net.javacrumbs.shedlock.core.LockConfiguration;
import net.javacrumbs.shedlock.core.LockingTaskExecutor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * A run: the boards the intents need, each collected, parsed and applied on its own virtual thread (ADR-0006).
 * Boards run side by side; the host limiter keeps each host to its own pace, so parallelism is across hosts, never
 * against one. A run is not a transaction, and one failing board is an outcome in it, not the end of it. Once the
 * boards are read, the links of copies are followed to their own pages (ADR-0026), and then what is one position is
 * linked.
 */
@Component
public class Scan {

    private static final Logger LOG = LoggerFactory.getLogger(Scan.class);
    private static final String LOCK = "scan";
    private static final int COMPACTION_BATCH = 100;

    private final Runs runs;
    private final BoardSelection selection;
    private final Boards boards;
    private final Adapters adapters;
    private final SourceScan sources;
    private final LockingTaskExecutor locks;
    private final ScanProperties properties;
    private final Clock clock;
    private final RulesInForce rules;
    private final SnapshotStore snapshots;
    private final ArchiveRetention retention;
    private final Linking linking;
    private final Following following;
    private final RetiredLayers retired;

    public Scan(
            Runs runs,
            BoardSelection selection,
            Boards boards,
            Adapters adapters,
            SourceScan sources,
            LockingTaskExecutor locks,
            ScanProperties properties,
            Clock clock,
            RulesInForce rules,
            SnapshotStore snapshots,
            ArchiveRetention retention,
            Linking linking,
            Following following,
            RetiredLayers retired) {
        this.runs = runs;
        this.selection = selection;
        this.boards = boards;
        this.adapters = adapters;
        this.sources = sources;
        this.locks = locks;
        this.properties = properties;
        this.clock = clock;
        this.rules = rules;
        this.snapshots = snapshots;
        this.retention = retention;
        this.linking = linking;
        this.following = following;
        this.retired = retired;
    }

    /** Polls every board the intents need, once, and closes the run with a status derived from its attempts. */
    public Result run() {
        // Rules that do not read stop the run before anything is polled, not inside the first board.
        rules.current();
        return locked(() -> {
            compact();
            int abandoned = runs.abandonUnfinished();
            if (abandoned > 0) {
                LOG.warn("Closed {} run(s) left running by a process that died", abandoned);
            }
            RunId run = runs.start(RunTrigger.MANUAL);
            List<Board> selected = selection.forRun(run);
            LOG.info("Run {} polls {} board(s)", run.value(), selected.size());
            List<SourceOutcome> outcomes = eachBoard(selected, (board, adapter) -> sources.scan(board, adapter, run));
            RunStatus status = runs.finish(run);
            LOG.info("Run {} finished: {}", run.value(), status);
            // After the run's status, which is the boards': a page a link led to is not a board that failed.
            FollowedHost.Tally followed = following.follow(run);
            LOG.info(
                    "Followed {} page(s): {} described a copy, {} ended one, {} unanswered, {} host(s) not processed",
                    followed.pages(),
                    followed.described(),
                    followed.ended(),
                    followed.refused(),
                    followed.failures().size());
            link();
            retired.prune();
            int pruned = retention.prune();
            LOG.info("Retention removed {} archived bodies past the window", pruned);
            return new Result(Optional.of(run), outcomes, followed.failures());
        });
    }

    /** Re-reads each active board's latest attempt from the archive and recomputes, with no request sent. */
    public Result rebuild() {
        rules.current();
        return locked(() -> {
            compact();
            List<SourceOutcome> outcomes = eachBoard(boards.active(), sources::replay);
            LOG.info("Pages followed before described {} copies again", following.replay());
            link();
            retired.prune();
            return new Result(Optional.empty(), outcomes, List.of());
        });
    }

    // One position seen in several sources is linked once every board has been read, since a link joins postings of
    // two boards (ADR-0004 addendum of 2026-10-05). Its own transaction: what the boards showed is committed already.
    private void link() {
        RulesInForce.Rules inForce = rules.current();
        Linking.Linked linked = linking.link(inForce.normaliser(), inForce.normalisation(), inForce.attributes());
        LOG.info(
                "Linked {} posting(s) by address, {} by identifier and {} by likeness, {} as continuing another;"
                        + " {} similarity key(s) written or changed, {} posting(s) regrouped",
                linked.byAddress(),
                linked.byIdentifier(),
                linked.bySimilarity(),
                linked.continued(),
                linked.rekeyed(),
                linked.regrouped());
    }

    // Bodies archived before compression existed are brought under it, a batch per transaction; after the first
    // time there is nothing left to do.
    private void compact() {
        int batches = 0;
        for (Optional<SnapshotId> last = snapshots.compactBatch(Optional.empty(), COMPACTION_BATCH);
                last.isPresent();
                last = snapshots.compactBatch(last, COMPACTION_BATCH)) {
            batches++;
        }
        if (batches > 0) {
            LOG.info("Compressed the archive written before compression, {} batch(es)", batches);
        }
    }

    private List<SourceOutcome> eachBoard(List<Board> selected, BoardWork work) {
        List<SourceOutcome> outcomes = new ArrayList<>();
        List<Future<SourceOutcome>> running = new ArrayList<>();
        try (ExecutorService threads = Executors.newVirtualThreadPerTaskExecutor()) {
            for (Board board : selected) {
                Optional<BoardAdapter> adapter = adapters.of(board);
                if (adapter.isEmpty()) {
                    outcomes.add(SourceOutcome.notPolled(board));
                    continue;
                }
                running.add(threads.submit(() -> {
                    SourceOutcome outcome = work.apply(board, adapter.get());
                    LOG.info(
                            "{}: {} ({} postings) {}",
                            board.key(),
                            outcome.outcome().map(Enum::name).orElse("-"),
                            outcome.postings(),
                            outcome.detail());
                    return outcome;
                }));
            }
            for (Future<SourceOutcome> future : running) {
                outcomes.add(future.get());
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("The run was interrupted", e);
        } catch (ExecutionException e) {
            throw new IllegalStateException("A board failed outside its own handling", e.getCause());
        }
        return outcomes;
    }

    private Result locked(Supplier<Result> task) {
        LockConfiguration lock =
                new LockConfiguration(clock.instant(), LOCK, properties.lockAtMostFor(), Duration.ZERO);
        LockingTaskExecutor.TaskResult<Result> result;
        try {
            result = locks.executeWithLock(task::get, lock);
        } catch (RuntimeException | Error e) {
            throw e;
        } catch (Throwable e) {
            throw new IllegalStateException("The run failed", e);
        }
        if (!result.wasExecuted()) {
            throw new IllegalStateException("Another run holds the lock; only one runs at a time");
        }
        return Objects.requireNonNull(result.getResult(), "result");
    }

    @FunctionalInterface
    private interface BoardWork {
        SourceOutcome apply(Board board, BoardAdapter adapter);
    }

    /**
     * What a run or a rebuild did, board by board.
     *
     * @param run the run polled; empty for a rebuild, which polls nothing
     * @param unprocessed hosts the copies link to that a run could not process
     */
    public record Result(Optional<RunId> run, List<SourceOutcome> outcomes, List<FollowedHost.Failure> unprocessed) {

        public Result {
            Objects.requireNonNull(run, "run");
            outcomes = List.copyOf(outcomes);
            unprocessed = List.copyOf(unprocessed);
        }
    }
}
