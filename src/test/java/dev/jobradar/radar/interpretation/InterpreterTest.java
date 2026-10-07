package dev.jobradar.radar.interpretation;

import static org.assertj.core.api.Assertions.assertThat;

import dev.jobradar.radar.interpretation.Interpretation.Attribute;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class InterpreterTest {

    private static final Interpreter INTERPRETER =
            new Interpreter(CommittedRules.attributes(), CommittedRules.dictionary());

    private static Interpretation read(
            String title, String description, List<String> locations, Map<String, String> fields) {
        return INTERPRETER.interpret(new PostingText(title, description, locations, Optional.empty(), fields));
    }

    private static Interpretation read(String title, String description) {
        return read(title, description, List.of(), Map.of());
    }

    @Test
    void findsSkillsOnWordBoundariesOnly() {
        Interpretation interpretation =
                read("Frontend Developer", "Strong JavaScript, a scalable design, and the rest of the stack.");

        // invariant 12: java is not in JavaScript, scala is not in scalable, REST is not "the rest".
        assertThat(interpretation.skills())
                .extracting(SkillMatcher.Mention::skill)
                .doesNotContain("java", "scala", "rest");
    }

    @Test
    void marksWhereASkillWasFoundAndCountsItsParent() {
        Interpretation interpretation = read("Senior Java Developer", "We run on OpenShift and expose REST APIs.");

        assertThat(interpretation.skills()).contains(new SkillMatcher.Mention("java", "java", true));
        assertThat(interpretation.skills())
                .extracting(SkillMatcher.Mention::skill)
                .contains("openshift", "kubernetes", "rest");
    }

    @Test
    void readsOneLevelAndFindsTwoContradictory() {
        assertThat(read("Senior Java Developer", "").effective(Attribute.SENIORITY))
                .isEqualTo("senior");
        assertThat(read("Senior Software Architect", "").effective(Attribute.SENIORITY))
                .isEqualTo("principal");
        // ADR-0018 §6: "Regular-Senior" is not first-match-wins, it is unknown.
        assertThat(read("Regular-Senior Java Developer", "").effective(Attribute.SENIORITY))
                .isEqualTo("unknown");
        assertThat(read("Java Developer", "You have 6+ years of experience.").effective(Attribute.SENIORITY))
                .isEqualTo("senior");
    }

    @Test
    void readsTheRoleFamilyAndStackFromTheTitle() {
        Interpretation backend = read("Java Developer", "");
        assertThat(backend.effective(Attribute.ROLE_FAMILY)).isEqualTo("backend");
        assertThat(backend.effective(Attribute.ROLE_STACK)).isEqualTo("jvm");

        Interpretation fullstack = read("Java & Angular Developer", "");
        assertThat(fullstack.effective(Attribute.ROLE_FAMILY)).isEqualTo("fullstack");
        assertThat(fullstack.effective(Attribute.ROLE_STACK)).isEqualTo("jvm");

        // ADR-0010 §1: a DevOps role with Java in its title is devops, not a java substring.
        assertThat(read("DevOps Engineer (Java, Spring, SQL)", "").effective(Attribute.ROLE_FAMILY))
                .isEqualTo("devops");
        assertThat(read("Account Executive", "").effective(Attribute.ROLE_FAMILY))
                .isEqualTo("other");
        assertThat(read("Software Engineer", "").effective(Attribute.ROLE_STACK))
                .isEqualTo("unknown");
        assertThat(read("Java / Python Developer", "").effective(Attribute.ROLE_STACK))
                .isEqualTo("unknown");
    }

    @Test
    void readsCitiesAndCountriesHoweverTheyAreWritten() {
        Interpretation interpretation =
                read("Java Developer", "", List.of("BUCURESTI ,, RO", "Cluj-Napoca, Cluj County, Romania"), Map.of());

        assertThat(interpretation.values(Attribute.CITY)).containsExactlyInAnyOrder("bucharest", "cluj-napoca");
        assertThat(interpretation.values(Attribute.COUNTRY)).containsExactly("RO");
    }

    @Test
    void takesTheProviderFieldBeforeTheText() {
        Interpretation interpretation =
                read("Java Developer", "Fully remote position.", List.of("Bucharest"), Map.of("workplace", "Hybrid"));

        assertThat(interpretation.effective(Attribute.WORK_ARRANGEMENT)).isEqualTo("hybrid");
        // The weaker candidate is kept beside it, so the conflict is visible (ADR-0018 §1).
        assertThat(interpretation.attributes())
                .filteredOn(derived -> derived.attribute() == Attribute.WORK_ARRANGEMENT)
                .extracting(Interpretation.Derived::value)
                .contains("hybrid", "remote");
    }

    @Test
    void takesAnArrangementTheTitleNamesBeforeAnyField() {
        Interpretation employers = read("Java Developer (Remote)", "", List.of(), Map.of("workplace", "Hybrid"));

        // ADR-0018 addendum of 2026-10-05: the title says what this posting is.
        assertThat(employers.effective(Attribute.WORK_ARRANGEMENT)).isEqualTo("remote");
    }

    @Test
    void takesTheFieldOfABoardOfManyEmployersLast() {
        PostingText copy = new PostingText(
                "Java Developer",
                "A remote position with a team in Bucharest.",
                List.of("Bucuresti"),
                Optional.empty(),
                Map.of("workplace", "on-site"),
                Optional.empty(),
                true);
        PostingText silent = new PostingText(
                "Java Developer",
                "",
                List.of("Bucuresti"),
                Optional.empty(),
                Map.of("workplace", "on-site"),
                Optional.empty(),
                true);

        // An aggregator states on-site for postings that say nothing: its words come after the posting's own.
        assertThat(INTERPRETER.interpret(copy).effective(Attribute.WORK_ARRANGEMENT))
                .isEqualTo("remote");
        assertThat(INTERPRETER.interpret(silent).effective(Attribute.WORK_ARRANGEMENT))
                .as("still its word when nothing else speaks: unknown only when nothing does")
                .isEqualTo("onsite");
    }

    @Test
    void readsNoArrangementFromAHybridThatIsNotOne() {
        // "Hybrid cloud" says nothing of where the work is done; "hybrid or remote" offers both, and so decides
        // nothing.
        assertThat(read("Principal Architect", "Agile or hybrid delivery models, and a hybrid cloud.")
                        .effective(Attribute.WORK_ARRANGEMENT))
                .isEqualTo("unknown");
        assertThat(read("Senior Software Engineer", "We offer hybrid or remote work, up to two hours from GMT+2.")
                        .effective(Attribute.WORK_ARRANGEMENT))
                .isEqualTo("unknown");
        assertThat(read("Senior Software Engineer", "A hybrid role, three days in the office.")
                        .effective(Attribute.WORK_ARRANGEMENT))
                .isEqualTo("hybrid");
    }

    @Test
    void takesARemoteBoardsFieldAtItsWord() {
        PostingText remote = new PostingText(
                "Frontend Engineer",
                "Interviews are conducted via virtual meetings and onsite.",
                List.of(),
                Optional.empty(),
                Map.of("workplace", "remote"),
                Optional.empty(),
                true);

        // Only a board's default, "on-site", comes after the posting's words; a remote board vouches for "remote".
        assertThat(INTERPRETER.interpret(remote).effective(Attribute.WORK_ARRANGEMENT))
                .isEqualTo("remote");
    }

    @Test
    void opensARemotePostingToTheCountriesOfItsRegion() {
        Interpretation interpretation =
                read("Java Developer", "", List.of("Remote - EMEA"), Map.of("workplace", "remote"));

        assertThat(interpretation.values(Attribute.REMOTE_SCOPE)).contains("europe", "RO");
        assertThat(read("Java Developer", "", List.of("Remote"), Map.of("workplace", "remote"))
                        .values(Attribute.REMOTE_SCOPE))
                .containsExactly("unknown");
    }

    @Test
    void takesAFixedTermInTheTextOverAProvidersFullTime() {
        Interpretation interpretation = read(
                "Java Developer", "This is a 12-month contract.", List.of(), Map.of("employment_type", "FULL_TIME"));

        assertThat(interpretation.effective(Attribute.EMPLOYMENT_TYPE)).isEqualTo("fixed_term");
        assertThat(read("Java Developer", "", List.of(), Map.of("employment_type", "Full-time"))
                        .effective(Attribute.EMPLOYMENT_TYPE))
                .isEqualTo("permanent");
    }

    @Test
    void requiresALanguageOnlyWhereThePostingSaysSo() {
        assertThat(read("Java Developer", "Fluent German is required.").values(Attribute.LANGUAGE_REQUIREMENT))
                .containsExactly("de");
        assertThat(read("Java Developer", "German would be an advantage.").values(Attribute.LANGUAGE_REQUIREMENT))
                .isEmpty();
        assertThat(read("Java Developer with French", "").values(Attribute.LANGUAGE_REQUIREMENT))
                .containsExactly("fr");
    }

    @Test
    void readsAStackFromTheSkillsAPostingAsksFor() {
        Interpretation fullstack = read(
                "Senior Full-Stack Engineer",
                "You will build services in Java with Spring Boot and JPA, and screens in React and TypeScript.");
        // ADR-0018 addendum of 2026-10-02: the backend's skills decide, the frontend's beside them do not outweigh.
        assertThat(fullstack.effective(Attribute.ROLE_STACK)).isEqualTo("jvm");

        assertThat(read("Software Engineer", "Our services run on Java and Spring Boot.")
                        .effective(Attribute.ROLE_STACK))
                .isEqualTo("jvm");
        assertThat(read("Software Engineer", "Some Java would help.").effective(Attribute.ROLE_STACK))
                .as("one skill is not enough to tell")
                .isEqualTo("unknown");
        assertThat(read("Software Engineer", "Java and Spring Boot, or Python with Django and FastAPI.")
                        .effective(Attribute.ROLE_STACK))
                .as("neither stack leads by enough")
                .isEqualTo("unknown");
    }

    @Test
    void readsYearsOnlyFromASentenceAboutExperience() {
        assertThat(read(
                                "Java Developer",
                                "With nearly 80 years of history we lead the market. You have 5+ years of experience.")
                        .effective(Attribute.SENIORITY))
                .isEqualTo("senior");
        assertThat(read("Java Developer", "With nearly 80 years of history we lead the market.")
                        .effective(Attribute.SENIORITY))
                .as("a company's age is not an experience requirement")
                .isEqualTo("unknown");
        assertThat(read("Java Developer", "Experience: 2-4 years in backend development.")
                        .effective(Attribute.SENIORITY))
                .isEqualTo("mid");
    }

    @Test
    void placesAPostingAbroadByItsCityItsCountryOrItsAddress() {
        Interpretation prague =
                read("Senior Software Engineer", "", List.of("Hlavní město Praha, Czech Republic"), Map.of());
        assertThat(prague.values(Attribute.CITY)).containsExactly("prague");
        assertThat(prague.values(Attribute.COUNTRY)).containsExactly("CZ");
        assertThat(read("Kundenberater", "", List.of("Graz, Österreich"), Map.of())
                        .values(Attribute.COUNTRY))
                .containsExactly("AT");

        Interpretation addressed = INTERPRETER.interpret(new PostingText(
                "Backend Engineer",
                "",
                List.of(),
                Optional.empty(),
                Map.of(),
                Optional.of("https://careers.example.org/job/backend-engineer-in-barcelona-jid-744000146437529/")));
        assertThat(addressed.values(Attribute.CITY)).containsExactly("barcelona");
        assertThat(addressed.values(Attribute.COUNTRY)).containsExactly("ES");
        assertThat(addressed.evidence(Attribute.CITY).orElseThrow().high())
                .as("an address is the weakest place to read a place from")
                .isFalse();
    }

    @Test
    void readsASpanishPostingByTheWordsOnlySpanishUses() {
        // A remote board's copy: Spanish throughout, its most frequent words — de, en, la, un — shared with Romanian,
        // French and Portuguese, so they count for none of them.
        String spanish = String.join(
                " ",
                "Desarrollador/a Senior Java. Sobre la oportunidad: estamos en búsqueda de un/a desarrollador/a senior",
                "Java para integrarse a un proyecto internacional de alto impacto. La posición es 100% en español,",
                "bajo modalidad contractor y remota desde LATAM. Objetivo del cargo: diseñar, desarrollar e",
                "implementar soluciones backend robustas y escalables en Java, asegurando calidad, rendimiento y",
                "cumplimiento de buenas prácticas en entornos empresariales. Responsabilidades: desarrollar y mantener",
                "aplicaciones backend en Java, diseñar e implementar APIs RESTful, participar en el diseño de",
                "arquitectura. Requisitos: experiencia comprobable con Java y Spring Boot, trabajo en equipo.");

        assertThat(read("DESARROLLADOR BACKEND JAVA", spanish).values(Attribute.LANGUAGE_REQUIREMENT))
                .containsExactly("es");
    }

    @Test
    void readsTheLanguageAPostingIsWrittenIn() {
        String czech = String.join(
                " ",
                "Hledáme seniorního softwarového inženýra, který se připojí k našemu týmu v Praze.",
                "Budete pracovat na vývoji aplikací pro tisíce klientů banky a podílet se na návrhu architektury.",
                "Nabízíme práci ve stabilní společnosti, flexibilní pracovní dobu a možnost práce z domova.",
                "Pokud máte zkušenosti s vývojem v jazyce Java a chcete se dále rozvíjet, ozvěte se nám.",
                "Jsme tým, který si váží otevřené komunikace, a nabídky, které jsou pro vás jako stvořené.");
        String english = String.join(
                " ",
                "We are looking for a senior Java engineer to join our payments team in Bucharest.",
                "You will design and build services that process millions of transactions,",
                "work with product owners on the roadmap, and help the team grow.",
                "We offer a hybrid model, private health care and a learning budget.",
                "If you have five years of experience with Java and Spring, we would like to hear from you.");
        String both = "Cautam un economist pentru echipa noastra din Bucuresti. Vei lucra cu colegii din departamentul"
                + " financiar si vei pregati rapoarte lunare pentru conducere. We are an international insurer and you"
                + " will work with colleagues from Germany and France on reporting, so English is used every day in"
                + " this role and in the team. Cunostinte de contabilitate sunt necesare pentru acest rol si"
                + " experienta in asigurari este un avantaj.";

        assertThat(read("Senior Software Engineer", czech).values(Attribute.LANGUAGE_REQUIREMENT))
                .containsExactly("cs");
        assertThat(read("Senior Java Engineer", english).values(Attribute.LANGUAGE_REQUIREMENT))
                .containsExactly("en");
        assertThat(read("Economist", both).values(Attribute.LANGUAGE_REQUIREMENT))
                .as("a text partly in English is not written in another language alone")
                .isEmpty();
        assertThat(read("Java Developer", "Java, Spring, Kafka.").values(Attribute.LANGUAGE_REQUIREMENT))
                .as("too few words to tell")
                .isEmpty();
    }

    @Test
    void saysUnknownWhenNothingSays() {
        Interpretation interpretation = read("Engineer", "");

        assertThat(interpretation.effective(Attribute.WORK_ARRANGEMENT)).isEqualTo("unknown");
        assertThat(interpretation.effective(Attribute.EMPLOYMENT_TYPE)).isEqualTo("unknown");
    }
}
