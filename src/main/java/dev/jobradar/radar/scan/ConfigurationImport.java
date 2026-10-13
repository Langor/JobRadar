package dev.jobradar.radar.scan;

import dev.jobradar.radar.company.CompanyFile;
import dev.jobradar.radar.company.CompanyImport;
import dev.jobradar.radar.interpretation.NormalisationRules;
import dev.jobradar.radar.interpretation.Normaliser;
import dev.jobradar.radar.interpretation.RuleSetKind;
import dev.jobradar.radar.interpretation.RuleSetVersionId;
import dev.jobradar.radar.interpretation.RuleSets;
import dev.jobradar.radar.interpretation.SkillDictionary;
import dev.jobradar.radar.market.MarketGate;
import dev.jobradar.radar.market.MarketGates;
import dev.jobradar.radar.person.IntentFile;
import dev.jobradar.radar.person.IntentImport;
import dev.jobradar.radar.scoring.ScoringProfile;
import dev.jobradar.radar.scoring.ScoringProfileFile;
import dev.jobradar.radar.scoring.ScoringProfiles;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Imports the configuration: the committed rule sets and the private files, in the order their references run —
 * rule sets, then companies, then intents, which name scoring profiles (ADR-0008, ADR-0009, ADR-0015).
 *
 * <p>An import is one transaction, so a configuration is applied whole or not at all. Inside it every file is read
 * and checked, alone and against the others, before anything is written, and the problems are reported together;
 * importing the same configuration again changes no row.
 */
@Component
public class ConfigurationImport {

    static final String DICTIONARY = "rules/skill-dictionary.yml";
    static final String MARKET_GATE = "rules/market-gate.yml";
    static final String PROFILES = "scoring-profile.yml";
    static final String COMPANIES = "companies.yml";
    static final String INTENTS = "intents.yml";

    private final RuleSets ruleSets;
    private final MarketGates marketGates;
    private final ScoringProfiles scoringProfiles;
    private final CompanyImport companyImport;
    private final IntentImport intentImport;

    public ConfigurationImport(
            RuleSets ruleSets,
            MarketGates marketGates,
            ScoringProfiles scoringProfiles,
            CompanyImport companyImport,
            IntentImport intentImport) {
        this.ruleSets = ruleSets;
        this.marketGates = marketGates;
        this.scoringProfiles = scoringProfiles;
        this.companyImport = companyImport;
        this.intentImport = intentImport;
    }

    @Transactional
    public Report importFrom(Path directory) {
        List<String> problems = new ArrayList<>();
        SkillDictionary dictionary =
                readInto(problems, () -> ConfigurationFiles.readResource(DICTIONARY, SkillDictionary.class));
        MarketGate gate = readInto(problems, () -> ConfigurationFiles.readResource(MARKET_GATE, MarketGate.class));
        NormalisationRules normalisation = readInto(
                problems, () -> ConfigurationFiles.readResource(RulesInForce.NORMALISATION, NormalisationRules.class));
        ScoringProfileFile profiles = readInto(
                problems,
                () -> ConfigurationFiles.read(
                        directory.resolve(PROFILES), ScoringProfileFile.class, "scoring-profile.example.yml"));
        CompanyFile companies = readInto(
                problems,
                () -> ConfigurationFiles.read(
                        directory.resolve(COMPANIES), CompanyFile.class, "companies.example.yml"));
        IntentFile intents = readInto(
                problems,
                () -> ConfigurationFiles.read(directory.resolve(INTENTS), IntentFile.class, "intents.example.yml"));
        if (!problems.isEmpty()) {
            throw new InvalidConfigurationException(problems);
        }
        problems.addAll(prefixed(PROFILES, ScoringProfiles.problems(profiles, dictionary)));
        problems.addAll(prefixed(COMPANIES, companyImport.problems(companies)));
        problems.addAll(prefixed(COMPANIES, CompanyImport.nameProblems(companies, new Normaliser(normalisation))));
        problems.addAll(prefixed(
                INTENTS,
                IntentImport.problems(
                        intents,
                        profiles.profiles().stream().map(ScoringProfile::name).collect(Collectors.toSet()))));
        if (!problems.isEmpty()) {
            throw new InvalidConfigurationException(problems);
        }
        RuleSets.Registration dictionaryVersion = ruleSets.register(RuleSetKind.DICTIONARY, dictionary);
        RuleSets.Registration gateVersion = marketGates.register(gate);
        Map<String, RuleSets.Registration> profileVersions = scoringProfiles.register(profiles, dictionary);
        CompanyImport.Summary companySummary = companyImport.importFile(companies);
        Map<String, RuleSetVersionId> byName = new LinkedHashMap<>();
        profileVersions.forEach((name, registration) -> byName.put(name, registration.version()));
        IntentImport.Summary intentSummary = intentImport.importFile(intents, byName);
        return new Report(dictionaryVersion, gateVersion, profileVersions, companySummary, intentSummary);
    }

