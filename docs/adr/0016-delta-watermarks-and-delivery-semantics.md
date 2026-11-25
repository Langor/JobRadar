# ADR-0016. Delta is measured against an intent watermark; delivery is de-duplicated and digested

- Status: accepted
- Date: 2026-09-12
- Decision made: deliberately
- Follows: ADR-0004, ADR-0005, ADR-0007, ADR-0015

## Context

The prototype computes novelty against the previous scan. With a daily schedule and weekly reading, the
report shows yesterday and loses the other six days — and "new since the last run" is the section the
report exists for.

Three candidates: delta against the previous run; delta against a stored per-intent watermark; or delta
as a query parameter with no stored state.

The deciding criterion is whether the report and the notification agree on what "new" means. If they
disagree, a message arrives about a vacancy the report does not show, and both lose credibility.

A watermark is required anyway: at-least-once delivery with de-duplication (ADR-0007) cannot exist
without one, or the same vacancy arrives in Telegram three times. Since it exists, the report uses the
same marker and consistency is automatic.

## Decision

Delta is measured against a stored watermark per intent, with an explicit date range available as an
override.

1. **There are two watermarks and they are different.** *Last delivered* belongs to a subscription and
   advances on successful delivery. *Last reviewed* belongs to an intent and advances **only on an
   explicit act** — generating a report, or marking as reviewed. Browsing the list is not an event.
   Otherwise a Tuesday browse empties the Friday report for no visible reason.
2. **"New to the system" and "new on the market" are different and labelled differently.** Connecting a
   company makes thirty postings newly observed, some published months ago. The prototype marks all of
   them new and the section drowns. The correct label is "first seen now, published four months ago".
3. **Four kinds of change, not one:** appeared, reappeared (after gone), changed, disappeared.
   Reappeared is not new — it is a re-published or re-surfaced posting and must not be presented as a
   find. Changed is computed from the normalised content fingerprint and by default is not grounds for
   a notification.
4. **Publication date is only ever the real one.** An update timestamp never substitutes for it, or an
   edited old posting looks fresh — the defect the prototype's Greenhouse adapter has. When a provider
   gives no date, the vacancy goes to a "date unknown" section, its age is estimated from first
   observation with an explicit estimate flag, and it is not notified automatically.
5. **The notification threshold is two-fold: score and publication age.** Score alone is not enough: a
   six-month-old posting from a newly connected board scores well and wakes you for nothing. The
   de-duplication key is intent, vacancy, and the event that produced the notification (appeared, or
   score crossed the threshold for the first time).

Delivery defaults to a **digest**, not a per-vacancy stream: at dozens of fresh vacancies a week a
stream reads as spam and gets muted. Immediate delivery is a subscription setting for a high threshold,
not a mode of the system.

## Consequences

Positive:

- The weekly rhythm works: nothing is lost between readings, whatever the run schedule is.
- Report and notification cannot disagree, because they read the same marker.
- Re-runs and retried jobs cannot spam, because the de-duplication key is event-based.

Negative, accepted:

- "Reviewed" is a manual act, so forgetting it makes the next report larger than expected.
- Two watermarks mean two places where state can be wrong; both are visible in the UI so a wrong value
  is at least diagnosable.

## Addendum, 2026-10-01: the first report

The report is a Markdown file in the ignored `reports/` directory, one per run, a part per intent: matches as an
overview table and a card each, whose score breaks down into its terms; then what needs a look, what has no
publication date, what was excluded and why, and the coverage of the run. A posting counts as new when it was first
seen after the run the intent was last reviewed at; a report written after a run moves that mark (point 1), and a
report rebuilt from the archive to calibrate a profile does not, or calibration would consume the new postings.

The appeared, reappeared, changed and disappeared kinds of point 3 wait for the presence events. Point 4 holds, with
one rule added: a publication date later than the moment the posting was read is not a publication date — one site
stamps every posting with tomorrow's date — so such a posting has no date and goes to its section, allowing four hours
for a site a few time zones east.

## Addendum, 2026-10-02: the digest as built

