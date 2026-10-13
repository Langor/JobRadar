package dev.jobradar.radar.scan;

import static org.assertj.core.api.Assertions.assertThat;

import dev.jobradar.radar.adapter.Withheld;
import dev.jobradar.radar.posting.PostingId;
import dev.jobradar.radar.posting.Postings;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** Telling which posting a listing withholds: by one exact fit among the board's postings, or not at all. */
class SourceInterpretationTest {

    private static final List<Postings.Known> KNOWN = List.of(
            known(1, "/job/Bucharest/Java-Developer_R29780"),
            known(2, "/job/Bucharest/Kotlin-Developer_R29781"),
            known(3, "/job/Cluj-Napoca/Kotlin-Developer_R29781"));

    @Test
    void aListingThatWithholdsNothingNamesNothing() {
        assertThat(SourceInterpretation.named(List.of(), KNOWN)).contains(Set.of());
    }

    @Test
    void namesThePostingWhoseIdentifierEndsAsTheRecordSays() {
        List<Withheld> withheld = List.of(new Withheld(List.of("_R29780", "_Bucharest")));

        assertThat(SourceInterpretation.named(withheld, KNOWN)).contains(Set.of(new PostingId(1)));
    }

    @Test
    void aRecordThatFitsNoPostingOfTheBoardSettlesNothing() {
        // A posting hidden before it was ever seen, or a tenant whose bullet fields hold no requisition.
        List<Withheld> withheld = List.of(new Withheld(List.of("_R29780")), new Withheld(List.of("_R40000")));

        assertThat(SourceInterpretation.named(withheld, KNOWN)).isEmpty();
    }

    @Test
    void aRecordThatFitsTwoPostingsSettlesNothing() {
        assertThat(SourceInterpretation.named(List.of(new Withheld(List.of("_R29781"))), KNOWN))
                .isEmpty();
    }

    @Test
    void aRecordThatSaysNothingSettlesNothing() {
        assertThat(SourceInterpretation.named(List.of(new Withheld(List.of())), KNOWN))
                .isEmpty();
    }

    @Test
    void anEndingIsNotLookedForInsideAnIdentifier() {
        assertThat(SourceInterpretation.named(List.of(new Withheld(List.of("_R2978"))), KNOWN))
                .isEmpty();
    }

    private static Postings.Known known(long id, String externalId) {
        return new Postings.Known(new PostingId(id), externalId, Optional.empty(), true, Optional.empty());
    }
}
