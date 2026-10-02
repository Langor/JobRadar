package dev.jobradar.architecture;

import static com.tngtech.archunit.base.DescribedPredicate.describe;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.assignableTo;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideInAnyPackage;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.library.dependencies.SlicesRuleDefinition.slices;

import com.tngtech.archunit.base.DescribedPredicate;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.domain.JavaMember;
import com.tngtech.archunit.core.domain.JavaMethodCall;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchCondition;
import com.tngtech.archunit.lang.ConditionEvents;
import com.tngtech.archunit.lang.SimpleConditionEvent;
import dev.jobradar.JobRadarApplication;
import java.net.Socket;
import java.net.URL;
import java.net.URLConnection;
import java.nio.channels.SocketChannel;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.MonthDay;
import java.time.OffsetDateTime;
import java.time.OffsetTime;
import java.time.Year;
import java.time.YearMonth;
import java.time.ZonedDateTime;
import java.util.Calendar;
import java.util.Date;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import javax.net.SocketFactory;

/**
 * The dependency rules of ADR-0011 and the injected clock of invariant 9, as executable checks. What each rule
 * covers, and which parts live in SourceVocabularyTest and ForeignKeyDirectionTest instead, is recorded in the
 * ADR-0011 addendum.
 */
@AnalyzeClasses(packages = "dev.jobradar", importOptions = ImportOption.DoNotIncludeTests.class)
class ArchitectureRulesTest {

    private static final String HARVEST = "dev.jobradar.harvest..";
    private static final String RADAR = "dev.jobradar.radar..";
    private static final String FETCH = "dev.jobradar.harvest.fetch..";
    private static final String ADAPTERS = "dev.jobradar.radar.adapter..";
    private static final String WEB = "dev.jobradar.radar.web..";
    // The one class besides harvesting that may reach the network, to deliver a digest (ADR-0025).
    private static final String DELIVERY = "dev.jobradar.radar.notify.TelegramBotApi";

    // Anything that could open a connection to a third-party host. The typed Elasticsearch client is absent
    // on purpose, because Boot builds it for the system's own index; its low-level client, which could be
    // pointed at any host, is on the list.
    private static final DescribedPredicate<JavaClass> NETWORK_CLIENTS = resideInAnyPackage(
                    "java.net.http..",
                    "org.springframework.web.client..",
                    "org.springframework.web.reactive.function.client..",
                    "org.springframework.http.client..",
                    "org.apache.hc.client5..",
                    "org.apache.http.client..",
                    "okhttp3..",
                    "org.eclipse.jetty.client..",
                    "reactor.netty.http.client..",
                    "co.elastic.clients.transport.rest5_client.low_level..")
            .or(assignableTo(URLConnection.class))
            .or(assignableTo(Socket.class))
            .or(assignableTo(SocketChannel.class))
            .or(assignableTo(SocketFactory.class))
            .as("a network client");

    private static final Set<String> TYPES_WHOSE_NOW_READS_THE_SYSTEM_CLOCK = Stream.of(
                    Instant.class,
                    LocalDate.class,
                    LocalDateTime.class,
                    LocalTime.class,
                    MonthDay.class,
                    OffsetDateTime.class,
                    OffsetTime.class,
                    Year.class,
                    YearMonth.class,
                    ZonedDateTime.class)
            .map(Class::getName)
            .collect(Collectors.toUnmodifiableSet());

    @ArchTest
    void harvestingDependsOnNoDomainPackage(JavaClasses imported) {
        noClasses()
                .that()
                .resideInAPackage(HARVEST)
                .should()
                .dependOnClassesThat()
                .resideInAPackage(RADAR)
                .because("Harvesting is domain-agnostic (ADR-0001, ADR-0011 rule 1)")
                .check(imported);
    }

    @ArchTest
    void providerNamesLiveOnlyInAdapters(JavaClasses imported) {
        classes()
                .that()
                .resideOutsideOfPackage(ADAPTERS)
                .should(notUseAProviderName())
                .because("provider knowledge belongs to adapters (ADR-0002, ADR-0011 rule 3)")
                .check(imported);
    }

