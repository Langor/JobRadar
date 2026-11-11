package dev.jobradar.radar.scan;

import dev.jobradar.radar.interpretation.RuleSetVersionId;
import dev.jobradar.radar.market.MarketGate;
import dev.jobradar.radar.market.MarketGates;
import dev.jobradar.radar.search.ProjectionState;
import dev.jobradar.radar.search.SearchIndex;
import dev.jobradar.radar.search.SearchUnavailable;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Brings the search index up to what Postgres holds, once a run or a rebuild has closed, linked and pruned
 * (ADR-0007). The engine being down stops nothing: the watermark stays where it was, the report says search is
 * behind and by how many runs, and the next pass writes the index whole again.
 */
@Component
public class Indexing {

    private static final Logger LOG = LoggerFactory.getLogger(Indexing.class);

    private final SearchIndex index;
    private final ProjectionState state;
    private final RulesInForce rules;
    private final MarketGates gates;

    public Indexing(SearchIndex index, ProjectionState state, RulesInForce rules, MarketGates gates) {
        this.index = index;
        this.state = state;
        this.rules = rules;
        this.gates = gates;
    }

    public Outcome index() {
        RulesInForce.Rules inForce = rules.current();
        MarketGate gate = ConfigurationFiles.readResource(ConfigurationImport.MARKET_GATE, MarketGate.class);
        RuleSetVersionId gateVersion = gates.register(gate).version();
        try {
            int vacancies = index.fill(inForce.dictionary(), inForce.attributes(), gate, gateVersion);
            state.indexedToTheLatestRun();
            LOG.info("The search index holds {} vacancies", vacancies);
            return new Outcome(true, vacancies, Optional.empty());
        } catch (SearchUnavailable e) {
            int behind = state.runsBehind();
            LOG.warn("{}; the index is {} run(s) behind", e.getMessage(), behind);
            return new Outcome(
                    false,
                    0,
                    Optional.of("The search index was not updated in this run (the search engine did not answer)"
                            + " and is " + behind + " run(s) behind; collection and this report do not depend on it."));
        }
    }

    /**
     * @param written whether the index now holds what Postgres holds
     * @param note what a report should say when it does not
     */
    public record Outcome(boolean written, int vacancies, Optional<String> note) {}
}
