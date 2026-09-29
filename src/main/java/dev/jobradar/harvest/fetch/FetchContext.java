package dev.jobradar.harvest.fetch;

import dev.jobradar.harvest.run.RunId;
import dev.jobradar.harvest.source.SourceId;
import java.util.Objects;

/**
 * Attributes a request to a source and a run. The politeness policy is looked up by source, never passed in,
 * so an adapter has no way to loosen it (ADR-0002).
 */
public record FetchContext(SourceId source, RunId run) {

    public FetchContext {
        Objects.requireNonNull(source, "source");
        Objects.requireNonNull(run, "run");
    }
}
