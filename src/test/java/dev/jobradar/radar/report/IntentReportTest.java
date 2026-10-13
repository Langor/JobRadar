package dev.jobradar.radar.report;

import static org.assertj.core.api.Assertions.assertThat;

import dev.jobradar.harvest.run.RunId;
import dev.jobradar.radar.interpretation.EmploymentType;
import dev.jobradar.radar.interpretation.RoleFamily;
import dev.jobradar.radar.interpretation.RuleSetVersionId;
import dev.jobradar.radar.interpretation.WorkArrangement;
import dev.jobradar.radar.person.IntentFile;
import dev.jobradar.radar.person.Intents;
import dev.jobradar.radar.person.SourceSelection;
import dev.jobradar.radar.posting.PostingId;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

class IntentReportTest {

    private static final Instant NOW = Instant.parse("2026-09-30T12:00:00Z");
    private static final RuleSetVersionId PROFILE = new RuleSetVersionId(7);
    private static final AtomicLong IDS = new AtomicLong();

    private static final Intents.Intent CITY = new Intents.Intent(
            1,
            "city-office",
            new IntentFile.Criteria(
                    List.of("RO"),
                    List.of("bucharest"),
                    List.of(WorkArrangement.ONSITE, WorkArrangement.HYBRID),
                    List.of(),
                    List.of(EmploymentType.PERMANENT),
                    List.of(RoleFamily.BACKEND),
                    List.of("en")),
            PROFILE,
            30,
            SourceSelection.BY_SCOPE,
            Optional.empty());

    private static final Intents.Intent REMOTE = new Intents.Intent(
            2,
            "remote-home",
            new IntentFile.Criteria(
                    List.of(),
                    List.of(),
                    List.of(WorkArrangement.REMOTE),
                    List.of("RO"),
                    List.of(),
                    List.of(),
                    List.of()),
            PROFILE,
            30,
            SourceSelection.BY_SCOPE,
            Optional.of(new RunId(5)));

    @Test
    void placesEachVacancyInExactlyOneSection() {
        Vacancy match = vacancy(
                "Senior Java Developer",
                20,
                Map.of(
                        "city",
                        "bucharest",
                        "country",
                        "RO",
                        "work_arrangement",
                        "hybrid",
                        "seniority",
                        "senior",
                        "role_family",
                        "backend",
                        "role_stack",
                        "jvm"));
        Vacancy look = vacancy(
                "Software Engineer",
                15,
                Map.of(
                        "country",
                        "RO",
                        "work_arrangement",
                        "onsite",
                        "seniority",
                        "senior",
                        "role_family",
                        "backend",
                        "role_stack",
                        "unknown"));
        Vacancy remote = vacancy(
                "Senior Java Developer",
                25,
                Map.of(
                        "country",
                        "RO",
                        "work_arrangement",
                        "remote",
                        "seniority",
                        "senior",
                        "role_family",
                        "backend",
                        "role_stack",
                        "jvm",
                        "remote_scope",
                        "RO"));
        Vacancy elsewhere = vacancy(
                "Senior Java Developer",
                25,
                Map.of(
                        "country",
                        "NL",
                        "work_arrangement",
                        "hybrid",
                        "seniority",
                        "senior",
                        "role_family",
                        "backend",
                        "role_stack",
                        "jvm"));
        Vacancy frontend = vacancy(
                "React Developer",
                3,
                Map.of(
                        "country",
                        "RO",
                        "work_arrangement",
                        "hybrid",
                        "seniority",
                        "senior",
                        "role_family",
                        "frontend",
                        "role_stack",
                        "javascript"));

        IntentReport report = IntentReport.of(CITY, List.of(match, look, remote, elsewhere, frontend), NOW);

        assertThat(report.matches()).extracting(placed -> placed.vacancy()).containsExactly(match);
        assertThat(report.look()).extracting(placed -> placed.vacancy()).containsExactly(look);
        assertThat(report.look().getFirst().reasons())
                .anySatisfy(reason -> assertThat(reason).startsWith("stack unknown"));
        assertThat(report.excluded()).extracting(placed -> placed.vacancy()).containsExactly(frontend);
        assertThat(report.outOfScope()).containsEntry("remote", 1).containsEntry("outside RO", 1);
    }

