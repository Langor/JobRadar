package dev.jobradar.harvest.fetch;

import dev.jobradar.harvest.hostlimit.HostFailureGuard;
import dev.jobradar.harvest.hostlimit.HostLimitProperties;
import dev.jobradar.harvest.hostlimit.HostLimiter;
import dev.jobradar.harvest.robots.RobotsGate;
import dev.jobradar.harvest.robots.RobotsProperties;
import dev.jobradar.harvest.source.SourceRegistry;
import dev.jobradar.testing.RecordingSleeper;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.util.unit.DataSize;

/**
 * A fetcher assembled by hand from the context's repositories, with its own limiter, guard and clock. Each test
 * gets fresh in-memory host state, and waits are recorded rather than spent. The intake is the context's own
 * bean, because an intake built here would have no proxy and so no transactions.
 */
class FetcherHarness {

    static final Instant NOON = Instant.parse("2026-09-13T12:00:00Z");

    final RecordingSleeper sleeper = new RecordingSleeper();
    final HttpClients clients = new HttpClients();
    final HttpFetcher fetcher;
    final ExchangeLog log;

    FetcherHarness(JdbcClient jdbc, SourceRegistry sources, ExchangeLog log, Intake intake, int hostFailureThreshold) {
        Clock clock = Clock.fixed(NOON, ZoneOffset.UTC);
        FetchProperties properties = FetchSettings.properties();
        HostLimitProperties hosts = new HostLimitProperties(Duration.ZERO, 4, hostFailureThreshold);
        HostLimiter limiter = new HostLimiter(clock, sleeper);
        Transport transport = new Transport(clients, clock, properties);
        RobotsGate robots = new RobotsGate(
                jdbc,
                new RobotsFileDownloader(transport, limiter, sources, hosts, properties),
                new RobotsProperties(Duration.ofHours(24), Duration.ofHours(1), DataSize.ofKilobytes(500)),
                clock);
        this.log = log;
        this.fetcher = new HttpFetcher(
                properties,
                hosts,
                transport,
                robots,
                limiter,
                new HostFailureGuard(hosts),
                sources,
                log,
                intake,
                clock);
    }
}
