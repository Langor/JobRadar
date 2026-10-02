package dev.jobradar.radar.adapter;

import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.regex.Pattern;

/**
 * Text that was UTF-8, read once as Latin-1 and written out again, as one board does to the markup of every posting
 * with a diacritic: "telecomunicații" arrives as "telecomunicaÈii", and no word in it matches. The bytes are all
 * still there, so the text is repaired rather than read as it stands.
 */
public final class Mojibake {

    // A lead byte of a two- to four-byte UTF-8 sequence, read as Latin-1, followed by a continuation byte.
    private static final Pattern DOUBLE_ENCODED = Pattern.compile("[\\u00c2-\\u00f4][\\u0080-\\u00bf]");

    private Mojibake() {}

    /**
     * The text as it was written, when the whole of it reads as UTF-8 bytes taken for Latin-1; otherwise unchanged.
     * Text with a character outside Latin-1, or Latin-1 text that is not such bytes, such as "Café", stays as it is.
     */
    public static String repaired(String text) {
        if (!DOUBLE_ENCODED.matcher(text).find()) {
            return text;
        }
        byte[] bytes = new byte[text.length()];
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c > 0xff) {
                return text;
            }
            bytes[i] = (byte) c;
        }
        try {
            return StandardCharsets.UTF_8
                    .newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(bytes))
                    .toString();
        } catch (CharacterCodingException e) {
            return text;
        }
    }
}
