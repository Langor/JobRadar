package dev.jobradar.radar.adapter.sitemap;

import dev.jobradar.radar.adapter.Body;
import dev.jobradar.radar.adapter.Dates;
import dev.jobradar.radar.adapter.Links;
import dev.jobradar.radar.adapter.UnreadableListing;
import java.net.URI;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import javax.xml.stream.XMLInputFactory;
import javax.xml.stream.XMLStreamConstants;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamReader;

/**
 * One sitemap document: an index of further sitemaps, or a set of addresses with their {@code lastmod}. Elements are
 * matched by local name, whatever their namespace, because the SuccessFactors family still uses the pre-2006
 * {@code http://www.google.com/schemas/sitemap/0.9}, which a reader of {@code sitemaps.org} alone takes for an empty
 * document (ADR-0021 addendum).
 */
record Sitemap(boolean index, List<Entry> entries) {

    Sitemap {
        entries = List.copyOf(entries);
    }

    /** An address the sitemap lists, and when it says the page last changed. */
    record Entry(URI location, Optional<Instant> lastmod) {}

    static Sitemap read(Body body) {
        XMLInputFactory factory = XMLInputFactory.newFactory();
        // A sitemap comes from a third party: no DTDs, no external entities.
        factory.setProperty(XMLInputFactory.SUPPORT_DTD, false);
        factory.setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, false);
        factory.setProperty(XMLInputFactory.IS_NAMESPACE_AWARE, true);
        try {
            XMLStreamReader xml = factory.createXMLStreamReader(body.stream());
            try {
                return read(xml, body);
            } finally {
                xml.close();
            }
        } catch (XMLStreamException e) {
            throw new UnreadableListing("Not a sitemap at " + body.address() + ": " + body.describe(), e);
        }
    }

    private static Sitemap read(XMLStreamReader xml, Body body) throws XMLStreamException {
        Boolean index = null;
        List<Entry> entries = new ArrayList<>();
        String location = null;
        String lastmod = null;
        StringBuilder text = new StringBuilder();
        while (xml.hasNext()) {
            int event = xml.next();
            if (event == XMLStreamConstants.START_ELEMENT) {
                String name = xml.getLocalName();
                if (index == null) {
                    if (!name.equals("urlset") && !name.equals("sitemapindex")) {
                        throw new UnreadableListing(
                                "Not a sitemap at " + body.address() + ": the root is <" + name + ">");
                    }
                    index = name.equals("sitemapindex");
                } else if (name.equals("url") || name.equals("sitemap")) {
                    location = null;
                    lastmod = null;
                }
                text.setLength(0);
            } else if (event == XMLStreamConstants.CHARACTERS || event == XMLStreamConstants.CDATA) {
                text.append(xml.getText());
            } else if (event == XMLStreamConstants.END_ELEMENT) {
                String name = xml.getLocalName();
                if (name.equals("loc")) {
                    location = text.toString().strip();
                } else if (name.equals("lastmod")) {
                    lastmod = text.toString().strip();
                } else if ((name.equals("url") || name.equals("sitemap")) && location != null) {
                    Optional<URI> address = Links.absolute(location);
                    if (address.isPresent()) {
                        entries.add(new Entry(address.get(), Dates.parse(lastmod)));
                    }
                }
                text.setLength(0);
            }
        }
        if (index == null) {
            throw new UnreadableListing("An empty document where a sitemap was expected: " + body.address());
        }
        return new Sitemap(index, entries);
    }
}