    private static <T> T readInto(List<String> problems, Supplier<T> read) {
        try {
            return read.get();
        } catch (InvalidConfigurationException e) {
            problems.addAll(e.problems());
            return null;
        }
    }

    private static List<String> prefixed(String file, List<String> problems) {
        return problems.stream().map(problem -> file + ": " + problem).toList();
    }

    /** What an import registered and changed, for the log and for the person who edited the files. */
    public record Report(
            RuleSets.Registration dictionary,
            RuleSets.Registration marketGate,
            Map<String, RuleSets.Registration> profiles,
            CompanyImport.Summary companies,
            IntentImport.Summary intents) {

        public Report {
            profiles = Map.copyOf(profiles);
        }

        public boolean changedNothing() {
            return !dictionary.created()
                    && !marketGate.created()
                    && profiles.values().stream().noneMatch(RuleSets.Registration::created)
                    && companies.changedNothing()
                    && intents.person() == IntentImport.Change.UNCHANGED
                    && intents.inserted() + intents.updated() == 0;
        }

        /** One line per part of the configuration. */
        public List<String> lines() {
            List<String> lines = new ArrayList<>();
            lines.add("Skill dictionary: " + describe(dictionary));
            lines.add("Market gate: " + describe(marketGate));
            profiles.forEach((name, version) -> lines.add("Scoring profile " + name + ": " + describe(version)));
            lines.add("Companies: " + companies.companies());
            lines.add("Boards: " + companies.boards() + "; scopes declared: " + companies.scopesDeclared());
            lines.add("Sources: " + companies.sources() + "; by state: " + companies.sourcesByState()
                    + (companies.sourcesFollowed() == 0
                            ? ""
                            : "; besides them, " + companies.sourcesFollowed()
                                    + " host(s) the runs followed the links of copies to"));
            lines.add("Person: " + intents.person().name().toLowerCase(Locale.ROOT) + "; intents: "
                    + intents.inserted() + " inserted, " + intents.updated() + " updated, " + intents.unchanged()
                    + " unchanged; subscriptions: " + intents.subscriptions());
            return lines;
        }

        /** What the database holds that the files no longer list: kept, never deleted, and worth a look. */
        public List<String> warnings() {
            List<String> warnings = new ArrayList<>();
            if (!companies.companiesNotInFile().isEmpty()) {
                warnings.add(
                        "Companies in the database but not in " + COMPANIES + ": " + companies.companiesNotInFile());
            }
            if (!companies.sourcesNotInFile().isEmpty()) {
                warnings.add("Sources in the database but not in " + COMPANIES + ": " + companies.sourcesNotInFile());
            }
            if (!intents.intentsNotInFile().isEmpty()) {
                warnings.add("Intents in the database but not in " + INTENTS + ": " + intents.intentsNotInFile());
            }
            return warnings;
        }

        private static String describe(RuleSets.Registration registration) {
            return (registration.created() ? "registered version " : "unchanged, version ")
                    + registration.version().value();
        }
    }
}
