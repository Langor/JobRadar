package dev.jobradar.radar.adapter;

import static org.assertj.core.api.Assertions.assertThat;

import dev.jobradar.harvest.archive.SnapshotId;
import dev.jobradar.harvest.fetch.HttpMethod;
import dev.jobradar.harvest.fetch.RecordedPage;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/** Which recorded pages make one request: the hops of a redirect that was followed, nothing after one that was not. */
class AttemptArchiveTest {

    private static final String HOST = "https://jobs.example.com";

    @Test
    void aFollowedRedirectIsOneRequestAnsweredByItsLastHop() {
        List<ArchivedExchange> exchanges = exchanges(
                redirect(0, "/job/Sydney-Project-Manager/1368809257/", "/job/Sydney-Project-Manager/305013-en_US/"),
                answered(1, "/job/Sydney-Project-Manager/305013-en_US/", 7));

        assertThat(exchanges).hasSize(1);
        assertThat(exchanges.getFirst().requested()).isEqualTo(address("/job/Sydney-Project-Manager/1368809257/"));
        assertThat(exchanges.getFirst().answeredBy()).isEqualTo(address("/job/Sydney-Project-Manager/305013-en_US/"));
        assertThat(exchanges.getFirst().snapshot()).contains(new SnapshotId(7));
    }

    @Test
    void aRedirectThatWasNotFollowedDoesNotTakeTheNextRequestsAnswer() {
        // The shape that described one posting by another's page: a redirect nowhere usable, then the next posting.
        List<ArchivedExchange> exchanges = exchanges(
                redirect(0, "/job/Pune-C%2B%2B-Developer/1372794457/", "http://[not an address"),
                redirect(1, "/job/Sydney-Project-Manager/1368809257/", "/job/Sydney-Project-Manager/305013-en_US/"),
                answered(2, "/job/Sydney-Project-Manager/305013-en_US/", 7));

        assertThat(exchanges).hasSize(2);
        ArchivedExchange cut = exchanges.get(0);
        assertThat(cut.requested()).isEqualTo(address("/job/Pune-C%2B%2B-Developer/1372794457/"));
        assertThat(cut.status()).isEqualTo(302);
        assertThat(cut.hasBody()).isFalse();
        ArchivedExchange next = exchanges.get(1);
        assertThat(next.requested()).isEqualTo(address("/job/Sydney-Project-Manager/1368809257/"));
        assertThat(next.snapshot()).contains(new SnapshotId(7));
    }

    @Test
    void aRedirectWhoseTargetWasNotAskedEndsItsRequest() {
        // A target robots.txt disallows, or one hop too many: the redirect is recorded and its target is not.
        List<ArchivedExchange> exchanges = exchanges(
                redirect(0, "/jobs/1", "/private/1"), answered(1, "/jobs/2", 3), redirect(2, "/jobs/3", "/private/3"));

        assertThat(exchanges)
                .extracting(ArchivedExchange::requested)
                .containsExactly(address("/jobs/1"), address("/jobs/2"), address("/jobs/3"));
        assertThat(exchanges).extracting(ArchivedExchange::hasBody).containsExactly(false, true, false);
    }

    @Test
    void aTargetWrittenWithSpacesIsTheAddressTheFetcherAsked() {
        List<ArchivedExchange> exchanges = exchanges(
                redirect(0, "/job/Pune-C%2B%2B-Developer/1372794457/", "/job/Pune-C  -Developer/305463-en_US/"),
                answered(1, "/job/Pune-C%20%20-Developer/305463-en_US/", 9));

        assertThat(exchanges).hasSize(1);
        assertThat(exchanges.getFirst().requested()).isEqualTo(address("/job/Pune-C%2B%2B-Developer/1372794457/"));
        assertThat(exchanges.getFirst().snapshot()).contains(new SnapshotId(9));
    }

    @Test
    void aChainOfRedirectsIsOneRequest() {
        List<ArchivedExchange> exchanges = exchanges(
                redirect(0, "/a", "/b"), redirect(1, "/b", HOST + "/c"), answered(2, "/c", 4), answered(3, "/d", 5));

        assertThat(exchanges).extracting(ArchivedExchange::requested).containsExactly(address("/a"), address("/d"));
        assertThat(exchanges).extracting(ArchivedExchange::answeredBy).containsExactly(address("/c"), address("/d"));
    }

    @Test
    void aPostAfterARedirectIsAnotherRequest() {
        RecordedPage search = new RecordedPage(
                1,
                address("/results"),
                HttpMethod.POST,
                "{}".getBytes(StandardCharsets.UTF_8),
                200,
                Map.of(),
                Archived.RECEIVED,
                Optional.of(new SnapshotId(2)));

        List<ArchivedExchange> exchanges = exchanges(redirect(0, "/search", "/results"), search);

        assertThat(exchanges).extracting(ArchivedExchange::method).containsExactly(HttpMethod.GET, HttpMethod.POST);
    }

    private static List<ArchivedExchange> exchanges(RecordedPage... pages) {
        return AttemptArchive.exchanges(List.of(pages), page -> {
            throw new IllegalStateException("No body is read here");
        });
    }

    private static RecordedPage redirect(int pageNo, String path, String location) {
        return new RecordedPage(
                pageNo,
                address(path),
                HttpMethod.GET,
                new byte[0],
                302,
                Map.of("location", List.of(location)),
                Archived.RECEIVED,
                Optional.empty());
    }

    private static RecordedPage answered(int pageNo, String path, long snapshot) {
        return new RecordedPage(
                pageNo,
                address(path),
                HttpMethod.GET,
                new byte[0],
                200,
                Map.of("content-type", List.of("text/html")),
                Archived.RECEIVED,
                Optional.of(new SnapshotId(snapshot)));
    }

    private static URI address(String path) {
        return URI.create(HOST + path);
    }
}
