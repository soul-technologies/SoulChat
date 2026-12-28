# Groups: the message format

Decided before any group code is written, because the format is the expensive part to change later.

## The shape

- A group is a random 128-bit id and a **signed membership ledger**. The ledger is a list of records,
  each signed by an admin's Ed25519 key, each carrying the hash of the record before it. Every phone
  that holds the group checks the chain itself; the relay never decides who is in a group.
- Records: `create`, `add`, `remove`, `admin`, `leave`. The creator is the first admin. A group must
  always keep at least one admin; the app refuses an admin change that would leave none.
- An invite link carries the group id, the group name, the current ledger head, and the inviter's
  signed `add` record, so a new member can verify the whole chain before joining.

## Sending

There is **no group key**. A group message is sealed **once per member**, using the same per-recipient
envelope as a one-to-one message, and each copy goes into that member's own queue on the relay.

Why: the relay then needs no new object, no group object and no membership knowledge, so groups cost
nothing extra on the free tier (a group of ten is ten sends). It also means removing someone is
immediate: they simply stop receiving copies. The cost is bandwidth on the sender, which is nothing at
this size.

The relay can still see that N envelopes left one phone at the same moment; it cannot see the group,
the members or the content. That is the same trade-off Wasla makes and it is worth stating plainly.

## What the relay stores for groups

Nothing. No group object, no membership list, no group messages. Only the per-member queues that
already exist, each holding sealed envelopes until that phone fetches them.

## Client rules

- A phone ignores any group record whose chain does not verify, or whose signer is not an admin at
  that point in the chain.
- Message ordering inside a group is by sender timestamp with the sender's id as tiebreak; a message
  from a member the local ledger does not contain is shown as "not in this group" rather than silently
  dropped.
