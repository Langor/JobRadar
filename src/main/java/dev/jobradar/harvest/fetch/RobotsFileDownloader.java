package dev.jobradar.harvest.fetch;

import dev.jobradar.harvest.fetch.Exchange.Answered;
import dev.jobradar.harvest.fetch.Exchange.Unanswered;
import dev.jobradar.harvest.hostlimit.HostLimitProperties;
import dev.jobradar.harvest.hostlimit.HostLimiter;
import dev.jobradar.harvest.robots.RobotsDownload;
import dev.jobradar.harvest.robots.RobotsDownloader;
import dev.jobradar.harvest.source.Host;
import dev.jobradar.harvest.source.HostPolicy;
import dev.jobradar.harvest.source.SourceRegistry;
import java.net.URI;
import java.util.Map;
import org.springframework.stereotype.Component;

/**
 * Reads a robots.txt for the robots gate. It goes through the host's limit like any request, and follows up
 * to five redirects, across hosts too, as RFC 9309 asks. It is not archived: the file's text lives in the
 * robots cache, and it is not a page of any source.
 */
@Component
final class RobotsFileDownloader implements RobotsDownloader {

    private static final int MOST_REDIRECTS = 5;
    private static final byte[] NO_BODY = new byte[0];

    private final Transport transport;
    private final HostLimiter limiter;
    private final SourceRegistry sources;
    private final HostLimitProperties hostDefaults;
    private final FetchTimeouts timeouts;

    RobotsFileDownloader(
            Transport transport,
            HostLimiter limiter,
            SourceRegistry sources,
            HostLimitProperties hostDefaults,
            FetchProperties properties) {
        this.transport = transport;
        this.limiter = limiter;
        this.sources = sources;
        this.hostDefaults = hostDefaults;
        this.timeouts = properties.robotsTimeouts().toTimeouts();
    }

    @Override
    public RobotsDownload download(URI robotsFile) {
        FetchRequest request = requestFor(robotsFile);
        for (int redirects = 0; ; redirects++) {
            Host host = Host.of(request.url());
            HostPolicy policy = sources.declaredPolicy(host).orElse(hostDefaults.defaultPolicy());
            FetchRequest current = request;
            Exchange exchange = limiter.run(host, policy, () -> transport.exchange(current));
            switch (exchange) {
                case Unanswered unanswered -> {
                    return new RobotsDownload.NoAnswer(unanswered.detail());
                }
                case Answered answered -> {
                    if (!answered.isRedirect() || redirects == MOST_REDIRECTS) {
                        return new RobotsDownload.Answered(answered.status(), answered.body());
                    }
                    try {
                        request = requestFor(request.url()
                                .resolve(answered.header("Location").orElseThrow()));
                    } catch (IllegalArgumentException e) {
                        // A redirect nowhere usable leaves the file unread; the gate counts it as unavailable.
                        return new RobotsDownload.Answered(answered.status(), NO_BODY);
                    }
                }
            }
        }
    }

    private FetchRequest requestFor(URI address) {
        return new FetchRequest(
                HttpMethod.GET, address, Map.of(), NO_BODY, timeouts, ConditionalValidators.none(), false);
    }
}
