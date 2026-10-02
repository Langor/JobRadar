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
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Writes a report into the reports directory, which is ignored by git: it holds real data (docs/design/deferred.md).
 * A report written after a run marks what it shows as reviewed, which is what "new since the last report" counts
 * from (ADR-0016 rule 1); a report rebuilt to calibrate a profile leaves that mark alone. The directory keeps the
 * latest reports only: one a run, at well over half a megabyte each, would otherwise grow without a bound.
 */
@Component
public class Reports {

    private static final DateTimeFormatter FILE = DateTimeFormatter.ofPattern("yyyy-MM-dd-HHmm");
    // The names this class gives its files, so retention never touches a file it did not write.
    private static final Pattern REPORT = Pattern.compile("\\d{4}-\\d{2}-\\d{2}-\\d{4}-(run-\\d+|rebuild)\\.md");

    private final ReportData data;
    private final Intents intents;
    private final Clock clock;
    private final Path directory;
    private final int kept;

    public Reports(
            ReportData data,
            Intents intents,
            Clock clock,
            @Value("${jobradar.report.dir:reports}") String directory,
            @Value("${jobradar.report.keep:14}") int kept) {
        this.data = data;
        this.intents = intents;
        this.clock = clock;
        this.directory = Path.of(directory);
        if (kept < 1) {
            throw new IllegalArgumentException("At least the latest report is kept");
        }
        this.kept = kept;
    }

    public Path write(Request request) {
        Instant now = clock.instant();
        List<Intents.Intent> all = intents.all();
        // Changes are read from the earliest review any intent counts from; each intent keeps only its own.
        Optional<RunId> changesAfter = all.stream()
                .map(Intents.Intent::lastReviewed)
                .flatMap(Optional::stream)
                .min(Comparator.comparingLong(RunId::value));
        List<Vacancy> vacancies = data.vacancies(request.dictionary(), request.attributes(), changesAfter);
        long active =
                vacancies.stream().filter(vacancy -> vacancy.goneAt().isEmpty()).count();
        List<IntentReport> parts = all.stream()
                .map(intent -> IntentReport.of(intent, vacancies, now))
                .toList();
        String origin = request.run()
                .map(run -> "Run " + run.value() + ", " + request.boards().size() + " boards, " + active
                        + " active postings. Rule versions: dictionary "
                        + request.dictionary().value()
                        + ", attributes " + request.attributes().value() + ".")
                .orElse("Rebuilt from the archive without polling anything: " + active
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
        keepLatest(directory, kept);
        return file;
    }

    private static boolean isReport(Path name) {
        return name != null && REPORT.matcher(name.toString()).matches();
    }

    // The file names sort by when they were written, so the latest are the last in name order.
    static void keepLatest(Path directory, int kept) {
        List<Path> written;
        try (Stream<Path> files = Files.list(directory)) {
            written =
                    files.filter(path -> isReport(path.getFileName())).sorted().toList();
        } catch (IOException e) {
            throw new UncheckedIOException("The reports in " + directory.toAbsolutePath() + " could not be listed", e);
        }
        for (Path old : written.subList(0, Math.max(0, written.size() - kept))) {
            try {
                Files.delete(old);
            } catch (IOException e) {
                throw new UncheckedIOException("An old report could not be removed: " + old.toAbsolutePath(), e);
            }
        }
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
