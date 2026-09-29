package dev.jobradar.harvest;

/**
 * How Harvesting identifies itself: honestly, as what it is, and never as a browser (ADR-0013 §8). No contact
 * address and no link travel with it (ADR-0013 addendum). The product token is also the name robots.txt
 * groups are matched against.
 */
public final class UserAgent {

    public static final String PRODUCT_TOKEN = "JobRadar";

    public static final String HEADER = PRODUCT_TOKEN + "/0.1 (personal job-search agent)";

    private UserAgent() {}
}