    @ArchTest
    void onlyHarvestFetchAndDeliveryReachTheNetwork(JavaClasses imported) {
        noClasses()
                .that()
                .resideOutsideOfPackage(FETCH)
                .and()
                .doNotHaveFullyQualifiedName(DELIVERY)
                .should()
                .dependOnClassesThat(NETWORK_CLIENTS)
                .orShould()
                .callMethod(URL.class, "openStream")
                .because("politeness, robots.txt and host limits hold only if nothing else reaches third-party"
                        + " hosts (invariant 1, ADR-0011 rule 4); delivery is the one named exception (ADR-0025)")
                .check(imported);
    }

    @ArchTest
    void theDeliveryClientKnowsNothingOfHarvesting(JavaClasses imported) {
        noClasses()
                .that()
                .haveFullyQualifiedName(DELIVERY)
                .should()
                .dependOnClassesThat()
                .resideInAPackage(HARVEST)
                .because("delivery is not harvesting: no archive, no politeness, no robots.txt (ADR-0025)")
                .check(imported);
    }

    @ArchTest
    void nothingDependsOnTheWebLayer(JavaClasses imported) {
        noClasses()
                .that()
                .resideOutsideOfPackage(WEB)
                .should()
                .dependOnClassesThat()
                .resideInAPackage(WEB)
                .because("the web layer is a leaf (ADR-0011 rule 5)")
                .check(imported);
    }

    @ArchTest
    void domainPackagesAreFreeOfCycles(JavaClasses imported) {
        // Most domain packages are still empty, and ArchUnit cannot tell an empty package from a misspelled
        // pattern. PackageLayoutTest pins the package names, so an empty result is acceptable here.
        slices().matching("dev.jobradar.radar.(*)..")
                .should()
                .beFreeOfCycles()
                .because("ADR-0011 rule 5")
                .allowEmptyShould(true)
                .check(imported);
    }

    @ArchTest
    void timeIsNeverReadStatically(JavaClasses imported) {
        noClasses()
                .should()
                .callMethodWhere(describe("a read of the system clock", ArchitectureRulesTest::readsTheSystemClock))
                .orShould()
                .callConstructor(Date.class)
                .because("time is an injected Clock (invariant 9)")
                .check(imported);
    }

    @ArchTest
    void onlyTheApplicationBuildsTheClock(JavaClasses imported) {
        noClasses()
                .that()
                .doNotHaveFullyQualifiedName(JobRadarApplication.class.getName())
                .should()
                .callMethod(Clock.class, "systemUTC")
                .orShould()
                .callMethod(Clock.class, "systemDefaultZone")
                .because("every rule receives the one Clock bean (invariant 9)")
                .check(imported);
    }

    private static boolean readsTheSystemClock(JavaMethodCall call) {
        var target = call.getTarget();
        if (!target.getRawParameterTypes().isEmpty()) {
            return false;
        }
        String owner = target.getOwner().getName();
        return switch (target.getName()) {
            case "now" -> TYPES_WHOSE_NOW_READS_THE_SYSTEM_CLOCK.contains(owner);
            case "currentTimeMillis" -> owner.equals(System.class.getName());
            case "getInstance" -> owner.equals(Calendar.class.getName());
            default -> false;
        };
    }

    private static ArchCondition<JavaClass> notUseAProviderName() {
        return new ArchCondition<>("not use a provider name in a class, field or method name") {
            @Override
            public void check(JavaClass javaClass, ConditionEvents events) {
                Stream.of(
                                Stream.of(javaClass.getName()),
                                javaClass.getFields().stream().map(JavaMember::getName),
                                javaClass.getMethods().stream().map(JavaMember::getName))
                        .flatMap(names -> names)
                        .filter(name -> !Vocabulary.PROVIDERS.findIn(name).isEmpty())
                        .distinct()
                        .forEach(name -> events.add(SimpleConditionEvent.violated(
                                javaClass, javaClass.getName() + " names a provider in " + name)));
            }
        };
    }
}
