package dev.jobradar.radar.report;

import dev.jobradar.radar.interpretation.Text;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;

/**
 * Vacancies grouped by employer, an employer's best few first and the rest set aside: one employer posting twenty
 * similar vacancies would otherwise fill a section on its own. The order of the input is kept, so a list sorted by
 * score gives the employers in the order of their best vacancy.
 */
public final class EmployerGroups {

    /** How many vacancies of one employer a list shows before it folds the rest away. */
    public static final int SHOWN = 3;

    private EmployerGroups() {}

    /**
     * One employer's vacancies.
     *
     * @param employer the name as the first of its vacancies writes it
     * @param shown its best, in the order given
     * @param more the rest
     */
    public record Group<T>(String employer, List<T> shown, List<T> more) {

        public Group {
            shown = List.copyOf(shown);
            more = List.copyOf(more);
        }
    }

    /** Groups by employer, compared folded; a vacancy that names no employer is a group of its own. */
    public static <T> List<Group<T>> of(List<T> items, Function<T, Optional<String>> employer, int shown) {
        Map<String, List<T>> byEmployer = new LinkedHashMap<>();
        Map<String, String> names = new LinkedHashMap<>();
        int unnamed = 0;
        for (T item : items) {
            Optional<String> name = employer.apply(item);
            String key = name.map(Text::fold).orElse("\u0000" + unnamed++);
            byEmployer.computeIfAbsent(key, any -> new ArrayList<>()).add(item);
            names.putIfAbsent(key, name.orElse("—"));
        }
        List<Group<T>> groups = new ArrayList<>();
        byEmployer.forEach((key, all) -> groups.add(new Group<>(
                names.get(key),
                all.subList(0, Math.min(shown, all.size())),
                all.subList(Math.min(shown, all.size()), all.size()))));
        return groups;
    }
}
