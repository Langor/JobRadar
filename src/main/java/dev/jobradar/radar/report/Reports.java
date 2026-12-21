package dev.jobradar.radar.report;

import dev.jobradar.harvest.run.RunId;
import dev.jobradar.radar.company.Providers;
import dev.jobradar.radar.interpretation.RuleSetVersionId;
import dev.jobradar.radar.person.Intents;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Writes a report into the reports directory, which is ignored by git: it holds real data (docs/design/deferred.md).
 * A report written after a run marks what it shows as reviewed, which is what "new since the last report" counts
 * from (ADR-0016 rule 1); a report rebuilt to calibrate a profile leaves that mark alone. Each report is written twice:
 * the Markdown, and its HTML rendering for a phone. The directory keeps the latest reports only: one a run, at well
 * over half a megabyte each, would otherwise grow without a bound.
 */
@Component
public class Reports {

    private static final DateTimeFormatter FILE = DateTimeFormatter.ofPattern("yyyy-MM-dd-HHmm");
    // The names this class gives its files, so retention never touches a file it did not write.
    private static final Pattern REPORT =
            Pattern.compile("(\\d{4}-\\d{2}-\\d{2}-\\d{4}-(run-\\d+|rebuild))\\.(md|html)");

    private static final int PROPOSALS_SHOWN = 20;

    private final ReportData data;
    private final Intents intents;
    private final Providers providers;
    private final Clock clock;
    private final Path directory;
    private final int kept;

    public Reports(
            ReportData data,
            Intents intents,
            Providers providers,
            Clock clock,
            @Value("${jobradar.report.dir:reports}") String directory,
            @Value("${jobradar.report.keep:14}") int kept) {
        this.data = data;
        this.intents = intents;
        this.providers = providers;
        this.clock = clock;
        this.directory = Path.of(directory);
        if (kept < 1) {
            throw new IllegalArgumentException("At least the latest report is kept");
        }
        this.kept = kept;
    }

    public Written write(Request request) {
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
                        .map(board -> new Report.Coverage(
                                board.board(),
                                board.employer(),
                                board.outcome(),
                                board.postings(),
                                board.unreadPages(),
                                board.unread()))
                        .toList(),
                data.followed(request.run()),
                request.unprocessed(),
                proposals(),
                request.market());
        String name = FILE.format(now.atZone(ZoneId.of("Europe/Bucharest")))
                + request.run().map(run -> "-run-" + run.value()).orElse("-rebuild");
        Written written = new Written(directory.resolve(name + ".md"), directory.resolve(name + ".html"));
        String markdown = MarkdownReport.render(report);
        try {
            Files.createDirectories(directory);
            Files.writeString(written.markdown(), markdown, StandardCharsets.UTF_8);
            Files.writeString(written.html(), HtmlReport.render(markdown, "JobRadar " + name), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException("The report could not be written to " + directory.toAbsolutePath(), e);
        }
        if (request.review()) {
            request.run().ifPresent(run -> all.forEach(intent -> intents.markReviewed(intent, run)));
        }
        keepLatest(directory, kept);
        return written;
    }

    // The boards the copies on boards of many employers point to that the configuration does not have, most linked
    // first:
    // a list to add to, read from the addresses as written (invariant 13).
    private List<Report.Proposal> proposals() {
        Set<String> configured = data.configuredBoards();
        Map<Providers.BoardAt, List<String>> linked = new LinkedHashMap<>();
        for (String link : data.copyLinks()) {
            address(link)
                    .flatMap(providers::boardAt)
                    .filter(board ->
                            !configured.contains((board.provider() + ":" + board.slug()).toLowerCase(Locale.ROOT)))
                    .ifPresent(board -> linked.computeIfAbsent(board, any -> new ArrayList<>())
                            .add(link));
        }
        return linked.entrySet().stream()
                .map(entry -> new Report.Proposal(
                        entry.getKey().provider(),
                        entry.getKey().slug(),
                        entry.getValue().size(),
                        entry.getValue().getFirst()))
                .sorted(Comparator.comparingInt(Report.Proposal::copies)
                        .reversed()
                        .thenComparing(Report.Proposal::provider)
                        .thenComparing(Report.Proposal::slug))
                .limit(PROPOSALS_SHOWN)
                .toList();
    }

    private static Optional<URI> address(String link) {
        try {
            URI uri = new URI(link);
            return uri.getHost() == null ? Optional.empty() : Optional.of(uri);
        } catch (URISyntaxException e) {
            return Optional.empty();
        }
    }

    // The report a file belongs to, by the name this class gave it; empty for any other file.
    private static Optional<String> reportOf(Path name) {
        if (name == null) {
            return Optional.empty();
        }
        Matcher matcher = REPORT.matcher(name.toString());
        return matcher.matches() ? Optional.of(matcher.group(1)) : Optional.empty();
    }

