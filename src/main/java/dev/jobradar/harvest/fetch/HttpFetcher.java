package dev.jobradar.harvest.fetch;

import dev.jobradar.harvest.archive.SnapshotId;
import dev.jobradar.harvest.fetch.Exchange.Answered;
import dev.jobradar.harvest.fetch.Exchange.Unanswered;
import dev.jobradar.harvest.fetch.ExchangeLog.ArchivedPage;
import dev.jobradar.harvest.hostlimit.HostFailureGuard;
import dev.jobradar.harvest.hostlimit.HostLimitProperties;
import dev.jobradar.harvest.hostlimit.HostLimiter;
import dev.jobradar.harvest.robots.RobotsGate;
import dev.jobradar.harvest.robots.RobotsVerdict;
import dev.jobradar.harvest.run.RunId;
import dev.jobradar.harvest.source.Host;
import dev.jobradar.harvest.source.HostPolicy;
import dev.jobradar.harvest.source.SourceRegistry;
import java.io.Serial;
import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.EnumSet;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.concurrent.atomic.AtomicReference;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.retry.RetryException;
import org.springframework.core.retry.RetryPolicy;
import org.springframework.core.retry.RetryTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Harvesting's one capability (ADR-0002, ADR-0022). For every hop of a request, in this order: a host given
 * up on in this run is skipped; robots.txt is asked; the host's limit is waited for; the exchange runs, with
 * retries only where the source declared the request safe to repeat; and what came back is recorded in its
 * own short transaction.
 *
 * <p>Redirects are followed here rather than by the client, so every hop passes robots.txt and its own host's
 * limit — a redirect to another host must not be a way around either. Only GET is followed: turning a query
 * sent by POST into a GET would ask a different question.
 */
@Component
public class HttpFetcher implements Fetcher {

    private static final Logger LOG = LoggerFactory.getLogger(HttpFetcher.class);

    // Failures that say the host is in trouble. A client error or an oversized body says nothing about it.
    private static final Set<FetchErrorKind> HOST_FAILURES = EnumSet.of(
            FetchErrorKind.CONNECT_TIMEOUT,
            FetchErrorKind.RESPONSE_TIMEOUT,
            FetchErrorKind.TOTAL_TIMEOUT,
            FetchErrorKind.CONNECTION_FAILED,
            FetchErrorKind.RATE_LIMITED,
            FetchErrorKind.SERVER_ERROR);

    private final Transport transport;
    private final RobotsGate robots;
    private final HostLimiter limiter;
    private final HostFailureGuard guard;
    private final SourceRegistry sources;
    private final HostLimitProperties hostDefaults;
    private final ExchangeLog log;
    private final Intake intake;
    private final Clock clock;
    private final RetryTemplate retries;
    private final Duration longestRetryAfter;
    private final Duration rateLimitedPause;
    private final int maxRedirects;

    HttpFetcher(
            FetchProperties properties,
            HostLimitProperties hostDefaults,
            Transport transport,
            RobotsGate robots,
            HostLimiter limiter,
            HostFailureGuard guard,
            SourceRegistry sources,
            ExchangeLog log,
            Intake intake,
            Clock clock) {
        this.transport = transport;
        this.robots = robots;
        this.limiter = limiter;
        this.guard = guard;
        this.sources = sources;
        this.hostDefaults = hostDefaults;
        this.log = log;
        this.intake = intake;
        this.clock = clock;
        FetchProperties.Retry retry = properties.retry();
        this.retries = new RetryTemplate(RetryPolicy.builder()
                .maxRetries(retry.maxRetries())
                .delay(retry.delay())
                .multiplier(retry.multiplier())
                .maxDelay(retry.maxDelay())
                .jitter(retry.jitter())
                .predicate(RetryableExchange.class::isInstance)
                .build());
        this.longestRetryAfter = retry.longestRetryAfter();
        this.rateLimitedPause = retry.rateLimitedPause();
        this.maxRedirects = properties.maxRedirects();
    }

