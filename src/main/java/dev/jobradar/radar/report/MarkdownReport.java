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
 * terms, then what changed since the last review, what needs a look, what has no date, what was excluded and why, and
 * the coverage of the run. Every list shows at most three vacancies of one employer, its best, and folds the rest
 * away below it, so one employer's twenty similar postings do not bury everyone else's.
 */
final class MarkdownReport {

    // A posting first seen now but published longer ago than this is new to the system, not to the market (ADR-0016).
    private static final Duration NEW_ON_THE_MARKET = Duration.ofDays(7);
    // A posting no listing has shown for longer than this says so (ADR-0005 rule 7).
    private static final Duration CONFIRMED_RECENTLY = Duration.ofDays(3);
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH);
    private static final DateTimeFormatter SHORT = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH);
    private static final ZoneId ZONE = ZoneId.of("Europe/Bucharest");
    private static final DateTimeFormatter MARKET_DAY = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH);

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
        report.market().ifPresent(this::market);
        coverage(report);
    }

    private void intent(IntentReport report) {
        String name = report.intent().name();
        String anchor = anchorPrefix(name);
        line("## " + name);
        line();
        line(report.matches().size() + " matches · " + report.look().size() + " to look at · "
                + report.dateUnknown().size() + " without a date · "
                + (report.changed().size() + report.gone().size()) + " changed or gone · "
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
        changes(report);
        line("### Needs a look");
        line();
        line("Kept because an attribute that could exclude them is unknown (invariant 4) and their score does not vouch"
                + " for them, best score first.");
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

    // A compact table for the sections read by scanning, not by card: the reason is the column that matters. An
    // employer's best three are in the table, the rest of its vacancies folded away under it.
    private void list(List<IntentReport.Placed> placed) {
        if (placed.isEmpty()) {
            line("None.");
            line();
            return;
        }
        List<EmployerGroups.Group<IntentReport.Placed>> groups =
                EmployerGroups.of(placed, entry -> entry.vacancy().employer(), EmployerGroups.SHOWN);
        listHeader();
        for (EmployerGroups.Group<IntentReport.Placed> group : groups) {
            group.shown().forEach(this::listRow);
            if (!group.more().isEmpty()) {
                line("| | *+" + group.more().size() + " more from " + cell(group.employer()) + ", below* | | | | | |");
            }
        }
        line();
        List<IntentReport.Placed> more =
                groups.stream().flatMap(group -> group.more().stream()).toList();
        if (!more.isEmpty()) {
            line("<details><summary>More from the same employers (" + more.size() + ")</summary>");
            line();
            listHeader();
            more.forEach(this::listRow);
            line();
            line("</details>");
            line();
        }
    }

    private void listHeader() {
        line("| Score | Vacancy | Employer | Where | Level | Published | Why |");
        line("|--:|---|---|---|---|---|---|");
    }

    private void listRow(IntentReport.Placed entry) {
        Vacancy vacancy = entry.vacancy();
        line("| " + entry.score().total() + " | " + link(vacancy) + marks(entry) + " | "
                + cell(vacancy.employer().orElse("—")) + " | " + cell(where(vacancy)) + " | "
                + value(vacancy, "seniority", "?") + " | "
                + vacancy.published().map(this::shortDay).orElse("seen " + shortDay(vacancy.firstSeen())) + " | "
                + cell(String.join("; ", entry.reasons())) + " |");
    }

    // New on the market, or only new to the system; and not confirmed lately, which a live posting would be.
    private String marks(IntentReport.Placed entry) {
        Vacancy vacancy = entry.vacancy();
        List<String> marks = new ArrayList<>();
        if (entry.isNew()) {
            boolean old = vacancy.published()
                    .filter(date -> date.isBefore(vacancy.firstSeen().minus(NEW_ON_THE_MARKET)))
                    .isPresent();
            marks.add(old ? "first seen now" : "new");
        }
        long unconfirmed = Duration.between(vacancy.lastConfirmed(), now).toDays();
        if (vacancy.goneAt().isEmpty()
                && Duration.between(vacancy.lastConfirmed(), now).compareTo(CONFIRMED_RECENTLY) > 0) {
            marks.add("not confirmed for " + unconfirmed + " days");
        }
        return marks.isEmpty() ? "" : " *" + String.join(", ", marks) + "*";
    }

    // What came back, changed or went since the last review, among the vacancies the reader is shown (ADR-0016).
    private void changes(IntentReport report) {
        if (report.reviewedUpTo().isEmpty()) {
            return;
        }
        line("### Changes since the last review");
        line();
        if (report.changed().isEmpty() && report.gone().isEmpty()) {
            line("None.");
            line();
            return;
        }
        line("| Change | Score | Vacancy | Employer | Where |");
        line("|---|--:|---|---|---|");
        for (IntentReport.Placed entry : report.changed()) {
            changeRow(entry.reasons().getFirst(), entry);
        }
        for (IntentReport.Placed entry : report.gone()) {
            changeRow("gone " + entry.vacancy().goneAt().map(this::shortDay).orElse(""), entry);
        }
        line();
    }

    private void changeRow(String change, IntentReport.Placed entry) {
        Vacancy vacancy = entry.vacancy();
        line("| " + change + " | " + entry.score().total() + " | " + link(vacancy) + " | "
                + cell(vacancy.employer().orElse("—")) + " | " + cell(where(vacancy)) + " |");
    }

    // The vacancy's other postings, one link per source (ADR-0004 addendum of 2026-10-05).
    private static String alsoOn(Vacancy vacancy) {
        if (vacancy.alsoOn().isEmpty()) {
            return "";
        }
        Map<String, Optional<String>> bySource = new LinkedHashMap<>();
        vacancy.alsoOn().forEach(other -> bySource.putIfAbsent(other.source(), other.url()));
        return " · also on: "
                + bySource.entrySet().stream()
                        .map(other -> other.getValue()
                                .map(url -> "[" + other.getKey() + " ↗](" + url + ")")
                                .orElse(other.getKey()))
                        .collect(Collectors.joining(", "));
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
        List<EmployerGroups.Group<IntentReport.Placed>> groups =
                EmployerGroups.of(placed, entry -> entry.vacancy().employer(), EmployerGroups.SHOWN);
        List<IntentReport.Placed> carded = new ArrayList<>();
        line("| # | Score | Vacancy | Employer | Where | Published |");
        line("|--:|--:|---|---|---|---|");
        for (EmployerGroups.Group<IntentReport.Placed> group : groups) {
            for (IntentReport.Placed entry : group.shown()) {
                carded.add(entry);
                int number = carded.size();
                Vacancy vacancy = entry.vacancy();
                line("| " + number + " | " + entry.score().total() + " | [" + cell(vacancy.title()) + "](#" + anchor
                        + "-" + number + ")" + marks(entry) + unclear(entry) + " | "
                        + cell(vacancy.employer().orElse("—"))
                        + " | " + cell(where(vacancy)) + " | "
                        + vacancy.published().map(this::shortDay).orElse("?") + " |");
            }
            if (!group.more().isEmpty()) {
                line("| | | *+" + group.more().size() + " more from " + cell(group.employer()) + ", below* | | | |");
            }
        }
        line();
        List<EmployerGroups.Group<IntentReport.Placed>> folded =
                groups.stream().filter(group -> !group.more().isEmpty()).toList();
        if (!folded.isEmpty()) {
            line("<details><summary>More from the same employers ("
                    + folded.stream().mapToInt(group -> group.more().size()).sum() + ")</summary>");
            line();
            for (EmployerGroups.Group<IntentReport.Placed> group : folded) {
                line("- **" + group.employer() + ":** "
                        + group.more().stream()
                                .map(entry -> link(entry.vacancy()) + " ("
                                        + entry.score().total() + ")")
                                .collect(Collectors.joining(", ")));
            }
            line();
            line("</details>");
            line();
        }
        for (int index = 0; index < carded.size(); index++) {
            card(carded.get(index), anchor + "-" + (index + 1), index + 1, duplicates);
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
                .map(date -> (vacancy.publishedOnFirstReading() ? "First listed " : "Published ") + day(date) + " ("
                        + age(date) + ")"
                        + (vacancy.publishedOnFirstReading() ? ", the board states no date" : ""))
                .orElse("Publication date unknown");
        line(published + " · first seen " + shortDay(vacancy.firstSeen()) + " · via " + vacancy.board()
                + vacancy.url()
                        .map(url -> " · [open the posting ↗](" + url + ")")
                        .orElse("")
                + alsoOn(vacancy));
        line();
        for (String term : terms(entry.score())) {
            line("- " + term);
        }
        List<String> same = duplicates.getOrDefault(vacancy.posting().value(), List.of());
        if (!same.isEmpty()) {
            line("- **Also listed as:** " + String.join(", ", same) + " (same title and employer)");
        }
        if (!entry.reasons().isEmpty()) {
            line("- **A match by its score, though:** " + String.join("; ", entry.reasons()));
        }
        line();
    }

    // A match whose role or stack is unknown is one by its score (ADR-0016 addendum of 2026-10-08), and says so.
    private static String unclear(IntentReport.Placed entry) {
        return entry.reasons().isEmpty()
                ? ""
                : " *"
                        + entry.reasons().stream()
                                .map(reason -> reason.replaceFirst(" unknown.*$", " ?"))
                                .collect(Collectors.joining(", "))
                        + "*";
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

    // The market as the gate counts it, not as any intent sees it: the denominator is stated before any share, since
    // a share means nothing without it (ADR-0017).
    private void market(Reports.Market market) {
        line("## Market");
        line();
        if (market.unavailable().isPresent()) {
            line(market.unavailable().get());
            line();
            return;
        }
        line("Vacancies the gate `" + market.gate() + "` counts, published " + MARKET_DAY.format(market.from())
                + " to " + MARKET_DAY.format(market.to()) + ": **" + market.vacancies() + "** from **"
                + market.employers() + "** employers"
                + (market.collectedFrom().isPresent()
                        ? ""
                        : "; " + market.vacanciesBefore() + " in the period of the same length before")
                + ". Gate version " + market.gateVersion() + ", dictionary " + market.dictionaryVersion() + ".");
        line();
        if (market.collectedFrom().isPresent() && market.comparedFrom().isPresent()) {
            // Two populations collected differently: said, rather than shown as a change (ADR-0017 addendum).
            line("> Nothing is compared with the period before yet: it starts before the first run, of "
                    + MARKET_DAY.format(market.collectedFrom().get()) + ", and of its first days holds only the"
                    + " vacancies still open then. The comparison returns with the report of "
                    + MARKET_DAY.format(market.comparedFrom().get()) + ".");
        }
        if (market.onTrust() > 0) {
            line("> " + market.onTrust() + " more passed the gate only because their place, role, stack, level or"
                    + " language is unknown; they are not counted, so the shares are of vacancies that state what"
                    + " they are.");
        }
        if (market.undated() > 0) {
            line("> " + market.undated() + " of the " + market.vacancies() + " state no publication date and are"
                    + " placed by the day they were first seen.");
        }
        if (market.onTrust() > 0
                || market.undated() > 0
                || market.collectedFrom().isPresent()) {
            line();
        }
        if (market.skills().isEmpty()) {
            line("No vacancy the gate counts was published in the period.");
            line();
            return;
        }
        boolean compared =
                market.skills().stream().anyMatch(skill -> skill.change().isPresent());
        line("| Skill | Vacancies | Employers |" + (compared ? " Against the period before |" : ""));
        line("|---|--:|--:|" + (compared ? "--:|" : ""));
        for (Reports.MarketSkill skill : market.skills()) {
            line("| " + cell(skill.skill()) + " | " + percent(skill.vacancyShare()) + " (" + skill.vacancies()
                    + ") | " + percent(skill.employerShare()) + " (" + skill.employers() + ") |"
                    + (compared ? " " + change(skill) + " |" : ""));
        }
        line();
        line("A share of employers far below the share of vacancies is the demand of one large employer, not of the"
                + " market." + (compared ? " A difference below 5 points is noise at these sample sizes." : ""));
        line();
        if (market.profiles().isEmpty()) {
            return;
        }
        line("### The profiles against this market");
        line();
        line("| Intent | Scored | Excluded | Median score | 10 or more | 20 or more | 30 or more |");
        line("|---|--:|--:|--:|--:|--:|--:|");
        for (Reports.ProfileStanding profile : market.profiles()) {
            line("| " + cell(profile.intent()) + " | " + profile.scored() + " | " + profile.excluded() + " | "
                    + (profile.median().isPresent()
                            ? Math.round(profile.median().getAsDouble())
                            : "")
                    + " | " + profile.from10() + " | " + profile.from20() + " | " + profile.from30() + " |");
        }
        line();
        for (Reports.ProfileStanding profile : market.profiles()) {
            if (!profile.askedNotCounted().isEmpty()) {
                line("- **" + cell(profile.intent()) + "**, asked by a quarter of these vacancies or more and given"
                        + " no points: " + String.join(", ", profile.askedNotCounted()) + ".");
            }
            if (!profile.countedRarelyAsked().isEmpty()) {
                line("- **" + cell(profile.intent()) + "**, given points and asked by fewer than one in ten: "
                        + String.join(", ", profile.countedRarelyAsked()) + ".");
            }
        }
        line();
    }

    private static String percent(double share) {
        return Math.round(share) + "%";
    }

    private static String change(Reports.MarketSkill skill) {
        if (skill.change().isEmpty()) {
            return "";
        }
        long points = Math.round(skill.change().getAsDouble());
        return skill.noise() ? "noise" : (points > 0 ? "+" : "") + points;
    }

    private void coverage(Report report) {
        line("## Coverage");
        line();
        line("| Board | Employer | Outcome | Postings | Pages unread | Shown (both intents) |");
        line("|---|---|---|--:|--:|--:|");
        Map<String, Integer> shown = new HashMap<>();
        for (IntentReport intent : report.intents()) {
            for (List<IntentReport.Placed> section :
                    List.of(intent.matches(), intent.look(), intent.lookAbroad(), intent.dateUnknown())) {
                section.forEach(entry -> shown.merge(entry.vacancy().board(), 1, Integer::sum));
            }
        }
        for (Report.Coverage board : report.coverage()) {
            line("| " + board.board() + " | " + cell(board.employer()) + " | " + cell(board.outcome()) + " | "
                    + board.postings() + " | " + (board.unreadPages() == 0 ? "" : board.unreadPages()) + " | "
                    + shown.getOrDefault(board.board(), 0) + " |");
        }
        line();
        unread(report.coverage());
        followed(report.followed(), report.unprocessed());
        proposals(report.proposals());
    }

    // The pages behind the "Pages unread" column, by name and folded: a count says a board is read in part, and only
    // an address can be opened to see why (ADR-0021 addendum of 2026-10-13).
    private void unread(List<Report.Coverage> boards) {
        List<Report.Coverage> partly =
                boards.stream().filter(board -> !board.unread().isEmpty()).toList();
        if (partly.isEmpty()) {
            return;
        }
        line("### Pages that described no posting");
        line();
        line("A page asked for in several runs in a row described no posting in any of them: a page that did is read"
                + " again only when its listing says it changed.");
        line();
        for (Report.Coverage board : partly) {
            line("<details><summary>" + cell(board.board()) + ": " + board.unreadPages() + " page(s)</summary>");
            line();
            line("| Page | Why | Runs in a row |");
            line("|---|---|--:|");
            for (Reports.UnreadPage page : board.unread()) {
                line("| [" + cell(shortPath(page.address())) + " ↗](<" + page.address() + ">) | " + cell(page.reason())
                        + " | " + page.runsInARow() + " |");
            }
            int more = board.unreadPages() - board.unread().size();
            if (more > 0) {
                line();
                line("And " + more + " more, asked for no longer than these.");
            }
            line();
            line("</details>");
            line();
        }
    }

    // An address as its path: the host is the board's, and a query only pins the locale.
    private static String shortPath(String address) {
        String path = address.replaceFirst("^[a-z]+://[^/]+", "").replaceFirst("[?#].*$", "");
        return path.isEmpty() ? address : path;
    }

    // The hosts the links of copies led to (ADR-0026), folded: there are dozens, and most read one page or two.
    private void followed(List<Report.Followed> hosts, List<Reports.UnprocessedHost> unprocessed) {
        if (hosts.isEmpty() && unprocessed.isEmpty()) {
            return;
        }
        line("### Pages the copies link to");
        line();
        if (!hosts.isEmpty()) {
            followedHosts(hosts);
        }
        if (!unprocessed.isEmpty()) {
            line("Not processed in this run; their copies are as before:");
            line();
            for (Reports.UnprocessedHost host : unprocessed) {
                // As code: a failure quotes what it met, which may be a page's own markup.
                line("- " + code(host.host()) + " — " + code(host.reason()));
            }
            line();
        }
    }

    private void followedHosts(List<Report.Followed> hosts) {
        int pages = hosts.stream().mapToInt(Report.Followed::pages).sum();
        int described = hosts.stream().mapToInt(Report.Followed::described).sum();
        int closing = hosts.stream().mapToInt(Report.Followed::closing).sum();
        line(pages + " pages on " + hosts.size() + " hosts: " + described + " described their copy, " + closing
                + " said it is closed or may be.");
        line();
        line("<details><summary>Every host (" + hosts.size() + ")</summary>");
        line();
        line("| Host | Pages | Described | Closing | No answer | robots.txt |");
        line("|---|--:|--:|--:|--:|---|");
        for (Report.Followed host : hosts) {
            line("| " + cell(host.host()) + " | " + host.pages() + " | " + host.described() + " | " + host.closing()
                    + " | " + host.unanswered() + " | " + host.robots() + " |");
        }
        line();
        line("</details>");
        line();
    }

    private void proposals(List<Report.Proposal> proposals) {
        if (proposals.isEmpty()) {
            return;
        }
        line("### Boards the copies point to, not configured");
        line();
        line("An address names the board, so adding one is an entry in the company list, never a guess.");
        line();
        line("| ATS | Board | Copies | Example |");
        line("|---|---|--:|---|");
        for (Report.Proposal proposal : proposals) {
            line("| " + proposal.provider() + " | " + cell(proposal.slug()) + " | " + proposal.copies() + " | ["
                    + cell(proposal.slug()) + " ↗](" + proposal.example() + ") |");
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

    // A place or an arrangement another posting of the vacancy stated says where it was read: "hybrid (hipo.ro)".
    static String where(Vacancy vacancy) {
        List<String> cities =
                vacancy.values("city").stream().map(MarkdownReport::title).toList();
        String place = !cities.isEmpty()
                ? String.join(", ", cities) + from(vacancy, "city")
                : !vacancy.values("country").isEmpty()
                        ? String.join(", ", vacancy.values("country")) + from(vacancy, "country")
                        : "place ?";
        String arrangement = vacancy.attribute("work_arrangement");
        String how = arrangement.equals("unknown") ? "arrangement ?" : arrangement + from(vacancy, "work_arrangement");
        if (arrangement.equals("remote")) {
            List<String> scope = vacancy.values("remote_scope");
            return "remote"
                    + (scope.isEmpty() || scope.contains("unknown") ? "" : " (" + String.join(", ", scope) + ")")
                    + from(vacancy, "work_arrangement")
                    + (cities.isEmpty() ? "" : ", " + place);
        }
        return place + ", " + how;
    }

    private static String from(Vacancy vacancy, String attribute) {
        String source = vacancy.filledFrom().get(attribute);
        return source == null ? "" : " (" + source + ")";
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

    private static String code(String text) {
        return "`" + text.replace('`', '\'').replace("\n", " ") + "`";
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
