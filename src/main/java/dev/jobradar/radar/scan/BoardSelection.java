package dev.jobradar.radar.scan;

import dev.jobradar.harvest.run.RunId;
import dev.jobradar.radar.company.Board;
import dev.jobradar.radar.company.BoardId;
import dev.jobradar.radar.company.BoardScopes;
import dev.jobradar.radar.company.Boards;
import dev.jobradar.radar.company.Scope;
import dev.jobradar.radar.interpretation.WorkArrangement;
import dev.jobradar.radar.person.IntentFile;
import dev.jobradar.radar.person.Intents;
import dev.jobradar.radar.person.SourceSelection;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.springframework.stereotype.Component;

/**
 * Which boards a run polls: every active board whose scope in force for the run fits at least one intent that
 * selects by scope, plus the boards an intent names, minus the ones every intent that would poll it excludes
 * (ADR-0014, ADR-0015). A scope restricts only on the axes it names.
 */
@Component
public class BoardSelection {

    private final Boards boards;
    private final BoardScopes scopes;
    private final Intents intents;

    public BoardSelection(Boards boards, BoardScopes scopes, Intents intents) {
        this.boards = boards;
        this.scopes = scopes;
        this.intents = intents;
    }

    public List<Board> forRun(RunId run) {
        List<Intents.Intent> all = intents.all();
        Set<BoardId> included = new HashSet<>();
        Set<BoardId> excluded = new HashSet<>();
        for (Intents.Intent intent : all) {
            included.addAll(intents.boards(intent, true));
            excluded.addAll(intents.boards(intent, false));
        }
        return boards.active().stream()
                .filter(board -> included.contains(board.id())
                        || (!excluded.contains(board.id())
                                && all.stream()
                                        .filter(intent -> intent.sourceSelection() == SourceSelection.BY_SCOPE)
                                        .anyMatch(intent -> scopes.inForce(board.id(), run)
                                                .map(scope -> fits(scope, intent.criteria()))
                                                .orElse(true))))
                .toList();
    }

    /** Whether a board that covers this scope can hold a vacancy the intent looks for. */
    static boolean fits(Scope scope, IntentFile.Criteria criteria) {
        boolean remoteWanted = criteria.workArrangements().contains(WorkArrangement.REMOTE);
        boolean place = criteria.countries().isEmpty()
                || overlaps(scope.countries(), criteria.countries())
                // A remote vacancy open to the intent's countries may be posted anywhere.
                || (remoteWanted && covers(scope.workArrangements(), WorkArrangement.REMOTE));
        return place
                && overlaps(scope.workArrangements(), criteria.workArrangements())
                && overlaps(scope.roleFamilies(), criteria.roleFamilies())
                && overlaps(scope.languages(), criteria.languages());
    }

    // An absent restriction on either side covers everything on its axis.
    private static <T> boolean overlaps(Collection<T> covered, Collection<T> wanted) {
        return covered == null || wanted.isEmpty() || covered.stream().anyMatch(wanted::contains);
    }

    private static <T> boolean covers(Collection<T> covered, T value) {
        return covered == null || covered.contains(value);
    }
}
