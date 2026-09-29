package dev.jobradar.harvest.robots;

import dev.jobradar.harvest.UserAgent;
import dev.jobradar.harvest.robots.RobotsCache.Availability;
import dev.jobradar.harvest.robots.RobotsCache.Entry;
import dev.jobradar.harvest.source.Host;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.Arrays;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.locks.ReentrantLock;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Decides, per address, whether robots.txt allows it (invariant 13). The file is read once per host and
 * lifetime, and one host is never asked twice at once.
 *
 * <p>The three states of RFC 9309 decide what an answer means: a file that was read has rules; a 4xx means
 * there is none, so everything is allowed; a 5xx or no answer means the file could not be read, so everything
 * is disallowed. A 429 is treated as the latter: a host asking for less traffic is not a host without rules.
 * When a host cannot be reached but an earlier file is cached, that file keeps applying, as the RFC permits.
 */
@Component
public final class RobotsGate {

    private final RobotsCache cache;
    private final RobotsDownloader downloader;
    private final RobotsProperties properties;
    private final Clock clock;
    private final ConcurrentMap<Host, ReentrantLock> locks = new ConcurrentHashMap<>();

    public RobotsGate(JdbcClient jdbc, RobotsDownloader downloader, RobotsProperties properties, Clock clock) {
        this.cache = new RobotsCache(jdbc);
        this.downloader = downloader;
        this.properties = properties;
        this.clock = clock;
    }

    public RobotsVerdict check(URI address) {
        if ("/robots.txt".equals(address.getRawPath())) {
            return new RobotsVerdict(true, Optional.empty());
        }
        RobotsRules rules = rulesFor(address);
        return new RobotsVerdict(rules.allows(address), rules.crawlDelay());
    }

    private RobotsRules rulesFor(URI address) {
        Host host = Host.of(address);
        ReentrantLock lock = locks.computeIfAbsent(host, ignored -> new ReentrantLock());
        lock.lock();
        try {
            OffsetDateTime now = OffsetDateTime.now(clock);
            Optional<Entry> cached = cache.find(host);
            if (cached.isPresent() && cached.get().expiresAt().isAfter(now)) {
                return rulesOf(cached.get());
            }
            Entry fresh = read(robotsFileOf(address), cached, now);
            cache.save(host, fresh);
            return rulesOf(fresh);
        } finally {
            lock.unlock();
        }
    }

    private Entry read(URI robotsFile, Optional<Entry> cached, OffsetDateTime now) {
        RobotsDownload download = downloader.download(robotsFile);
        if (download instanceof RobotsDownload.Answered answered && answered.status() / 100 == 2) {
            return entry(textOf(answered.body()), Availability.AVAILABLE, now, properties.timeToLive());
        }
        if (download instanceof RobotsDownload.Answered answered
                && answered.status() != 429
                && answered.status() / 100 >= 3
                && answered.status() / 100 <= 4) {
            // A 3xx here is a redirect chain the downloader gave up on: RFC 9309 lets it count as unavailable.
            return entry("", Availability.UNAVAILABLE, now, properties.timeToLive());
        }
        return cached.filter(entry -> entry.availability() == Availability.AVAILABLE)
                .map(stale -> new Entry(
                        stale.body(),
                        Availability.AVAILABLE,
                        stale.fetchedAt(),
                        now.plus(properties.unreachableTimeToLive())))
                .orElseGet(() -> entry("", Availability.UNREACHABLE, now, properties.unreachableTimeToLive()));
    }

    private static Entry entry(String body, Availability availability, OffsetDateTime now, Duration lifetime) {
        return new Entry(body, availability, now, now.plus(lifetime));
    }

    private static RobotsRules rulesOf(Entry entry) {
        return switch (entry.availability()) {
            case AVAILABLE -> RobotsRules.parse(entry.body(), UserAgent.PRODUCT_TOKEN);
            case UNAVAILABLE -> RobotsRules.allowAll();
            case UNREACHABLE -> RobotsRules.disallowAll();
        };
    }

    // Only the first part of an oversized file is parsed; RFC 9309 asks for at least 500 KiB.
    private String textOf(byte[] body) {
        int limit = (int) Math.min(body.length, properties.maxSize().toBytes());
        String text = new String(Arrays.copyOf(body, limit), StandardCharsets.UTF_8);
        return text.startsWith("﻿") ? text.substring(1) : text;
    }

    private static URI robotsFileOf(URI address) {
        return URI.create(address.getScheme() + "://" + address.getRawAuthority() + "/robots.txt");
    }
}
