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
    void tellsAnotherKindOfEngineerByTheNounOfTheRole() {
        // ADR-0018 addendum of 2026-11-16: titles that asked for a look in run 35 with "role unknown".
        assertThat(family("High Voltage Primary Engineer")).isEqualTo("other");
        assertThat(family("Senior SCADA Commissioning Engineer (Power Systems)"))
                .isEqualTo("other");
        assertThat(family("Aerospace Stress Engineer")).isEqualTo("other");
        assertThat(family("Service Now Developer")).isEqualTo("other");
        assertThat(family("Corporate Presales Engineer")).isEqualTo("other");
        assertThat(family("Looker and Tableau Developer")).isEqualTo("data");
        assertThat(family("Voice & Data Core NOC Engineer")).isEqualTo("devops");
        assertThat(family("Team Lead, Software Development")).isEqualTo("backend");

        // The name of a field is no such noun: a role is not set apart for the industry it serves.
        assertThat(family("Senior Design Engineer Aerospace")).isEqualTo("unknown");
        assertThat(family("Java Developer, Manufacturing Systems")).isEqualTo("backend");
    }

    @Test
    void aLanguageInTheTitleOutranksTheWordOfAnotherKindOfRole() {
        Interpretation onSap = read("Senior SAP CAP Java Developer", "");

        // The owner's decision of 2026-11-16: seven such postings were excluded by their role.
        assertThat(onSap.effective(Attribute.ROLE_FAMILY)).isEqualTo("backend");
        assertThat(onSap.effective(Attribute.ROLE_STACK)).isEqualTo("jvm");
        assertThat(onSap.attributes())
                .filteredOn(derived -> derived.attribute() == Attribute.ROLE_FAMILY)
                .extracting(Interpretation.Derived::value)
                .as("the word that lost is kept beside the value")
                .containsExactly("backend", "other");
        assertThat(family("Senior Java & SAP Commerce Engineer")).isEqualTo("backend");

        // The other families keep their place, and only a language counts: ABAP is SAP's own, and a frontend
        // stack alone decides nothing.
        assertThat(family("Data Engineer (Java)")).isEqualTo("data");
        assertThat(family("SAP ABAP Developer")).isEqualTo("other");
        assertThat(family("SAP Fiori JavaScript Consultant")).isEqualTo("other");
    }

    private static String family(String title) {
        return read(title, "").effective(Attribute.ROLE_FAMILY);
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
    void narrowsABoardsWorldwideByWhereTheDescriptionSaysTheRoleMayBeTaken() {
        Map<String, String> worldwide = Map.of("workplace", "remote", "remote_scope", "Worldwide");

        // ADR-0018 addendum of 2026-10-08: the posting's own words narrow a board's "Worldwide".
        assertThat(read("Senior Java Developer", "A contractor role, remote from LATAM.", List.of(), worldwide)
                        .values(Attribute.REMOTE_SCOPE))
                .containsExactly("latam");
        assertThat(read("Senior Java Developer", "This position is US only.", List.of(), worldwide)
                        .values(Attribute.REMOTE_SCOPE))
                .containsExactly("US");
        assertThat(read("Senior Java Developer", "We are headquartered in the US and love it.", List.of(), worldwide)
                        .values(Attribute.REMOTE_SCOPE))
                .as("a place that says nothing of the role's reach is not read")
                .containsExactly("worldwide");
        assertThat(read("Senior Java Developer", "Tell us only what you want.", List.of(), worldwide)
                        .values(Attribute.REMOTE_SCOPE))
                .as("a pronoun is not a country")
                .containsExactly("worldwide");
        // Postings of the archive: a benefit, who the clients are, where the staff sits, who must move, who skips a
        // check.
        assertThat(read(
                                "Senior Software Engineer",
                                "Benefits and 401k match (US only). We employ in the US and contract worldwide.",
                                List.of(),
                                worldwide)
                        .values(Attribute.REMOTE_SCOPE))
                .containsExactly("worldwide");
        assertThat(read("Senior Java Developer", "Working directly with UK/US based clients.", List.of(), worldwide)
                        .values(Attribute.REMOTE_SCOPE))
                .containsExactly("worldwide");
        assertThat(read(
                                "Senior Java Developer",
                                "We have 45 team members in sales and marketing based in the U.S. and more in Europe.",
                                List.of(),
                                worldwide)
                        .values(Attribute.REMOTE_SCOPE))
                .containsExactly("worldwide");
        assertThat(read(
                                "Principal Architect",
                                "Candidates located in Russia or Belarus will need to relocate first.",
                                List.of(),
                                worldwide)
                        .values(Attribute.REMOTE_SCOPE))
                .containsExactly("worldwide");
        assertThat(read(
                                "Senior Software Developer",
                                "Candidates residing in the Netherlands are excluded from the credit check.",
                                List.of(),
                                worldwide)
                        .values(Attribute.REMOTE_SCOPE))
                .containsExactly("worldwide");
    }

    @Test
    void readsAScopeTheBoardDoesNotStateAndDoubtsOneItContradicts() {
        assertThat(read(
                                "Java Developer",
                                "Fully remote, but you must be based in Romania.",
                                List.of("Remote"),
                                Map.of("workplace", "remote"))
                        .values(Attribute.REMOTE_SCOPE))
                .containsExactly("RO");
        assertThat(read(
                                "Java Developer",
                                "Удаленно из Европы, гибкий график.",
                                List.of("Belgrade, Serbia"),
                                Map.of("workplace", "remote"))
                        .values(Attribute.REMOTE_SCOPE))
                .contains("europe", "RO");
        assertThat(read(
                                "Java Developer",
                                "Applicants must be located in the United States.",
                                List.of("Remote - EMEA"),
                                Map.of("workplace", "remote"))
                        .values(Attribute.REMOTE_SCOPE))
                .as("a board and a description with nothing in common: unknown, for a human look")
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
                .as("the only stack a posting names is its stack, however few of its skills")
                .isEqualTo("jvm");
        assertThat(read("Software Engineer", "Our services are written in Go (Golang).")
                        .effective(Attribute.ROLE_STACK))
                .as("a stack of one skill can be read at all")
                .isEqualTo("go");
        assertThat(read("Software Engineer", "Java, or Python and C#.").effective(Attribute.ROLE_STACK))
                .as("several stacks named once each: none leads")
                .isEqualTo("unknown");
        assertThat(read("Software Engineer", "Java and Spring Boot, or Python with Django and FastAPI.")
                        .effective(Attribute.ROLE_STACK))
                .as("neither stack leads by enough")
                .isEqualTo("unknown");
    }

    @Test
    void readsASoftwareEngineerAsBackendUnlessBuiltInAFrontendStack() {
        // The owner's decision of 2026-10-08: such a title builds the backend unless the posting says otherwise.
        assertThat(read("Sr. Software Engineer - Charlotte AI", "").effective(Attribute.ROLE_FAMILY))
                .isEqualTo("backend");
        assertThat(read("Software Development Engineer II", "Python and Go.").effective(Attribute.ROLE_FAMILY))
                .isEqualTo("backend");
        assertThat(read("Software Engineer", "Screens in React, Angular and TypeScript.")
                        .effective(Attribute.ROLE_FAMILY))
                .isEqualTo("frontend");
        assertThat(read("Frontend Software Engineer", "").effective(Attribute.ROLE_FAMILY))
                .as("a family the title names comes first")
                .isEqualTo("frontend");
        assertThat(read("Engineer II", "").effective(Attribute.ROLE_FAMILY))
                .as("a bare engineer is not a software engineer")
                .isEqualTo("unknown");
        assertThat(read("Engineer II", "Services in Java.").effective(Attribute.ROLE_FAMILY))
                .isEqualTo("backend");
    }

    @Test
    void readsEngineersOfOtherKindsAsOtherRoles() {
        assertThat(read("Senior Structural Engineer", "").effective(Attribute.ROLE_FAMILY))
                .isEqualTo("other");
        assertThat(read("Plumbing and Fire Suppression Principal Engineer", "").effective(Attribute.ROLE_FAMILY))
                .isEqualTo("other");
        assertThat(read("Cyber Security Engineer in Projects", "").effective(Attribute.ROLE_FAMILY))
                .isEqualTo("other");
        assertThat(read("Business Developer Accessories", "").effective(Attribute.ROLE_FAMILY))
                .isEqualTo("other");
        assertThat(read("DevSecOps Engineer", "").effective(Attribute.ROLE_FAMILY))
                .isEqualTo("devops");
        assertThat(read("Senior Backend Engineer, Security", "").effective(Attribute.ROLE_FAMILY))
                .as("the backend named first still wins")
                .isEqualTo("backend");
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
        assertThat(read("Java Developer", "Опыт коммерческой разработки от 3 до 5 лет.")
                        .effective(Attribute.SENIORITY))
                .isEqualTo("mid");
        assertThat(read("Java Developer", "Опыт работы на Java от 5 лет.").effective(Attribute.SENIORITY))
                .isEqualTo("senior");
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
        // French and Portuguese, so each counts for all of them, split between them.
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
    void readsRussianAndKeepsTheLanguagesBesideItApart() {
        String russian = String.join(
                " ",
                "Мы ищем опытного Java-разработчика в нашу команду, которая создаёт платёжные сервисы для банков.",
                "Что нужно делать: разрабатывать и поддерживать микросервисы на Java и Spring Boot, участвовать в",
                "проектировании архитектуры, проводить код-ревью. Требования: опыт коммерческой разработки от 5 лет,",
                "знание PostgreSQL и Kafka, умение работать в команде. Мы предлагаем удалённую работу из любой страны",
                "Европы, гибкий график и оплату по договору. Если вам это интересно, будем рады вашему отклику.");
        String ukrainian = String.join(
                " ",
                "Ми шукаємо досвідченого Java-розробника до нашої команди, яка створює платіжні сервіси для банків.",
                "Що потрібно робити: розробляти та підтримувати мікросервіси на Java і Spring Boot, брати участь у",
                "проєктуванні архітектури, проводити код-рев'ю. Вимоги: досвід комерційної розробки від 5 років,",
                "знання PostgreSQL та Kafka, вміння працювати в команді. Ми пропонуємо віддалену роботу з будь-якої",
                "країни Європи, гнучкий графік та оплату за договором. Якщо вам це цікаво, будемо раді відгуку.");
        String bulgarian = String.join(
                " ",
                "Търсим опитен Java разработчик за нашия екип, който създава платежни услуги за банки.",
                "Какво ще правиш: ще разработваш и поддържаш микроуслуги на Java и Spring Boot, ще участваш в",
                "проектирането на архитектурата и ще правиш преглед на кода. Изисквания: опит в разработката от",
                "поне пет години, познаване на PostgreSQL и Kafka, умение да работиш в екип. Предлагаме работа от",
                "разстояние, гъвкаво работно време и възможност за развитие. Ако това ти е интересно, очакваме те.");

        assertThat(read("Java-разработчик", russian).values(Attribute.LANGUAGE_REQUIREMENT))
                .containsExactly("ru");
        assertThat(read("Java-розробник", ukrainian).values(Attribute.LANGUAGE_REQUIREMENT))
                .as("Ukrainian is not Russian")
                .containsExactly("uk");
        assertThat(read("Java разработчик", bulgarian).values(Attribute.LANGUAGE_REQUIREMENT))
                .as("nor is Bulgarian")
                .containsExactly("bg");
    }

    @Test
    void readsATextInEnglishAndAnotherLanguageAsNeitherAlone() {
        String both = String.join(
                " ",
                "Estamos buscando uma pessoa curiosa e com muita vontade de aprender para fazer parte do nosso time de",
                "Finanças. Essa é uma ótima oportunidade para quem quer crescer na área e ter contato com a operação.",
                "We are looking for a curious finance intern who wants to learn with us and grow in the team. You will",
                "support the monthly close, prepare reports for the region and work with colleagues from all of our",
                "offices, so this is a great opportunity to learn how a finance team works in a growing company.");

        assertThat(read("Estagiário de Finanças", both).values(Attribute.LANGUAGE_REQUIREMENT))
                .isEmpty();

        // The owner's decision of 2026-10-08: a posting in Russian beside Romanian is not set apart for Romanian,
        // though Romanian leads; a requirement it states still would be.
        String russianAndRomanian = String.join(
                " ",
                "Cautam un dezvoltator Java pentru echipa noastra din Bucuresti, care sa lucreze cu colegii din",
                "departamentul de plati si sa construiasca servicii noi pentru clientii bancii. Vei lucra cu Java si",
                "Spring Boot, iar experienta in sisteme distribuite este un avantaj pentru acest rol si pentru echipa.",
                "Мы ищем Java-разработчика, который будет работать с нашей командой и создавать новые сервисы.");
        assertThat(read("Java Developer", russianAndRomanian).values(Attribute.LANGUAGE_REQUIREMENT))
                .isEmpty();
        assertThat(read("Java Developer", russianAndRomanian + " Fluent Romanian is required.")
                        .values(Attribute.LANGUAGE_REQUIREMENT))
                .containsExactly("ro");
    }

    @Test
    void readsSerbianInItsLatinScriptAndARequirementOfItInEnglish() {
        String serbian = String.join(
                " ",
                "Tražimo iskusnog Java programera koji će se pridružiti našem timu u Beogradu. Kao deo tima radićeš",
                "na razvoju sistema za plaćanja, a ukoliko imaš iskustva sa Spring Boot i Kafka tehnologijama, to je",
                "velika prednost. Nudimo rad od kuće, fleksibilno radno vreme i mogućnost napredovanja kroz rad na",
                "zanimljivim projektima. Ako želiš da budeš deo naše kompanije, pošalji prijavu sa svojim CV-jem.");
        String english = "We are looking for a senior Java engineer to join our payments team. You will build services"
                + " with Java and Spring Boot and work with colleagues across Europe. Fluent Serbian is required, as"
                + " the team and its customers speak it every day.";

        assertThat(read("Java programer", serbian).values(Attribute.LANGUAGE_REQUIREMENT))
                .containsExactly("sr");
        assertThat(read("Senior Java Engineer", english).values(Attribute.LANGUAGE_REQUIREMENT))
                .contains("sr");
    }

    @Test
    void readsARemotePostingPlacedInSerbiaAsOpenToSerbia() {
        Interpretation remote = read("Fullstack Developer", "", List.of("Remote (Serbia)"), Map.of());

        assertThat(remote.effective(Attribute.WORK_ARRANGEMENT)).isEqualTo("remote");
        assertThat(remote.values(Attribute.REMOTE_SCOPE)).containsExactly("RS");
        assertThat(read("Java Developer", "", List.of("Kragujevac, Srbija"), Map.of())
                        .values(Attribute.CITY))
                .containsExactly("kragujevac");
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
