package dev.jobradar.radar.scan;

import java.util.List;

/**
 * The configuration cannot be imported, with every reason found. Thrown before anything is written, so the
 * application stops with the whole list instead of the first problem, and the database stays as it was.
 */
public final class InvalidConfigurationException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    // An array, because an exception is serializable and a List field is not declared to be.
    private final String[] problems;

    public InvalidConfigurationException(List<String> problems) {
        super("The configuration cannot be imported:"
                + String.join(
                        "",
                        problems.stream()
                                .map(problem -> System.lineSeparator() + "  - " + problem)
                                .toList()));
        this.problems = problems.toArray(String[]::new);
    }

    public InvalidConfigurationException(String problem) {
        this(List.of(problem));
    }

    public List<String> problems() {
        return List.of(problems);
    }
}
