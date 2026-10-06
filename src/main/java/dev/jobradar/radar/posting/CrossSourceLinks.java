package dev.jobradar.radar.posting;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Pattern;

/**
 * Which postings are one position seen in several sources (ADR-0004 and its addendum of 2026-10-05), decided from what
 * the postings say and nothing else, so it can be read and tested apart from the database.
 *
 * <p>Three kinds of evidence link postings of two boards. An address: a posting on a board of many employers whose link
 * leads to a posting of another board, its identifier whole in the address. An identifier: one a posting's own page
 * states, such as a requisition number, whole in the address or the identifier of a posting of the same employer on
 * another board. A likeness: the same employer and the same title once normalised, in places that do not contradict
 * each other, with no arrangement in one title the other's title contradicts, and only where each of the two boards
 * has exactly one posting so alike; two boards with nine alike postings each would be guesses, and a guess that joins
 * two positions swallows one without a trace. A group never holds two postings of one board, but for two cases: a
 * posting published again on the board it left, under a new identifier, continues the one it replaces (ADR-0004 case
 * 2); and a board of many employers that lists one position twice, joined by an address or an identifier.
 */
final class CrossSourceLinks {

    // An identifier shorter than this could be part of another one by chance.
    private static final int SHORTEST_IDENTIFIER = 5;
    // Across hosts of one domain — tenants of one hosted service — only an identifier this long is taken as unique.
    private static final int SHORTEST_IDENTIFIER_ACROSS_HOSTS = 10;
    private static final Pattern SCHEME = Pattern.compile("^[a-z][a-z0-9+.-]*://");
    private static final Set<String> SECOND_LEVELS = Set.of("co", "com", "org", "net", "ac", "gov", "edu");
    // How long after a posting was last listed one alike, published again on its board, still continues it.
    private static final Duration CONTINUATION_WINDOW = Duration.ofDays(14);

    private CrossSourceLinks() {}

    /**
     * A posting as linking sees it.
     *
     * @param ofManyEmployers whether its board is a board of many employers, whose links may lead to other boards
     * @param similarityKey its employer and normalised title, when both are known
     * @param cities the places it is in, by key; empty when unknown
     * @param employer its employer as linking compares them: a company's key, or a name no company goes by
     * @param statedIdentifier the identifier its own page states for it
     * @param titleArrangement the work arrangement its title names, when it names exactly one
     * @param listing how its board's complete listings have shown it, for a continuation; empty on a board whose
     *     listing is never evidence
     */
    record Candidate(
            long posting,
            long board,
            boolean ofManyEmployers,
            String externalId,
            Optional<String> url,
            Optional<String> similarityKey,
            Set<String> cities,
            boolean active,
            Optional<String> employer,
            Optional<String> statedIdentifier,
            Optional<String> titleArrangement,
            Optional<Listed> listing) {

        Candidate {
            Objects.requireNonNull(externalId, "externalId");
            Objects.requireNonNull(url, "url");
            Objects.requireNonNull(similarityKey, "similarityKey");
            cities = Set.copyOf(cities);
            Objects.requireNonNull(employer, "employer");
            Objects.requireNonNull(statedIdentifier, "statedIdentifier");
            Objects.requireNonNull(titleArrangement, "titleArrangement");
            Objects.requireNonNull(listing, "listing");
        }

        Candidate(
                long posting,
                long board,
                boolean ofManyEmployers,
                String externalId,
                Optional<String> url,
                Optional<String> similarityKey,
                Set<String> cities,
                boolean active) {
            this(
                    posting,
                    board,
                    ofManyEmployers,
                    externalId,
                    url,
                    similarityKey,
                    cities,
                    active,
                    Optional.empty(),
                    Optional.empty(),
                    Optional.empty(),
                    Optional.empty());
        }

        Candidate withEmployer(String key, String identifier) {
            return new Candidate(
                    posting,
                    board,
                    ofManyEmployers,
                    externalId,
                    url,
                    similarityKey,
                    cities,
                    active,
                    Optional.of(key),
                    Optional.ofNullable(identifier),
                    titleArrangement,
                    listing);
        }

        Candidate withTitleArrangement(String arrangement) {
            return new Candidate(
                    posting,
                    board,
                    ofManyEmployers,
                    externalId,
                    url,
                    similarityKey,
                    cities,
                    active,
                    employer,
                    statedIdentifier,
                    Optional.of(arrangement),
                    listing);
        }

        Candidate withListing(Listed listed) {
            return new Candidate(
                    posting,
                    board,
                    ofManyEmployers,
                    externalId,
                    url,
                    similarityKey,
                    cities,
                    active,
                    employer,
                    statedIdentifier,
                    titleArrangement,
                    Optional.of(listed));
        }
    }