    // The file names sort by when they were written, so the latest are the last in name order. A report's two files
    // go together.
    static void keepLatest(Path directory, int kept) {
        Map<String, List<Path>> reports = new TreeMap<>();
        try (Stream<Path> files = Files.list(directory)) {
            files.forEach(path -> reportOf(path.getFileName())
                    .ifPresent(report -> reports.computeIfAbsent(report, any -> new ArrayList<>())
                            .add(path)));
        } catch (IOException e) {
            throw new UncheckedIOException("The reports in " + directory.toAbsolutePath() + " could not be listed", e);
        }
        List<List<Path>> written = List.copyOf(reports.values());
        for (Path old : written.subList(0, Math.max(0, written.size() - kept)).stream()
                .flatMap(List::stream)
                .toList()) {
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
     * @param market the market slice to show before the coverage; empty for a report with no such section
     */
    public record Request(
            Optional<RunId> run,
            RuleSetVersionId dictionary,
            RuleSetVersionId attributes,
            List<BoardOutcome> boards,
            List<String> notes,
            boolean review,
            Optional<Market> market,
            List<UnprocessedHost> unprocessed) {

        public Request {
            Objects.requireNonNull(market, "market");
            Objects.requireNonNull(run, "run");
            Objects.requireNonNull(dictionary, "dictionary");
            Objects.requireNonNull(attributes, "attributes");
            boards = List.copyOf(boards);
            notes = List.copyOf(notes);
            unprocessed = List.copyOf(unprocessed);
        }
    }

    /** A host the copies link to that this run could not process, and why. */
    public record UnprocessedHost(String host, String reason) {}

    /**
     * The market section of a report (ADR-0017): what the vacancies the market gate counts ask for, and how each
     * intent's profile stands against them.
     *
     * @param gate the name of the gate
     * @param from the first day of the period of publication dates, and {@code to} its last
     * @param vacancies vacancies that pass the gate on what they state: the denominator
     * @param onTrust vacancies that pass it only because an attribute is unknown, stated and not counted
     * @param undated counted vacancies with no stated publication date, placed by the day they were first seen
     * @param vacanciesBefore the vacancies counted in the period of the same length before this one
     * @param collectedFrom the day collection began, when the period before starts earlier and is compared with
     *     nothing, and {@code comparedFrom} the first day whose report compares
     * @param skills the skills most asked for
     * @param unavailable why there are no figures, when the search engine did not answer
     */
    public record Market(
            String gate,
            long gateVersion,
            long dictionaryVersion,
            LocalDate from,
            LocalDate to,
            long vacancies,
            long employers,
            long onTrust,
            long undated,
            long vacanciesBefore,
            Optional<LocalDate> collectedFrom,
            Optional<LocalDate> comparedFrom,
            List<MarketSkill> skills,
            List<ProfileStanding> profiles,
            Optional<String> unavailable) {

        public Market {
            skills = List.copyOf(skills);
            profiles = List.copyOf(profiles);
            Objects.requireNonNull(unavailable, "unavailable");
        }

        /** A section that says why it holds no figures. */
        public static Market unavailable(String reason) {
            LocalDate none = LocalDate.EPOCH;
            Optional<LocalDate> never = Optional.empty();
            return new Market(
                    "", 0, 0, none, none, 0, 0, 0, 0, 0, never, never, List.of(), List.of(), Optional.of(reason));
        }
    }

    /**
     * One skill of the market section.
     *
     * @param vacancyShare the percentage of the counted vacancies that ask for it, and {@code employerShare} of
     *     their employers
     * @param change percentage points gained on the period before; empty when the periods cannot be compared
     * @param noise whether the change is within what the sample sizes produce by themselves
     */
    public record MarketSkill(
            String skill,
            long vacancies,
            double vacancyShare,
            long employers,
            double employerShare,
            OptionalDouble change,
            boolean noise) {}

    /**
     * An intent's profile against the market's vacancies.
     *
     * @param scored vacancies the profile scored, and {@code excluded} the ones it excluded
     * @param median the middle total of the scored ones
     * @param from10 scored vacancies with a total of ten or more, and so on
     * @param askedNotCounted skills much of the market asks for that the profile gives no points for
     * @param countedRarelyAsked skills the profile gives points for that little of the market asks for
     */
    public record ProfileStanding(
            String intent,
            long scored,
            long excluded,
            OptionalDouble median,
            long from10,
            long from20,
            long from30,
            List<String> askedNotCounted,
            List<String> countedRarelyAsked) {

        public ProfileStanding {
            askedNotCounted = List.copyOf(askedNotCounted);
            countedRarelyAsked = List.copyOf(countedRarelyAsked);
        }
    }

    /** The two files of one report: the Markdown, and its HTML rendering. */
    public record Written(Path markdown, Path html) {

        public Written {
            Objects.requireNonNull(markdown, "markdown");
            Objects.requireNonNull(html, "html");
        }

        public List<Path> files() {
            return List.of(markdown, html);
        }
    }

    /**
     * How one board fared in the run, for the coverage section.
     *
     * @param unreadPages the posting pages it read that described no posting
     * @param unread those pages by name, the ones asked for longest first; fewer than {@code unreadPages} when a
     *     board has more than the report names
     */
    public record BoardOutcome(
            String board, String employer, String outcome, int postings, int unreadPages, List<UnreadPage> unread) {

        public BoardOutcome {
            unread = List.copyOf(unread);
        }
    }

    /**
     * A posting page that described no posting.
     *
     * @param runsInARow in how many of the board's latest reads in a row the page was asked for
     */
    public record UnreadPage(String address, String reason, int runsInARow) {}
}
