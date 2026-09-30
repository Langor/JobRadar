package dev.jobradar.radar.adapter.sitemap;

import dev.jobradar.radar.adapter.ArchivedExchange;
import dev.jobradar.radar.adapter.JobPostingMarkup;
import dev.jobradar.radar.company.ExtractionKind;
import dev.jobradar.radar.posting.PostingDraft;
import java.util.Optional;
import org.springframework.stereotype.Component;

/**
 * The generic sitemap reader: posting pages that carry schema.org {@code JobPosting}, as JSON-LD or microdata. One
 * reader for ING, Société Générale, the SuccessFactors and Phenom sites and any other that publishes the markup.
 */
@Component
class SchemaOrgSitemapAdapter extends SitemapAdapter {

    @Override
    public boolean reads(ExtractionKind kind, Optional<String> provider) {
        return kind == ExtractionKind.SITEMAP && provider.isEmpty();
    }

    @Override
    protected Optional<PostingDraft> readPage(ArchivedExchange page) {
        return JobPostingMarkup.read(page.body().html()).map(JobPostingMarkup.Marked::draft);
    }
}
