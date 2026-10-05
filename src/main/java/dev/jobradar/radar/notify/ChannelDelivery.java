package dev.jobradar.radar.notify;

import dev.jobradar.radar.person.IntentImport;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectReader;
import tools.jackson.databind.json.JsonMapper;

/**
 * Sends one channel what is due for it, as one transaction (ADR-0007): the due notifications are claimed with
 * {@code FOR UPDATE SKIP LOCKED}, so no second sender takes them while the message goes; on success they are sent and
 * each subscription's delivery watermark moves to the run it delivered (ADR-0016 rule 1); on failure each waits
 * longer before the next attempt, and gives up after a few. A digest with vacancies in it is followed by the files of
 * the run's report. Delivery is at least once: a message sent whose commit then fails is sent again, and so is every
 * message of a digest whose report file failed to go.
 */
@Component
public class ChannelDelivery {

    private static final Logger LOG = LoggerFactory.getLogger(ChannelDelivery.class);
    static final int ATTEMPTS = 5;
    private static final Duration FIRST_WAIT = Duration.ofMinutes(15);
    private static final Duration LONGEST_WAIT = Duration.ofHours(24);

    private final JdbcClient jdbc;
    private final TelegramBotApi telegram;
    private final IntentImport people;
    private final Clock clock;
    private final ObjectReader json;

    public ChannelDelivery(
            JdbcClient jdbc, TelegramBotApi telegram, IntentImport people, Clock clock, JsonMapper json) {
        this.jdbc = jdbc;
        this.telegram = telegram;
        this.people = people;
        this.clock = clock;
        this.json = json.reader();
    }

    /** A channel with notifications due, and where it is. */
    record Channel(long id, String address) {}

    /** What one delivery did. */
    record Outcome(int sent, int failed) {}

    @Transactional
    public Outcome deliver(Channel channel) {
        OffsetDateTime now = OffsetDateTime.now(clock);
        String claim = """
                SELECT n.id, n.subscription_id, n.attempts, n.payload::text AS payload
                FROM person.notification n JOIN person.subscription s ON s.id = n.subscription_id
                WHERE s.channel_id = :channel AND s.active AND n.state = 'pending' AND n.not_before <= :now
                ORDER BY n.id
                FOR UPDATE OF n SKIP LOCKED""";
        List<Claimed> claimed = jdbc.sql(claim)
                .param("channel", channel.id())
                .param("now", now)
                .query((row, n) -> new Claimed(
                        row.getLong("id"),
                        row.getLong("subscription_id"),
                        row.getInt("attempts"),
                        json.readTree(row.getString("payload"))))
                .list();
        if (claimed.isEmpty()) {
            return new Outcome(0, 0);
        }
        List<Notes.VacancyNote> vacancies = new ArrayList<>();
        List<Notes.RunNote> runs = new ArrayList<>();
        Map<Long, Long> deliveredRun = new TreeMap<>();
        for (Claimed notification : claimed) {
            String kind = notification.payload().path("kind").asString("");
            long run = notification.payload().path("run").asLong();
            deliveredRun.merge(notification.subscription(), run, Math::max);
            switch (kind) {
                case Notes.VACANCY ->
                    vacancies.add(json.forType(Notes.VacancyNote.class).readValue(notification.payload()));
                case Notes.RUN -> runs.add(json.forType(Notes.RunNote.class).readValue(notification.payload()));
                default ->
                    throw new IllegalStateException(
                            "Notification " + notification.id() + " has a payload of unknown kind '" + kind + "'");
            }
        }
        DigestMessage.Rendered message = DigestMessage.render(vacancies, runs);
        try {
            for (String part : message.parts()) {
                telegram.send(channel.address(), part, message.silent());
            }
            // The full report follows a digest with something in it, once a chat however many intents it serves; an
            // empty digest leaves it in the reports directory.
            if (!message.silent()) {
                for (Path file : report(runs)) {
                    telegram.sendDocument(channel.address(), file, true);
                }
            }
        } catch (TelegramBotApi.DeliveryFailure failure) {
            claimed.forEach(notification -> failed(notification, failure, now));
            return new Outcome(0, claimed.size());
        }
        String sent = "UPDATE person.notification SET state = 'sent', sent_at = :now, attempts = attempts + 1"
                + " WHERE id = ANY(:ids)";
        jdbc.sql(sent)
                .param("now", now)
                .param("ids", claimed.stream().map(Claimed::id).toArray(Long[]::new))
                .update();
        String watermark = """
                UPDATE person.subscription SET last_delivered_run_id = :run
                WHERE id = :subscription AND (last_delivered_run_id IS NULL OR last_delivered_run_id < :run)""";
        deliveredRun.forEach((subscription, run) -> jdbc.sql(watermark)
                .param("run", run)
                .param("subscription", subscription)
                .update());
        people.reached(channel.id());
        return new Outcome(claimed.size(), 0);
    }

    // The latest run's report. A file retention has removed since — the delivery is that late — is left out.
    private static List<Path> report(List<Notes.RunNote> runs) {
        List<Path> files = runs.stream()
                .filter(run -> !run.report().isEmpty())
                .max(Comparator.comparingLong(Notes.RunNote::run))
                .map(run -> run.report().stream().map(Path::of).toList())
                .orElse(List.of());
        List<Path> present = files.stream().filter(Files::isRegularFile).toList();
        if (present.size() < files.size()) {
            LOG.warn(
                    "{} report file(s) of the digest are gone from the reports directory",
                    files.size() - present.size());
        }
        return present;
    }

    // The wait doubles with each failure, from a quarter of an hour to a day, unless the API said how long to wait.
    private void failed(Claimed notification, TelegramBotApi.DeliveryFailure failure, OffsetDateTime now) {
        int attempts = notification.attempts() + 1;
        Duration wait = failure.retryAfter().orElseGet(() -> {
            Duration doubled = FIRST_WAIT.multipliedBy(1L << Math.min(attempts - 1, 10));
            return doubled.compareTo(LONGEST_WAIT) > 0 ? LONGEST_WAIT : doubled;
        });
        String sql = """
                UPDATE person.notification
                SET attempts = :attempts, last_error = :error, not_before = :notBefore,
                    state = CASE WHEN :attempts >= :giveUp THEN 'failed' ELSE 'pending' END
                WHERE id = :id""";
        jdbc.sql(sql)
                .param("attempts", attempts)
                .param("error", failure.getMessage())
                .param("notBefore", now.plus(wait))
                .param("giveUp", ATTEMPTS)
                .param("id", notification.id())
                .update();
    }

    private record Claimed(long id, long subscription, int attempts, JsonNode payload) {}
}
