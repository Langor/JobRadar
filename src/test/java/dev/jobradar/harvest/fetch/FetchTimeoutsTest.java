package dev.jobradar.harvest.fetch;

import static java.time.Duration.ofSeconds;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatNoException;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class FetchTimeoutsTest {

    @Test
    void connectMustFitInsideTotal() {
        assertThatIllegalArgumentException()
                .isThrownBy(() -> new FetchTimeouts(ofSeconds(31), ofSeconds(15), ofSeconds(30)));
    }

    @Test
    void responseMustFitInsideTotal() {
        assertThatIllegalArgumentException()
                .isThrownBy(() -> new FetchTimeouts(ofSeconds(5), ofSeconds(31), ofSeconds(30)));
    }

    @ParameterizedTest
    @ValueSource(longs = {0, -1})
    void everyTimeoutIsPositive(long seconds) {
        assertThatIllegalArgumentException()
                .isThrownBy(() -> new FetchTimeouts(ofSeconds(seconds), ofSeconds(15), ofSeconds(30)));
    }

    @Test
    void aTimeoutMayTakeTheWholeTotal() {
        assertThatNoException().isThrownBy(() -> new FetchTimeouts(ofSeconds(30), ofSeconds(30), ofSeconds(30)));
    }
}
