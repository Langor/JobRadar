package dev.jobradar.radar.scan;

import dev.jobradar.harvest.fetch.FetchContext;
import dev.jobradar.harvest.run.AttemptOutcome;
import dev.jobradar.harvest.run.FetchAttempts;
import dev.jobradar.harvest.run.RunId;
import dev.jobradar.harvest.source.Host;
import dev.jobradar.harvest.source.HostPolicy;
import dev.jobradar.harvest.source.SourceId;
import dev.jobradar.harvest.source.SourceRegistry;
import dev.jobradar.radar.adapter.Fetched;
import dev.jobradar.radar.adapter.PostingPages;
import dev.jobradar.radar.posting.PostingId;
import dev.jobradar.radar.posting.Postings;
import dev.jobradar.radar.presence.Presence;
import dev.jobradar.radar.report.Findings;
import java.net.URI;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.Semaphore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Follows the links of copies to their own pages, once every board of a run is read (ADR-0026): the copies a report
 * would show with no twin, on boards whose listing is never evidence of absence. A page read the first time describes
 * a copy its listing only summarised, and every read is a targeted check of it (ADR-0005 rule 3). Each host is read as
 * the source that stands for it, under its own robots.txt and at its own pace, hosts side by side.
 */
@Component
public class Following {

    private static final Logger LOG = LoggerFactory.getLogger(Following.class);
    private static final int REASON_LENGTH = 200;
    // Never read in any form, a link to it included (ADR-0013 point 7).
    private static final String REFUSED_DOMAIN = "linkedin.com";

    private final Findings findings;
    private final Postings postings;
    private final Presence presence;
    private final PostingPages pages;
    private final SourceRegistry sources;
    private final FetchAttempts attempts;
    private final FollowedHost hosts;
    private final RulesInForce rules;
    private final FollowingProperties properties;
    private final Clock clock;
    private final Semaphore committing;

    public Following(
            Findings findings,
            Postings postings,
            Presence presence,
            PostingPages pages,
            SourceRegistry sources,
            FetchAttempts attempts,
            FollowedHost hosts,
            RulesInForce rules,
            FollowingProperties properties,
            Clock clock,
            @Value("${jobradar.scan.interpretations-at-once:4}") int commitsAtOnce) {
        this.findings = findings;
        this.postings = postings;
        this.presence = presence;
        this.pages = pages;
        this.sources = sources;
        this.attempts = attempts;
        this.hosts = hosts;
        this.rules = rules;
        this.properties = properties;
        this.clock = clock;
        this.committing = new Semaphore(Math.max(1, commitsAtOnce), true);
    }

