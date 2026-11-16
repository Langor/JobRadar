package dev.jobradar.radar.scan;

import dev.jobradar.radar.interpretation.RuleSetVersionId;
import dev.jobradar.radar.market.MarketGate;
import dev.jobradar.radar.market.MarketGates;
import dev.jobradar.radar.market.MarketIndex;
import dev.jobradar.radar.market.MarketSlices;
import dev.jobradar.radar.person.Intents;
import dev.jobradar.radar.report.Reports;
import dev.jobradar.radar.scoring.ScoringProfile;
import dev.jobradar.radar.search.SearchUnavailable;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * The market section of a run's report: the flow of the last thirty days under the market gate, and each intent's
 * profile against it (ADR-0017). The slice is the market's and reads nothing of a person; which profiles to hold
 * against it is read here, from the intents, and given to the index by version (invariant 14).
 */
@Component
public class MarketSection {

    private static final Logger LOG = LoggerFactory.getLogger(MarketSection.class);
    private static final ZoneId ZONE = ZoneId.of("Europe/Bucharest");
    private static final int DAYS = 30;
    private static final int SKILLS_SHOWN = 20;
    // A skill a quarter of the market asks for is worth a profile's points; one that fewer than one in ten asks for is
    // a profile's own taste. Between the two nothing is said.
    private static final double OFTEN = 25.0;
    private static final double RARELY = 10.0;
    private static final int NAMED = 12;

    private final MarketSlices slices;
    private final MarketIndex index;
    private final MarketGates gates;
    private final RulesInForce rules;
    private final Intents intents;
    private final Clock clock;

    public MarketSection(
            MarketSlices slices,
            MarketIndex index,
            MarketGates gates,
            RulesInForce rules,
            Intents intents,
            Clock clock) {
        this.slices = slices;
        this.index = index;
        this.gates = gates;
        this.rules = rules;
        this.intents = intents;
        this.clock = clock;
    }

    /** The section, or one that says the figures could not be computed: a report is written either way. */
    public Reports.Market write() {
        RulesInForce.Rules inForce = rules.current();
        MarketGate gate = ConfigurationFiles.readResource(ConfigurationImport.MARKET_GATE, MarketGate.class);
        RuleSetVersionId gateVersion = gates.register(gate).version();
        try {
            Optional<LocalDate> collectedFrom =
                    index.collectedSince().map(first -> first.atZone(ZONE).toLocalDate());
            MarketSlices.Slice slice = slices.flow(
                    LocalDate.now(clock.withZone(ZONE)), DAYS, collectedFrom, gateVersion, inForce.dictionary());
            List<Reports.ProfileStanding> profiles = new ArrayList<>();
            for (Intents.Intent intent : intents.all()) {
                profiles.add(standing(intent, inForce.profiles().get(intent.profile()), slice));
            }
            return new Reports.Market(
                    gate.name(),
                    gateVersion.value(),
                    inForce.dictionary().value(),
                    slice.period().from(),
                    slice.period().to(),
                    slice.population().vacancies(),
                    slice.population().employers(),
                    slice.population().onTrust(),
                    slice.population().undated(),
                    slice.vacanciesBefore(),
                    slice.beforeCollection(),
                    slice.comparedFrom(),
                    slice.rows().stream()
                            .limit(SKILLS_SHOWN)
                            .map(row -> new Reports.MarketSkill(
                                    row.skill(),
                                    row.vacancies(),
                                    row.vacancyShare(),
                                    row.employers(),
                                    row.employerShare(),
                                    row.change(),
                                    row.noise()))
                            .toList(),
                    profiles,
                    Optional.empty());
        } catch (SearchUnavailable e) {
            LOG.warn("The market section has no figures: {}", e.getMessage());
            return unavailable();
        }
    }

    /** The section of a report whose run could not write the index: stale figures would read as this run's. */
    public static Reports.Market unavailable() {
        return Reports.Market.unavailable(
                "The search engine did not answer, so the market figures were not computed for this report.");
    }

    private Reports.ProfileStanding standing(Intents.Intent intent, ScoringProfile profile, MarketSlices.Slice slice) {
        MarketIndex.Standing standing = index.standing(slice.period(), intent.profile());
        Set<String> counted = new LinkedHashSet<>(profile.core().skills());
        counted.addAll(profile.adjacent().skills());
        profile.bonuses().stream()
                .map(ScoringProfile.Term::skill)
                .filter(skill -> skill != null)
                .forEach(counted::add);
        List<String> askedNotCounted = slice.rows().stream()
                .filter(row -> row.vacancyShare() >= OFTEN && !counted.contains(row.skill()))
                .limit(NAMED)
                .map(row -> row.skill() + " (" + Math.round(row.vacancyShare()) + "%)")
                .toList();
        List<String> rarelyAsked = counted.stream()
                .filter(skill -> slice.rows().stream()
                        .noneMatch(row -> row.skill().equals(skill) && row.vacancyShare() >= RARELY))
                .limit(NAMED)
                .toList();
        return new Reports.ProfileStanding(
                intent.name(),
                standing.scored(),
                standing.excluded(),
                standing.median(),
                standing.from10(),
                standing.from20(),
                standing.from30(),
                askedNotCounted,
                rarelyAsked);
    }
}
