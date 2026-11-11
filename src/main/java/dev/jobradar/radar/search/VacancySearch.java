package dev.jobradar.radar.search;

import co.elastic.clients.elasticsearch.ElasticsearchClient;
import co.elastic.clients.elasticsearch._types.ElasticsearchException;
import co.elastic.clients.elasticsearch._types.SortOrder;
import co.elastic.clients.elasticsearch._types.query_dsl.BoolQuery;
import co.elastic.clients.elasticsearch._types.query_dsl.Operator;
import co.elastic.clients.elasticsearch.core.SearchResponse;
import co.elastic.clients.elasticsearch.core.search.HighlightField;
import co.elastic.clients.elasticsearch.core.search.HighlighterEncoder;
import co.elastic.clients.elasticsearch.core.search.Hit;
import co.elastic.clients.json.JsonData;
import co.elastic.clients.util.NamedValue;
import dev.jobradar.radar.interpretation.RuleSetVersionId;
import jakarta.json.JsonObject;
import jakarta.json.JsonString;
import jakarta.json.JsonValue;
import java.io.IOException;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
import org.springframework.stereotype.Component;

/**
 * Full-text search over the vacancies, narrowed by what interpretation derived of them. It reads the index only, and
 * the index holds nothing of a person (invariant 14): a score is asked for by the version of its profile.
 */
@Component
public class VacancySearch {

    // The title counts most; a stemmed field beside each plain one finds "developers" for "developer".
    private static final List<String> FIELDS = List.of(
            "title^4",
            "title.english^3",
            "employer^2",
            "skills^2",
            "locations",
            "description",
            "description.english",
            "description.russian");
    private static final int FRAGMENT = 160;
    private static final int MOST = 100;
    private static final HighlightField PASSAGES =
            HighlightField.of(field -> field.fragmentSize(FRAGMENT).numberOfFragments(2));

    private final ElasticsearchClient client;

    public VacancySearch(ElasticsearchClient client) {
        this.client = client;
    }

    /**
     * @throws SearchUnavailable when the engine does not answer, the index was never built, or the words asked for
     *     cannot be read as a query
     */
    public Results search(Query query) {
        BoolQuery.Builder bool = new BoolQuery.Builder();
        if (query.text().isBlank()) {
            bool.must(must -> must.matchAll(all -> all));
        } else {
            // Every word must be found, each in any field: "kafka bucharest" is a skill and a place.
            bool.must(must -> must.simpleQueryString(
                    words -> words.query(query.text()).fields(FIELDS).defaultOperator(Operator.And)));
        }
        query.terms()
                .forEach((field, value) -> bool.filter(
                        filter -> filter.term(term -> term.field(field).value(value))));
        if (!query.goneToo()) {
            bool.filter(filter -> filter.term(term -> term.field("active").value(true)));
        }
        if (query.inMarket()) {
            bool.filter(filter -> filter.term(term -> term.field("gate.certain").value(true)));
        }
        query.publishedSince()
                .ifPresent(since -> bool.filter(filter -> filter.range(
                        range -> range.date(date -> date.field("published_at").gte(since.toString())))));
        query.profile()
                .ifPresent(profile -> bool.filter(filter -> filter.nested(nested -> nested.path("scores")
                        .query(scored -> scored.bool(score -> {
                            score.filter(is -> is.term(
                                    term -> term.field("scores.profile_version").value(profile.value())));
                            score.filter(is -> is.term(
                                    term -> term.field("scores.excluded").value(false)));
                            query.scoreFrom()
                                    .ifPresent(from -> score.filter(is -> is.range(range -> range.number(number ->
                                            number.field("scores.total").gte((double) from)))));
                            return score;
                        })))));
        SearchResponse<JsonData> response;
        try {
            response = client.search(
                    request -> {
                        request.index(SearchIndex.ALIAS)
                                .query(asked -> asked.bool(bool.build()))
                                .size(Math.min(query.size(), MOST))
                                .trackTotalHits(total -> total.enabled(true))
                                .source(source -> source.filter(fields -> fields.excludes("description")))
                                .highlight(highlight -> highlight
                                        .encoder(HighlighterEncoder.Html)
                                        .fields(List.of(
                                                NamedValue.of("description", PASSAGES),
                                                NamedValue.of("description.english", PASSAGES))));
                        if (query.text().isBlank()) {
                            // With no words there is no relevance to order by: the newest first.
                            request.sort(sort -> sort.field(
                                    field -> field.field("published_at").order(SortOrder.Desc)));
                        }
                        return request;
                    },
                    JsonData.class);
        } catch (IOException | ElasticsearchException e) {
            throw new SearchUnavailable("The search could not be answered: " + e.getMessage(), e);
        }
        long total = response.hits().total() == null
                ? response.hits().hits().size()
                : response.hits().total().value();
        return new Results(
                total, response.hits().hits().stream().map(VacancySearch::found).toList());
    }

