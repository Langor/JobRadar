package dev.jobradar.radar.adapter;

import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.nodes.Node;
import org.jsoup.nodes.TextNode;
import org.jsoup.parser.Parser;

/**
 * HTML turned into the plain text a posting's description is stored as. Block elements become line breaks, so a
 * list of requirements stays a list and a skill at the end of one item never runs into the next word — which
 * matters, because skills are matched on word boundaries (invariant 12).
 */
public final class Html {

    private Html() {}

    /** Text of an HTML fragment; a fragment that is HTML-escaped once more, as some feeds send it, is unescaped. */
    public static String text(String html) {
        String markup = html.contains("&lt;") && !html.contains("<") ? Parser.unescapeEntities(html, false) : html;
        return text(Jsoup.parseBodyFragment(markup).body());
    }

    public static String text(Document document) {
        return text(document.body());
    }

    public static String text(Element element) {
        StringBuilder out = new StringBuilder();
        append(element, out);
        return out.toString()
                .replace(' ', ' ')
                .replaceAll("[ \\t\\x0B\\f\\r]+", " ")
                .replaceAll(" *\\n *", "\n")
                .replaceAll("\\n{3,}", "\n\n")
                .strip();
    }

    private static void append(Node node, StringBuilder out) {
        if (node instanceof TextNode text) {
            out.append(text.getWholeText());
            return;
        }
        if (node instanceof Element element) {
            String tag = element.normalName();
            if (tag.equals("script") || tag.equals("style") || tag.equals("noscript") || tag.equals("template")) {
                return;
            }
            boolean block = element.isBlock() || tag.equals("br") || tag.equals("li");
            if (block) {
                out.append('\n');
            }
            if (tag.equals("li")) {
                out.append("- ");
            }
            for (Node child : element.childNodes()) {
                append(child, out);
            }
            if (block) {
                out.append('\n');
            }
        }
    }
}
