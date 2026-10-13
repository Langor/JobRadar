package dev.jobradar.radar.adapter;

import java.util.List;

/**
 * A posting a listing counts and does not show, such as one being withdrawn or edited. The listing proves nothing of
 * it, neither that it is there nor that it is gone (invariant 3); it is evidence for every other posting of the board
 * once this one is known for which it is (ADR-0022 addendum of 2026-10-13).
 *
 * @param endings what the posting's identifier on the board ends with, any one of these; none when the listing says
 *     nothing that could tell which posting it is
 */
public record Withheld(List<String> endings) {

    public Withheld {
        endings = List.copyOf(endings);
    }

    /** Whether this may be the posting with that identifier: by how it ends, never by what it holds inside. */
    public boolean names(String externalId) {
        return endings.stream().anyMatch(externalId::endsWith);
    }
}
