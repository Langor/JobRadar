package dev.jobradar.harvest.fetch;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import java.util.Optional;
import org.junit.jupiter.api.Test;

class ConditionalValidatorsTest {

    @Test
    void aValidatorFromAHostileResponseCannotSmuggleAHeader() {
        assertThatIllegalArgumentException()
                .isThrownBy(() -> new ConditionalValidators(Optional.of("\"v1\"\r\nX-Injected: 1"), Optional.empty()));
    }

    @Test
    void aBlankValidatorIsRejected() {
        assertThatIllegalArgumentException()
                .isThrownBy(() -> new ConditionalValidators(Optional.empty(), Optional.of(" ")));
    }

    @Test
    void noneCarriesNoValidators() {
        assertThat(ConditionalValidators.none().etag()).isEmpty();
        assertThat(ConditionalValidators.none().lastModified()).isEmpty();
    }
}
