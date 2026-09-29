package dev.jobradar.harvest.fetch;

import dev.jobradar.harvest.UserAgent;
import dev.jobradar.harvest.fetch.Exchange.Answered;
import dev.jobradar.harvest.fetch.Exchange.Unanswered;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.Serial;
import java.net.http.HttpClient;
import java.net.http.HttpConnectTimeoutException;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodySubscriber;
import java.net.http.HttpResponse.BodySubscribers;
import java.net.http.HttpResponse.ResponseInfo;
import java.net.http.HttpTimeoutException;
import java.nio.ByteBuffer;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.OptionalInt;
import java.util.OptionalLong;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Flow;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicReference;
import java.util.zip.GZIPInputStream;
import org.springframework.stereotype.Component;

/**
 * One HTTP exchange with the three timeouts of the ADR-0022 addendum. The JDK client covers two of them:
 * {@code connect} (TCP and TLS handshake) through the client, {@code response} (until the headers arrive)
 * through the request. Its request timeout does not cover the body, so {@code total} is a deadline on the
 * whole exchange kept here, which cancels the exchange when it passes.
 *
 * <p>Compression is Harvesting's: it asks for gzip and archives the body decompressed (ADR-0003), and the cap
 * applies both before and after decompression, so neither an endless stream nor a compressed bomb can
 * exhaust the heap.
 */
@Component
final class Transport {

    private static final byte[] NO_BODY = new byte[0];

    private final HttpClients clients;
    private final Clock clock;
    private final int maxBodyBytes;

    Transport(HttpClients clients, Clock clock, FetchProperties properties) {
        this.clients = clients;
        this.clock = clock;
        this.maxBodyBytes = Math.toIntExact(properties.maxBodySize().toBytes());
    }

    Exchange exchange(FetchRequest request) {
        HttpClient client = clients.withConnectTimeout(request.timeouts().connect());
        Duration total = request.timeouts().total();
        Instant requestedAt = clock.instant();
        long started = System.nanoTime();
        CompletableFuture<HttpResponse<byte[]>> pending = client.sendAsync(toHttp(request), this::bodyOf);
        try {
            HttpResponse<byte[]> response = pending.get(total.toNanos(), TimeUnit.NANOSECONDS);
            return answered(response, requestedAt, since(started));
        } catch (TimeoutException e) {
            pending.cancel(true);
            return new Unanswered(
                    FetchErrorKind.TOTAL_TIMEOUT,
                    OptionalInt.empty(),
                    "No complete response within " + total,
                    since(started));
        } catch (ExecutionException e) {
            return unanswered(e.getCause(), since(started));
        } catch (InterruptedException e) {
            pending.cancel(true);
            Thread.currentThread().interrupt();
            CancellationException cancelled = new CancellationException("Interrupted while fetching " + request.url());
            cancelled.initCause(e);
            throw cancelled;
        }
    }

    private HttpRequest toHttp(FetchRequest request) {
        HttpRequest.Builder builder = HttpRequest.newBuilder(request.url())
                .timeout(request.timeouts().response())
                .header("User-Agent", UserAgent.HEADER)
                .header("Accept-Encoding", "gzip");
        request.headers().forEach(builder::header);
        request.validators().etag().ifPresent(etag -> builder.header("If-None-Match", etag));
        request.validators().lastModified().ifPresent(date -> builder.header("If-Modified-Since", date));
        return switch (request.method()) {
            case GET -> builder.GET().build();
            case POST ->
                builder.POST(HttpRequest.BodyPublishers.ofByteArray(request.body()))
                        .build();
        };
    }

    // Only a successful body is kept; any other is read and dropped, still within the total deadline.
    private BodySubscriber<byte[]> bodyOf(ResponseInfo info) {
        if (info.statusCode() / 100 != 2) {
            return BodySubscribers.replacing(NO_BODY);
        }
        OptionalLong declared = info.headers().firstValueAsLong("Content-Length");
        return new CappedBody(info.statusCode(), maxBodyBytes, declared);
    }

    private Exchange answered(HttpResponse<byte[]> response, Instant requestedAt, Duration took) {
        Instant receivedAt = clock.instant();
        int status = response.statusCode();
        if (status / 100 != 2) {
            return new Answered(status, response.headers(), NO_BODY, requestedAt, receivedAt, took);
        }
        String encoding = response.headers()
                .firstValue("Content-Encoding")
                .orElse("identity")
                .strip()
                .toLowerCase(Locale.ROOT);
        return switch (encoding) {
            case "identity", "" ->
                new Answered(status, response.headers(), response.body(), requestedAt, receivedAt, took);
            case "gzip", "x-gzip" -> gunzip(response, requestedAt, receivedAt, took);
            default ->
                new Unanswered(
                        FetchErrorKind.SERVER_ERROR,
                        OptionalInt.of(status),
                        "Unrequested content encoding " + encoding,
                        took);
        };
    }

