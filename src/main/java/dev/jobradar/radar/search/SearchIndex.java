package dev.jobradar.radar.search;

import co.elastic.clients.elasticsearch.ElasticsearchClient;
import co.elastic.clients.elasticsearch._types.ElasticsearchException;
import co.elastic.clients.elasticsearch.core.BulkRequest;
import co.elastic.clients.elasticsearch.core.BulkResponse;
import co.elastic.clients.elasticsearch.core.bulk.BulkResponseItem;
import dev.jobradar.radar.interpretation.RuleSetVersionId;
import dev.jobradar.radar.market.MarketGate;
import dev.jobradar.radar.report.Catalogue;
import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * The search index as a projection of Postgres: written whole from the vacancies as they are now, never fed by a
 * queue (ADR-0007). A pass writes every vacancy again and then removes what it did not write, so the index cannot
 * drift from the truth it is read from; a run touches most vacancies anyway, each one it saw being observed again
 * (ADR-0007 addendum of 2026-11-11).
 *
 * <p>Readers ask the alias. The index behind it is named by the version of its mapping, so changing the mapping is
 * changing {@link #MAPPING_VERSION}: the next pass fills a new index, points the alias at it and drops the old one.
 */
@Component
public class SearchIndex {

    /** What every reader asks; it points at the index of the mapping in force. */
    public static final String ALIAS = "jobradar-vacancies";

    static final int MAPPING_VERSION = 1;
    private static final String MAPPING = "/search/vacancies-index.json";
    // Descriptions are a few kilobytes each; a batch of this size is a request of a megabyte or two.
    private static final int BATCH = 300;

    private final ElasticsearchClient client;
    private final Catalogue catalogue;

    public SearchIndex(ElasticsearchClient client, Catalogue catalogue) {
        this.client = client;
        this.catalogue = catalogue;
    }

    /**
     * Writes every vacancy under the rule versions given and removes the documents of vacancies that are no more.
     *
     * @return how many vacancies the index holds after the pass
     * @throws SearchUnavailable when the engine does not answer or refuses a document; the index is then as the last
     *     whole pass left it, or partly rewritten under the same names, and the next pass repairs it
     */
    public int fill(
            RuleSetVersionId dictionary, RuleSetVersionId attributes, MarketGate gate, RuleSetVersionId gateVersion) {
        VacancyDocument.Versions versions = new VacancyDocument.Versions(dictionary, gate, gateVersion);
        List<Catalogue.Entry> vacancies = catalogue.entries(dictionary, attributes);
        // A name of its own for this pass, not a time: two passes within one tick of a clock must still differ.
        String generation = UUID.randomUUID().toString();
        String index = ALIAS + "-v" + MAPPING_VERSION;
        try {
            if (!client.indices().exists(request -> request.index(index)).value()) {
                create(index);
            }
            for (int from = 0; from < vacancies.size(); from += BATCH) {
                write(index, vacancies.subList(from, Math.min(from + BATCH, vacancies.size())), versions, generation);
            }
            client.indices().refresh(request -> request.index(index));
            client.deleteByQuery(request -> request.index(index)
                    .query(query -> query.bool(bool -> bool.mustNot(
                            not -> not.term(term -> term.field("generation").value(generation))))));
            client.indices().refresh(request -> request.index(index));
            pointTheAliasAt(index);
        } catch (IOException | ElasticsearchException e) {
            throw new SearchUnavailable("The search index could not be written: " + e.getMessage(), e);
        }
        return vacancies.size();
    }

    private void create(String index) throws IOException {
        try (InputStream mapping = SearchIndex.class.getResourceAsStream(MAPPING)) {
            if (mapping == null) {
                throw new IllegalStateException("No index mapping at " + MAPPING);
            }
            client.indices().create(request -> request.index(index).withJson(mapping));
        }
    }

    private void write(String index, List<Catalogue.Entry> batch, VacancyDocument.Versions versions, String generation)
            throws IOException {
        Map<Long, String> descriptions = catalogue.descriptions(
                batch.stream().map(Catalogue.Entry::content).toList());
        BulkRequest.Builder bulk = new BulkRequest.Builder();
        for (Catalogue.Entry vacancy : batch) {
            Map<String, Object> document = VacancyDocument.of(
                    vacancy, Optional.ofNullable(descriptions.get(vacancy.content())), versions, generation);
            bulk.operations(operation -> operation.index(write ->
                    write.index(index).id(String.valueOf(vacancy.vacancy())).document(document)));
        }
        BulkResponse written = client.bulk(bulk.build());
        if (written.errors()) {
            // A refused document is a defect of the mapping or of the document, never something to index around.
            String first = written.items().stream()
                    .filter(item -> item.error() != null)
                    .findFirst()
                    .map(SearchIndex::refusal)
                    .orElse("no reason given");
            throw new SearchUnavailable("The search engine refused a vacancy: " + first);
        }
    }

    private static String refusal(BulkResponseItem item) {
        return "vacancy " + item.id() + ": " + item.error().reason();
    }

    // The alias moves to the index just filled, and indices of earlier mappings go: one index is kept, so the disk
    // it takes is bounded by the vacancies there are.
    private void pointTheAliasAt(String index) throws IOException {
        List<String> others = client.indices().get(request -> request.index(ALIAS + "-v*")).indices().keySet().stream()
                .filter(name -> !name.equals(index))
                .toList();
        client.indices()
                .updateAliases(request -> request.actions(
                        action -> action.add(add -> add.index(index).alias(ALIAS))));
        if (!others.isEmpty()) {
            client.indices().delete(request -> request.index(others));
        }
    }
}
