package dev.jobradar.harvest.robots;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The rules of one robots.txt for one product token, as RFC 9309 defines them: groups naming the token are
 * merged, and only when none does are the groups for {@code *} used; the longest matching rule wins, and an
 * allow wins a tie. Lines that are not rules are ignored, as the RFC requires, rather than failing the file.
 *
 * <p>{@code Crawl-delay} is not part of the RFC. It is honoured anyway as a lower bound on the host's delay,
 * because it is the site saying how fast is too fast.
 */
public final class RobotsRules {

    private static final Pattern PERCENT_ESCAPE = Pattern.compile("%[0-9a-fA-F]{2}");
    private static final RobotsRules ALLOW_ALL = new RobotsRules(List.of(), Optional.empty());
    private static final RobotsRules DISALLOW_ALL = new RobotsRules(List.of(new Rule(false, "/")), Optional.empty());

    private final List<Rule> rules;
    private final Optional<Duration> crawlDelay;

    private RobotsRules(List<Rule> rules, Optional<Duration> crawlDelay) {
        this.rules = List.copyOf(rules);
        this.crawlDelay = crawlDelay;
    }

    /** A file that does not exist: everything is allowed (RFC 9309, 2.3.1.3). */
    public static RobotsRules allowAll() {
        return ALLOW_ALL;
    }

    /** A file that could not be read: everything is disallowed (RFC 9309, 2.3.1.4). */
    public static RobotsRules disallowAll() {
        return DISALLOW_ALL;
    }

    public static RobotsRules parse(String file, String productToken) {
        String token = productToken.toLowerCase(Locale.ROOT);
        List<Group> groups = new ArrayList<>();
        Group current = null;
        boolean inAgentLines = false;
        for (String rawLine : file.split("\r\n|\r|\n")) {
            int comment = rawLine.indexOf('#');
            String line = (comment >= 0 ? rawLine.substring(0, comment) : rawLine).strip();
            int colon = line.indexOf(':');
            if (colon <= 0) {
                continue;
            }
            String key = line.substring(0, colon).strip().toLowerCase(Locale.ROOT);
            String value = line.substring(colon + 1).strip();
            switch (key) {
                case "user-agent" -> {
                    if (current == null || !inAgentLines) {
                        current = new Group();
                        groups.add(current);
                    }
                    current.agents.add(value.toLowerCase(Locale.ROOT));
                    inAgentLines = true;
                }
                case "allow", "disallow" -> {
                    inAgentLines = false;
                    // An empty pattern matches nothing; a rule before any user-agent line belongs to no group.
                    if (current != null && !value.isEmpty()) {
                        current.rules.add(new Rule(key.equals("allow"), value));
                    }
                }
                case "crawl-delay" -> {
                    inAgentLines = false;
                    if (current != null) {
                        current.crawlDelay = parseDelay(value);
                    }
                }
                default -> inAgentLines = false;
            }
        }
        List<Group> named = groups.stream().filter(group -> group.names(token)).toList();
        List<Group> applicable = named.isEmpty()
                ? groups.stream().filter(group -> group.agents.contains("*")).toList()
                : named;
        List<Rule> merged = new ArrayList<>();
        Optional<Duration> delay = Optional.empty();
        for (Group group : applicable) {
            merged.addAll(group.rules);
            if (group.crawlDelay.isPresent()
                    && (delay.isEmpty() || group.crawlDelay.get().compareTo(delay.get()) > 0)) {
                delay = group.crawlDelay;
            }
        }
        return new RobotsRules(merged, delay);
    }

    /** Whether the address may be fetched. robots.txt itself always may (RFC 9309, 2.2.2). */
    public boolean allows(URI address) {
        String path = address.getRawPath() == null || address.getRawPath().isEmpty() ? "/" : address.getRawPath();
        if (path.equals("/robots.txt")) {
            return true;
        }
        String target = normalise(address.getRawQuery() == null ? path : path + "?" + address.getRawQuery());
        return rules.stream()
                .filter(rule -> rule.matches(target))
                .max(Comparator.comparingInt((Rule rule) -> rule.pattern.length())
                        .thenComparing(rule -> rule.allow))
                .map(rule -> rule.allow)
                .orElse(true);
    }

    public Optional<Duration> crawlDelay() {
        return crawlDelay;
    }

    private static Optional<Duration> parseDelay(String value) {
        try {
            double seconds = Double.parseDouble(value);
            return seconds >= 0 && Double.isFinite(seconds)
                    ? Optional.of(Duration.ofMillis(Math.round(seconds * 1000)))
                    : Optional.empty();
        } catch (NumberFormatException e) {
            // A malformed value is ignored like any other malformed line (RFC 9309, 2.2).
            return Optional.empty();
        }
    }

    // Both sides are compared in one form: characters outside US-ASCII percent-encoded as UTF-8, and existing
    // escapes in upper case (RFC 9309, 2.2.2).
    static String normalise(String text) {
        StringBuilder encoded = new StringBuilder(text.length());
        for (byte octet : text.getBytes(StandardCharsets.UTF_8)) {
            if (octet < 0) {
                encoded.append('%').append(HexFormat.of().withUpperCase().toHexDigits(octet));
            } else {
                encoded.append((char) octet);
            }
        }
        Matcher escape = PERCENT_ESCAPE.matcher(encoded);
        return escape.replaceAll(result -> result.group().toUpperCase(Locale.ROOT));
    }

    private static final class Group {

        private final List<String> agents = new ArrayList<>();
        private final List<Rule> rules = new ArrayList<>();
        private Optional<Duration> crawlDelay = Optional.empty();

        // A line may carry a version, as in "JobRadar/0.1"; the product token is the part before it.
        boolean names(String token) {
            return agents.stream().anyMatch(agent -> agent.equals(token) || agent.startsWith(token + "/"));
        }
    }

    private static final class Rule {

        private final boolean allow;
        private final String pattern;
        private final Pattern compiled;
        private final boolean anchoredAtEnd;

        Rule(boolean allow, String pattern) {
            this.allow = allow;
            this.pattern = normalise(pattern);
            this.anchoredAtEnd = this.pattern.endsWith("$");
            String body = anchoredAtEnd ? this.pattern.substring(0, this.pattern.length() - 1) : this.pattern;
            StringBuilder regex = new StringBuilder();
            for (String literal : body.split("\\*", -1)) {
                if (!regex.isEmpty()) {
                    regex.append(".*");
                }
                regex.append(Pattern.quote(literal));
            }
            this.compiled = Pattern.compile(regex.toString(), Pattern.DOTALL);
        }

        boolean matches(String target) {
            Matcher matcher = compiled.matcher(target);
            return anchoredAtEnd ? matcher.matches() : matcher.lookingAt();
        }
    }
}
