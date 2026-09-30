package dev.jobradar.radar.company;

import dev.jobradar.harvest.run.RunId;
import dev.jobradar.radar.interpretation.RoleFamily;
import dev.jobradar.radar.interpretation.WorkArrangement;
import java.sql.Array;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * A board's scope as a history (ADR-0014 addendum). A row applies to the runs after the run it names, and a row
 * naming no run applies from the beginning; the scope in force for run N is the row with the greatest run below
 * N. Runs rather than timestamps mark a change, for the reason ADR-0007 gives for watermarks (invariant 10).
 */
@Component
public final class BoardScopes {

    private static final String COLUMNS =
            "id, effective_after_run_id, countries, work_arrangements, role_families," + " languages";

    private final JdbcClient jdbc;
    private final Clock clock;

    public BoardScopes(JdbcClient jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    /** What the board claimed to cover during the given run, if it claimed anything by then. */
    public Optional<Scope> inForce(BoardId board, RunId run) {
        String sql = "SELECT " + COLUMNS + """
                 FROM radar.board_scope
                WHERE board_id = :board AND (effective_after_run_id IS NULL OR effective_after_run_id < :run)
                ORDER BY effective_after_run_id DESC NULLS LAST
                LIMIT 1""";
        return jdbc.sql(sql)
                .param("board", board.value())
                .param("run", run.value())
                .query((row, n) -> stored(row))
                .optional()
                .map(Stored::scope);
    }

    /** What the board claims to cover now: the latest row. */
    public Optional<Scope> current(BoardId board) {
        return latest(board).map(Stored::scope);
    }

    /**
     * Records the scope the configuration declares and says whether it wrote anything. An unchanged scope writes
     * nothing. A changed one applies to the runs after the last run so far; if no run has started since the latest
     * row was written, nobody has read that row yet and it is corrected in place instead of stacked.
     */
    boolean declare(BoardId board, Scope scope) {
        Objects.requireNonNull(scope, "scope");
        Optional<Stored> latest = latest(board);
        if (latest.isPresent() && latest.get().scope().equals(scope)) {
            return false;
        }
        Long lastRun = jdbc.sql("SELECT max(id) FROM harvest.run")
                .query(Long.class)
                .optional()
                .orElse(null);
        if (latest.isPresent() && Objects.equals(latest.get().afterRun(), lastRun)) {
            String update = """
                    UPDATE radar.board_scope
                    SET countries = :countries, work_arrangements = :workArrangements,
                        role_families = :roleFamilies, languages = :languages, declared_at = :declaredAt
                    WHERE id = :id""";
            bind(jdbc.sql(update), scope).param("id", latest.get().id()).update();
        } else {
            String insert = """
                    INSERT INTO radar.board_scope (board_id, effective_after_run_id, countries, work_arrangements,
                                                   role_families, languages, declared_at)
                    VALUES (:board, :afterRun, :countries, :workArrangements, :roleFamilies, :languages,
                            :declaredAt)""";
            bind(jdbc.sql(insert), scope)
                    .param("board", board.value())
                    .param("afterRun", lastRun)
                    .update();
        }
        return true;
    }

    private Optional<Stored> latest(BoardId board) {
        String sql = "SELECT " + COLUMNS + """
                 FROM radar.board_scope
                WHERE board_id = :board
                ORDER BY effective_after_run_id DESC NULLS LAST
                LIMIT 1""";
        return jdbc.sql(sql)
                .param("board", board.value())
                .query((row, n) -> stored(row))
                .optional();
    }

    private JdbcClient.StatementSpec bind(JdbcClient.StatementSpec statement, Scope scope) {
        return statement
                .param("countries", array(scope.countries(), Function.identity()))
                .param("workArrangements", array(scope.workArrangements(), BoardScopes::value))
                .param("roleFamilies", array(scope.roleFamilies(), BoardScopes::value))
                .param("languages", array(scope.languages(), Function.identity()))
                .param("declaredAt", OffsetDateTime.now(clock));
    }

    private static Stored stored(ResultSet row) throws SQLException {
        long afterRun = row.getLong("effective_after_run_id");
        Long after = row.wasNull() ? null : afterRun;
        Scope scope = new Scope(
                list(row.getArray("countries"), Function.identity()),
                list(row.getArray("work_arrangements"), text -> WorkArrangement.valueOf(constant(text))),
                list(row.getArray("role_families"), text -> RoleFamily.valueOf(constant(text))),
                list(row.getArray("languages"), Function.identity()));
        return new Stored(row.getLong("id"), after, scope);
    }

    private static <T> String[] array(List<T> values, Function<T, String> text) {
        return values == null ? null : values.stream().map(text).toArray(String[]::new);
    }

    private static <T> List<T> list(Array array, Function<String, T> value) throws SQLException {
        if (array == null) {
            return null;
        }
        return Arrays.stream((String[]) array.getArray()).map(value).toList();
    }

    private static String value(Enum<?> constant) {
        return constant.name().toLowerCase(Locale.ROOT);
    }

    private static String constant(String text) {
        return text.toUpperCase(Locale.ROOT);
    }

    private record Stored(long id, Long afterRun, Scope scope) {}
}
