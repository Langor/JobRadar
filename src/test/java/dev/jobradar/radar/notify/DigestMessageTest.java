package dev.jobradar.radar.notify;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class DigestMessageTest {

    private static final Notes.RunNote BUCHAREST_RUN =
            new Notes.RunNote(Notes.RUN, "bucharest", 12, "2026-10-02T08:04:00Z", 53, List.of("sitemap:example"), 2);
    private static final Notes.RunNote REMOTE_RUN =
            new Notes.RunNote(Notes.RUN, "remote", 12, "2026-10-02T08:04:00Z", 53, List.of("sitemap:example"), 0);

    @Test
    void opensWithTheRunAndListsEachIntentsFindsAndMaybes() {
        List<Notes.VacancyNote> notes = List.of(
                vacancy(1, "bucharest", "match", 46, "Inetum", "Senior Java <Backend> & Cloud"),
                vacancy(2, "bucharest", "look", 43, "ING Hubs Romania", "Senior Full-Stack Engineer"));

        DigestMessage.Rendered rendered = DigestMessage.render(notes, List.of(BUCHAREST_RUN, REMOTE_RUN));

        assertThat(rendered.silent()).isFalse();
        assertThat(rendered.parts())
                .singleElement()
                .satisfies(text -> assertThat(text)
                        .startsWith("<b>JobRadar</b> · run 12 · 2 Oct 11:04\n"
                                + "52 of 53 boards read · failed: sitemap:example")
                        .contains("<b>bucharest</b> · 1 new, 1 maybe\n<blockquote expandable>46 <a href=")
                        .contains(
                                "46 <a href=\"https://boards.example.org/1\">Senior Java &lt;Backend&gt; &amp; Cloud</a>")
                        .contains("<b>Maybe</b>\n<blockquote expandable>43 <a href=\"https://boards.example.org/2\">"
                                + "Senior Full-Stack Engineer</a> · level unknown\n"
                                + "ING Hubs Romania · Bucharest, hybrid · 30 Sep</blockquote>")
                        .contains("<i>+2 new without a date, see the report</i>")
                        .contains("<b>remote</b> · nothing new"));
    }

    @Test
    void saysNothingIsNewSilently() {
        DigestMessage.Rendered rendered = DigestMessage.render(List.of(), List.of(BUCHAREST_RUN));

        // Silence would mean something broke, so an empty digest is still sent, without a sound.
        assertThat(rendered.silent()).isTrue();
        assertThat(rendered.parts()).singleElement().asString().contains("<b>bucharest</b> · nothing new");
    }

    @Test
    void showsAnEmployersBestThreeAndCountsTheRest() {
        List<Notes.VacancyNote> notes = new ArrayList<>();
        for (int i = 1; i <= 5; i++) {
            notes.add(vacancy(i, "bucharest", "match", 40 - i, "Deutsche Bank", "Backend Engineer " + i));
        }
        notes.add(vacancy(9, "bucharest", "match", 20, "Endava", "Java Developer"));

        String text =
                DigestMessage.render(notes, List.of(BUCHAREST_RUN)).parts().getFirst();

        assertThat(text)
                .contains("Backend Engineer 1", "Backend Engineer 3", "<i>+2 more at Deutsche Bank</i>", "Endava");
        assertThat(text).doesNotContain("Backend Engineer 4");
    }

    @Test
    void showsAVacancyTwoIntentsFoundOnce() {
        List<Notes.VacancyNote> notes = List.of(
                vacancy(1, "bucharest", "match", 30, "Inetum", "Senior Java Developer"),
                vacancy(1, "remote", "match", 30, "Inetum", "Senior Java Developer"));

        String text = DigestMessage.render(notes, List.of(BUCHAREST_RUN, REMOTE_RUN))
                .parts()
                .getFirst();

        assertThat(text.split("Senior Java Developer", -1)).hasSize(2);
    }

    @Test
    void foldsEachSectionIntoAQuoteTheReaderExpands() {
        List<Notes.VacancyNote> notes = List.of(
                vacancy(1, "bucharest", "match", 30, "Inetum", "Senior Java Developer"),
                vacancy(2, "bucharest", "match", 25, "Endava", "Java Developer"));

        String text =
                DigestMessage.render(notes, List.of(BUCHAREST_RUN)).parts().getFirst();

        // The counts stay visible; the vacancies of a section are one quote, opened on demand.
        assertThat(text.split("<blockquote expandable>", -1)).hasSize(2);
        assertThat(text).contains("Endava · Bucharest, hybrid · 30 Sep</blockquote>");
    }

    @Test
    void saysWhereElseAVacancyIsListed() {
        Notes.VacancyNote seen = vacancy(1, "bucharest", "match", 30, "Endava", "Senior Java Developer");
        Notes.VacancyNote linked = new Notes.VacancyNote(
                seen.kind(),
                seen.intent(),
                seen.run(),
                seen.section(),
                seen.posting(),
                seen.title(),
                seen.url(),
                seen.employer(),
                seen.where(),
                seen.score(),
                seen.published(),
                seen.unknown(),
                seen.event(),
                List.of("hipo.ro", "peviitor.ro"));

        String text = DigestMessage.render(List.of(linked), List.of(BUCHAREST_RUN))
                .parts()
                .getFirst();

        assertThat(text).contains("Endava · Bucharest, hybrid · 30 Sep · also on hipo.ro, peviitor.ro</blockquote>");
    }

    @Test
    void cutsALongDigestBetweenVacancies() {
        List<Notes.VacancyNote> notes = new ArrayList<>();
        for (int i = 1; i <= 15; i++) {
            notes.add(vacancy(i, "bucharest", "match", 30, "Employer " + i, "A title long enough ".repeat(12) + i));
        }

        List<String> parts = DigestMessage.render(notes, List.of(BUCHAREST_RUN)).parts();

        assertThat(parts).hasSizeGreaterThan(1);
        assertThat(parts)
                .allSatisfy(part -> assertThat(part.length()).isLessThanOrEqualTo(DigestMessage.MESSAGE_LIMIT));
        assertThat(parts).allSatisfy(part -> assertThat(part).doesNotEndWith("<a"));
        // A quote is never cut between two messages: each opens and closes in its own.
        assertThat(parts)
                .allSatisfy(part -> assertThat(part.split("<blockquote expandable>", -1).length)
                        .isEqualTo(part.split("</blockquote>", -1).length));
    }

    private static Notes.VacancyNote vacancy(
            long posting, String intent, String section, int score, String employer, String title) {
        return new Notes.VacancyNote(
                Notes.VACANCY,
                intent,
                12,
                section,
                posting,
                title,
                "https://boards.example.org/" + posting,
                employer,
                "Bucharest, hybrid",
                score,
                "2026-09-30",
                section.equals("look") ? List.of("level unknown (nothing in the posting says)") : List.of(),
                "appeared",
                List.of());
    }
}
