package dev.jobradar.radar.scoring;

import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * The scoring profile file: several named profiles, one per way of ranking, each registered as a version of its
 * own. Two intents that should rank differently — Bucharest onsite with a relocation penalty for Cluj, remote from
 * Romania without one — name two profiles (ADR-0015).
 */
public record ScoringProfileFile(List<ScoringProfile> profiles) {

    public ScoringProfileFile {
        if (profiles == null || profiles.isEmpty()) {
            throw new IllegalArgumentException("The scoring profile file needs at least one profile");
        }
        profiles = List.copyOf(profiles);
        Set<String> names = new HashSet<>();
        for (ScoringProfile profile : profiles) {
            if (!names.add(Objects.requireNonNull(profile, "profile").name())) {
                throw new IllegalArgumentException("Two profiles are named " + profile.name());
            }
        }
    }
}