    @Test
    void showsAVacancyOfUnknownLevelOrHighScoreAmongTheMatches() {
        Intents.Intent vouching = new Intents.Intent(
                4,
                "city-office",
                CITY.criteria(),
                PROFILE,
                30,
                SourceSelection.BY_SCOPE,
                Optional.empty(),
                Optional.empty(),
                OptionalInt.of(10));
        Map<String, String> known = Map.of(
                "city",
                "bucharest",
                "country",
                "RO",
                "work_arrangement",
                "hybrid",
                "seniority",
                "senior",
                "role_family",
                "backend",
                "role_stack",
                "jvm");
        Map<String, String> levelUnknown = new HashMap<>(known);
        levelUnknown.put("seniority", "unknown");
        Map<String, String> stackUnknown = new HashMap<>(known);
        stackUnknown.put("role_stack", "unknown");
        Vacancy noLevel = vacancy("Java Developer", 7, levelUnknown);
        Vacancy strong = vacancy("Software Engineer", 21, stackUnknown);
        Vacancy weak = vacancy("Software Engineer", 4, stackUnknown);

        IntentReport report = IntentReport.of(vouching, List.of(noLevel, strong, weak), NOW);

        // ADR-0016 addendum of 2026-10-08: an unknown level asks for no look; an unknown stack does below the score
        // the intent trusts, and above it the vacancy is a match that says what it is a match without.
        assertThat(report.matches()).extracting(placed -> placed.vacancy()).containsExactly(strong, noLevel);
        assertThat(report.matches().getFirst().reasons())
                .singleElement()
                .asString()
                .startsWith("stack unknown");
        assertThat(report.matches().getLast().reasons()).isEmpty();
        assertThat(report.look()).extracting(placed -> placed.vacancy()).containsExactly(weak);
        assertThat(MarkdownReport.render(new Report(NOW, "Run 9.", List.of(), List.of(report), List.of())))
                .contains("[Software Engineer](#com-1) *new* *stack ?*")
                .contains("**A match by its score, though:** stack unknown");
    }

    @Test
    void asksForALookAtARemoteIntentsVacancyOfUnknownArrangementWhateverItsScore() {
        Intents.Intent vouching = new Intents.Intent(
                5,
                "remote-home",
                REMOTE.criteria(),
                PROFILE,
                30,
                SourceSelection.BY_SCOPE,
                Optional.empty(),
                Optional.empty(),
                OptionalInt.of(10));
        Vacancy office = vacancy(
                "Senior Java Developer",
                40,
                Map.of(
                        "city",
                        "iasi",
                        "country",
                        "RO",
                        "work_arrangement",
                        "unknown",
                        "seniority",
                        "senior",
                        "role_family",
                        "backend",
                        "role_stack",
                        "jvm"));

        IntentReport report = IntentReport.of(vouching, List.of(office), NOW);

        assertThat(report.look()).extracting(placed -> placed.vacancy()).containsExactly(office);
    }

    @Test
    void leavesAVacancyInTheCitiesOfTheIntentItYieldsToUnlessItIsRemote() {
        Intents.Intent yielding = new Intents.Intent(
                3,
                "remote-home",
                REMOTE.criteria(),
                PROFILE,
                30,
                SourceSelection.BY_SCOPE,
                Optional.empty(),
                Optional.of(new Intents.Yield("city-office", List.of("bucharest"))));
        Map<String, String> office = Map.of(
                "city",
                "bucharest",
                "country",
                "RO",
                "work_arrangement",
                "unknown",
                "seniority",
                "senior",
                "role_family",
                "backend",
                "role_stack",
                "jvm");
        Map<String, String> remote = new HashMap<>(office);
        remote.put("work_arrangement", "remote");
        remote.put("remote_scope", "RO");
        Map<String, String> cluj = new HashMap<>(office);
        cluj.put("city", "cluj-napoca");
        Vacancy inBucharest = vacancy("Senior Java Developer", 25, office);
        Vacancy remoteFromBucharest = vacancy("Senior Java Developer", 25, remote);
        Vacancy inCluj = vacancy("Senior Java Developer", 25, cluj);

        IntentReport report = IntentReport.of(yielding, List.of(inBucharest, remoteFromBucharest, inCluj), NOW);
        IntentReport city = IntentReport.of(CITY, List.of(inBucharest), NOW);

        assertThat(report.outOfScope()).containsEntry("in bucharest, left to city-office", 1);
        assertThat(report.matches()).extracting(placed -> placed.vacancy()).containsExactly(remoteFromBucharest);
        // Only the cities the other intent names: Cluj with its arrangement unknown is still looked at here.
        assertThat(report.look()).extracting(placed -> placed.vacancy()).containsExactly(inCluj);
        assertThat(city.matches()).extracting(placed -> placed.vacancy()).containsExactly(inBucharest);
    }

    @Test
    void keepsARemotePostingOpenToItsCountryAndCountsTheRest() {
        Vacancy open = vacancy(
                "Senior Java Developer",
                25,
                Map.of(
                        "work_arrangement",
                        "remote",
                        "remote_scope",
                        "europe",
                        "seniority",
                        "senior",
                        "role_family",
                        "backend",
                        "role_stack",
                        "jvm"));
        Vacancy closed = vacancy(
                "Senior Java Developer",
                25,
                Map.of(
                        "work_arrangement",
                        "remote",
                        "remote_scope",
                        "US",
                        "seniority",
                        "senior",
                        "role_family",
                        "backend",
                        "role_stack",
                        "jvm"));
        Vacancy unknownScope = vacancy(
                "Senior Java Developer",
                25,
                Map.of(
                        "work_arrangement",
                        "remote",
                        "remote_scope",
                        "unknown",
                        "seniority",
                        "senior",
                        "role_family",
                        "backend",
                        "role_stack",
                        "jvm"));

        IntentReport report = IntentReport.of(REMOTE, List.of(open, closed, unknownScope), NOW);

        // "europe" alone does not say Romania; the interpreter adds RO beside it when it does.
        assertThat(report.outOfScope()).containsEntry("remote, not open to RO", 2);
        assertThat(report.look()).extracting(placed -> placed.vacancy()).containsExactly(unknownScope);
    }

