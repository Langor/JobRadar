# ADR-0025. Delivery is the second outbound path, and the only other one

- Status: accepted
- Date: 2026-10-02
- Decision made: deliberately, before any delivery code, as the ADR-0011 addendum of 2026-09-13 required
- Follows: ADR-0007, ADR-0011, ADR-0013, ADR-0015, ADR-0016, ADR-0020

## Context

Invariant 1 says nothing reaches the network except `harvest.fetch`, and `ArchitectureRulesTest` holds it: no class
outside that package may depend on an HTTP client, a socket or a URL connection. The rule protects third-party hosts
being harvested — robots.txt, politeness, the host limiter — and lets the domain be tested without a network.

The digest of ADR-0016 has to leave the system: the owner chose Telegram as the first channel (email stays in the
model, its delivery deferred). Sending a Telegram message is an HTTPS POST to the Bot API, a third-party host. The
ADR-0011 addendum recorded that this does not fit rule 4 as written and left the decision to this point.

Three ways were open:

- **Through `harvest.fetch`.** The fetcher archives every exchange, and `harvest.fetch_page` keeps its address. The Bot
  API carries the bot's token in the path of every request, `/bot<token>/sendMessage`, so the token would be written
  into the archive and outlive any rotation. The fetcher would also apply a run's politeness delay, read the Bot API's
  robots.txt and count its failures against a host limit — rules for harvesting, meaningless for posting one message.
  And a message is a side effect, not a snapshot: there is nothing to re-parse.
- **An exception for the whole of `radar.notify`.** Simple, and too wide: any class there could then talk to any
  host, which is exactly what rule 4 exists to prevent.
- **A second, deliberately narrow outbound client.** One class may hold an HTTP client, and only for delivery.

## Decision

The third. **Delivery is the second outbound path, and the only other one.**

1. **One class may reach the network outside `harvest.fetch`: `radar.notify.TelegramBotApi`.** `ArchitectureRulesTest`
   names it as the single exception to rule 4; a client anywhere else, in `radar.notify` included, still fails the
   build.
2. **Its host is configuration, never data.** The base address is `jobradar.telegram.base-url`, `https://api.telegram.org`
   unless a test points it at WireMock. Nothing read from a posting, a board or a report can choose where it connects.
3. **The token is a secret of the deployment, not of a person.** It comes only from the environment
   (`JOBRADAR_TELEGRAM_BOT_TOKEN`), like the database password (ADR-0020). It is not stored in the database, not
   written to a log, an exception message or `person.notification.last_error`. The chat it sends to is personal data
   and lives in `person.delivery_channel.address` (invariant 14).
4. **None of harvesting's rules apply, and none of its tables are written.** No robots.txt, no politeness delay, no
   archive. What the delivery path does keep is the queue of ADR-0007: at-least-once, de-duplicated, with a failed
   message waiting longer before each retry.
5. **A second channel is a second named class**, with its own line in this ADR and its own exception in the test.

## Consequences

Positive:

- Invariant 1 stays checkable: the exception is one class, named in one test, and planting a client anywhere else
  fails the build.
- The token never reaches the archive, the logs or the database, so rotating it is an environment change.
- Delivery is tested against WireMock on the loopback interface, like the transport, so tests still never touch
  the network.

Negative, accepted:

- Invariant 1 now reads "except `harvest.fetch`, and delivery through the class this ADR names". A reader has to
  know of the exception; CLAUDE.md and modules.md say it where the invariant is stated.
- Two classes build an HTTP client with their own timeouts. They share nothing, by design: one is tuned for many
  polite reads, the other for a few posts.

## Addendum, 2026-10-05: a document beside the message

`TelegramBotApi` gains `sendDocument`: a local file posted as `multipart/form-data` to the same API under the same
token, written by hand on the JDK client rather than through a library, since a form of three parts is a few lines. It
carries the run's report after a digest (ADR-0016 addendum of 2026-10-05). Everything point 3 says of the token holds
for it, and a file that cannot be read is a delivery failure that names the file and the kind of error only. It is the
same class, so invariant 1's exception is unchanged.
