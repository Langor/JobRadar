package dev.jobradar.radar.market;

import dev.jobradar.radar.interpretation.RuleSetKind;
import dev.jobradar.radar.interpretation.RuleSets;
import org.springframework.stereotype.Component;

/** Registers the market gate as a rule set version, so every slice can name the gate it was computed with. */
@Component
public final class MarketGates {

    private final RuleSets ruleSets;

    public MarketGates(RuleSets ruleSets) {
        this.ruleSets = ruleSets;
    }

    public RuleSets.Registration register(MarketGate gate) {
        return ruleSets.register(RuleSetKind.MARKET_GATE, gate);
    }
}
