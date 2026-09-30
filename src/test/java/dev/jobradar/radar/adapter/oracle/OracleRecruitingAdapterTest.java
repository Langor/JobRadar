package dev.jobradar.radar.adapter.oracle;

import static org.assertj.core.api.Assertions.assertThat;

import dev.jobradar.radar.adapter.Archived;
import dev.jobradar.radar.adapter.Listing;
import dev.jobradar.radar.company.Board;
import dev.jobradar.radar.company.ExtractionKind;
import dev.jobradar.radar.posting.PostingDraft;
import java.util.List;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

class OracleRecruitingAdapterTest {

    private static final Board BOARD = Archived.board(
            "oracle-recruiting:cx_1",
            "https://tenant.fa.example.oraclecloud.com/hcmRestApi/resources/latest/recruitingCEJobRequisitions",
            ExtractionKind.ATS_FEED,
            "oracle-recruiting",
            "CX_1");

    private final OracleRecruitingAdapter adapter = new OracleRecruitingAdapter();

    @Test
    void readsRequisitionsAndTheirDetail() {
        ObjectNode requisition = JsonMapper.builder().build().createObjectNode().put("Id", "32979");
        String detail = adapter.detail(BOARD, requisition).orElseThrow().toString();

        Listing listing = adapter.parse(
                BOARD,
                List.of(
                        Archived.get(
                                adapter.page(BOARD, 0).toString(), "oracle-recruiting/search.json", "application/json"),
                        Archived.get(detail, "oracle-recruiting/detail.json", "application/json")));

        assertThat(listing.postings()).hasSize(2);
        PostingDraft first = listing.postings().getFirst().content().orElseThrow();
        assertThat(first.title()).isEqualTo("Optical Network Training&Certification Professional");
        assertThat(first.description()).isPresent();
        // A search by location name also finds requisitions whose primary location is elsewhere.
        assertThat(first.country()).contains("PT");
        assertThat(listing.postings().get(1).provisional()).isTrue();
    }
}
