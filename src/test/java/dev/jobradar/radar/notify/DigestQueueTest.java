package dev.jobradar.radar.notify;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.containing;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;

import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import dev.jobradar.harvest.run.RunId;
import dev.jobradar.radar.interpretation.RuleSetKind;
import dev.jobradar.radar.interpretation.RuleSetVersionId;
import dev.jobradar.radar.interpretation.RuleSets;
import dev.jobradar.radar.person.IntentImport;
import dev.jobradar.radar.report.Findings;
import dev.jobradar.testing.DatabaseTest;
import dev.jobradar.testing.MutableClock;
import dev.jobradar.testing.RadarRows;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/**
 * The queue of ADR-0007 against the test Postgres, with the Bot API stood in for by WireMock: a digest queued once per
 * vacancy however often a run is repeated, sent once, and kept for a later attempt when sending fails.
 */
@DatabaseTest
@Transactional
class DigestQueueTest {

    private static final String TOKEN = "123456:queue-test-token";
    private static final Instant NOW = Instant.parse("2026-10-02T09:00:00Z");

    @RegisterExtension
    static final WireMockExtension API = WireMockExtension.newInstance()
            .options(wireMockConfig().dynamicPort().gzipDisabled(true))
            .build();

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private RuleSets ruleSets;

    @Autowired
    private IntentImport people;

    private static final RuleSetVersionId ANY = new RuleSetVersionId(1);

    @TempDir
    Path reports;

    private final JsonMapper json = JsonMapper.builder().build();
    private final MutableClock clock = new MutableClock(NOW);
    private RunId run;
    private long intent;
    private long channel;
    private long subscription;

    @BeforeEach
    void aSubscriptionToATelegramChat() {
        run = new RadarRows(jdbc).run();
        RuleSetVersionId profile = ruleSets.register(
                        RuleSetKind.SCORING_PROFILE,
                        Map.of("name", UUID.randomUUID().toString()))
                .version();
        long person = insert(
                "INSERT INTO person.person (key, display_name, created_at) VALUES (:key, 'Owner', :at) RETURNING id",
                Map.of("key", "owner-" + UUID.randomUUID().toString().substring(0, 8)));
        String anIntent = """
                INSERT INTO person.intent (person_id, name, criteria, profile_version_id, freshness_days,
                                           source_selection, created_at)
                VALUES (:person, 'bucharest', '{}', :profile, 30, 'by_scope', :at) RETURNING id""";
        intent = insert(anIntent, Map.of("person", person, "profile", profile.value()));
        channel = insert(
                "INSERT INTO person.delivery_channel (person_id, kind, address) VALUES (:person, 'telegram', '42')"
                        + " RETURNING id",
                Map.of("person", person));
        String aSubscription = """
                INSERT INTO person.subscription (person_id, intent_id, channel_id, min_score, max_age_days,
                                                 mode, schedule)
                VALUES (:person, :intent, :channel, 20, 7, 'digest', 'after_run') RETURNING id""";
        subscription = insert(aSubscription, Map.of("person", person, "intent", intent, "channel", channel));
    }

    @Test
    void queuesEachVacancyOnceHoweverOftenTheRunIsRepeated() {
        Digests digests = digests(List.of(finding(1, 30), finding(2, 10)));
        RuleSetVersionId any = new RuleSetVersionId(1);

        int first = digests.prepare(summary(), any, any);
        int again = digests.prepare(summary(), any, any);

        assertThat(first).as("the weak one stays in the report").isEqualTo(1);
        assertThat(again).as("a repeated run queues nothing twice (ADR-0016)").isZero();
        assertThat(jdbc.sql("SELECT dedup_key FROM person.notification WHERE subscription_id = :s ORDER BY id")
                        .param("s", subscription)
                        .query(String.class)
                        .list())
                .containsExactly("posting:1", "run:" + run.value());
    }

