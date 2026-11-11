package dev.jobradar.radar.search;

import dev.jobradar.radar.interpretation.RuleSetVersionId;
import dev.jobradar.radar.market.MarketGate;
import dev.jobradar.radar.report.Catalogue;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * A vacancy as the index holds it: one document per vacancy group, so a position listed in three sources is found
 * once and counted once (docs/design/data-model.md). The fields are those of {@code search/vacancies-index.json},
 * whose mapping is strict: a field written here and not declared there is refused by the engine, not guessed at.
 */
final class VacancyDocument {

    private static final String UNKNOWN = "unknown";

    private VacancyDocument() {}

    /**
     * @param description the leading posting's description, when it has one
     * @param versions the rule versions the document is built under
     * @param generation the indexing pass that wrote it; a document left from an earlier pass is a vacancy that is no
     *     longer one
     */
    static Map<String, Object> of(
            Catalogue.Entry vacancy, Optional<String> description, Versions versions, String generation) {
        Map<String, Object> document = new LinkedHashMap<>();
        document.put("vacancy_id", vacancy.vacancy());
        document.put("title", vacancy.title());
        vacancy.employer().ifPresent(employer -> document.put("employer", employer));
        vacancy.company().ifPresent(company -> document.put("company_id", company));
        document.put("board", vacancy.board());
        document.put("also_on", vacancy.alsoOn());
        vacancy.url().ifPresent(url -> document.put("url", url));
        document.put("locations", vacancy.locations());
        document.put("city", known(vacancy.values("city")));
        document.put("country", known(vacancy.values("country")));
        document.put("work_arrangement", vacancy.attribute("work_arrangement"));
        document.put("remote_scope", vacancy.values("remote_scope"));
        document.put("employment_type", vacancy.attribute("employment_type"));
        document.put("seniority", vacancy.attribute("seniority"));
        document.put("role_family", vacancy.attribute("role_family"));
        document.put("role_stack", vacancy.attribute("role_stack"));
        document.put("languages", known(vacancy.values("language_requirement")));
        // A flow counts a vacancy in the period it was published in. One that states no date is placed by the day it
        // was first seen, which is the latest it can have been published, and says so (ADR-0017 addendum).
        document.put(
                "published_at", vacancy.published().orElse(vacancy.firstSeen()).toString());
        document.put("published_estimated", vacancy.published().isEmpty());
        document.put("first_seen_at", vacancy.firstSeen().toString());
        document.put("last_confirmed_at", vacancy.lastConfirmed().toString());
        vacancy.goneAt().ifPresent(gone -> document.put("gone_at", gone.toString()));
        document.put("active", vacancy.goneAt().isEmpty());
        document.put("skills", vacancy.skills());
        document.put("skills_in_title", vacancy.skillsInTitle());
        document.put("dictionary_version", versions.dictionary().value());
        document.put("gate", gate(vacancy, versions));
        document.put("scores", scores(vacancy));
        document.put("flags", vacancy.flags());
        description.ifPresent(text -> document.put("description", text));
        document.put("generation", generation);
        return document;
    }

    private static Map<String, Object> gate(Catalogue.Entry vacancy, Versions versions) {
        MarketGate.Judgement judgement = versions.gate()
                .judge(new MarketGate.Described(
                        known(vacancy.values("country")),
                        vacancy.attribute("work_arrangement"),
                        vacancy.values("remote_scope"),
                        vacancy.attribute("role_family"),
                        vacancy.attribute("role_stack"),
                        vacancy.attribute("seniority"),
                        vacancy.values("language_requirement")));
        Map<String, Object> gate = new LinkedHashMap<>();
        gate.put("version", versions.gateVersion().value());
        gate.put("passes", judgement.passes());
        gate.put("certain", judgement.certain());
        gate.put("unknown", judgement.unknown());
        return gate;
    }

    private static List<Map<String, Object>> scores(Catalogue.Entry vacancy) {
        List<Map<String, Object>> scores = new ArrayList<>();
        vacancy.scores().forEach((profile, score) -> {
            Map<String, Object> entry = new LinkedHashMap<>();
            entry.put("profile_version", profile.value());
            entry.put("excluded", score.exclusion().isPresent());
            score.exclusion().ifPresent(reason -> entry.put("exclusion", reason));
            if (score.exclusion().isEmpty()) {
                entry.put("total", score.total());
            }
            scores.add(entry);
        });
        return scores;
    }

    private static List<String> known(List<String> values) {
        return values.stream().filter(value -> !value.equals(UNKNOWN)).toList();
    }

    /** The rule versions a document is built under; the gate with its version, since the document holds its verdict. */
    record Versions(RuleSetVersionId dictionary, MarketGate gate, RuleSetVersionId gateVersion) {}
}