    /** Reads the pages due in this run and applies what they say. */
    public FollowedHost.Tally follow(RunId run) {
        Map<Host, List<FollowedHost.Visit>> due = due();
        if (due.isEmpty()) {
            return FollowedHost.Tally.NONE;
        }
        LOG.info(
                "Run {} follows {} page(s) on {} host(s)",
                run.value(),
                due.values().stream().mapToInt(List::size).sum(),
                due.size());
        List<Future<FollowedHost.Tally>> running = new ArrayList<>();
        FollowedHost.Tally total = FollowedHost.Tally.NONE;
        try (ExecutorService threads = Executors.newVirtualThreadPerTaskExecutor()) {
            for (Map.Entry<Host, List<FollowedHost.Visit>> host : due.entrySet()) {
                running.add(threads.submit(() -> read(run, host.getKey(), host.getValue())));
            }
            for (Future<FollowedHost.Tally> future : running) {
                total = total.plus(future.get());
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Following was interrupted", e);
        } catch (ExecutionException e) {
            throw new IllegalStateException("A followed host failed outside its own handling", e.getCause());
        }
        return total;
    }

    /** Reads every recorded attempt at a followed host again from the archive, oldest first, without the network. */
    public int replay() {
        int described = 0;
        for (SourceId source : sources.followed()) {
            for (FetchAttempts.RecordedAttempt attempt : attempts.recorded(source)) {
                described += hosts.replay(attempt.attempt(), attempt.run());
            }
        }
        return described;
    }

    // A defect met on one host is that host's outcome, as a board's is: the boards are read by now, and the report and
    // the digest do not hang on one page of one link. Only a run being stopped goes through.
    private FollowedHost.Tally read(RunId run, Host host, List<FollowedHost.Visit> visits) {
        Optional<SourceId> source = Optional.empty();
        try {
            source = Optional.of(
                    sources.registerFollowed(visits.getFirst().page(), new HostPolicy(properties.delay(), 1)));
            return readAndApply(run, host, source.get(), visits);
        } catch (RuntimeException e) {
            if (Thread.currentThread().isInterrupted()) {
                throw new IllegalStateException("Following " + host + " was interrupted", e);
            }
            LOG.error("Followed host {} failed", host, e);
            // Its commit, if it got that far, is rolled back: no check is recorded, so its copies are due again.
            source.ifPresent(
                    failed -> attempts.recordVerdict(run, failed, AttemptOutcome.PARSE_ERROR, Optional.empty()));
            return FollowedHost.Tally.failed(new FollowedHost.Failure(host.name(), reason(e)));
        }
    }

    private static String reason(RuntimeException e) {
        String said = (e.getClass().getSimpleName() + ": " + e.getMessage()).replaceAll("\\s+", " ");
        return said.length() > REASON_LENGTH ? said.substring(0, REASON_LENGTH) + "…" : said;
    }

    // One host: its pages read one after another, then applied in one commit.
    private FollowedHost.Tally readAndApply(RunId run, Host host, SourceId source, List<FollowedHost.Visit> visits) {
        FetchContext context = new FetchContext(source, run);
        Map<URI, Fetched> read = new LinkedHashMap<>();
        for (FollowedHost.Visit visit : visits) {
            if (read.containsKey(visit.page())) {
                continue;
            }
            Fetched fetched = pages.request(visit.page(), context);
            read.put(visit.page(), fetched);
            if (fetched instanceof Fetched.Refused refused && refused.outcome() == AttemptOutcome.SKIPPED) {
                break;
            }
        }
        try {
            committing.acquire();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while waiting to commit " + host, e);
        }
        try {
            FollowedHost.Tally tally = hosts.apply(run, source, visits, outcome(read));
            LOG.info(
                    "{}: {} page(s), {} described, {} ended, {} unanswered",
                    host,
                    tally.pages(),
                    tally.described(),
                    tally.ended(),
                    tally.refused());
            return tally;
        } finally {
            committing.release();
        }
    }

    // A host that answered anything was read; one that answered nothing is told by how the first request was refused.
    private static AttemptOutcome outcome(Map<URI, Fetched> read) {
        if (read.values().stream().anyMatch(fetched -> !(fetched instanceof Fetched.Refused))) {
            return AttemptOutcome.OK_PARTIAL;
        }
        return read.values().stream()
                .map(fetched -> ((Fetched.Refused) fetched).outcome())
                .findFirst()
                .orElse(AttemptOutcome.SKIPPED);
    }

    // The copies whose page is due, by host: never read first, the newest of them first, then the longest unchecked;
    // within the caps of a run and of a host.
    private Map<Host, List<FollowedHost.Visit>> due() {
        RulesInForce.Rules inForce = rules.current();
        Set<PostingId> alone = new LinkedHashSet<>();
        findings.shown(inForce.dictionary(), inForce.attributes(), Optional.empty()).values().stream()
                .flatMap(List::stream)
                .filter(finding -> finding.postings().size() == 1)
                .forEach(finding -> alone.add(new PostingId(finding.posting())));
        List<Postings.Copy> copies = postings.copies(alone).stream()
                .filter(copy -> followed(copy.page()))
                .toList();
        Map<PostingId, Instant> checked =
                presence.lastChecked(copies.stream().map(Postings.Copy::posting).toList());
        Instant before = clock.instant().minus(properties.checkEvery());
        List<Postings.Copy> ordered = copies.stream()
                .filter(copy -> !checked.containsKey(copy.posting())
                        || !checked.get(copy.posting()).isAfter(before))
                .sorted(Comparator.comparing((Postings.Copy copy) -> checked.containsKey(copy.posting()))
                        .thenComparing(copy -> checked.getOrDefault(copy.posting(), Instant.MAX))
                        .thenComparing(copy -> copy.posting().value(), Comparator.reverseOrder()))
                .toList();
        Map<Host, List<FollowedHost.Visit>> byHost = new LinkedHashMap<>();
        Map<Host, Integer> perHost = new HashMap<>();
        int total = 0;
        for (Postings.Copy copy : ordered) {
            if (total == properties.pagesPerRun()) {
                break;
            }
            Host host = Host.of(copy.page());
            if (perHost.getOrDefault(host, 0) == properties.pagesPerHost()) {
                continue;
            }
            perHost.merge(host, 1, Integer::sum);
            byHost.computeIfAbsent(host, any -> new ArrayList<>()).add(new FollowedHost.Visit(copy));
            total++;
        }
        return byHost;
    }

    private boolean followed(URI page) {
        String scheme = page.getScheme();
        if (scheme == null || !(scheme.equalsIgnoreCase("http") || scheme.equalsIgnoreCase("https"))) {
            return false;
        }
        String host = Host.of(page).name().replaceFirst(":\\d+$", "");
        return !(host.equals(REFUSED_DOMAIN) || host.endsWith("." + REFUSED_DOMAIN))
                && !properties.disabledHosts().contains(host);
    }
}