    private Exchange gunzip(HttpResponse<byte[]> response, Instant requestedAt, Instant receivedAt, Duration took) {
        int status = response.statusCode();
        try (GZIPInputStream inflating = new GZIPInputStream(new ByteArrayInputStream(response.body()))) {
            byte[] body = inflating.readNBytes(maxBodyBytes + 1);
            if (body.length > maxBodyBytes) {
                return new Unanswered(
                        FetchErrorKind.BODY_TOO_LARGE,
                        OptionalInt.of(status),
                        "Decompressed body exceeds " + maxBodyBytes + " bytes",
                        took);
            }
            return new Answered(status, response.headers(), body, requestedAt, receivedAt, took);
        } catch (IOException e) {
            return new Unanswered(
                    FetchErrorKind.SERVER_ERROR, OptionalInt.of(status), "Corrupt gzip body: " + e.getMessage(), took);
        }
    }

    // The JDK wraps its exceptions differently for different failures, so the chain is searched.
    private static Unanswered unanswered(Throwable failure, Duration took) {
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (cause instanceof BodyTooLarge tooLarge) {
                return new Unanswered(
                        FetchErrorKind.BODY_TOO_LARGE, OptionalInt.of(tooLarge.status), tooLarge.getMessage(), took);
            }
            if (cause instanceof HttpConnectTimeoutException) {
                return new Unanswered(FetchErrorKind.CONNECT_TIMEOUT, OptionalInt.empty(), describe(cause), took);
            }
            if (cause instanceof HttpTimeoutException) {
                return new Unanswered(FetchErrorKind.RESPONSE_TIMEOUT, OptionalInt.empty(), describe(cause), took);
            }
        }
        if (failure instanceof IOException) {
            return new Unanswered(FetchErrorKind.CONNECTION_FAILED, OptionalInt.empty(), describe(failure), took);
        }
        // Anything else is a defect on this side, and must not be recorded as a failure of the host.
        throw new IllegalStateException("Unexpected failure of an HTTP exchange", failure);
    }

    private static String describe(Throwable failure) {
        return failure.getClass().getSimpleName() + (failure.getMessage() == null ? "" : ": " + failure.getMessage());
    }

    private static Duration since(long startedNanos) {
        return Duration.ofNanos(System.nanoTime() - startedNanos);
    }

    /** Collects a body up to the cap and abandons the exchange the moment it would pass it. */
    private static final class CappedBody implements BodySubscriber<byte[]> {

        private final int status;
        private final int cap;
        private final OptionalLong declaredLength;
        private final ByteArrayOutputStream received = new ByteArrayOutputStream();
        private final CompletableFuture<byte[]> body = new CompletableFuture<>();
        private final AtomicReference<Flow.Subscription> subscription = new AtomicReference<>();

        CappedBody(int status, int cap, OptionalLong declaredLength) {
            this.status = status;
            this.cap = cap;
            this.declaredLength = declaredLength;
        }

        @Override
        public void onSubscribe(Flow.Subscription subscription) {
            this.subscription.set(subscription);
            if (declaredLength.isPresent() && declaredLength.getAsLong() > cap) {
                refuse();
            } else {
                subscription.request(Long.MAX_VALUE);
            }
        }

        @Override
        public void onNext(List<ByteBuffer> buffers) {
            if (body.isDone()) {
                return;
            }
            for (ByteBuffer buffer : buffers) {
                if (received.size() + buffer.remaining() > cap) {
                    refuse();
                    return;
                }
                byte[] chunk = new byte[buffer.remaining()];
                buffer.get(chunk);
                received.writeBytes(chunk);
            }
        }

        @Override
        public void onError(Throwable failure) {
            body.completeExceptionally(failure);
        }

        @Override
        public void onComplete() {
            body.complete(received.toByteArray());
        }

        @Override
        public CompletionStage<byte[]> getBody() {
            return body.minimalCompletionStage();
        }

        private void refuse() {
            subscription.get().cancel();
            body.completeExceptionally(new BodyTooLarge(status, cap));
        }
    }

    private static final class BodyTooLarge extends IOException {

        @Serial
        private static final long serialVersionUID = 1L;

        private final int status;

        BodyTooLarge(int status, int cap) {
            super("Body exceeds " + cap + " bytes");
            this.status = status;
        }
    }
}
