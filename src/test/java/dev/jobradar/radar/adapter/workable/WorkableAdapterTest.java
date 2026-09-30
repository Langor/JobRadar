package dev.jobradar.radar.adapter.workable;

import static org.assertj.core.api.Assertions.assertThat;

import dev.jobradar.radar.adapter.Archived;
import dev.jobradar.radar.adapter.Listing;
import dev.jobradar.radar.company.Board;
import dev.jobradar.radar.company.ExtractionKind;
import dev.jobradar.radar.posting.PostingDraft;
import dev.jobradar.radar.posting.SeenPosting;
import java.util.List;
import org.junit.jupiter.api.Test;

class WorkableAdapterTest {

    private static final String ACCOUNT = "https://apply.workable.com/api/v1/widget/accounts/example";
    private static final Board BOARD =
            Archived.board("workable:example", ACCOUNT, ExtractionKind.ATS_FEED, "workable", "example");

    @Test
    void readsTheAccountWithDetailsAndNamesTheAccountAsEmployer() {
        Listing listing = new WorkableAdapter()
                .parse(
                        BOARD,
                        List.of(Archived.get(ACCOUNT + "?details=true", "workable/account.json", "application/json")));

        // The account lists one posting twice, once per city; recording keeps it one posting (ADR-0004).
        assertThat(listing.postings())
                .extracting(SeenPosting::externalId)
                .containsExactly("51BEAC6357", "51BEAC6357", "B7634FD591");
        PostingDraft apm = listing.postings().getFirst().content().orElseThrow();
        assertThat(apm.title()).isEqualTo("APM Specialist");
        assertThat(apm.employer()).isPresent();
        assertThat(apm.published()).isPresent();
        assertThat(apm.country()).isPresent();
    }
}
