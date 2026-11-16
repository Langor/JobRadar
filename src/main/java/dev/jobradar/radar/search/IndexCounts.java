package dev.jobradar.radar.search;

import co.elastic.clients.elasticsearch.ElasticsearchClient;
import co.elastic.clients.elasticsearch._types.ElasticsearchException;
import co.elastic.clients.elasticsearch._types.aggregations.Aggregate;
import co.elastic.clients.elasticsearch._types.aggregations.StringTermsBucket;
import co.elastic.clients.elasticsearch.core.SearchRequest;
import co.elastic.clients.elasticsearch.core.SearchResponse;
import dev.jobradar.radar.interpretation.RuleSetVersionId;
import dev.jobradar.radar.market.MarketIndex;
import java.io.IOException;
import java.io.StringReader;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalDouble;
import org.springframework.stereotype.Component;

/**
 * A market slice's counts, as aggregations over the index (ADR-0017): a flow is a filter on the publication date,
 * the vacancy metric a terms aggregation over the skills and the employer metric the same with the distinct
 * employers under each. Only vacancies the gate is certain of are counted; the ones it passed on an unknown are
 * counted beside them.
 */
@Component
public class IndexCounts implements MarketIndex {

    private final ElasticsearchClient client;

    public IndexCounts(ElasticsearchClient client) {
        this.client = client;
    }

    @Override
    public Population population(Period period, int skills) {
        // The request is written as the engine reads it; only dates and numbers are put into its named places.
        String request = """
                {
                  "size": 0,
                  "query": { "bool": { "filter": [
                    { "term": { "gate.passes": true } },
                    { "range": { "published_at": { "gte": "FROM", "lt": "UNTIL" } } } ] } },
                  "aggs": {
                    "certain": {
                      "filter": { "term": { "gate.certain": true } },
                      "aggs": {
                        "employers": { "cardinality": { "field": "employer.key" } },
                        "undated": { "filter": { "term": { "published_estimated": true } } },
                        "skills": {
                          "terms": { "field": "skills", "size": SKILLS },
                          "aggs": { "employers": { "cardinality": { "field": "employer.key" } } } } } } }
                }""".replace("SKILLS", String.valueOf(skills));
        SearchResponse<Void> response = ask(within(request, period));
        long passing =
                response.hits().total() == null ? 0 : response.hits().total().value();
        var certain = response.aggregations().get("certain").filter();
        Map<String, Aggregate> within = certain.aggregations();
        List<Skill> asked = within.get("skills").sterms().buckets().array().stream()
                .map(IndexCounts::skill)
                .toList();
        return new Population(
                certain.docCount(),
                within.get("employers").cardinality().value(),
                passing - certain.docCount(),
                within.get("undated").filter().docCount(),
                asked);
    }

    @Override
    public Standing standing(Period period, RuleSetVersionId profile) {
        String request = """
                {
                  "size": 0,
                  "query": { "bool": { "filter": [
                    { "term": { "gate.certain": true } },
                    { "range": { "published_at": { "gte": "FROM", "lt": "UNTIL" } } } ] } },
                  "aggs": {
                    "scores": {
                      "nested": { "path": "scores" },
                      "aggs": {
                        "profile": {
                          "filter": { "term": { "scores.profile_version": PROFILE } },
                          "aggs": {
                            "excluded": { "filter": { "term": { "scores.excluded": true } } },
                            "scored": {
                              "filter": { "term": { "scores.excluded": false } },
                              "aggs": {
                                "median": { "percentiles": { "field": "scores.total", "percents": [50] } },
                                "from10": { "filter": { "range": { "scores.total": { "gte": 10 } } } },
                                "from20": { "filter": { "range": { "scores.total": { "gte": 20 } } } },
                                "from30": { "filter": { "range": { "scores.total": { "gte": 30 } } } } } } } } } } }
                }""".replace("PROFILE", String.valueOf(profile.value()));
        var underProfile = ask(within(request, period))
                .aggregations()
                .get("scores")
                .nested()
                .aggregations()
                .get("profile")
                .filter();
        var scored = underProfile.aggregations().get("scored").filter();
        Map<String, Aggregate> totals = scored.aggregations();
        String median =
                totals.get("median").tdigestPercentiles().values().keyed().get("50.0");
        return new Standing(
                scored.docCount(),
                underProfile.aggregations().get("excluded").filter().docCount(),
                scored.docCount() == 0 || median == null
                        ? OptionalDouble.empty()
                        : OptionalDouble.of(Double.parseDouble(median)),
                totals.get("from10").filter().docCount(),
                totals.get("from20").filter().docCount(),
                totals.get("from30").filter().docCount());
    }

    @Override
    public Optional<Instant> collectedSince() {
        String request = """
                { "size": 0, "aggs": { "first": { "min": { "field": "first_seen_at" } } } }""";
        double first = ask(request).aggregations().get("first").min().value();
        // The engine answers a minimum over no document with no number at all.
        return Double.isFinite(first) ? Optional.of(Instant.ofEpochMilli((long) first)) : Optional.empty();
    }

    // A flow is the vacancies published from the first day of the period up to, and not including, the day after
    // its last.
    private static String within(String request, Period period) {
        return request.replace("FROM", period.from().toString())
                .replace("UNTIL", period.to().plusDays(1).toString());
    }

    private static Skill skill(StringTermsBucket bucket) {
        return new Skill(
                bucket.key().stringValue(),
                bucket.docCount(),
                bucket.aggregations().get("employers").cardinality().value());
    }

    private SearchResponse<Void> ask(String request) {
        try {
            return client.search(
                    SearchRequest.of(search -> search.index(SearchIndex.ALIAS)
                            .withJson(new StringReader(request))
                            .trackTotalHits(total -> total.enabled(true))),
                    Void.class);
        } catch (IOException | ElasticsearchException e) {
            throw new SearchUnavailable("The market could not be counted: " + e.getMessage(), e);
        }
    }
}
