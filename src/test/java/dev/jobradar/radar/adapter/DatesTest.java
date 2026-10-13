package dev.jobradar.radar.adapter;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import org.junit.jupiter.api.Test;

/** Dates whose day and month only the source's language can tell apart. */
class DatesTest {

    @Test
    void readsADayFirstDateAsGermanAndFrenchPagesWriteIt() {
        assertThat(Dates.parseDayFirst("02.09.26")).contains(Instant.parse("2026-09-02T00:00:00Z"));
        assertThat(Dates.parseDayFirst(" 17/09/2026 ")).contains(Instant.parse("2026-09-17T00:00:00Z"));
    }

    @Test
    void readsTheSameDigitsTheOtherWayRoundWhenTheSourceWritesTheMonthFirst() {
        assertThat(Dates.parseMonthFirst("9/4/26")).contains(Instant.parse("2026-09-04T00:00:00Z"));
        assertThat(Dates.parseDayFirst("9/4/26")).contains(Instant.parse("2026-04-09T00:00:00Z"));
    }

    @Test
    void aDayFirstDateThatIsNoDateIsNone() {
        assertThat(Dates.parseDayFirst("31.02.26")).isEmpty();
        assertThat(Dates.parseDayFirst("bald")).isEmpty();
        assertThat(Dates.parseDayFirst(null)).isEmpty();
    }

    @Test
    void aYearFirstDateIsReadAsItIsWhicheverOrderWasExpected() {
        assertThat(Dates.parseDayFirst("2026-09-02")).contains(Instant.parse("2026-09-02T00:00:00Z"));
    }
}