    /**
     * How a complete listing has shown a posting.
     *
     * @param missing whether the latest complete listing of its board went without it
     * @param firstSeen when it was first read
     * @param lastConfirmed when a listing last showed it
     */
    record Listed(boolean missing, Instant firstSeen, Instant lastConfirmed) {

        Listed {
            Objects.requireNonNull(firstSeen, "firstSeen");
            Objects.requireNonNull(lastConfirmed, "lastConfirmed");
        }
    }

    /**
     * A link already recorded.
     *
     * @param continuation whether it joins a posting to the one of its own board it replaces
     */
    record Recorded(long from, long to, boolean continuation) {

        Recorded(long from, long to) {
            this(from, to, false);
        }
    }

    /** How a link was found. */
    enum Evidence {
        ADDRESS,
        IDENTIFIER,
        SIMILARITY,
        CONTINUATION
    }

    /**
     * A link to record: the copy, the posting it is a copy of, and why.
     *
     * @param detail what the evidence was: the address and the identifier found in it, or the key both postings share
     */
    record Link(long from, long to, Evidence evidence, Map<String, String> detail) {

        Link {
            Objects.requireNonNull(evidence, "evidence");
            detail = Map.copyOf(detail);
        }
    }

    /** The links to record now, given the ones recorded before, strongest evidence first. */
    static List<Link> find(List<Candidate> postings, List<Recorded> recorded) {
        Map<Long, Candidate> byId = new HashMap<>();
        postings.forEach(posting -> byId.put(posting.posting(), posting));
        Groups groups = new Groups(byId);
        Set<Pair> pairs = new HashSet<>();
        Set<Long> continued = new HashSet<>();
        for (Recorded link : recorded) {
            if (link.continuation()) {
                groups.continues(link.from(), link.to());
                continued.add(link.from());
                continued.add(link.to());
            } else {
                groups.join(link.from(), link.to(), true);
            }
            pairs.add(Pair.of(link.from(), link.to()));
        }
        List<Link> found = new ArrayList<>();
        List<Link> crossSource = new ArrayList<>(addressLinks(postings));
        crossSource.addAll(identifierLinks(postings));
        crossSource.addAll(similarityLinks(postings));
        for (Link link : crossSource) {
            boolean strong = link.evidence() != Evidence.SIMILARITY;
            if (pairs.add(Pair.of(link.from(), link.to())) && groups.join(link.from(), link.to(), strong)) {
                found.add(link);
            }
        }
        for (Link link : continuationLinks(postings, continued)) {
            if (pairs.add(Pair.of(link.from(), link.to()))) {
                groups.continues(link.from(), link.to());
                found.add(link);
            }
        }
        return found;
    }

    /**
     * The group each posting belongs in, given every link: one group per set of linked postings, keeping a group a
     * member already has where it can, so groups stay stable from run to run.
     *
     * @param currentGroups the group each posting is in now
     * @return the group each posting should be in; a negative number stands for a group to create, the same number for
     *     every member of one
     */
    static Map<Long, Long> groups(Map<Long, Long> currentGroups, List<Recorded> links) {
        return groups(currentGroups, links, Set.of());
    }

    /**
     * The groups, as above, where a continuation joins its two postings only while one of them is away: if the one it
     * replaced comes back, the board lists both, and they are two positions.
     *
     * @param listed the postings their boards list now
     */
    static Map<Long, Long> groups(Map<Long, Long> currentGroups, List<Recorded> links, Set<Long> listed) {
        Map<Long, Long> parent = new HashMap<>();
        currentGroups.keySet().forEach(posting -> parent.put(posting, posting));
        for (Recorded link : links) {
            boolean bothListed = listed.contains(link.from()) && listed.contains(link.to());
            if (parent.containsKey(link.from())
                    && parent.containsKey(link.to())
                    && !(link.continuation() && bothListed)) {
                union(parent, link.from(), link.to());
            }
        }
        Map<Long, List<Long>> components = new TreeMap<>();
        for (Long posting : new TreeMap<>(currentGroups).keySet()) {
            components
                    .computeIfAbsent(root(parent, posting), any -> new ArrayList<>())
                    .add(posting);
        }
        Set<Long> taken = new HashSet<>();
        Map<Long, Long> assigned = new LinkedHashMap<>();
        long created = 0;
        // The oldest set of postings chooses first, so a group goes on being the one its earliest posting made.
        List<List<Long>> ordered = new ArrayList<>(components.values());
        ordered.sort(Comparator.comparingLong(members -> members.getFirst()));
        for (List<Long> members : ordered) {
            Optional<Long> kept = members.stream()
                    .map(currentGroups::get)
                    .filter(group -> !taken.contains(group))
                    .min(Long::compare);
            long group = kept.orElse(--created);
            taken.add(group);
            members.forEach(member -> assigned.put(member, group));
        }
        return assigned;
    }

