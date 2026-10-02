package dev.jobradar.radar.adapter;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

class MojibakeTest {

    @Test
    void repairsUtf8ThatWasReadAsLatin1() {
        String written = "Suntem o companie de telecomunicații de top în Europa și Africa";
        String arrived = new String(written.getBytes(StandardCharsets.UTF_8), StandardCharsets.ISO_8859_1);

        assertThat(arrived).isNotEqualTo(written);
        assertThat(Mojibake.repaired(arrived)).isEqualTo(written);
    }

    @Test
    void leavesSoundTextAsItIs() {
        assertThat(Mojibake.repaired("telecomunicații în Europa")).isEqualTo("telecomunicații în Europa");
        assertThat(Mojibake.repaired("Café in Österreich"))
                .as("Latin-1, but not UTF-8 bytes")
                .isEqualTo("Café in Österreich");
        assertThat(Mojibake.repaired("Java Developer")).isEqualTo("Java Developer");
    }

    @Test
    void leavesTextThatIsOnlyPartlyDoubleEncoded() {
        String mixed = "telecomunicaÈ" + "\u009b" + "ii și Africa";

        assertThat(Mojibake.repaired(mixed))
                .as("a character outside Latin-1 means the text is not all bytes")
                .isEqualTo(mixed);
    }
}
