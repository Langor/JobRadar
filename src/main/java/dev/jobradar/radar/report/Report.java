package dev.jobradar.radar.report;

import java.time.Instant;
import java.util.List;
import java.util.Objects;

/**
 * A report as a model, before it is Markdown: one part per intent and the coverage of the run behind it.
 *
 * @param origin one line on what the report was built from
 * @param notes what the reader should know about how complete it is
 */
record Report(
        Instant generatedAt, String origin, List<String> notes, List<IntentReport> intents, List<Coverage> coverage) {

    Report {
        Objects.requireNonNull(generatedAt, "generatedAt");
        Objects.requireNonNull(origin, "origin");
        notes = List.copyOf(notes);
        intents = List.copyOf(intents);
        coverage = List.copyOf(coverage);
    }

    /** How one board fared. */
    record Coverage(String board, String employer, String outcome, int postings) {}
}
