package dev.jobradar.harvest.fetch;

/**
 * Harvesting's single capability: fetch this request politely, as part of this run, and archive what comes
 * back (ADR-0002, ADR-0022). robots.txt, host limits, retries and archiving all happen behind this call,
 * which is why nothing outside this package may reach the network (ADR-0011, rule 4).
 */
public interface Fetcher {

    FetchResult fetch(FetchRequest request, FetchContext context);
}
