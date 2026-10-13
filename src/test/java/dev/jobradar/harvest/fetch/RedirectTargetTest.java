package dev.jobradar.harvest.fetch;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import org.junit.jupiter.api.Test;

/** A redirect's Location as the address to ask next, written as loosely as sites write it. */
class RedirectTargetTest {

    private static final URI FROM =
            URI.create("https://jobs.example.com/job/C%2B%2B-Developer/1372794457/?locale=en_US");

    @Test
    void aPathIsResolvedAgainstTheAddressThatAnswered() {
        assertThat(RedirectTarget.of(FROM, "/job/Developer/305463-en_US/?locale=en_US"))
                .contains(URI.create("https://jobs.example.com/job/Developer/305463-en_US/?locale=en_US"));
    }

    @Test
    void anAbsoluteAddressIsTakenAsItIs() {
        assertThat(RedirectTarget.of(FROM, "https://careers.example.org/jobs/7"))
                .contains(URI.create("https://careers.example.org/jobs/7"));
    }

    @Test
    void whatMayNotStandInAnAddressIsEncoded() {
        assertThat(RedirectTarget.of(FROM, " /job/C  -Developer/305463-en_US/?q={a|b} "))
                .contains(URI.create("https://jobs.example.com/job/C%20%20-Developer/305463-en_US/?q=%7Ba%7Cb%7D"));
    }

    @Test
    void anEncodedAddressIsNotEncodedAgain() {
        assertThat(RedirectTarget.of(FROM, "/job/Ing%C3%A9nieur-%28FH%29/305154-fr_FR/"))
                .contains(URI.create("https://jobs.example.com/job/Ing%C3%A9nieur-%28FH%29/305154-fr_FR/"));
    }

    @Test
    void rawUtf8ThatNoAddressMayHoldIsEncodedWhole() {
        // "Équipe" and "é" sent as raw UTF-8 and read as Latin-1: the second byte of "É" arrives as a control
        // character. Encoding that byte alone leaves half a letter, which the host answered 400 to in run 15.
        assertThat(RedirectTarget.of(FROM, "/job/Responsable-Ã\u0089quipe-IngÃ©nierie/304880-fr_FR/"))
                .contains(URI.create(
                        "https://jobs.example.com/job/Responsable-%C3%89quipe-Ing%C3%A9nierie/304880-fr_FR/"));
    }

    @Test
    void rawUtf8AnAddressMayHoldStaysAsTheArchiveRecordedIt() {
        // "Ingénieur" the same way: both bytes are characters a URI accepts, and such redirects were followed before.
        assertThat(RedirectTarget.of(FROM, "/job/IngÃ©nieur/305154-fr_FR/"))
                .contains(URI.create("https://jobs.example.com/job/IngÃ©nieur/305154-fr_FR/"));
    }

    @Test
    void whatNoAddressCanBeMadeOfIsNone() {
        assertThat(RedirectTarget.of(FROM, "http://[nowhere")).isEmpty();
    }
}
