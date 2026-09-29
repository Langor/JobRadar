package dev.jobradar.architecture;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Reads Flyway migrations and reports foreign keys that point against person, then radar, then harvest
 * (ADR-0011, rule 2). Bytecode cannot see the schema, so this is the schema's half of the architecture test.
 */
final class ForeignKeyDirection {

    private static final Map<String, Set<String>> MAY_REFERENCE = Map.of(
            "harvest", Set.of("harvest"),
            "radar", Set.of("radar", "harvest"),
            "person", Set.of("person", "radar", "harvest"));

    private static final Pattern BLOCK_COMMENT = Pattern.compile("/\\*.*?\\*/", Pattern.DOTALL);
    private static final Pattern LINE_COMMENT = Pattern.compile("--[^\\n]*");
    private static final String NAME = "\"?[a-z_][a-z0-9_]*\"?";
    private static final String QUALIFIABLE_NAME = "(" + NAME + "(?:\\." + NAME + ")?)";
    private static final Pattern TABLE_STATEMENT =
            Pattern.compile("^(?:create (?:unlogged )?table(?: if not exists)?|alter table(?: if exists)?(?: only)?) "
                    + QUALIFIABLE_NAME);
    private static final Pattern REFERENCE = Pattern.compile("\\breferences " + QUALIFIABLE_NAME);

    private ForeignKeyDirection() {}

    /** Violations in one migration, each naming the migration and the offending table or reference. */
    static List<String> violationsIn(String migration, String sql) {
        String code =
                LINE_COMMENT.matcher(BLOCK_COMMENT.matcher(sql).replaceAll(" ")).replaceAll(" ");
        List<String> violations = new ArrayList<>();
        for (String rawStatement : code.toLowerCase(Locale.ROOT).split(";")) {
            String statement = rawStatement.strip().replaceAll("\\s+", " ");
            Matcher table = TABLE_STATEMENT.matcher(statement);
            Matcher reference = REFERENCE.matcher(statement);
            if (!table.find()) {
                if (reference.find()) {
                    violations.add(migration + ": a reference outside CREATE or ALTER TABLE cannot be attributed: "
                            + reference.group(1));
                }
                continue;
            }
            String owner = unquoted(table.group(1));
            Optional<Set<String>> allowed = schemaOf(owner).map(MAY_REFERENCE::get);
            if (allowed.isEmpty()) {
                violations.add(migration + ": table " + owner + " is not in the harvest, radar or person schema");
                continue;
            }
            while (reference.find()) {
                String target = unquoted(reference.group(1));
                Optional<String> targetSchema = schemaOf(target);
                if (targetSchema.isEmpty()) {
                    violations.add(migration + ": " + owner + " references " + target + " without a schema");
                } else if (!allowed.get().contains(targetSchema.get())) {
                    violations.add(migration + ": " + owner + " references " + target
                            + ", against the direction person -> radar -> harvest");
                }
            }
        }
        return violations;
    }

    private static Optional<String> schemaOf(String qualifiedName) {
        int dot = qualifiedName.indexOf('.');
        return dot < 0 ? Optional.empty() : Optional.of(qualifiedName.substring(0, dot));
    }

    private static String unquoted(String name) {
        return name.replace("\"", "");
    }
}
