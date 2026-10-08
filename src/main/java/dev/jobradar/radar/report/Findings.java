package dev.jobradar.radar.report;

import dev.jobradar.harvest.run.RunId;
import dev.jobradar.radar.interpretation.RuleSetVersionId;
import dev.jobradar.radar.person.Intents;
import dev.jobradar.radar.posting.PostingId;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import org.springframework.stereotype.Component;

/**
 * What each intent shows, placed by the same rules as the report, for anything else that has to agree with it: the
 * digest says a vacancy is a match exactly when the report does (ADR-0016's deciding criterion).
 */
@Component
public class Findings {

    private final ReportData data;
    private final Intents intents;
    private final Clock clock;

    public Findings(ReportData data, Intents intents, Clock clock) {
        this.data = data;
        this.intents = intents;
        this.clock = clock;
    }

    /**
     * The vacancies each intent shows — matches, the ones that need a look, the ones without a date — by intent id.
     *
     * @param changesAfter the run after which returns to the market are read
     */
    public Map<Long, List<Finding>> shown(
            RuleSetVersionId dictionary, RuleSetVersionId attributes, Optional<RunId> changesAfter) {
        Instant now = clock.instant();
        List<Vacancy> vacancies = data.vacancies(dictionary, attributes, changesAfter).stream()
                .filter(vacancy -> vacancy.goneAt().isEmpty())
                .toList();
        Map<Long, List<Finding>> byIntent = new HashMap<>();
        for (Intents.Intent intent : intents.all()) {
            List<Finding> found = new ArrayList<>();
            for (Vacancy vacancy : vacancies) {
                IntentReport.Placement placement = IntentReport.placement(intent, vacancy, now);
                if (!placement.section().shown()) {
                    continue;
                }
                IntentReport.Placed placed = placement.placed().orElseThrow();
                found.add(new Finding(
                        vacancy.posting().value(),
                        switch (placement.section()) {
                            case MATCH -> Section.MATCH;
                            case LOOK -> Section.LOOK;
                            default -> Section.UNDATED;
                        },
                        vacancy.title(),
                        vacancy.url(),
                        vacancy.employer(),
                        MarkdownReport.where(vacancy),
                        placed.score().total(),
                        vacancy.published(),
                        vacancy.firstSeenRun(),
                        placement.section() == IntentReport.Section.DATE_UNKNOWN ? List.of() : placed.reasons(),
                        vacancy.changes().stream()
                                .filter(change -> change.kind().equals("reappeared"))
                                .map(Vacancy.Change::run)
                                .reduce((first, last) -> last),
                        vacancy.postings().stream().map(PostingId::value).toList(),
                        vacancy.alsoOn().stream()
                                .map(Vacancy.Elsewhere::source)
                                .distinct()
                                .toList()));
            }
            found.sort((a, b) -> Integer.compare(b.score(), a.score()));
            byIntent.put(intent.id(), List.copyOf(found));
        }
        return byIntent;
    }

    /** Where a shown vacancy is: a match, one that needs a look, or one with no publication date. */
    public enum Section {
        MATCH,
        LOOK,
        UNDATED
    }

    /**
     * One shown vacancy, as much of it as a message says.
     *
     * @param posting the posting the vacancy is shown through
     * @param where its place and arrangement, as the report writes them
     * @param unknown for one that needs a look, what is not known about it; for a match, the role or stack it is a
     *     match without
     * @param reappeared the last run in which it came back after being gone, after the run changes are read from
     * @param postings every posting of the vacancy, the one it is shown through first: one of them delivered before
     *     is the vacancy delivered before
     * @param alsoOn where the vacancy's other postings are listed
     */
    public record Finding(
            long posting,
            Section section,
            String title,
            Optional<String> url,
            Optional<String> employer,
            String where,
            int score,
            Optional<Instant> published,
            RunId firstSeenRun,
            List<String> unknown,
            Optional<RunId> reappeared,
            List<Long> postings,
            List<String> alsoOn) {

        public Finding {
            Objects.requireNonNull(section, "section");
            Objects.requireNonNull(title, "title");
            unknown = List.copyOf(unknown);
            postings = List.copyOf(postings);
            alsoOn = List.copyOf(alsoOn);
        }
    }
}
