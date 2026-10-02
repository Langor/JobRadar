package dev.jobradar.radar.adapter.sitemap;

import dev.jobradar.radar.adapter.ArchivedExchange;
import dev.jobradar.radar.adapter.JobPostingMarkup;
import dev.jobradar.radar.company.ExtractionKind;
import dev.jobradar.radar.posting.PostingDraft;
import dev.jobradar.radar.posting.PostingField;
import java.time.Instant;
import java.util.Optional;
import org.jsoup.nodes.Document;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/**
 * The generic sitemap reader: posting pages that carry schema.org {@code JobPosting}, as JSON-LD or microdata. One
 * reader for ING, Société Générale, the SuccessFactors and Phenom sites and any other that publishes the markup. A
 * Phenom page without the markup is read from its page state, and on any Phenom page the state dates the posting.
 */
@Component
class SchemaOrgSitemapAdapter extends SitemapAdapter {

    @Override
    public boolean reads(ExtractionKind kind, Optional<String> provider) {
        return kind == ExtractionKind.SITEMAP && provider.isEmpty();
    }

    @Override
    protected Optional<PostingDraft> readPage(ArchivedExchange page) {
        Document document = page.body().html();
        Optional<JsonNode> state = PhenomPageState.job(document);
        Optional<PostingDraft> draft = JobPostingMarkup.read(document)
                .map(JobPostingMarkup.Marked::draft)
                .or(() -> state.flatMap(job -> PhenomPageState.draft(job, page.requested())));
        Optional<Instant> firstPosted = state.flatMap(PhenomPageState::firstPosted);
        if (firstPosted.isPresent()) {
            draft = draft.map(posting -> posting.withPublished(
                    new PostingDraft.Publication(firstPosted.get(), PostingDraft.DateSource.PROVIDER_FIELD)));
        }
        // A page's own label states the arrangement more exactly than markup can: one board marks every hybrid
        // posting as telecommuting, and says "Hybrid" beside it.
        Optional<String> arrangement = label(document, "Remote work");
        if (arrangement.isPresent()) {
            draft = draft.map(posting -> posting.withField(PostingField.WORKPLACE, arrangement.get()));
        }
        return draft;
    }
}
