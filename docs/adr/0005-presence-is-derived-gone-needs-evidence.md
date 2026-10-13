# ADR-0005. Presence is a derived projection; GONE requires complete evidence

- Status: accepted
- Date: 2026-09-12
- Decision made: deliberately
- Follows: ADR-0003, ADR-0004

## Context

The requirement models a vacancy lifecycle as NEW -> LIVE -> STALE -> GONE and says disappearance
is decided over N consecutive runs rather than one absence. Two problems with that as written.

First, it collapses two independent axes. Age (is the posting older than the freshness window) and
presence (is it still in the feed) vary independently: an evergreen posting is old and present, and
a three-day-old posting can vanish. The prototype shows the consequence of treating age as state —
`scan` used a 21-day window and `report` used 30, so "stale" meant two different things.

Second, absence is only evidence if the observation was complete. Teamtailor's `/jobs.json` returns
the top of the board only — verified on live data: 34 postings on the page versus 4 in the feed for
one company, 13 versus 5 for another. A posting drops out of that feed when newer ones appear while
remaining open on the board. A naive "absent N times means gone" rule buries live vacancies.

ADR-0003 already established that the snapshot archive is the only source of truth: presence can
always be recomputed by re-parsing snapshots.

Options considered:

- **Status as stored state, computed at the end of each run, no observation journal.** When the
  threshold is later tuned, or a false GONE appears, there is no evidence left to answer "was the
  feed complete that day".
- **Derive status on every read from observations.** No drift, but every list query aggregates.
- **Observation journal and status as derived projections over the archive.** Status is materialised
  at the end of a run and can be fully recomputed from the journal, and the journal from snapshots.

## Decision

The third option. Status is a projection, not a fact.

Rules that make it survive incomplete feeds:

1. **Only complete observations move the absence counter** — outcome "full listing received", or a
   304 on top of a complete snapshot. Errors, partial listings and skipped fetches neither increment
   nor reset it.
2. **For structurally incomplete sources, absence means nothing.** GONE is never inferred from
   absence there.
3. **Instead, suspicion triggers a targeted check:** when a posting from an incomplete source leaves
   the feed, its own URL is fetched once and the response is judged. That yields an answer instead of
   a guess, and costs one request per suspicious posting rather than per posting. Interpreting the
   response is provider knowledge (some providers answer 404, others keep a page saying the position
   is closed), so it lives in the provider adapter, per ADR-0002.
4. **Staleness is not stored.** It is a function of the publication date and a threshold applied at
   read time, so the threshold cannot mean two different things in two commands, and changing it
   needs no recomputation.
5. **NEW is not stored** either: it is the run in which the posting was first observed, compared
   against whatever the reader is comparing to.
6. **Reappearance is not a new entity.** Status returns to active, the counter resets, and a
   "reappeared" event is recorded. Identity is unchanged, per ADR-0004.
7. **A long-unavailable source does not make its vacancies disappear** — by rule 1 the counter simply
   stops moving — but those vacancies carry a visible "not confirmed for N days" label in lists and
   reports. Silent uncertainty must not look like a live vacancy.

Default threshold: three complete observations. The threshold is counted in observations, not days,
so its meaning shifts if the schedule changes; it therefore lives next to the schedule in config.

## Consequences

Positive:

- A false GONE is diagnosable after the fact, because the evidence is kept.
- Tuning the threshold re-derives history instead of being unrepresentable.
- Elasticsearch is no longer a special case in the story: the whole system is layered derivations
  over an immutable archive, and the search index is one more of them.
- Incompleteness is handled by getting a real answer (rule 3) rather than by weakening the rule for
  everyone.

Negative, accepted:

- The observation journal is the largest table, roughly a million rows a year at sixty sources.
  Trivial for Postgres, and full recomputation from the archive stays possible.
- Targeted checks add requests outside the normal listing fetch, so they must go through the same
  politeness and host limits as any other fetch.

## Addendum, 2026-10-01: what the first report needed of presence

Built for the first report: observations, one per posting and attempt; the missing streak, moved only by a complete
listing (rule 1); `GONE` after three complete listings in a row without the posting, the threshold being
`jobradar.scan.gone-after-missing`; and reappearance, which returns the same posting to active and resets the streak
(rule 6). Still to come, with the delta of ADR-0016: the table of presence events, the targeted checks of rule 3 for
incomplete sources, and the "not confirmed for N days" label of rule 7, which a report can derive from
`last_confirmed_at` when it needs it.

## Addendum, 2026-10-02: the events of rule 6

The events are a table now, `radar.presence_event`, written by `radar.presence` in the source's interpretation commit:
appeared, reappeared, changed and disappeared, each belonging to the attempt that showed it and so to its run. A
disappearance comes only from a complete listing, like the streak it follows (rule 1). A content version added because
a posting's own page was read after a listing named it completes the posting rather than changing it, and records no
event; re-parsing an old attempt after an adapter changed records none either, since it is not a change on the market.
The table starts with the first run after it; recomputing it from the journal stays possible and was not needed.

The "not confirmed for N days" label of rule 7 is read from `last_confirmed_at` by the report, after three days. The
targeted checks of rule 3 are still to come: incomplete sources simply never reach `GONE`, which the digest does not
miss, since it is built on what appeared.

## Addendum, 2026-10-05: targeted checks, as built

Rule 3 is built (ADR-0026), and differs from its wording in two ways.

**A check is not triggered by a posting leaving its feed.** The incomplete listings that matter — an aggregator's, a
board's latest postings — keep listing a closed posting for weeks, so leaving the feed is rarely what happens. Instead
the copies a report would show, with no twin, on a listing that is never evidence, have their own page checked every
three days at most, within a run's caps.

**The check is judged by a generic reader, not by the provider's adapter.** The page a copy names is usually not the
provider's at all but the employer's own site or another board, so what decides is what any page can say: a 404 or 410,
schema.org markup with `validThrough` already past, a redirect to the site's home or search, words saying the posting is
closed. The first two end the posting at once; the other two only when the check before found a sign too. An unanswered
check proves nothing, as rule 1 asks. Every check is kept in `radar.posting_check`, and a posting a check ended does not
come back by a listing that is no evidence; a complete one still brings it back (rule 6).

## Addendum, 2026-10-13: a posting a complete listing withholds

Rule 1 speaks of a listing as a whole: complete, and every posting it does not show is missing once more; anything less,
and none is. One provider's search can count a posting it does not show, which is neither.

When such a posting is known for which it is (ADR-0022 addendum of 2026-10-13), the listing is complete for every other
posting of the board, and for that one it is no evidence at all: `Presence.observe` takes the withheld postings beside
the seen ones, leaves them out of the count of the missing, and does not confirm them either. Their streak, their state
and the moment they were last confirmed stay as they were, and no event is recorded. Once the board no longer counts the
posting, the next complete listing without it is evidence like any other.

When it cannot be told which posting is withheld, nothing changes: the listing is partial and no absence counts.
