package dev.jobradar.radar.report;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

/**
 * The report as Markdown: per intent an overview table and a card per vacancy whose score breaks down into its
 * terms, then what needs a look, what has no date, what was excluded and why, and the coverage of the run. The
 * model is rendered here and nowhere else, so a web page or a digest can render the same model later.
 */
final class MarkdownReport {

    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH);
    private static final DateTimeFormatter SHORT = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH);
    private static final ZoneId ZONE = ZoneId.of("Europe/Bucharest");

    private final Instant now;
    private final StringBuilder out = new StringBuilder();

    private MarkdownReport(Instant now) {
        this.now = now;
    }

    static String render(Report report) {
        MarkdownReport markdown = new MarkdownReport(report.generatedAt());
        markdown.write(report);
        return markdown.out.toString();
    }

    private void write(Report report) {
        line("# JobRadar report, " + DAY.format(now.atZone(ZONE)));
        line();
        line(report.origin());
        line();
        for (String note : report.notes()) {
            line("> " + note);
        }
        if (!report.notes().isEmpty()) {
            line();
        }
        for (IntentReport intent : report.intents()) {
            intent(intent);
        }
        coverage(report);
    }

    private void intent(IntentReport report) {
        String name = report.intent().name();
        String anchor = anchorPrefix(name);
        line("## " + name);
        line();
        line(report.matches().size() + " matches · " + report.look().size() + " to look at · "
                + report.dateUnknown().size() + " without a date · "
                + report.excluded().size() + " excluded · "
                + report.outOfScope().values().stream()
                        .mapToInt(Integer::intValue)
                        .sum() + " out of scope");
        line();
        long fresh =
                report.matches().stream().filter(IntentReport.Placed::isNew).count();
        line(report.reviewedUpTo()
                .map(run -> fresh + " of the matches are new since the last report (run " + run.value() + ").")
                .orElse("First report for this intent: everything is new. Published within "
                        + report.intent().freshnessDays() + " days."));
        line();
        Map<Long, List<String>> duplicates = duplicates(report);
        section("Matches", report.matches(), anchor + "m", duplicates);
        line("### Needs a look");
        line();
        line("Kept because an attribute that could exclude them is unknown (invariant 4), best score first.");
        line();
        list(report.look());
        if (!report.lookAbroad().isEmpty()) {
            line("<details><summary>Located abroad, work arrangement unknown ("
                    + report.lookAbroad().size() + ")</summary>");
            line();
            list(report.lookAbroad());
            line("</details>");
            line();
        }
        line("### Publication date unknown");
        line();
        list(report.dateUnknown());
        excluded(report);
    }

    // A compact table for the sections read by scanning, not by card: the reason is the column that matters.
    private void list(List<IntentReport.Placed> placed) {
        if (placed.isEmpty()) {
            line("None.");
            line();
            return;
        }
        line("| Score | Vacancy | Employer | Where | Level | Published | Why |");
        line("|--:|---|---|---|---|---|---|");
        for (IntentReport.Placed entry : placed) {
            Vacancy vacancy = entry.vacancy();
            line("| " + entry.score().total() + " | " + link(vacancy) + (entry.isNew() ? " *new*" : "") + " | "
                    + cell(vacancy.employer().orElse("—")) + " | " + cell(where(vacancy)) + " | "
                    + value(vacancy, "seniority", "?") + " | "
                    + vacancy.published().map(this::shortDay).orElse("seen " + shortDay(vacancy.firstSeen())) + " | "
                    + cell(String.join("; ", entry.reasons())) + " |");
        }
        line();
    }

    private static String link(Vacancy vacancy) {
        return vacancy.url()
                .map(url -> "[" + cell(vacancy.title()) + "](" + url + ")")
                .orElse(cell(vacancy.title()));
    }

    private void section(
            String heading, List<IntentReport.Placed> placed, String anchor, Map<Long, List<String>> duplicates) {
        line("### " + heading);
        line();
        if (placed.isEmpty()) {
            line("None.");
            line();
            return;
        }
        line("| # | Score | Vacancy | Employer | Where | Published |");
        line("|--:|--:|---|---|---|---|");
        for (int index = 0; index < placed.size(); index++) {
            IntentReport.Placed entry = placed.get(index);
            Vacancy vacancy = entry.vacancy();
            line("| " + (index + 1) + " | " + entry.score().total() + " | [" + cell(vacancy.title()) + "](#" + anchor
                    + "-"
                    + (index + 1) + ")" + (entry.isNew() ? " *new*" : "") + " | "
                    + cell(vacancy.employer().orElse("—"))
                    + " | " + cell(where(vacancy)) + " | "
                    + vacancy.published().map(this::shortDay).orElse("?") + " |");
        }
        line();
        for (int index = 0; index < placed.size(); index++) {
            card(placed.get(index), anchor + "-" + (index + 1), index + 1, duplicates);
        }
    }

    private void card(IntentReport.Placed entry, String anchor, int number, Map<Long, List<String>> duplicates) {
        Vacancy vacancy = entry.vacancy();
        line("<a id=\"" + anchor + "\"></a>");
        line("#### " + number + ". " + vacancy.title()
                + vacancy.employer().map(employer -> " · " + employer).orElse(""));
        List<String> facts = new ArrayList<>();
        facts.add("**" + entry.score().total() + " points**");
        facts.add(where(vacancy));
        facts.add(value(vacancy, "seniority", "level ?"));
        facts.add(value(vacancy, "employment_type", "contract ?").replace('_', ' '));
        facts.add(value(vacancy, "role_stack", "stack ?") + " " + value(vacancy, "role_family", "role ?"));
        line(String.join(" · ", facts) + "  ");
        String published = vacancy.published()
                .map(date -> "Published " + day(date) + " (" + age(date) + ")")
                .orElse("Publication date unknown");
        line(published + " · first seen " + shortDay(vacancy.firstSeen()) + " · via " + vacancy.board()
                + vacancy.url()
                        .map(url -> " · [open the posting ↗](" + url + ")")
                        .orElse(""));
        line();
        for (String term : terms(entry.score())) {
            line("- " + term);
        }
        List<String> same = duplicates.getOrDefault(vacancy.posting().value(), List.of());
        if (!same.isEmpty()) {
            line("- **Also listed as:** " + String.join(", ", same) + " (same title and employer)");
        }
        line();
    }

    // Core and adjacent skills folded into one line each, the cap stated with them; bonuses and penalties one each.
    private List<String> terms(Vacancy.Scored score) {
        List<String> lines = new ArrayList<>();
        Map<String, List<Vacancy.Line>> byKind = score.terms().stream()
                .collect(Collectors.groupingBy(Vacancy.Line::kind, LinkedHashMap::new, Collectors.toList()));
        List<Vacancy.Line> core = byKind.getOrDefault("core", List.of());
        if (!core.isEmpty()) {
            lines.add("**Core skills " + signed(sum(core)) + ":** " + skills(core));
        }
        List<Vacancy.Line> adjacent = byKind.getOrDefault("adjacent", List.of());
        if (!adjacent.isEmpty()) {
            Optional<Vacancy.Line> cap =
                    byKind.getOrDefault("cap", List.of()).stream().findFirst();
            int counted = sum(adjacent) + cap.map(Vacancy.Line::points).orElse(0);
            lines.add("**Adjacent skills " + signed(counted) + ":** "
                    + cap.map(line -> line.label() + ": ").orElse("") + skills(adjacent));
        }
        for (Vacancy.Line bonus : byKind.getOrDefault("bonus", List.of())) {
            lines.add("**Bonus " + signed(bonus.points()) + ":** " + bonus.label() + evidenceOf(bonus));
        }
        for (Vacancy.Line penalty : byKind.getOrDefault("penalty", List.of())) {
            lines.add("**Penalty " + signed(penalty.points()) + ":** " + penalty.label() + evidenceOf(penalty));
        }
        if (lines.isEmpty()) {
            lines.add("No skill of the profile is mentioned.");
        }
        return lines;
    }

    private static String skills(List<Vacancy.Line> lines) {
        return lines.stream()
                .map(line -> line.label() + ("title".equals(line.evidence().get("in")) ? " (in the title)" : ""))
                .collect(Collectors.joining(", "));
    }

    private static String evidenceOf(Vacancy.Line line) {
        String skills = line.evidence().get("skills");
        return skills == null ? "" : " (" + skills + ")";
    }

    private void excluded(IntentReport report) {
        line("### Excluded");
        line();
        Map<String, Integer> byReason = new LinkedHashMap<>();
        report.excluded().forEach(entry -> byReason.merge(group(entry.reasons().getFirst()), 1, Integer::sum));
        if (byReason.isEmpty() && report.outOfScope().isEmpty()) {
            line("Nothing.");
            line();
            return;
        }
        line("| Why | How many |");
        line("|---|--:|");
        byReason.forEach((reason, count) -> line("| " + cell(reason) + " | " + count + " |"));
        report.outOfScope()
                .forEach((reason, count) -> line("| " + cell(reason) + " *(out of scope)* | " + count + " |"));
        line();
        // Only the exclusions that could have been wrong for a JVM role are listed; the rest are counted above.
        List<IntentReport.Placed> worthChecking = report.excluded().stream()
                .filter(entry ->
                        List.of("jvm", "unknown").contains(entry.vacancy().attribute("role_stack")))
                .toList();
        if (!worthChecking.isEmpty()) {
            line("<details><summary>Excluded JVM or unknown-stack vacancies, to catch a wrong exclusion ("
                    + worthChecking.size() + ")</summary>");
            line();
            for (IntentReport.Placed entry : worthChecking) {
                Vacancy vacancy = entry.vacancy();
                line("- " + entry.reasons().getFirst() + ": "
                        + vacancy.url()
                                .map(url -> "[" + vacancy.title() + "](" + url + ")")
                                .orElse(vacancy.title())
                        + vacancy.employer().map(employer -> " · " + employer).orElse("") + " · " + where(vacancy));
            }
            line();
            line("</details>");
            line();
        }
    }

    // "level junior, below mid" and "level intern, below mid" are one reason with two values.
    private static String group(String reason) {
        return reason.replaceFirst("^level \\w+, below", "level below")
                .replaceFirst("^outside the gate: \\w+ stack", "outside the gate: another stack")
                .replaceFirst("^\\w+ stack$", "excluded stack");
    }

    private void coverage(Report report) {
        line("## Coverage");
        line();
        line("| Board | Employer | Outcome | Postings | Shown (both intents) |");
        line("|---|---|---|--:|--:|");
        Map<String, Integer> shown = new HashMap<>();
        for (IntentReport intent : report.intents()) {
            for (List<IntentReport.Placed> section :
                    List.of(intent.matches(), intent.look(), intent.lookAbroad(), intent.dateUnknown())) {
                section.forEach(entry -> shown.merge(entry.vacancy().board(), 1, Integer::sum));
            }
        }
        for (Report.Coverage board : report.coverage()) {
            line("| " + board.board() + " | " + cell(board.employer()) + " | " + cell(board.outcome()) + " | "
                    + board.postings() + " | " + shown.getOrDefault(board.board(), 0) + " |");
        }
        line();
    }

    // Postings of one section with the same folded title and employer: marked, never merged (invariant 8).
    private static Map<Long, List<String>> duplicates(IntentReport report) {
        Map<String, List<Vacancy>> byKey = new LinkedHashMap<>();
        for (List<IntentReport.Placed> section :
                List.of(report.matches(), report.look(), report.lookAbroad(), report.dateUnknown())) {
            section.forEach(entry -> byKey.computeIfAbsent(key(entry.vacancy()), key -> new ArrayList<>())
                    .add(entry.vacancy()));
        }
        Map<Long, List<String>> others = new HashMap<>();
        for (List<Vacancy> same : byKey.values()) {
            if (same.size() < 2) {
                continue;
            }
            for (Vacancy vacancy : same) {
                others.put(
                        vacancy.posting().value(),
                        same.stream()
                                .filter(other -> other != vacancy)
                                .map(Vacancy::board)
                                .distinct()
                                .toList());
            }
        }
        return others;
    }

    private static String key(Vacancy vacancy) {
        String fold = (vacancy.title() + "|" + vacancy.employer().orElse(""))
                .toLowerCase(Locale.ROOT)
                .replaceAll("[^\\p{L}\\p{N}|]+", " ")
                .strip();
        return fold;
    }

    private static String where(Vacancy vacancy) {
        List<String> cities =
                vacancy.values("city").stream().map(MarkdownReport::title).toList();
        String place = !cities.isEmpty()
                ? String.join(", ", cities)
                : !vacancy.values("country").isEmpty() ? String.join(", ", vacancy.values("country")) : "place ?";
        String arrangement = vacancy.attribute("work_arrangement");
        String how = arrangement.equals("unknown") ? "arrangement ?" : arrangement;
        if (arrangement.equals("remote")) {
            List<String> scope = vacancy.values("remote_scope");
            return "remote"
                    + (scope.isEmpty() || scope.contains("unknown") ? "" : " (" + String.join(", ", scope) + ")")
                    + (cities.isEmpty() ? "" : ", " + place);
        }
        return place + ", " + how;
    }

    private static String value(Vacancy vacancy, String attribute, String unknown) {
        String value = vacancy.attribute(attribute);
        return value.equals("unknown") ? unknown : value;
    }

    // A place key as a name: cluj-napoca is Cluj-Napoca, targu-mures is Targu-Mures.
    private static String title(String key) {
        return Arrays.stream(key.split("-"))
                .map(part -> Character.toUpperCase(part.charAt(0)) + part.substring(1))
                .collect(Collectors.joining("-"));
    }

    private String day(Instant instant) {
        return DAY.format(instant.atZone(ZONE));
    }

    private String shortDay(Instant instant) {
        return SHORT.format(instant.atZone(ZONE));
    }

    private String age(Instant instant) {
        long days = Duration.between(instant, now).toDays();
        return days <= 0 ? "today" : days == 1 ? "yesterday" : days + " days ago";
    }

    private static int sum(List<Vacancy.Line> lines) {
        return lines.stream().mapToInt(Vacancy.Line::points).sum();
    }

    private static String signed(int points) {
        return points >= 0 ? "+" + points : "−" + -points;
    }

    private static String cell(String text) {
        return text.replace("|", "\\|").replace("\n", " ");
    }

    private static String anchorPrefix(String intent) {
        return Arrays.stream(intent.split("-"))
                .map(part -> part.substring(0, 1))
                .collect(Collectors.joining());
    }

    private void line(String text) {
        out.append(text).append('\n');
    }

    private void line() {
        out.append('\n');
    }
}