    @Override
    public FetchResult fetch(FetchRequest request, FetchContext context) {
        // Held across a fetch, a transaction would stay open for as long as the network takes, and the intake
        // would join it: a parse that failed later in that transaction would roll the archive back (ADR-0006).
        // Checked here rather than declared as propagation NEVER, because NEVER opens an empty transaction scope,
        // and Spring keeps the first connection used inside one bound to the thread until the scope ends: across
        // every network wait of the fetch.
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("A fetch must run outside any database transaction: its intake commits on"
                    + " its own, before anything is parsed");
        }
        requireHistoryForValidators(request, context);
        FetchRequest hop = request;
        for (int redirects = 0; ; redirects++) {
            Host host = Host.of(hop.url());
            if (guard.hasGivenUp(context.run(), host)) {
                return new FetchResult.Skipped();
            }
            RobotsVerdict verdict = robots.check(hop.url());
            if (verdict.unreadable()) {
                // Not the host's policy but a failure to learn it, so the source's robots state is left as it was.
                return new FetchResult.RobotsUnreadable(host.name());
            }
            if (redirects == 0) {
                sources.recordRobotsVerdict(context.source(), verdict.allowed());
            }
            if (!verdict.allowed()) {
                return new FetchResult.BlockedByRobots();
            }
            Tried tried = exchange(hop, host, policyFor(host, verdict));
            noteHostHealth(context.run(), host, tried.last());
            if (!(tried.last() instanceof Answered answered) || !answered.isRedirect()) {
                return settle(request, hop, context, tried);
            }
            intake.answered(context, request.url(), hop, answered, tried.spent());
            Optional<FetchRequest> next = redirected(hop, answered);
            Optional<String> refusal = refusalToFollow(hop, redirects, next);
            if (refusal.isPresent()) {
                intake.failed(
                        context,
                        request.url(),
                        FetchErrorKind.CLIENT_ERROR,
                        OptionalInt.of(answered.status()),
                        refusal.get(),
                        Duration.ZERO);
                return new FetchResult.Failed(
                        FetchErrorKind.CLIENT_ERROR, OptionalInt.of(answered.status()), refusal.get());
            }
            hop = next.orElseThrow();
        }
    }

    private FetchResult settle(FetchRequest request, FetchRequest hop, FetchContext context, Tried tried) {
        if (tried.last() instanceof Unanswered unanswered) {
            intake.failed(
                    context, request.url(), unanswered.kind(), unanswered.status(), unanswered.detail(), tried.spent());
            return new FetchResult.Failed(unanswered.kind(), unanswered.status(), unanswered.detail());
        }
        Answered answered = (Answered) tried.last();
        int status = answered.status();
        if (status / 100 == 2) {
            SnapshotId snapshot = intake.archived(context, request.url(), hop, answered, tried.spent());
            return new FetchResult.Archived(snapshot, status, validatorsOf(answered));
        }
        if (status == 304) {
            return notModified(request, hop, context, answered, tried.spent());
        }
        if (status == 404 || status == 410) {
            intake.answered(context, request.url(), hop, answered, tried.spent());
            return new FetchResult.NotFound(status);
        }
        FetchErrorKind kind = status == 429
                ? FetchErrorKind.RATE_LIMITED
                : status / 100 == 4 ? FetchErrorKind.CLIENT_ERROR : FetchErrorKind.SERVER_ERROR;
        String detail = "HTTP " + status;
        intake.refused(context, request.url(), hop, answered, kind, detail, tried.spent());
        return new FetchResult.Failed(kind, OptionalInt.of(status), detail);
    }

    private FetchResult notModified(
            FetchRequest request, FetchRequest hop, FetchContext context, Answered answered, Duration spent) {
        if (!isConditional(hop)) {
            // A 304 cannot be recorded without the snapshot it stands for, so only the failure is.
            return failed(
                    context,
                    request,
                    FetchErrorKind.SERVER_ERROR,
                    OptionalInt.of(304),
                    "A 304 answer to a request that was not conditional",
                    spent);
        }
        ArchivedPage previous = log.lastArchived(context.source(), hop.method(), hop.url(), hop.body())
                .orElseThrow(() -> new IllegalStateException(
                        "The archived response behind " + hop.url() + " disappeared during the fetch"));
        intake.notModified(context, request.url(), hop, answered, previous.snapshot(), spent);
        return new FetchResult.NotModified(previous.snapshot());
    }

    private FetchResult failed(
            FetchContext context,
            FetchRequest request,
            FetchErrorKind kind,
            OptionalInt status,
            String detail,
            Duration spent) {
        intake.failed(context, request.url(), kind, status, detail, spent);
        return new FetchResult.Failed(kind, status, detail);
    }

    /** Runs one exchange, repeated while it is worth repeating; the last exchange stands as the answer. */
    private Tried exchange(FetchRequest hop, Host host, HostPolicy policy) {
        AtomicReference<Exchange> last = new AtomicReference<>();
        AtomicReference<Duration> spent = new AtomicReference<>(Duration.ZERO);
        try {
            retries.execute(() -> {
                Exchange exchange = limiter.run(host, policy, () -> transport.exchange(hop));
                last.set(exchange);
                spent.accumulateAndGet(exchange.took(), Duration::plus);
                boolean hostAgreesToWait = honourRetryAfter(exchange, host);
                if (hop.retryable() && hostAgreesToWait && isTransient(exchange)) {
                    // Only the exchange that stands as the answer becomes a page; the ones before it are logged.
                    LOG.info("Repeating {} {} after {}", hop.method(), hop.url(), describe(exchange));
                    throw new RetryableExchange();
                }
                return exchange;
            });
        } catch (RetryException e) {
            // Retries exhausted ends here with the last exchange; anything else escaped from this code path.
            Throwable cause = e.getCause();
            if (cause instanceof CancellationException cancelled) {
                throw cancelled;
            }
            if (!(cause instanceof RetryableExchange)) {
                throw new IllegalStateException("An exchange failed outside the transport", cause);
            }
        }
        return new Tried(last.get(), spent.get());
    }

    private static String describe(Exchange exchange) {
        return switch (exchange) {
            case Unanswered unanswered -> unanswered.kind() + ": " + unanswered.detail();
            case Answered answered -> "HTTP " + answered.status();
        };
    }

    private static boolean isTransient(Exchange exchange) {
        return switch (exchange) {
            case Unanswered unanswered ->
                switch (unanswered.kind()) {
                    case CONNECT_TIMEOUT, RESPONSE_TIMEOUT, TOTAL_TIMEOUT, CONNECTION_FAILED -> true;
                    case RATE_LIMITED, SERVER_ERROR, CLIENT_ERROR, BODY_TOO_LARGE -> false;
                };
            case Answered answered ->
                switch (answered.status()) {
                    case 429, 500, 502, 503, 504 -> true;
                    default -> false;
                };
        };
    }

    /**
     * A host that says how long to wait is obeyed for every request to it, not only this one. A 429 that names no
     * pause is given the configured one, since too many requests is a statement about the host's traffic, not about
     * this request. A pause longer than the configured longest is not waited out within this fetch.
     */
    private boolean honourRetryAfter(Exchange exchange, Host host) {
        if (!(exchange instanceof Answered answered)) {
            return true;
        }
        Optional<Duration> pause = answered.header("Retry-After")
                .flatMap(this::parseRetryAfter)
                .or(() -> answered.status() == 429 ? Optional.of(rateLimitedPause) : Optional.empty());
        if (pause.isEmpty()) {
            return true;
        }
        if (pause.get().compareTo(longestRetryAfter) > 0) {
            return false;
        }
        limiter.backOff(host, pause.get());
        return true;
    }

    // Retry-After is either a number of seconds or an HTTP date; anything else is ignored.
    private Optional<Duration> parseRetryAfter(String value) {
        String text = value.strip();
        if (!text.isEmpty() && text.chars().allMatch(Character::isDigit)) {
            try {
                return Optional.of(Duration.ofSeconds(Long.parseLong(text)));
            } catch (NumberFormatException e) {
                return Optional.of(Duration.ofSeconds(Long.MAX_VALUE));
            }
        }
        try {
            Duration until = Duration.between(
                    clock.instant(),
                    ZonedDateTime.parse(text, DateTimeFormatter.RFC_1123_DATE_TIME)
                            .toInstant());
            return Optional.of(until.isNegative() ? Duration.ZERO : until);
        } catch (DateTimeParseException e) {
            return Optional.empty();
        }
    }

    private void noteHostHealth(RunId run, Host host, Exchange exchange) {
        boolean hostFailed =
                switch (exchange) {
                    case Unanswered unanswered -> HOST_FAILURES.contains(unanswered.kind());
                    case Answered answered -> answered.status() == 429 || answered.status() / 100 == 5;
                };
        if (hostFailed) {
            guard.recordFailure(run, host);
        } else {
            guard.recordSuccess(run, host);
        }
    }

    private HostPolicy policyFor(Host host, RobotsVerdict verdict) {
        HostPolicy declared = sources.declaredPolicy(host).orElse(hostDefaults.defaultPolicy());
        return verdict.crawlDelay().map(declared::withDelayOfAtLeast).orElse(declared);
    }

    /**
     * Validators only make sense against a response the archive holds, because a 304 must point at it. An
     * adapter that sends validators from anywhere else would get a 304 with nothing to stand for.
     */
    private void requireHistoryForValidators(FetchRequest request, FetchContext context) {
        if (isConditional(request)
                && log.lastArchived(context.source(), request.method(), request.url(), request.body())
                        .isEmpty()) {
            throw new IllegalArgumentException(
                    "Validators were given for a request with no archived response: " + request.url());
        }
    }

    private static boolean isConditional(FetchRequest request) {
        return request.validators().etag().isPresent()
                || request.validators().lastModified().isPresent();
    }

    private Optional<String> refusalToFollow(FetchRequest hop, int redirects, Optional<FetchRequest> next) {
        if (hop.method() != HttpMethod.GET) {
            return Optional.of("A redirect of a " + hop.method() + " request is not followed");
        }
        if (redirects == maxRedirects) {
            return Optional.of("More than " + maxRedirects + " redirects");
        }
        return next.isEmpty() ? Optional.of("A redirect to an unusable address") : Optional.empty();
    }

    private static Optional<FetchRequest> redirected(FetchRequest hop, Answered answered) {
        Optional<URI> target =
                RedirectTarget.of(hop.url(), answered.header("Location").orElseThrow());
        if (target.isEmpty()) {
            return Optional.empty();
        }
        try {
            return Optional.of(new FetchRequest(
                    HttpMethod.GET,
                    target.get(),
                    hop.headers(),
                    new byte[0],
                    hop.timeouts(),
                    ConditionalValidators.none(),
                    hop.retryable()));
        } catch (IllegalArgumentException e) {
            // An address that is not HTTP, such as a redirect to a mail client.
            return Optional.empty();
        }
    }

    private static ConditionalValidators validatorsOf(Answered answered) {
        return new ConditionalValidators(
                answered.header("ETag").filter(value -> !value.isBlank()),
                answered.header("Last-Modified").filter(value -> !value.isBlank()));
    }

    private record Tried(Exchange last, Duration spent) {}

    /** Thrown to ask the retry template for another exchange; carries nothing, so it costs nothing. */
    private static class RetryableExchange extends Exception {

        @Serial
        private static final long serialVersionUID = 1L;

        RetryableExchange() {
            super(null, null, false, false);
        }
    }
}
