# ADR-0015. Person and intent are first-class; v1 has one owner and separates personal from market data

- Status: accepted
- Date: 2026-09-12
- Decision made: deliberately, after rejecting open registration and CV upload for v1
- Follows: ADR-0007, ADR-0014

## Context

The requirement grew from "my personal tool" towards registration, CV upload, an intent questionnaire,
fine-tuning and subscriptions over email, push and Telegram. Two parts of that had to be separated.

**Intent as an entity is justified already, with one user.** The market survey shows two distinct
searches, not one search with filters: (1) Bucharest, onsite or hybrid, senior JVM, where the
relocation penalty for Cluj matters and remote-only boards are useless; (2) remote from Romania on a
fixed-term or B2B basis, where the Cluj penalty is meaningless and RemoteOK and WeWorkRemotely become
primary sources. Different source sets, different weights, different freshness thresholds. That is two
intents, and the declared scope of ADR-0014 exists so that an intent selects its sources by itself.

**Open registration and third-party CVs are a different matter.**

- Storing other people's CVs makes the operator a controller of personal data in the EU: lawful basis,
  privacy policy, minimisation, storage limitation, erasure, 72-hour breach notification — on a single
  VPS with no disk encryption, no backup strategy and no security review. In Romania that is personal
  liability, not an abstraction.
- It collides with the foundation of the system: "history is the value, nothing is deleted physically"
  versus the right to erasure.
- Registration is a public write endpoint, which the requirements themselves forbid.
- Manual URL ingestion exposed to strangers is a server-side request forgery vector — internal
  addresses, hosting metadata, DNS rebinding. It is a feature for the owner and a vulnerability for
  everyone else.
- For the portfolio it dilutes: registration with CV upload is the most common feature in junior
  portfolios, and it spends the reviewer's five to ten minutes on form validation instead of the domain.
- It adds nothing to the primary goal, since there is exactly one user.

## Decision

**Model shape is multi-user; behaviour in v1 is single-owner.** Person owns intents; an intent owns
subscriptions; a person owns delivery channels. One owner account, authenticated. No registration, no
roles, no CV upload.

**Personal data is separated from market data in the model from day one** — its own namespace, its own
deletion rules. Erasing a person removes their intents, subscriptions, channels and annotations; it does
not touch the vacancy archive. This is GDPR-readiness without GDPR machinery.

**The intent questionnaire replaces CV parsing.** It produces an intent plus a draft scoring profile. CV
parsing has a poor value-to-complexity ratio and is the only feature that would require storing a CV at
all.

**Delivery channels in v1: email and a Telegram bot,** both through the side-effect queue of ADR-0007.
Web push is deferred: it needs a service worker and its own infrastructure, and the benefit with one
recipient is zero.

**The publicly deployed instance exposes market data only** — market slices, source health and
registry, an anonymised example profile. Everything personal sits behind authentication. The link can
therefore be shown to reviewers without exposing an actual job search.

**Manual URL ingestion stays an owner-only capability.**

## Consequences

Positive:

- Two real intents are supported now, which is what the tool is actually used for.
- Adding authentication for a handful of invited people later is days of work over a model already
  shaped for it, with no data migration.
- The public link is safe to share, which serves the portfolio goal directly.

Negative, accepted:

- Some indirection exists with no immediate payoff: person and intent tables with one row and two rows.
- The personal/market split costs discipline in queries and in the schema.

Next increment, deliberately deferred: manual invitations for two or three people, without open
registration and without CVs — a real test that the intent model is not shaped solely around the owner.
Open registration and CV upload only on real demand, with a privacy policy and a security review priced
into the scope from the start, never appended afterwards.

## Addendum, 2026-09-30: a person is found by a key, not by an address

The first schema identified a person by email and kept a password hash on the same row. Neither belongs there. An
email address is one way to deliver — `person.delivery_channel` already models it, beside Telegram — and one of
several ways a person might later sign in. If it identified the person, replacing it would orphan their intents.

So `person.person` carries a key the owner chooses and never changes, and a display name. Delivery addresses are
channels, created when mail is actually sent and replaceable without touching anything else. Sign-in methods get a
table of their own when authentication is built, so more than one kind can exist.

## Addendum, 2026-10-02: channels and subscriptions come from the intents file

Like the person and the intents, the channels a person is reached on and what each intent delivers where are imported
from the private intents file on start. A person has one channel of each kind, and a subscription names its channel by
kind; a changed address is a new channel, the subscriptions move to it with what they last delivered, and the old one
goes when nothing uses it. Telegram is the first channel delivered to (ADR-0025); email stays in the model, its
delivery deferred until it is wanted.

## Addendum, 2026-10-05: an intent may yield its cities to another

The owner's two intents overlapped: a vacancy in Bucharest whose posting says nothing of the arrangement is a match for
bucharest-onsite, which takes an office in its city whatever the arrangement turns out to be, and needed a look for
remote-romania, where an unknown arrangement could be remote. The first digests queued four such vacancies twice, and
the remote intent's "Needs a look" held some fifty Bucharest offices.

The owner settled it: bucharest-onsite has priority, and a vacancy explicitly placed in Bucharest is its alone, even when
the arrangement is unknown. Generally: an intent may name one other intent of the same person it **yields to**. A
vacancy among whose cities is one the other intent names, and that is not stated remote, is out of the yielding intent's
scope, counted as "in bucharest, left to bucharest-onsite".

- **Only the cities the other intent names.** bucharest-onsite also takes the rest of Romania, ranked lower; a vacancy in
  Cluj with an unknown arrangement stays in both, and a digest shows it once.
- **Never one stated remote.** bucharest-onsite does not take remote work; leaving such a vacancy out of the remote
  intent would lose it from both.
- **Nothing is lost**, which is why invariant 4 holds: the vacancy is shown by the intent it is left to, not excluded on
  an unknown. The rule is placement, so the report and the digest apply it alike (ADR-0016).
- The reference is `person.intent.yields_to_intent_id`, over `(id, person_id)` as a subscription's references are, so it
  never reaches another person's intent; removing the intent it names ends the yielding. The import refuses an intent
  yielded to that the file does not define, one that names no cities, and two that yield to each other however far round.