    @Test
    void queuesAVacancyOnceThroughWhicheverOfItsPostings() {
        RuleSetVersionId any = new RuleSetVersionId(1);
        // Run 7 delivered an aggregator's copy, posting 2; the next run links it to the employer's own, posting 1.
        digests(List.of(finding(2, 30))).prepare(summary(), any, any);
        Findings.Finding linked = finding(1, 30);
        Findings.Finding group = new Findings.Finding(
                linked.posting(),
                linked.section(),
                linked.title(),
                linked.url(),
                linked.employer(),
                linked.where(),
                linked.score(),
                linked.published(),
                linked.firstSeenRun(),
                linked.unknown(),
                linked.reappeared(),
                List.of(1L, 2L),
                List.of("hipo.ro"));

        int queued = digests(List.of(group)).prepare(summary(), any, any);

        assertThat(queued)
                .as("the vacancy was delivered through its copy (ADR-0016 addendum)")
                .isZero();
    }

    @Test
    void sendsTheDigestOnceAndMovesTheWatermark() {
        RuleSetVersionId any = new RuleSetVersionId(1);
        digests(List.of(finding(1, 30))).prepare(summary(), any, any);
        API.stubFor(post(urlEqualTo("/bot" + TOKEN + "/sendMessage")).willReturn(okJson("{\"ok\":true}")));

        ChannelDelivery.Outcome sent = delivery().deliver(new ChannelDelivery.Channel(channel, "42"));
        ChannelDelivery.Outcome again = delivery().deliver(new ChannelDelivery.Channel(channel, "42"));

        assertThat(sent).isEqualTo(new ChannelDelivery.Outcome(2, 0));
        assertThat(again).as("nothing is due twice").isEqualTo(new ChannelDelivery.Outcome(0, 0));
        API.verify(1, postRequestedFor(urlEqualTo("/bot" + TOKEN + "/sendMessage")));
        assertThat(jdbc.sql("SELECT last_delivered_run_id FROM person.subscription WHERE id = :s")
                        .param("s", subscription)
                        .query(Long.class)
                        .single())
                .isEqualTo(run.value());
        assertThat(jdbc.sql("SELECT verified_at IS NOT NULL FROM person.delivery_channel WHERE id = :c")
                        .param("c", channel)
                        .query(Boolean.class)
                        .single())
                .isTrue();
    }

    @Test
    void keepsAFailedDigestForLaterAndNeverWritesTheToken() {
        RuleSetVersionId any = new RuleSetVersionId(1);
        digests(List.of(finding(1, 30))).prepare(summary(), any, any);
        API.stubFor(post(urlEqualTo("/bot" + TOKEN + "/sendMessage"))
                .willReturn(aResponse().withStatus(400).withBody("{\"ok\":false,\"description\":\"chat not found\"}")));

        ChannelDelivery.Outcome failed = delivery().deliver(new ChannelDelivery.Channel(channel, "42"));

        assertThat(failed).isEqualTo(new ChannelDelivery.Outcome(0, 2));
        var row = jdbc.sql("""
                        SELECT state, attempts, last_error, not_before FROM person.notification
                        WHERE subscription_id = :s AND dedup_key = 'posting:1'""")
                .param("s", subscription)
                .query((result, n) -> new Object[] {
                    result.getString("state"),
                    result.getInt("attempts"),
                    result.getString("last_error"),
                    result.getObject("not_before", OffsetDateTime.class)
                })
                .single();
        assertThat(row[0]).isEqualTo("pending");
        assertThat(row[1]).isEqualTo(1);
        assertThat((String) row[2]).contains("chat not found").doesNotContain(TOKEN);
        assertThat((OffsetDateTime) row[3])
                .as("a failed message waits instead of being retried at once (ADR-0007)")
                .isEqualTo(OffsetDateTime.ofInstant(NOW.plus(Duration.ofMinutes(15)), ZoneOffset.UTC));
        assertThat(jdbc.sql("SELECT last_delivered_run_id FROM person.subscription WHERE id = :s")
                        .param("s", subscription)
                        .query(Long.class)
                        .optional())
                .isEmpty();
    }

    @Test
    void leavesTheOnesThatNeedALookToTheReport() {
        Findings.Finding match = finding(1, 30);
        Findings.Finding look = new Findings.Finding(
                2,
                Findings.Section.LOOK,
                match.title(),
                match.url(),
                match.employer(),
                match.where(),
                30,
                match.published(),
                match.firstSeenRun(),
                List.of("level unknown"),
                Optional.empty(),
                List.of(2L),
                List.of());

        int queued = digests(List.of(match, look)).prepare(summary(), ANY, ANY);

        assertThat(queued).as("the digest is the matches (ADR-0016 addendum)").isEqualTo(1);
    }

