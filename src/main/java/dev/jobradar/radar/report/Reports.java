package dev.jobradar.radar.report;

import dev.jobradar.harvest.run.RunId;
import dev.jobradar.radar.interpretation.RuleSetVersionId;
import dev.jobradar.radar.person.Intents;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Writes a report into the reports directory, which is ignored by git: it holds real data (docs/design/deferred.md).
 * A report written after a run marks what it shows as reviewed, which is what "new since the last report" counts
 * from (ADR-0016 rule 1); a report rebuilt to calibrate a profile leaves that mark alone.
 */
@Component
public class Reports {

    private static final DateTimeFormatter FILE = DateTimeFormatter.ofPattern("yyyy-MM-dd-HHmm");

    private final ReportData data;
    private final Intents intents;
    private final Clock clock;
    private final Path directory;

    public Reports(
            ReportData data, Intents intents, Clock clock, @Value("${jobradar.report.dir:reports}") String directory) {
        this.data = data;
        this.intents = intents;
        this.clock = clock;
        this.directory = Path.of(directory);
    }

    public Path write(Request request) {
        Instant now = clock.instant();
        List<Vacancy> vacancies = data.vacancies(request.dictionary(), request.attributes());
        List<Intents.Intent> all = intents.all();
        List<IntentReport> parts = all.stream()
                .map(intent -> IntentReport.of(intent, vacancies, now))
                .toList();
        String origin = request.run()
                .map(run -> "Run " + run.value() + ", " + request.boards().size() + " boards, " + vacancies.size()
                        + " active postings. Rule versions: dictionary "
                        + request.dictionary().value()
                        + ", attributes " + request.attributes().value() + ".")
                .orElse("Rebuilt from the archive without polling anything: " + vacancies.size()
                        + " active postings. Rule versions: dictionary "
                        + request.dictionary().value()
                        + ", attributes " + request.attributes().value() + ".");
        List<String> notes = new ArrayList<>(request.notes());
        Report report = new Report(
                now,
                origin,
                notes,
                parts,
                request.boards().stream()
                        .map(board ->
                                new Report.Coverage(board.board(), board.employer(), board.outcome(), board.postings()))
                        .toList());
        Path file = directory.resolve(FILE.format(now.atZone(ZoneId.of("Europe/Bucharest")))
                + request.run().map(run -> "-run-" + run.value()).orElse("-rebuild") + ".md");
        try {
            Files.createDirectories(directory);
            Files.writeString(file, MarkdownReport.render(report), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException("The report could not be written to " + file.toAbsolutePath(), e);
        }
        if (request.review()) {
            request.run().ifPresent(run -> all.forEach(intent -> intents.markReviewed(intent, run)));
        }
        return file;
    }

    /**
     * What to report on.
     *
     * @param run the run the report follows; empty for a rebuild
     * @param review whether the report marks what it shows as reviewed
     */
    public record Request(
            Optional<RunId> run,
            RuleSetVersionId dictionary,
            RuleSetVersionId attributes,
            List<BoardOutcome> boards,
            List<String> notes,
            boolean review) {

        public Request {
            Objects.requireNonNull(run, "run");
            Objects.requireNonNull(dictionary, "dictionary");
            Objects.requireNonNull(attributes, "attributes");
            boards = List.copyOf(boards);
            notes = List.copyOf(notes);
        }
    }

    /** How one board fared in the run, for the coverage section. */
    public record BoardOutcome(String board, String employer, String outcome, int postings) {}
}
