package dev.jobradar.harvest.fetch;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import org.springframework.stereotype.Component;

/**
 * The only place HTTP clients are built (invariant 1). The JDK client takes its connect timeout per client, not
 * per request, so there is one client per distinct connect timeout — a handful at most.
 *
 * <p>HTTP/1.1 is pinned so production and tests speak the same protocol, and redirects are never followed by
 * the client: each hop is a request of its own, checked against robots.txt and the host's limit.
 */
@Component
final class HttpClients implements AutoCloseable {

    private final ConcurrentMap<Duration, HttpClient> byConnectTimeout = new ConcurrentHashMap<>();

    HttpClient withConnectTimeout(Duration connectTimeout) {
        return byConnectTimeout.computeIfAbsent(
                connectTimeout,
                timeout -> HttpClient.newBuilder()
                        .version(HttpClient.Version.HTTP_1_1)
                        .followRedirects(HttpClient.Redirect.NEVER)
                        .connectTimeout(timeout)
                        .build());
    }

    @Override
    public void close() {
        byConnectTimeout.values().forEach(HttpClient::close);
        byConnectTimeout.clear();
    }
}
