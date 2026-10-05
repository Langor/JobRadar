package dev.jobradar.radar.adapter;

import dev.jobradar.harvest.fetch.ConditionalValidators;
import dev.jobradar.harvest.fetch.ExchangeLog;
import dev.jobradar.harvest.fetch.FetchContext;
import dev.jobradar.harvest.fetch.FetchRequest;
import dev.jobradar.harvest.fetch.Fetcher;
import dev.jobradar.harvest.fetch.HttpMethod;
import dev.jobradar.harvest.run.AttemptId;
import dev.jobradar.radar.posting.PostingDraft;
import dev.jobradar.radar.presence.PageVerdict;
import java.net.URI;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.regex.Pattern;
import org.jsoup.nodes.Document;
import org.springframework.stereotype.Component;

/**
 * A posting's own page, reached by the link its listing gives (ADR-0026): read through Harvesting like any page, as the
 * source that stands for its host, and judged from the archive. Any site that publishes schema.org markup describes
 * its posting; for the rest the page says only whether the posting is still there.
 */
@Component
public class PostingPages {

    // A date the markup states without a time is valid through the end of that day, wherever the site is.
    private static final Duration END_OF_DAY = Duration.ofHours(36);
    // What a page says when the posting it was is closed, in the two languages of the boards read.
    private static final Pattern CLOSED = Pattern.compile(
            "(?iU)\\b(no longer (available|active|accepting applications|open)|(position|job|role|vacancy) has been"
                    + " filled|(job|posting|position|vacancy|offer) (has )?expired|this (job|position|vacancy) is"
                    + " (closed|no longer)|nu mai este (disponibil|activ)[aă]?|anun[tţț]ul a expirat|oferta a"
                    + " expirat|post ocupat)\\b");
    // A page that is a site's home or its search, not a posting: two path segments at most, as in /en/search-jobs.
    private static final Pattern SHALLOW = Pattern.compile("^(/[^/]*){0,2}/?$");

    private final Fetcher fetcher;
    private final ExchangeLog log;
    private final AttemptArchive archive;

    public PostingPages(Fetcher fetcher, ExchangeLog log, AttemptArchive archive) {
        this.fetcher = fetcher;
        this.log = log;
        this.archive = archive;
    }

    /** Requests the page, conditionally when the archive holds an earlier answer. Never inside a transaction. */
    public Fetched request(URI page, FetchContext context) {
        ConditionalValidators validators = log.validatorsFor(context.source(), HttpMethod.GET, page, new byte[0]);
        FetchRequest request = new FetchRequest(
                HttpMethod.GET,
                page,
                Map.of("Accept", "text/html"),
                new byte[0],
                BoardRequests.ORDINARY,
                validators,
                true);
        return Fetched.of(fetcher.fetch(request, context), page, archive);
    }

    /** The answers an attempt holds, by the address that was requested. */
    public Map<URI, ArchivedExchange> answers(AttemptId attempt) {
        Map<URI, ArchivedExchange> byRequest = new LinkedHashMap<>();
        archive.exchanges(attempt).forEach(exchange -> byRequest.put(exchange.requested(), exchange));
        return byRequest;
    }

    /** What an archived answer says of the posting, and the posting as its markup gives it when it does. */
    public Reading read(ArchivedExchange answer) {
        if (answer.status() == 404 || answer.status() == 410) {
            return Reading.of(PageVerdict.ABSENT);
        }
        if (!answer.hasBody()) {
            return Reading.of(PageVerdict.REFUSED);
        }
        Document page;
        try {
            page = answer.body().html();
        } catch (UnreadableListing e) {
            return Reading.of(PageVerdict.PRESENT);
        }
        Optional<JobPostingMarkup.Marked> marked;
        try {
            marked = JobPostingMarkup.read(page);
        } catch (UnreadableListing e) {
            marked = Optional.empty();
        }
        if (marked.isPresent()) {
            boolean expired = marked.get()
                    .validThrough()
                    .filter(until -> until.plus(END_OF_DAY).isBefore(answer.receivedAt()))
                    .isPresent();
            return expired
                    ? Reading.of(PageVerdict.EXPIRED)
                    : new Reading(
                            PageVerdict.DESCRIBED, Optional.of(marked.get().draft()));
        }
        if (CLOSED.matcher(Html.text(page)).find()) {
            return Reading.of(PageVerdict.CLOSED_TEXT);
        }
        if (movedAway(answer.requested(), answer.answeredBy())) {
            return Reading.of(PageVerdict.MOVED_AWAY);
        }
        return Reading.of(PageVerdict.PRESENT);
    }

    // Sent from a posting's address to one with fewer segments, no deeper than a home page or a search.
    private static boolean movedAway(URI requested, URI answeredBy) {
        if (requested.equals(answeredBy)) {
            return false;
        }
        String path = Objects.requireNonNullElse(answeredBy.getRawPath(), "");
        String asked = Objects.requireNonNullElse(requested.getRawPath(), "");
        return SHALLOW.matcher(path).matches() && segments(path) < segments(asked);
    }

    private static int segments(String path) {
        return (int) List.of(path.split("/")).stream()
                .filter(segment -> !segment.isEmpty())
                .count();
    }

    /**
     * What one page said.
     *
     * @param posting the posting as the page's markup gives it, when the page described it
     */
    public record Reading(PageVerdict verdict, Optional<PostingDraft> posting) {

        public Reading {
            Objects.requireNonNull(verdict, "verdict");
            Objects.requireNonNull(posting, "posting");
        }

        static Reading of(PageVerdict verdict) {
            return new Reading(verdict, Optional.empty());
        }
    }
}
