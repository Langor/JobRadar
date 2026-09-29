package dev.jobradar.harvest.robots;

import java.util.Objects;

/** What asking a host for its robots.txt produced, before any judgement about what it means. */
public sealed interface RobotsDownload {

    /** The host answered, after at most the redirects the downloader follows; the body only for a 2xx. */
    record Answered(int status, byte[] body) implements RobotsDownload {

        public Answered {
            Objects.requireNonNull(body, "body");
            body = body.clone();
        }

        @Override
        public byte[] body() {
            return body.clone();
        }
    }

    /** No usable answer: a timeout, a refused connection, or a body too large to read. */
    record NoAnswer(String detail) implements RobotsDownload {

        public NoAnswer {
            Objects.requireNonNull(detail, "detail");
        }
    }
}