    @Test
    void sendsTheReportAfterADigestWithVacancies() throws IOException {
        Path markdown = Files.writeString(reports.resolve("2026-10-05-1400-run-8.md"), "# JobRadar report");
        Path html = Files.writeString(reports.resolve("2026-10-05-1400-run-8.html"), "<!doctype html>");
        digests(List.of(finding(1, 30)))
                .prepare(new RunSummary(run, NOW, 53, List.of(), List.of(markdown, html)), ANY, ANY);
        API.stubFor(post(urlEqualTo("/bot" + TOKEN + "/sendMessage")).willReturn(okJson("{\"ok\":true}")));
        API.stubFor(post(urlEqualTo("/bot" + TOKEN + "/sendDocument")).willReturn(okJson("{\"ok\":true}")));

        ChannelDelivery.Outcome sent = delivery().deliver(new ChannelDelivery.Channel(channel, "42"));

        assertThat(sent).isEqualTo(new ChannelDelivery.Outcome(2, 0));
        // WireMock lists what it served newest first: the message went before both files.
        assertThat(API.getAllServeEvents().reversed().stream()
                        .map(event -> event.getRequest().getUrl().replace("/bot" + TOKEN + "/", ""))
                        .toList())
                .containsExactly("sendMessage", "sendDocument", "sendDocument");
        API.verify(postRequestedFor(urlEqualTo("/bot" + TOKEN + "/sendDocument"))
                .withRequestBody(containing("filename=\"2026-10-05-1400-run-8.md\"")));
        API.verify(postRequestedFor(urlEqualTo("/bot" + TOKEN + "/sendDocument"))
                .withRequestBody(containing("filename=\"2026-10-05-1400-run-8.html\"")));
    }

    @Test
    void sendsNoReportAfterAnEmptyDigest() throws IOException {
        Path markdown = Files.writeString(reports.resolve("2026-10-05-1400-run-8.md"), "# JobRadar report");
        digests(List.of()).prepare(new RunSummary(run, NOW, 53, List.of(), List.of(markdown)), ANY, ANY);
        API.stubFor(post(urlEqualTo("/bot" + TOKEN + "/sendMessage")).willReturn(okJson("{\"ok\":true}")));

        delivery().deliver(new ChannelDelivery.Channel(channel, "42"));

        API.verify(1, postRequestedFor(urlEqualTo("/bot" + TOKEN + "/sendMessage")));
        API.verify(0, postRequestedFor(urlEqualTo("/bot" + TOKEN + "/sendDocument")));
    }

    private Digests digests(List<Findings.Finding> found) {
        Findings stub = new Findings(null, null, clock) {
            @Override
            public Map<Long, List<Findings.Finding>> shown(
                    RuleSetVersionId dictionary, RuleSetVersionId attributes, Optional<RunId> changesAfter) {
                return Map.of(intent, found);
            }
        };
        return new Digests(jdbc, stub, clock, json);
    }

    private ChannelDelivery delivery() {
        return new ChannelDelivery(jdbc, new TelegramBotApi(json, API.baseUrl(), TOKEN), people, clock, json);
    }

    private RunSummary summary() {
        return new RunSummary(run, NOW, 53, List.of(), List.of());
    }

    private Findings.Finding finding(long posting, int score) {
        return new Findings.Finding(
                posting,
                Findings.Section.MATCH,
                "Senior Java Developer " + posting,
                Optional.of("https://boards.example.org/" + posting),
                Optional.of("Example"),
                "Bucharest, hybrid",
                score,
                Optional.of(NOW.minus(Duration.ofDays(2))),
                run,
                List.of(),
                Optional.empty(),
                List.of(posting),
                List.of());
    }

    private long insert(String sql, Map<String, Object> params) {
        return jdbc.sql(sql)
                .params(params)
                .param("at", OffsetDateTime.ofInstant(NOW, ZoneOffset.UTC))
                .query(Long.class)
                .single();
    }
}