    // A posting of a board of many employers whose address holds the identifier of a posting of another board, on the
    // same host — or on another host of the same domain, when the identifier is long enough to be unique there.
    private static List<Link> addressLinks(List<Candidate> postings) {
        Map<String, List<Candidate>> byDomain = new HashMap<>();
        for (Candidate posting : postings) {
            if (posting.active() && posting.externalId().length() >= SHORTEST_IDENTIFIER) {
                posting.url()
                        .flatMap(CrossSourceLinks::host)
                        .ifPresent(host -> byDomain.computeIfAbsent(domain(host), any -> new ArrayList<>())
                                .add(posting));
            }
        }
        List<Link> links = new ArrayList<>();
        for (Candidate copy : postings) {
            if (!copy.active() || !copy.ofManyEmployers() || copy.url().isEmpty()) {
                continue;
            }
            Optional<String> host = host(copy.url().get());
            if (host.isEmpty()) {
                continue;
            }
            String address = canonical(copy.url().get());
            List<Candidate> found = new ArrayList<>();
            for (Candidate original : byDomain.getOrDefault(domain(host.get()), List.of())) {
                if (original.board() == copy.board()) {
                    continue;
                }
                String identifier = canonical(original.externalId());
                boolean sameHost =
                        original.url().flatMap(CrossSourceLinks::host).equals(host);
                if ((sameHost || identifier.length() >= SHORTEST_IDENTIFIER_ACROSS_HOSTS)
                        && containsWhole(address, identifier)) {
                    found.add(original);
                }
            }
            // An address that holds the identifiers of two postings says nothing about which one it is.
            if (found.size() == 1) {
                Candidate original = found.getFirst();
                links.add(new Link(
                        copy.posting(),
                        original.posting(),
                        Evidence.ADDRESS,
                        Map.of("url", copy.url().get(), "external_id", original.externalId())));
            }
        }
        return links;
    }

    // A posting whose own page states an identifier, and a posting of the same employer on another board whose address
    // or identifier holds it whole: ING's careers site states the requisition its ATS puts in every address. Only an
    // identifier long enough to be unique, and only where one board has exactly one posting holding it.
    private static List<Link> identifierLinks(List<Candidate> postings) {
        Map<String, List<Candidate>> byEmployer = new HashMap<>();
        for (Candidate posting : postings) {
            if (posting.active() && posting.employer().isPresent()) {
                byEmployer
                        .computeIfAbsent(posting.employer().get(), any -> new ArrayList<>())
                        .add(posting);
            }
        }
        List<Link> links = new ArrayList<>();
        for (Candidate stating : postings) {
            Optional<String> stated = stating.statedIdentifier()
                    .map(CrossSourceLinks::canonical)
                    .filter(identifier -> identifier.length() >= SHORTEST_IDENTIFIER_ACROSS_HOSTS);
            if (!stating.active() || stated.isEmpty() || stating.employer().isEmpty()) {
                continue;
            }
            Map<Long, List<Candidate>> holdingIt = new TreeMap<>();
            for (Candidate other : byEmployer.get(stating.employer().get())) {
                if (other.board() != stating.board() && holds(other, stated.get())) {
                    holdingIt
                            .computeIfAbsent(other.board(), any -> new ArrayList<>())
                            .add(other);
                }
            }
            for (List<Candidate> onBoard : holdingIt.values()) {
                if (onBoard.size() == 1) {
                    Candidate other = onBoard.getFirst();
                    Candidate copy = copyOf(stating, other);
                    links.add(new Link(
                            copy.posting(),
                            (copy == stating ? other : stating).posting(),
                            Evidence.IDENTIFIER,
                            Map.of("identifier", stating.statedIdentifier().get())));
                }
            }
        }
        return links;
    }

    private static boolean holds(Candidate posting, String identifier) {
        return posting.statedIdentifier()
                        .map(CrossSourceLinks::canonical)
                        .filter(identifier::equals)
                        .isPresent()
                || containsWhole(canonical(posting.externalId()), identifier)
                || posting.url()
                        .filter(url -> containsWhole(canonical(url), identifier))
                        .isPresent();
    }

