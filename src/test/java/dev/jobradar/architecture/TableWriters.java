package dev.jobradar.architecture;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Reads the SQL in Java sources and reports writes to a table from a package that does not own it (ADR-0023,
 * docs/design/modules.md), and personal data read by the packages whose output is public. Bytecode cannot see
 * SQL, so this is the SQL's half of the architecture test, in the manner of ForeignKeyDirection.
 *
 * <p>Columns are not distinguished: a package allowed to update a table for the columns modules.md gives it
 * could update the others too. The table below and modules.md are the record of which columns those are.
 */
final class TableWriters {

    /** A table's writing package, and the packages that update some of its columns. */
    record Writers(String owner, Set<String> updatingColumnsToo) {

        Writers(String owner) {
            this(owner, Set.of());
        }
    }

    // Mirrors "Who writes each table" in docs/design/modules.md. A table missing here has no writer yet.
    private static final Map<String, Writers> WRITERS = Map.ofEntries(
            Map.entry("harvest.source", new Writers("harvest.source")),
            Map.entry("harvest.robots_cache", new Writers("harvest.robots")),
            Map.entry("harvest.run", new Writers("harvest.run")),
            Map.entry("harvest.fetch_attempt", new Writers("harvest.run", Set.of("harvest.fetch"))),
            Map.entry("harvest.fetch_page", new Writers("harvest.fetch")),
            Map.entry("harvest.snapshot", new Writers("harvest.archive")),
            Map.entry("harvest.snapshot_dictionary", new Writers("harvest.archive")),
            Map.entry("radar.rule_set_version", new Writers("radar.interpretation")),
            Map.entry("radar.company", new Writers("radar.company")),
            Map.entry("radar.board", new Writers("radar.company")),
            Map.entry("radar.board_scope", new Writers("radar.company")),
            Map.entry("radar.vacancy_group", new Writers("radar.posting")),
            Map.entry("radar.posting", new Writers("radar.posting", Set.of("radar.presence"))),
            Map.entry("radar.posting_link", new Writers("radar.posting")),
            Map.entry("radar.posting_content", new Writers("radar.posting")),
            Map.entry("radar.observation", new Writers("radar.presence")),
            Map.entry("radar.presence_event", new Writers("radar.presence")),
            Map.entry("radar.posting_check", new Writers("radar.presence")),
            Map.entry("radar.attribute", new Writers("radar.interpretation")),
            Map.entry("radar.skill_mention", new Writers("radar.interpretation")),
            Map.entry("radar.posting_flag", new Writers("radar.interpretation")),
            Map.entry("radar.score", new Writers("radar.scoring")),
            Map.entry("radar.score_term", new Writers("radar.scoring")),
            Map.entry("radar.market_snapshot", new Writers("radar.market")),
            Map.entry("radar.projection_state", new Writers("radar.search")),
            Map.entry("person.person", new Writers("radar.person")),
            Map.entry("person.intent", new Writers("radar.person")),
            Map.entry("person.intent_board", new Writers("radar.person")),
            Map.entry("person.delivery_channel", new Writers("radar.person")),
            Map.entry("person.subscription", new Writers("radar.person", Set.of("radar.notify"))),
            Map.entry("person.annotation", new Writers("radar.person")),
            Map.entry("person.notification", new Writers("radar.notify")));

    // The index and the market slices are what the public instance exposes (ADR-0015, ADR-0023).
    private static final Set<String> PUBLIC_OUTPUTS = Set.of("radar.search", "radar.market");

    private static final Pattern WRITE = Pattern.compile(
            "\\b(insert\\s+into|update|delete\\s+from|merge\\s+into)\\s+([a-z_]+\\.[a-z_]+)\\b",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern PERSONAL_TABLE = Pattern.compile("\\bperson\\.[a-z_]+\\b", Pattern.CASE_INSENSITIVE);

    private TableWriters() {}

    /** Tables written in one source file, each as "statement table". */
    static List<String> writesIn(String source) {
        List<String> writes = new ArrayList<>();
        Matcher write = WRITE.matcher(source);
        while (write.find()) {
            writes.add(verb(write.group(1)) + " " + write.group(2).toLowerCase(Locale.ROOT));
        }
        return writes;
    }

    /** Violations in one source file of the given package, each naming the file and the statement. */
    static List<String> violationsIn(String file, String javaPackage, String source) {
        List<String> violations = new ArrayList<>();
        for (String write : writesIn(source)) {
            String verb = write.substring(0, write.indexOf(' '));
            String table = write.substring(write.indexOf(' ') + 1);
            Writers writers = WRITERS.get(table);
            if (writers == null) {
                violations.add(file + ": " + write + ", a table with no writer in docs/design/modules.md");
            } else if (!writers.owner().equals(javaPackage)
                    && !(verb.equals("update") && writers.updatingColumnsToo().contains(javaPackage))) {
                violations.add(file + ": " + write + " from " + javaPackage + ", but " + table + " is written by "
                        + writers.owner());
            }
        }
        if (PUBLIC_OUTPUTS.contains(javaPackage)
                && PERSONAL_TABLE.matcher(source).find()) {
            violations.add(file + ": " + javaPackage + " reads personal data, which the public instance would expose");
        }
        return violations;
    }

    private static String verb(String statement) {
        return statement.toLowerCase(Locale.ROOT).split("\\s+")[0];
    }
}
