package dev.jobradar.radar.notify;

import dev.jobradar.radar.report.EmployerGroups;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;

/**
 * One digest as the text of a Telegram message (ADR-0016): the run it follows, then per intent its counts and, folded
 * into quotes the reader expands, its new matches and the ones worth a look, an employer's best three of each, and how
 * many new ones have no date. Formatted in the HTML subset the Bot API accepts and cut between quotes when it outgrows
 * one message.
 */
final class DigestMessage {

    // The API takes 4096 characters a message; the margin leaves room for what escaping adds.
    static final int MESSAGE_LIMIT = 3800;
    private static final int PER_SECTION = 15;
    // Room in a message for the run's line and an intent's heading beside the longest quote.
    private static final int QUOTE_LIMIT = MESSAGE_LIMIT - 400;
    private static final String QUOTE_OPEN = "<blockquote expandable>";
    private static final String QUOTE_CLOSE = "</blockquote>";
    private static final ZoneId ZONE = ZoneId.of("Europe/Bucharest");
    private static final DateTimeFormatter WHEN = DateTimeFormatter.ofPattern("d MMM HH:mm", Locale.ENGLISH);
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH);

    private DigestMessage() {}

    /**
     * The parts to send, and whether they are silent: a digest with no vacancy only says the run happened.
     *
     * @param silent delivered without a sound
     */
    record Rendered(List<String> parts, boolean silent) {

        Rendered {
            parts = List.copyOf(parts);
        }
    }

    static Rendered render(List<Notes.VacancyNote> vacancies, List<Notes.RunNote> runs) {
        Optional<Notes.RunNote> latest = runs.stream().max(Comparator.comparingLong(Notes.RunNote::run));
        List<String> blocks = new ArrayList<>();
        blocks.add(header(latest));
        Map<String, List<Notes.VacancyNote>> byIntent = new TreeMap<>();
        Map<String, Integer> undated = new TreeMap<>();
        runs.forEach(run -> {
            byIntent.computeIfAbsent(run.intent(), intent -> new ArrayList<>());
            undated.merge(run.intent(), run.undated(), Math::max);
        });
        vacancies.forEach(note -> byIntent.computeIfAbsent(note.intent(), intent -> new ArrayList<>())
                .add(note));
        // A vacancy two intents found is shown under the first only.
        Set<Long> shown = new HashSet<>();
        for (Map.Entry<String, List<Notes.VacancyNote>> intent : byIntent.entrySet()) {
            List<Notes.VacancyNote> mine = intent.getValue().stream()
                    .filter(note -> shown.add(note.posting()))
                    .sorted(Comparator.comparingInt(Notes.VacancyNote::score).reversed())
                    .toList();
            blocks.addAll(intent(intent.getKey(), mine, undated.getOrDefault(intent.getKey(), 0)));
        }
        return new Rendered(pack(blocks), vacancies.isEmpty());
    }

    private static String header(Optional<Notes.RunNote> run) {
        if (run.isEmpty()) {
            return "<b>JobRadar</b>";
        }
        Notes.RunNote note = run.get();
        String when = WHEN.format(Instant.parse(note.at()).atZone(ZONE));
        String read = (note.boards() - note.failed().size()) + " of " + note.boards() + " boards read";
        String failed = note.failed().isEmpty() ? "" : " · failed: " + escape(String.join(", ", note.failed()));
        return "<b>JobRadar</b> · run " + note.run() + " · " + when + "\n" + read + failed;
    }

    private static List<String> intent(String name, List<Notes.VacancyNote> notes, int undated) {
        List<Notes.VacancyNote> matches =
                notes.stream().filter(note -> note.section().equals("match")).toList();
        List<Notes.VacancyNote> maybe =
                notes.stream().filter(note -> note.section().equals("look")).toList();
        List<String> blocks = new ArrayList<>();
        String count = matches.isEmpty() && maybe.isEmpty()
                ? "nothing new"
                : matches.size() + " new" + (maybe.isEmpty() ? "" : ", " + maybe.size() + " maybe");
        blocks.add("\n<b>" + escape(name) + "</b> · " + count);
        blocks.addAll(quoted(section(matches)));
        if (!maybe.isEmpty()) {
            blocks.add("<b>Maybe</b>");
            blocks.addAll(quoted(section(maybe)));
        }
        if (undated > 0) {
            blocks.add("<i>+" + undated + " new without a date, see the report</i>");
        }
        return blocks;
    }

    // An employer's best three, at most fifteen in all; the rest are counted, and the report has them.
    private static List<String> section(List<Notes.VacancyNote> notes) {
        List<String> blocks = new ArrayList<>();
        int written = 0;
        int left = 0;
        for (EmployerGroups.Group<Notes.VacancyNote> group :
                EmployerGroups.of(notes, note -> Optional.ofNullable(note.employer()), EmployerGroups.SHOWN)) {
            for (Notes.VacancyNote note : group.shown()) {
                if (written == PER_SECTION) {
                    left++;
                    continue;
                }
                blocks.add(vacancy(note));
                written++;
            }
            if (!group.more().isEmpty() && written < PER_SECTION) {
                blocks.add("<i>+" + group.more().size() + " more at " + escape(group.employer()) + "</i>");
            } else {
                left += group.more().size();
            }
        }
        if (left > 0) {
            blocks.add("<i>+" + left + " more in the report</i>");
        }
        return blocks;
    }

    // A section folds into a quote the reader expands, so the digest opens on its counts. A quote cannot be cut between
    // two messages, so a section too long for one is several quotes.
    private static List<String> quoted(List<String> lines) {
        List<String> quotes = new ArrayList<>();
        StringBuilder quote = new StringBuilder();
        for (String line : lines) {
            if (quote.length() > 0 && quote.length() + 1 + line.length() > QUOTE_LIMIT) {
                quotes.add(QUOTE_OPEN + quote + QUOTE_CLOSE);
                quote.setLength(0);
            }
            if (quote.length() > 0) {
                quote.append('\n');
            }
            quote.append(line);
        }
        if (quote.length() > 0) {
            quotes.add(QUOTE_OPEN + quote + QUOTE_CLOSE);
        }
        return quotes;
    }

    private static String vacancy(Notes.VacancyNote note) {
        String title = note.url() == null
                ? escape(note.title())
                : "<a href=\"" + escape(note.url()) + "\">" + escape(note.title()) + "</a>";
        String unknown = note.unknown().isEmpty()
                ? ""
                : " · "
                        + escape(note.unknown().stream()
                                .map(reason -> reason.replaceFirst(" \\(.*\\)$", ""))
                                .reduce((a, b) -> a + ", " + b)
                                .orElse(""));
        List<String> facts = new ArrayList<>();
        if (note.employer() != null) {
            facts.add(escape(note.employer()));
        }
        facts.add(escape(note.where()));
        if (note.published() != null) {
            facts.add(DAY.format(LocalDate.parse(note.published())));
        }
        if (!note.alsoOn().isEmpty()) {
            facts.add("also on " + escape(String.join(", ", note.alsoOn())));
        }
        return note.score() + " " + title + unknown + "\n" + String.join(" · ", facts);
    }

    // Blocks into messages under the limit, never cutting one; a block longer than the limit is a message of its own.
    private static List<String> pack(List<String> blocks) {
        List<String> parts = new ArrayList<>();
        StringBuilder part = new StringBuilder();
        for (String block : blocks) {
            if (part.length() > 0 && part.length() + 1 + block.length() > MESSAGE_LIMIT) {
                parts.add(part.toString());
                part.setLength(0);
            }
            if (part.length() > 0) {
                part.append('\n');
            }
            part.append(block);
        }
        if (part.length() > 0) {
            parts.add(part.toString());
        }
        return parts;
    }

    static String escape(String text) {
        return text.replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;");
    }
}