    private static Found found(Hit<JsonData> hit) {
        JsonObject source =
                Objects.requireNonNull(hit.source(), "source").toJson().asJsonObject();
        Map<Long, Integer> scores = new LinkedHashMap<>();
        if (source.containsKey("scores")) {
            for (JsonValue each : source.getJsonArray("scores")) {
                JsonObject score = each.asJsonObject();
                if (!score.getBoolean("excluded", false) && score.containsKey("total")) {
                    scores.put(score.getJsonNumber("profile_version").longValue(), score.getInt("total"));
                }
            }
        }
        List<String> fragments = new ArrayList<>();
        hit.highlight()
                .values()
                .forEach(found -> found.stream()
                        .filter(fragment -> !fragments.contains(fragment))
                        .forEach(fragments::add));
        return new Found(
                source.getJsonNumber("vacancy_id").longValue(),
                source.getString("title"),
                Optional.ofNullable(source.getString("employer", null)),
                strings(source, "city"),
                strings(source, "country"),
                source.getString("work_arrangement", "unknown"),
                source.getString("seniority", "unknown"),
                source.getString("role_family", "unknown"),
                source.getString("role_stack", "unknown"),
                OffsetDateTime.parse(source.getString("published_at")).toLocalDate(),
                source.getBoolean("published_estimated", false),
                source.getBoolean("active", true),
                Optional.ofNullable(source.getString("url", null)),
                source.getString("board"),
                strings(source, "also_on"),
                strings(source, "skills"),
                scores,
                source.containsKey("gate") && source.getJsonObject("gate").getBoolean("certain", false),
                fragments);
    }

    private static List<String> strings(JsonObject source, String field) {
        if (!source.containsKey(field)) {
            return List.of();
        }
        return source.getJsonArray(field).getValuesAs(JsonString.class).stream()
                .map(JsonString::getString)
                .toList();
    }

    /**
     * What is asked.
     *
     * @param text the words, in the engine's simple syntax: quotes for a phrase, a minus to leave a word out; blank
     *     for everything the filters leave
     * @param terms exact values by index field, such as {@code country} or {@code skills}
     * @param goneToo whether vacancies that went are found too
     * @param inMarket whether only the vacancies the market gate counts are found
     * @param profile the profile version whose score narrows and is shown; excluded vacancies are then left out
     * @param scoreFrom the least score under that profile
     */
    public record Query(
            String text,
            Map<String, String> terms,
            boolean goneToo,
            boolean inMarket,
            Optional<LocalDate> publishedSince,
            Optional<RuleSetVersionId> profile,
            OptionalInt scoreFrom,
            int size) {

        public Query {
            Objects.requireNonNull(text, "text");
            terms = Map.copyOf(terms);
        }
    }

    /** The vacancies found, the best first, and how many there are in all. */
    public record Results(long total, List<Found> vacancies) {

        public Results {
            vacancies = List.copyOf(vacancies);
        }
    }

    /**
     * A vacancy as a search shows it.
     *
     * @param scores its totals by profile version, where a profile scored it and did not exclude it
     * @param inMarket whether the market gate counts it
     * @param fragments the passages of its description the words were found in, escaped as HTML by the engine, which
     *     adds nothing but its own emphasis: a board's markup in a description is text here
     */
    public record Found(
            long vacancy,
            String title,
            Optional<String> employer,
            List<String> cities,
            List<String> countries,
            String workArrangement,
            String seniority,
            String roleFamily,
            String roleStack,
            LocalDate published,
            boolean publishedEstimated,
            boolean active,
            Optional<String> url,
            String board,
            List<String> alsoOn,
            List<String> skills,
            Map<Long, Integer> scores,
            boolean inMarket,
            List<String> fragments) {

        public Found {
            cities = List.copyOf(cities);
            countries = List.copyOf(countries);
            alsoOn = List.copyOf(alsoOn);
            skills = List.copyOf(skills);
            scores = Map.copyOf(scores);
            fragments = List.copyOf(fragments);
        }
    }
}
