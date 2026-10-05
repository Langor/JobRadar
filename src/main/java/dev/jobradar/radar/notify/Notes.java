package dev.jobradar.radar.notify;

import java.util.List;
import java.util.Objects;

/**
 * What a queued notification says, as its payload stores it: a vacancy one subscription delivers, or the line of a
 * run that a digest opens with. The payload is a copy of what the vacancy was when it was queued, so a message says
 * what made it a find even if the posting changes before the message goes.
 */
final class Notes {

    static final String VACANCY = "vacancy";
    static final String RUN = "run";

    private Notes() {}

    /**
     * One vacancy to deliver.
     *
     * @param section {@code match}; a digest queued before the vacancies that need a look were left to the report
     *     may hold {@code look}, which is not shown
     * @param published the day of its real publication, ISO
     * @param event {@code appeared} or {@code crossed} (ADR-0016 point 5)
     * @param alsoOn where the vacancy's other postings are listed; absent from what was queued before linking
     */
    record VacancyNote(
            String kind,
            String intent,
            long run,
            String section,
            long posting,
            String title,
            String url,
            String employer,
            String where,
            int score,
            String published,
            List<String> unknown,
            String event,
            List<String> alsoOn) {

        VacancyNote {
            Objects.requireNonNull(title, "title");
            unknown = unknown == null ? List.of() : List.copyOf(unknown);
            alsoOn = alsoOn == null ? List.of() : List.copyOf(alsoOn);
        }
    }

    /**
     * The run a digest reports on, one per subscription and run, so a run with nothing new still says so — silently —
     * and silence means something broke.
     *
     * @param failed the boards the run could not read
     * @param undated new vacancies without a publication date, said as a number and left to the report
     * @param report where the run's report files are, as absolute paths; absent from what was queued before they were
     *     sent
     */
    record RunNote(
            String kind,
            String intent,
            long run,
            String at,
            int boards,
            List<String> failed,
            int undated,
            List<String> report) {

        RunNote {
            failed = failed == null ? List.of() : List.copyOf(failed);
            report = report == null ? List.of() : List.copyOf(report);
        }
    }
}
