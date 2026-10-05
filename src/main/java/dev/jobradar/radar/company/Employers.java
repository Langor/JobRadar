package dev.jobradar.radar.company;

import dev.jobradar.radar.interpretation.Normaliser;
import java.sql.Array;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * The companies as employers: the names each goes by, for telling whose a vacancy on a board of many employers is
 * (ADR-0024 addendum of 2026-10-01, ADR-0004 addendum of 2026-10-05). Matching is by the whole name as the
 * normalisation rules compare names, never by a part of one, so Deutsche Bank is not Deutsche Bahn.
 */
@Component
public class Employers {

    private final JdbcClient jdbc;

    public Employers(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Every company with the names it goes by. */
    public List<Employer> all() {
        String sql = "SELECT id, canonical_key, display_name, also_known_as FROM radar.company ORDER BY id";
        return jdbc.sql(sql)
                .query((row, n) -> new Employer(
                        row.getLong("id"),
                        row.getString("canonical_key"),
                        row.getString("display_name"),
                        names(row.getArray("also_known_as"))))
                .list();
    }

    /** The companies by the names they go by, compared under the given rules. */
    public Names named(Normaliser normaliser) {
        return new Names(all(), normaliser);
    }

    private static List<String> names(Array array) throws SQLException {
        return List.of((String[]) array.getArray());
    }

    /**
     * A company, and the names it goes by besides the one it is shown under.
     *
     * @param id the row of radar.company
     * @param key its canonical key, which never changes
     */
    public record Employer(long id, String key, String name, List<String> alsoKnownAs) {

        public Employer {
            Objects.requireNonNull(key, "key");
            Objects.requireNonNull(name, "name");
            alsoKnownAs = List.copyOf(alsoKnownAs);
        }
    }

    /** Companies found by a name an employer goes by, or by their row. */
    public static final class Names {

        private final Normaliser normaliser;
        private final Map<String, Employer> byName = new HashMap<>();
        private final Map<Long, Employer> byId = new HashMap<>();

        Names(List<Employer> employers, Normaliser normaliser) {
            this.normaliser = normaliser;
            // The import refuses a name two companies go by; one stored before that check is no one's.
            Set<String> shared = new HashSet<>();
            for (Employer employer : employers) {
                byId.put(employer.id(), employer);
                List<String> all = new ArrayList<>(employer.alsoKnownAs());
                all.add(employer.name());
                for (String name : all) {
                    String compared = normaliser.employer(name);
                    Employer before = byName.putIfAbsent(compared, employer);
                    if (before != null && before.id() != employer.id()) {
                        shared.add(compared);
                    }
                }
            }
            shared.forEach(byName::remove);
        }

        /** The company that goes by the name, if one does. */
        public Optional<Employer> of(String name) {
            return Optional.ofNullable(byName.get(normaliser.employer(name)));
        }

        /** The company of a row of radar.company. */
        public Optional<Employer> byId(long id) {
            return Optional.ofNullable(byId.get(id));
        }

        /** A name as the rules compare it. */
        public String compared(String name) {
            return normaliser.employer(name);
        }
    }
}
