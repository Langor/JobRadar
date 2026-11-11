package dev.jobradar.radar.web;

import dev.jobradar.radar.person.Intents;
import dev.jobradar.radar.search.SearchUnavailable;
import dev.jobradar.radar.search.VacancySearch;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseBody;
import org.springframework.web.server.ResponseStatusException;

/**
 * Search over the vacancies: the same question answered as JSON under {@code /api/search} and as one plain page
 * under {@code /search}. The page is what there is to read a search with until the web interface exists; it holds no
 * state and writes nothing.
 */
@Controller
class SearchController {

    private static final int PAGE = 50;
    // The filters a request may name, by the index field each one narrows.
    private static final Map<String, String> FILTERS = Map.of(
            "country", "country",
            "city", "city",
            "arrangement", "work_arrangement",
            "seniority", "seniority",
            "family", "role_family",
            "stack", "role_stack",
            "skill", "skills");

    private final VacancySearch search;
    private final Intents intents;

    SearchController(VacancySearch search, Intents intents) {
        this.search = search;
        this.intents = intents;
    }

    @GetMapping("/api/search")
    @ResponseBody
    VacancySearch.Results api(
            @RequestParam Map<String, String> asked,
            @RequestParam(name = "since", required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
                    LocalDate since) {
        try {
            return search.search(query(asked, since));
        } catch (SearchUnavailable e) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, e.getMessage(), e);
        }
    }

    @GetMapping("/search")
    String page(
            @RequestParam Map<String, String> asked,
            @RequestParam(name = "since", required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
                    LocalDate since,
            Model model) {
        List<String> names = intents.all().stream().map(Intents.Intent::name).toList();
        Optional<Intents.Intent> intent = intent(asked);
        model.addAttribute("asked", asked);
        model.addAttribute("since", since);
        model.addAttribute("intents", names);
        model.addAttribute(
                "profile", intent.map(chosen -> chosen.profile().value()).orElse(null));
        try {
            model.addAttribute("results", search.search(query(asked, since)));
        } catch (SearchUnavailable e) {
            model.addAttribute("unavailable", e.getMessage());
        }
        return "search";
    }

    // The intent a request names gives the profile whose score is shown and may narrow; a name nobody has is none.
    private Optional<Intents.Intent> intent(Map<String, String> asked) {
        String name = asked.getOrDefault("intent", "");
        return intents.all().stream()
                .filter(intent -> intent.name().equals(name))
                .findFirst();
    }

    private VacancySearch.Query query(Map<String, String> asked, LocalDate since) {
        Map<String, String> terms = new LinkedHashMap<>();
        FILTERS.forEach((parameter, field) -> {
            String value = asked.getOrDefault(parameter, "").strip();
            if (!value.isEmpty()) {
                terms.put(field, value);
            }
        });
        Optional<Intents.Intent> intent = intent(asked);
        return new VacancySearch.Query(
                asked.getOrDefault("q", "").strip(),
                terms,
                asked.containsKey("gone"),
                asked.containsKey("market"),
                Optional.ofNullable(since),
                intent.map(Intents.Intent::profile),
                intent.isPresent() ? number(asked.getOrDefault("score", "")) : OptionalInt.empty(),
                PAGE);
    }

    private static OptionalInt number(String text) {
        try {
            return text.isBlank() ? OptionalInt.empty() : OptionalInt.of(Integer.parseInt(text.strip()));
        } catch (NumberFormatException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "The score is a whole number", e);
        }
    }
}