**After a run, each active subscription queues** what qualifies for it: a vacancy the report would show as a match, or
as one that needs a look — delivered as "maybe", since unknown never excludes and a fresh "Java Developer" with no
level in its title would otherwise never arrive — scoring at least the subscription's minimum, with a real publication
date within its maximum age. A vacancy without a date is said as a number and left to the report (point 4); one that
came back after being gone is not a find (point 3). The digest takes its placement from the report's own rules, so the
two cannot disagree. The owner's thresholds: 20 and 15 points for the two intents, seven days for both.

**The key is the posting, per subscription.** Point 5 names intent, vacancy and event; the events are "appeared" and
"crossed the threshold for the first time", and keying them apart would deliver a vacancy twice when it first appears
below the threshold and later crosses it, or the other way round. One notification per vacancy and subscription,
whatever made it one, is what point 5 means by "the first time"; the event is kept in the notification's payload.

**One message per channel per run**, opened by the run's line — boards read, boards failed — then each intent's new
matches and maybes, an employer's best three of each, at most fifteen, the rest counted. Each section is folded into a
quote the reader expands, so the message opens on the counts. A run with nothing new still
sends its line, silently: with a digest after every run, silence would otherwise be indistinguishable from a broken
run. The first digest of a subscription takes everything that qualifies now, since it has delivered nothing.

**The delivery watermark moves on delivery only**, to the run the digest followed; a failed message stays queued,
waits longer before each retry, and goes with the next run's digest or a `deliver` run. The reviewed watermark is
untouched by any of it.

**The report reads the delta too.** Since the last review it lists again the vacancies it shows that came back or
changed, and once the ones it would show that are gone. A posting first seen now but published more than a week before
says "first seen now", not "new" (point 2). And every list in it shows an employer's best three vacancies and folds the
rest away, which the owner asked for when one employer's similar postings filled a section.

## Addendum, 2026-10-05: dates that move, and a vacancy of several postings

**A date that only moves forward is not a change.** Run 7 recorded 168 changes on hipo.ro, and every one was the
publication date in its markup moving to the day the page was served; 62 of NTT's 68 were its cities listed in another
order. Each was a content version with its description, attributes and scores, a "changed" event and a line of the
changes section. A read that says what a posting's latest version says, with a later date or none, or with its places
in another order, now adds no version. A date that appears, or an earlier one, is news and does. And a posting is dated
by the earliest date any of its versions stated (point 4: an update never stands in for the publication): Himalayas
moved a posting's date from 5 August to 4 October, and the digest sent it as fresh. A date later than the read that
stated it counts for nothing here either, since versions stored before that rule (addendum of 2026-10-01) still hold
such dates: one Luxoft posting would otherwise have been published two days in the future.

**The digest delivers vacancies, not postings.** Its placement comes from the report, which now shows a vacancy group
once (ADR-0004 addendum of 2026-10-05); the notification is keyed by the posting the vacancy is shown through, as before,
and is not queued when any posting of the vacancy reached the subscription before. So a vacancy delivered through an
aggregator's copy, before linking joined the copy to the employer's own posting, is not delivered again as the group.
A line names where else the vacancy is listed: "also on hipo.ro".

**One vacancy, one intent, where intents overlap.** An intent that yields to another leaves to it the vacancies in its
cities that are not stated remote (ADR-0015 addendum of 2026-10-05), in the report and the digest alike. Inside one
message a vacancy two intents found was shown once already; the yielding also takes the Bucharest offices with an
unknown arrangement out of the remote intent's "Needs a look".

## Addendum, 2026-10-05: matches only, and the report follows the digest

The owner read the first digests and settled two things. **The digest is the matches.** The vacancies that need a look
stay a section of the report and leave the digest: a few new matches a day is the volume wanted, and an unknown level
or arrangement is what the report is for. A vacancy that needs a look is no longer queued, so one that later becomes a
match — its arrangement read from the page its copy links (ADR-0026) — is delivered then, as the first time.