    @Test
    void excludesAPostingWrittenInALanguageTheIntentDoesNotWorkIn() {
        Map<String, String> czech = Map.of(
                "country",
                "RO",
                "work_arrangement",
                "hybrid",
                "seniority",
                "senior",
                "role_family",
                "backend",
                "role_stack",
                "jvm",
                "language_requirement",
                "cs");
        Map<String, String> english = new HashMap<>(czech);
        english.put("language_requirement", "en");

        IntentReport report = IntentReport.of(
                CITY,
                List.of(vacancy("Senior Software Engineer", 30, czech), vacancy("Senior Java Developer", 20, english)),
                NOW);

        assertThat(report.excluded())
                .singleElement()
                .satisfies(placed -> assertThat(placed.reasons()).containsExactly("requires the cs language"));
        assertThat(report.matches()).hasSize(1);
    }

    @Test
    void sendsAPostingWithoutADateToItsOwnSectionAndAnOldOneOut() {
        Map<String, String> fine = Map.of(
                "country",
                "RO",
                "work_arrangement",
                "hybrid",
                "seniority",
                "senior",
                "role_family",
                "backend",
                "role_stack",
                "jvm");
        Vacancy undated = new Vacancy(
                new PostingId(IDS.incrementAndGet()),
                "Java Developer",
                Optional.empty(),
                Optional.of("Example"),
                "feed:example",
                List.of(),
                Optional.empty(),
                NOW.minus(Duration.ofDays(2)),
                new RunId(9),
                attributes(fine),
                Map.of(),
                Map.of(PROFILE, scored(10)),
                List.of(),
                NOW,
                Optional.empty(),
                List.of());
        Vacancy old = new Vacancy(
                new PostingId(IDS.incrementAndGet()),
                "Java Developer",
                Optional.empty(),
                Optional.of("Example"),
                "feed:example",
                List.of(),
                Optional.of(NOW.minus(Duration.ofDays(45))),
                NOW.minus(Duration.ofDays(45)),
                new RunId(1),
                attributes(fine),
                Map.of(),
                Map.of(PROFILE, scored(10)),
                List.of(),
                NOW,
                Optional.empty(),
                List.of());

        IntentReport report = IntentReport.of(CITY, List.of(undated, old), NOW);

        assertThat(report.dateUnknown()).extracting(placed -> placed.vacancy()).containsExactly(undated);
        assertThat(report.outOfScope()).containsEntry("published more than 30 days ago", 1);
    }

    @Test
    void rendersCardsWithTheBreakdownAndTheSectionsAfterThem() {
        Vacancy match = vacancy(
                "Senior Java Developer",
                20,
                Map.of(
                        "city",
                        "bucharest",
                        "country",
                        "RO",
                        "work_arrangement",
                        "hybrid",
                        "seniority",
                        "senior",
                        "role_family",
                        "backend",
                        "role_stack",
                        "jvm"));
        Report report = new Report(
                NOW,
                "Run 9.",
                List.of(),
                List.of(IntentReport.of(CITY, List.of(match), NOW)),
                List.of(new Report.Coverage("feed:example", "Example", "ok full: complete", 1, 0, List.of())));

        String markdown = MarkdownReport.render(report);

        assertThat(markdown)
                .contains("## city-office")
                .contains("| 1 | 20 | [Senior Java Developer](#com-1) *new* | Example | Bucharest, hybrid |")
                .contains("**Core skills +20:** Java (in the title)")
                .contains("### Needs a look")
                .contains("### Publication date unknown")
                .contains("## Coverage");
    }

    private static Vacancy vacancy(String title, int score, Map<String, String> attributes) {
        return new Vacancy(
                new PostingId(IDS.incrementAndGet()),
                title,
                Optional.of("https://boards.example.org/" + IDS.get()),
                Optional.of("Example"),
                "feed:example",
                List.of(),
                Optional.of(NOW.minus(Duration.ofDays(3))),
                NOW.minus(Duration.ofDays(1)),
                new RunId(9),
                attributes(attributes),
                attributes.containsValue("unknown") ? Map.of("seniority", "nothing in the posting says") : Map.of(),
                Map.of(PROFILE, scored(score)),
                List.of(),
                NOW,
                Optional.empty(),
                List.of());
    }

    private static Map<String, List<String>> attributes(Map<String, String> single) {
        return single.entrySet().stream()
                .collect(Collectors.toMap(Map.Entry::getKey, entry -> List.of(entry.getValue())));
    }

    private static Vacancy.Scored scored(int total) {
        return new Vacancy.Scored(
                Optional.empty(),
                total,
                List.of(new Vacancy.Line("core", "java", "Java", total, Map.of("alias", "java", "in", "title"))));
    }
}
