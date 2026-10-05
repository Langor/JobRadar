package dev.jobradar.radar.report;

import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;
import org.commonmark.Extension;
import org.commonmark.ext.gfm.tables.TablesExtension;
import org.commonmark.node.HtmlBlock;
import org.commonmark.node.HtmlInline;
import org.commonmark.node.Node;
import org.commonmark.parser.Parser;
import org.commonmark.renderer.NodeRenderer;
import org.commonmark.renderer.html.HtmlNodeRendererContext;
import org.commonmark.renderer.html.HtmlRenderer;
import org.commonmark.renderer.html.HtmlWriter;

/**
 * The report as a page a phone's browser opens: the Markdown rendered to HTML, tables included, with the little styling
 * a narrow screen needs. It is the Markdown rendered, never a second report, so the two cannot say different things.
 *
 * <p>Titles and employer names come from boards and are written into the Markdown as the boards give them. So the only
 * markup the page keeps is the report's own — folded sections and anchors; anything else is shown as text, and a link
 * that is not to a web page is dropped.
 */
final class HtmlReport {

    private static final List<Extension> EXTENSIONS = List.of(TablesExtension.create());
    private static final Parser PARSER = Parser.builder().extensions(EXTENSIONS).build();
    private static final HtmlRenderer RENDERER = HtmlRenderer.builder()
            .extensions(EXTENSIONS)
            .nodeRendererFactory(OwnMarkupOnly::new)
            .sanitizeUrls(true)
            .build();
    // The tags MarkdownReport writes itself.
    private static final Pattern OWN_MARKUP = Pattern.compile("</?details>|</?summary>|<a id=\"[a-z0-9-]+\">|</a>");
    private static final String STYLE = """
            body{font:15px/1.5 system-ui,-apple-system,"Segoe UI",sans-serif;max-width:60rem;margin:0 auto;\
            padding:0 1rem 3rem;color:#1b1b1b;background:#fff}
            table{border-collapse:collapse;display:block;overflow-x:auto;margin:.5rem 0}
            th,td{border:1px solid #ddd;padding:.25rem .5rem;vertical-align:top}
            details{margin:.75rem 0}summary{cursor:pointer}
            a{color:#0b57d0}h4{margin-top:2rem}
            @media (prefers-color-scheme:dark){body{background:#121212;color:#e6e6e6}th,td{border-color:#333}\
            a{color:#8ab4f8}}""";

    private HtmlReport() {}

    static String render(String markdown, String title) {
        return "<!doctype html>\n<html lang=\"en\">\n<head>\n<meta charset=\"utf-8\">\n"
                + "<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">\n"
                + "<title>" + escape(title) + "</title>\n<style>\n" + STYLE + "\n</style>\n</head>\n<body>\n"
                + RENDERER.render(PARSER.parse(markdown))
                + "</body>\n</html>\n";
    }

    private static String escape(String text) {
        return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    // Raw markup passes only when it is nothing but the report's own tags around plain text; otherwise it is text.
    private static boolean ownMarkupOnly(String literal) {
        return OWN_MARKUP.matcher(literal).replaceAll("").indexOf('<') < 0;
    }

    private static final class OwnMarkupOnly implements NodeRenderer {

        private final HtmlWriter html;

        OwnMarkupOnly(HtmlNodeRendererContext context) {
            this.html = context.getWriter();
        }

        @Override
        public Set<Class<? extends Node>> getNodeTypes() {
            return Set.of(HtmlBlock.class, HtmlInline.class);
        }

        @Override
        public void render(Node node) {
            boolean block = node instanceof HtmlBlock;
            String literal =
                    switch (node) {
                        case HtmlBlock html -> html.getLiteral();
                        case HtmlInline html -> html.getLiteral();
                        default -> throw new IllegalArgumentException("Not raw markup: " + node);
                    };
            if (block) {
                html.line();
            }
            if (ownMarkupOnly(literal)) {
                html.raw(literal);
            } else {
                html.text(literal);
            }
            if (block) {
                html.line();
            }
        }
    }
}