**The full report follows a digest that has vacancies in it**, as two documents in the same chat: the Markdown, and its
HTML rendering, which a phone's browser opens with its tables intact. Once a chat however many of its subscriptions
the digest gathers, silently, after the message. A digest with nothing new sends no files; the reports stay in the
reports directory, which keeps the latest fourteen of each. The files are part of the delivery: one that fails to go
leaves the digest queued, and the next attempt sends its message again (at least once, as before).

No notice is sent when a delivered vacancy goes. The owner has applied by then, or never meant to.

## Addendum, 2026-10-08: a high score vouches for an unknown role or stack

"Needs a look" was where every vacancy went that had an unknown attribute an exclusion reads — level, role family,
role stack — and it had grown to three times the matches: 164 against 55 in the Bucharest intent of run 10, 106 against
30 in the remote one. The owner's rule: getting into the main selection comes first, and a look is for the hardest cases.

- **An unknown level asks for no look**, and costs no points: a vacancy is not set apart for a level it does not state.
  Lead roles are kept with a small penalty in the owner's profiles; principal ones keep theirs.
- **An unknown role or stack is a match from a score the intent names** (`unknown-matches-from` in `intents.yml`,
  `person.intent.unknown_matches_from`, V12), and asks for a look below it; with none, it always asks, as before. The
  owner's intents name 10. Such a match says what it is a match without: "*stack ?*" beside its title in the table, a
  line on its card, and the reason in the digest's line, so the digest and the report still place it alike.
- **Where a vacancy is still always asks for a look**, whatever its score: an unknown country, a remote vacancy open to
  no one stated, and for an intent that wants nothing but remote work an unknown arrangement — a posting in Iasi that says
  nothing of remote work is most likely an office one, and a score says nothing of that.

Unknown still never excludes (invariant 4): the setting only decides which of two shown sections a vacancy is in. With
the attribute rules of the same day (ADR-0018 addendum), on run 10's archive, the Bucharest intent went from 55 matches
and 164 to look at to 90 and 48, the remote one from 30 and 106 to 48 and 52; no match of run 10 was lost. Of what moved
out of "needs a look", 35 and 18 are matches, 29 and 9 are listed without a date (copies whose only unknown was their
level), and the rest is excluded by a role or stack now read — civil and security engineers, Python and Go roles — or
placed out of the remote intent by the reach its description states.

## Addendum, 2026-11-25: a board that states no dates is dated by its first listing

Joberty, connected the same day (ADR-0024 addendum of 2026-11-25), states when a posting expires and never when it was
published. Under rule 4 every one of its vacancies went to "Publication date unknown", which no digest delivers: in run
41 the best finds of the remote intent among them — a remote Senior Java Developer at 29 points, a Java architect
placed in Serbia at 27. The owner decided that such a board's postings are dated by the run that first listed them,
the ones already stored included.

Decided:

- **A trait of how a listing is read, `Providers.Traits.datedByFirstReading`**, declared by the adapters'
  catalogue for a listing that never states a date and is read whole every run, which only Joberty is. Such a
  listing shows a new posting in the first run after it appears, so the run is its publication date to within the
  interval between runs.
- **The date is derived when the report reads, never stored.** `ReportData` gives each posting its board's trait,
  and `VacancyGroups` dates a vacancy by the earliest first listing of such a posting only when no posting of its
  group states a date: a stated date always wins. Nothing is written to `posting_content`, so the postings stored
  before the decision are dated alike, a rebuild gives the same dates, and the date never travels into a version
  as a stated one.
- **It counts as published for the report and the digest** — freshness, the matches, a subscription's maximum
  age — and is shown as "First listed …, the board states no date". The search index keeps it apart: it places the
  vacancy by the day it was first seen, as it places one with no date, and marks it estimated, so the market's flow
  counts it as undated (ADR-0017).

Rejected:

- **An estimated date written by the adapter**: an adapter reads one attempt, not when a posting was first listed,
  and a date an adapter gives is a stated one (rule 4).
- **Writing `published_at` with provenance `estimated` at insert and backfilling the stored rows**: a second source
  of truth for what the first observation already holds, and a migration naming one provider's rows.
- **Dating by `expirationDate` less a posting's lifetime**: the lifetime is the employer's choice of a paid plan and
  is not stated.
