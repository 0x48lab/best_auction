# Auction settlement

Bids are held when placed. At the deadline the highest bidder receives the item
by mail. The seller receives the winning bid, and other bidders get their money
back. With no bids, the item goes back to the seller. The five-minute expiration
task handles delivery. Bids and cancellations close at the deadline.

A sale writes the mail and outstanding payments to SQLite in one transaction.
Both buyouts and scheduled sales use the same payment process. A rejected
payment stays in `auction_credits` for the next expiration run.

## Interrupted Vault payments

If the server stops during a Vault call or the provider throws, an outstanding
credit can have `processing = 1`. Automatic retries skip it because the provider
may already have credited the account. With the server stopped, back up
`auction.db` and compare the credit ID, auction ID, recipient UUID and amount
against the economy provider's transaction log. For a confirmed payment, remove
only that credit row. For a confirmed failure, set that row's `processing` to 0
so it can be retried. Leave uncertain payments on hold until verified.

Existing inactive auctions are left unchanged. Their items may already have
been collected, so past losses need individual review.