    // A posting a board published again under a new identifier, alike the one it left within the window: the latest
    // complete listing went without the earlier one, and the later appeared after it was last seen. Only where the key
    // has exactly one of each on the board, and neither continues another already.
    private static List<Link> continuationLinks(List<Candidate> postings, Set<Long> continued) {
        Map<String, List<Candidate>> byBoardAndKey = new TreeMap<>();
        for (Candidate posting : postings) {
            if (posting.listing().isPresent()
                    && posting.similarityKey().isPresent()
                    && !continued.contains(posting.posting())) {
                byBoardAndKey
                        .computeIfAbsent(
                                posting.board() + "|" + posting.similarityKey().get(), any -> new ArrayList<>())
                        .add(posting);
            }
        }
        List<Link> links = new ArrayList<>();
        for (List<Candidate> alike : byBoardAndKey.values()) {
            List<Candidate> left = alike.stream()
                    .filter(posting -> posting.listing().get().missing())
                    .toList();
            List<Candidate> listed = alike.stream()
                    .filter(posting ->
                            posting.active() && !posting.listing().get().missing())
                    .toList();
            if (left.size() != 1 || listed.size() != 1) {
                continue;
            }
            Listed earlier = left.getFirst().listing().get();
            Listed later = listed.getFirst().listing().get();
            if (later.firstSeen().isAfter(earlier.lastConfirmed())
                    && !later.firstSeen().isAfter(earlier.lastConfirmed().plus(CONTINUATION_WINDOW))) {
                links.add(new Link(
                        listed.getFirst().posting(),
                        left.getFirst().posting(),
                        Evidence.CONTINUATION,
                        Map.of("key", listed.getFirst().similarityKey().get())));
            }
        }
        return links;
    }

    // Postings alike on two boards that each have exactly one posting so alike, in places that agree.
    private static List<Link> similarityLinks(List<Candidate> postings) {
        Map<String, Map<Long, List<Candidate>>> byKey = new TreeMap<>();
        for (Candidate posting : postings) {
            if (posting.active() && posting.similarityKey().isPresent()) {
                byKey.computeIfAbsent(posting.similarityKey().get(), any -> new TreeMap<>())
                        .computeIfAbsent(posting.board(), any -> new ArrayList<>())
                        .add(posting);
            }
        }
        List<Link> links = new ArrayList<>();
        byKey.forEach((key, byBoard) -> {
            List<Candidate> alone = byBoard.values().stream()
                    .filter(onBoard -> onBoard.size() == 1)
                    .map(List::getFirst)
                    .toList();
            // "(Remote, ROU)" and "(Hybrid, Bucharest)" in two titles alike otherwise are two positions an employer
            // posts
            // apart, and a title naming no arrangement could be a copy of either.
            if (alone.stream()
                            .map(Candidate::titleArrangement)
                            .flatMap(Optional::stream)
                            .distinct()
                            .count()
                    > 1) {
                return;
            }
            for (int i = 0; i < alone.size(); i++) {
                for (int j = i + 1; j < alone.size(); j++) {
                    Candidate a = alone.get(i);
                    Candidate b = alone.get(j);
                    if (placesAgree(a, b)) {
                        Candidate copy = copyOf(a, b);
                        Candidate original = copy == a ? b : a;
                        links.add(
                                new Link(copy.posting(), original.posting(), Evidence.SIMILARITY, Map.of("key", key)));
                    }
                }
            }
        });
        return links;
    }

    private static boolean placesAgree(Candidate a, Candidate b) {
        if (a.cities().isEmpty() || b.cities().isEmpty()) {
            return true;
        }
        return a.cities().stream().anyMatch(b.cities()::contains);
    }

    // The copy is the one on a board of many employers; between two of a kind, the later posting.
    private static Candidate copyOf(Candidate a, Candidate b) {
        if (a.ofManyEmployers() != b.ofManyEmployers()) {
            return a.ofManyEmployers() ? a : b;
        }
        return a.posting() > b.posting() ? a : b;
    }

    static boolean containsWhole(String text, String word) {
        if (word.isEmpty()) {
            return false;
        }
        for (int at = text.indexOf(word); at >= 0; at = text.indexOf(word, at + 1)) {
            int end = at + word.length();
            boolean startsWhole = at == 0 || !Character.isLetterOrDigit(text.charAt(at - 1));
            boolean endsWhole = end == text.length() || !Character.isLetterOrDigit(text.charAt(end));
            if (startsWhole && endsWhole) {
                return true;
            }
        }
        return false;
    }

