package dev.jobradar.radar.notify;

import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Sends every channel what is due for it, each channel in a transaction of its own, so one channel failing leaves the
 * others delivered. Only Telegram is built; a channel of another kind keeps its notifications waiting, and says so.
 */
@Component
public class Deliveries {

    private static final Logger LOG = LoggerFactory.getLogger(Deliveries.class);

    private final JdbcClient jdbc;
    private final ChannelDelivery delivery;
    private final TelegramBotApi telegram;
    private final Clock clock;

    public Deliveries(JdbcClient jdbc, ChannelDelivery delivery, TelegramBotApi telegram, Clock clock) {
        this.jdbc = jdbc;
        this.delivery = delivery;
        this.telegram = telegram;
        this.clock = clock;
    }

    /** What a delivery round did: notifications sent, and ones that failed or could not be tried. */
    public record Result(int sent, int failed) {

        public boolean succeeded() {
            return failed == 0;
        }
    }

    public Result deliver() {
        String due = """
                SELECT DISTINCT c.id, c.kind, c.address
                FROM person.notification n
                JOIN person.subscription s ON s.id = n.subscription_id
                JOIN person.delivery_channel c ON c.id = s.channel_id
                WHERE s.active AND n.state = 'pending' AND n.not_before <= :now
                ORDER BY c.id""";
        List<Due> channels = jdbc.sql(due)
                .param("now", OffsetDateTime.now(clock))
                .query((row, n) -> new Due(row.getLong("id"), row.getString("kind"), row.getString("address")))
                .list();
        int sent = 0;
        int failed = 0;
        for (Due channel : channels) {
            if (!channel.kind().equals("telegram")) {
                LOG.warn(
                        "Channel {} is {}, whose delivery is not built; its notifications wait",
                        channel.id(),
                        channel.kind());
                continue;
            }
            if (!telegram.configured()) {
                LOG.error(
                        "Telegram channel {} has notifications due and no bot token is configured;"
                                + " set JOBRADAR_TELEGRAM_BOT_TOKEN. They wait for the next delivery",
                        channel.id());
                failed++;
                continue;
            }
            ChannelDelivery.Outcome outcome =
                    delivery.deliver(new ChannelDelivery.Channel(channel.id(), channel.address()));
            sent += outcome.sent();
            failed += outcome.failed();
            if (outcome.failed() > 0) {
                LOG.error(
                        "Delivery to channel {} failed; {} notification(s) wait to be tried again",
                        channel.id(),
                        outcome.failed());
            } else {
                LOG.info("Delivered {} notification(s) to channel {}", outcome.sent(), channel.id());
            }
        }
        return new Result(sent, failed);
    }

    private record Due(long id, String kind, String address) {}
}
