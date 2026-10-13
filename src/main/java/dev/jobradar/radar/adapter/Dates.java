package dev.jobradar.radar.adapter;

import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.Optional;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Publication dates as providers actually write them. ING's {@code 2026-9-11} has no zero padding and Société
 * Générale's {@code 2026/06/18} uses slashes (source-research.md); a strict ISO parser rejects both. A date that
 * does not parse is unknown, which sends the posting to the "date unknown" section rather than failing the board.
 */
public final class Dates {

    private static final Pattern YEAR_FIRST = Pattern.compile("(\\d{4})[-/.](\\d{1,2})[-/.](\\d{1,2})");
    private static final Pattern MONTH_FIRST = Pattern.compile("(\\d{1,2})/(\\d{1,2})/(\\d{2}|\\d{4})");
    private static final Pattern DAY_FIRST = Pattern.compile("(\\d{1,2})[./](\\d{1,2})[./](\\d{2}|\\d{4})");
    // Java's own Date.toString, as SuccessFactors pages print it: Fri Sep 25 00:00:00 UTC 2026.
    private static final DateTimeFormatter JAVA_DATE =
            DateTimeFormatter.ofPattern("EEE MMM d HH:mm:ss zzz yyyy", Locale.ENGLISH);
    private static final DateTimeFormatter LONG_ENGLISH =
            DateTimeFormatter.ofPattern("EEEE, MMMM d, yyyy HH:mm:ss z", Locale.ENGLISH);
    // Amazon's September 23, 2026.
    private static final DateTimeFormatter MONTH_NAME_FIRST =
            DateTimeFormatter.ofPattern("MMMM d, yyyy", Locale.ENGLISH);
    private static final long EARLIEST_EPOCH_MILLIS = 946_684_800_000L; // 2000-01-01

    private Dates() {}

    /** An ISO timestamp, an ISO or year-first date, an RFC 1123 date, or epoch milliseconds. */
    public static Optional<Instant> parse(String text) {
        if (text == null || text.isBlank()) {
            return Optional.empty();
        }
        String value = text.strip();
        if (value.chars().allMatch(Character::isDigit) && value.length() >= 12) {
            long millis = Long.parseLong(value);
            return millis >= EARLIEST_EPOCH_MILLIS ? Optional.of(Instant.ofEpochMilli(millis)) : Optional.empty();
        }
        Optional<Instant> timestamp = timestamp(value);
        if (timestamp.isPresent()) {
            return timestamp;
        }
        Matcher yearFirst = YEAR_FIRST.matcher(value);
        if (yearFirst.lookingAt()) {
            return date(yearFirst.group(1), yearFirst.group(2), yearFirst.group(3));
        }
        return Stream.of(DateTimeFormatter.RFC_1123_DATE_TIME, JAVA_DATE, LONG_ENGLISH)
                .map(format -> attempt(() -> ZonedDateTime.parse(value, format).toInstant()))
                .flatMap(Optional::stream)
                .findFirst()
                .or(() -> attempt(() -> LocalDate.parse(value, MONTH_NAME_FIRST)
                        .atStartOfDay(ZoneOffset.UTC)
                        .toInstant()));
    }

    /** A US month-first date such as Worldline's {@code 7/22/26}; only where the source is known to write them. */
    public static Optional<Instant> parseMonthFirst(String text) {
        if (text == null) {
            return Optional.empty();
        }
        Matcher matcher = MONTH_FIRST.matcher(text.strip());
        if (!matcher.matches()) {
            return parse(text);
        }
        String year = matcher.group(3).length() == 2 ? "20" + matcher.group(3) : matcher.group(3);
        return date(year, matcher.group(1), matcher.group(2));
    }

    /**
     * A day-first date such as {@code 02.09.26} or {@code 17/09/2026}, as German and French pages write them; only
     * where the source is known to write them, since nothing in the digits says which comes first.
     */
    public static Optional<Instant> parseDayFirst(String text) {
        if (text == null) {
            return Optional.empty();
        }
        Matcher matcher = DAY_FIRST.matcher(text.strip());
        if (!matcher.matches()) {
            return parse(text);
        }
        String year = matcher.group(3).length() == 2 ? "20" + matcher.group(3) : matcher.group(3);
        return date(year, matcher.group(2), matcher.group(1));
    }

    private static Optional<Instant> timestamp(String value) {
        if (!value.contains("T") && !value.contains(" ")) {
            return Optional.empty();
        }
        String iso = value.replace(' ', 'T');
        // With an offset, or without one, which is read as UTC.
        return attempt(() -> OffsetDateTime.parse(iso).toInstant())
                .or(() -> attempt(() -> LocalDateTime.parse(iso).toInstant(ZoneOffset.UTC)));
    }

    // A way of writing a date that does not fit is no date, and the next way is tried.
    private static Optional<Instant> attempt(Supplier<Instant> reading) {
        try {
            return Optional.of(reading.get());
        } catch (DateTimeException e) {
            return Optional.empty();
        }
    }

    private static Optional<Instant> date(String year, String month, String day) {
        try {
            return Optional.of(LocalDate.of(Integer.parseInt(year), Integer.parseInt(month), Integer.parseInt(day))
                    .atStartOfDay(ZoneOffset.UTC)
                    .toInstant());
        } catch (DateTimeException | NumberFormatException e) {
            return Optional.empty();
        }
    }
}