    // An address or an identifier as compared: lower case, without its scheme, with escapes and entities undone.
    static String canonical(String address) {
        String decoded = address.replace("&amp;", "&");
        try {
            decoded = URLDecoder.decode(decoded.replace("+", "%2B"), StandardCharsets.UTF_8);
        } catch (IllegalArgumentException e) {
            // A stray percent sign: the address is compared as written, which can only find less.
            decoded = address.replace("&amp;", "&");
        }
        return SCHEME.matcher(decoded.toLowerCase(Locale.ROOT)).replaceFirst("");
    }

    static Optional<String> host(String address) {
        String rest = SCHEME.matcher(address.toLowerCase(Locale.ROOT)).replaceFirst("");
        int end = rest.length();
        for (char stop : new char[] {'/', '?', '#', ':'}) {
            int at = rest.indexOf(stop);
            if (at >= 0 && at < end) {
                end = at;
            }
        }
        String host = rest.substring(0, end);
        return host.contains(".") ? Optional.of(host) : Optional.empty();
    }

    // The registrable part of a host: careers.example.org and jobs.example.org are one domain.
    static String domain(String host) {
        String[] labels = host.split("\\.");
        int keep = labels.length >= 3
                        && labels[labels.length - 1].length() == 2
                        && SECOND_LEVELS.contains(labels[labels.length - 2])
                ? 3
                : 2;
        if (labels.length <= keep) {
            return host;
        }
        return String.join(".", List.of(labels).subList(labels.length - keep, labels.length));
    }

    // Two postings, whichever way round a link between them points.
    private record Pair(long low, long high) {

        static Pair of(long a, long b) {
            return new Pair(Math.min(a, b), Math.max(a, b));
        }
    }

    private static long root(Map<Long, Long> parent, long posting) {
        long root = posting;
        while (parent.get(root) != root) {
            root = parent.get(root);
        }
        long at = posting;
        while (parent.get(at) != root) {
            long next = parent.get(at);
            parent.put(at, root);
            at = next;
        }
        return root;
    }

    private static void union(Map<Long, Long> parent, long a, long b) {
        long rootA = root(parent, a);
        long rootB = root(parent, b);
        if (rootA != rootB) {
            parent.put(Math.max(rootA, rootB), Math.min(rootA, rootB));
        }
    }

    // Postings joined so far, and the boards each set already has a posting of.
    private static final class Groups {

        private final Map<Long, Candidate> postings;
        private final Map<Long, Long> parent = new HashMap<>();
        private final Map<Long, Set<Long>> boards = new HashMap<>();
        private final Set<Long> ofManyEmployers = new HashSet<>();

        Groups(Map<Long, Candidate> postings) {
            this.postings = postings;
            postings.values().stream()
                    .filter(Candidate::ofManyEmployers)
                    .forEach(posting -> ofManyEmployers.add(posting.board()));
        }

        // Joins a posting to the one of its own board it continues: the one exception to a board's one posting a set.
        void continues(long later, long earlier) {
            long rootLater = find(later);
            long rootEarlier = find(earlier);
            if (rootLater == rootEarlier) {
                return;
            }
            long kept = Math.min(rootLater, rootEarlier);
            long joined = Math.max(rootLater, rootEarlier);
            parent.put(joined, kept);
            Set<Long> union = new HashSet<>(boards.get(rootLater));
            union.addAll(boards.get(rootEarlier));
            boards.put(kept, union);
            boards.remove(joined);
        }

        // Joins the two sets unless that would put two postings of one board together; says whether it did. On strong
        // evidence — an address, an identifier — two copies on one board of many employers may join: an aggregator
        // lists one ING position twice, once by its careers site and once by its ATS. An employer's board never
        // repeats.
        boolean join(long a, long b, boolean strong) {
            long rootA = find(a);
            long rootB = find(b);
            if (rootA == rootB) {
                return true;
            }
            Set<Long> boardsA = boards.get(rootA);
            Set<Long> boardsB = boards.get(rootB);
            boolean repeats = boardsA.stream()
                    .filter(boardsB::contains)
                    .anyMatch(board -> !strong || !ofManyEmployers.contains(board));
            if (repeats) {
                return false;
            }
            long kept = Math.min(rootA, rootB);
            long joined = Math.max(rootA, rootB);
            parent.put(joined, kept);
            Set<Long> union = new HashSet<>(boardsA);
            union.addAll(boardsB);
            boards.put(kept, union);
            boards.remove(joined);
            return true;
        }

        private long find(long posting) {
            if (!parent.containsKey(posting)) {
                parent.put(posting, posting);
                Candidate known = postings.get(posting);
                // A posting no longer read is still a member of its set; its board is unknown here, so it blocks none.
                boards.put(posting, known == null ? new HashSet<>() : new HashSet<>(Set.of(known.board())));
            }
            return root(parent, posting);
        }
    }
}
