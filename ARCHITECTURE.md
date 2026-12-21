# Architecture and walkthrough

## One service, three entry points

React posts a message to /api/chat and reads server-sent events with a bearer-authenticated fetch. Streams starts a virtual thread for each conversation turn. Genie calls Gateway.invoke in process, the same implementation used for MCP tools/call. An MCP client posts JSON-RPC to /mcp. Direct commerce clients call POST /api/tools/{toolName}. All three paths run Schemas.validate and Commerce.call. Keeping the shared boundary inside the process saves a network hop. The web chat is not an independent remote MCP client.

| Entry point | Responsibility |
| --- | --- |
| Accounts | POST /api/signup, /api/login, /api/logout and /api/eval/token. GET and PUT /api/profile |
| Gateway and Schemas | MCP initialization, discovery, parameter validation, JSON results, domain errors and REST adapter |
| Catalog | Load structured fields, restrict eligible items and compute delivery time |
| Commerce | Lock account, validate cart, preview, commit or cancel, advance order states |
| Planner and Genie | Parse requests, retain recent choices, decide when to clarify and ask for consent |
| Streams | Stream tool timings, text, choices, cart updates and GET /api/orders/{id}/events |

## Identity and SQL

Accounts store BCrypt password hashes. Session records store SHA-256 digests of randomly generated bearer tokens and an expiry timestamp. Ownership comes from the authenticated identity. There is no user ID parameter on any tool. Cart rows have a composite key of user and dish. Orders keep an immutable item snapshot, total, delivery label and creation time. A profile update clears the cart and outstanding preview.

The catalogue is loaded from SQL on startup. The 3,000 dishes fit in memory. The service uses the dataset's is_open flag, the source of truth in this simulator. Restaurant descriptions are discarded during import. Only structured fields can affect ranking and availability. React renders strings as text. The optional language provider sees the user message alone.

## Search and delivery

The app intersects the saved profile and request filters. Vegetarian permits veg, Jain requires veg plus jain_friendly, eggetarian permits veg and egg, and nonveg permits all three. An egg allergy also rejects an egg-type dish. The other exclusions use the supplied allergen labels. No cross-contact or ingredient certification can be inferred from the catalogue.

The address label is separate from coordinates. Missing coordinates default to the configured city centre. Travel minutes equal the ceiling of Haversine kilometres times 60 divided by 25 km/h. Per-dish ETA adds prep_minutes. A single kitchen can prepare items together, so cart ETA uses the slowest item. Rating filter uses restaurant rating, then eligible dishes sort by dish rating and price. Tax and delivery fees are zero in this simulation.

## Why confirmation lives in code

1. An account row lock serializes checkout against cart and profile writes. Each edit increases the revision and deletes the old preview. A failed edit rolls back in full.
2. Preview recomputes the cart, then saves one random ID, expiry, user, revision, total and item snapshot. It replaces earlier previews and expires after five minutes.
3. Chat only forwards a standalone affirmation after it has shown a preview. An ambiguous follow-up drops the pending chat ID. A direct MCP caller must collect human consent itself. A bearer client can attest to consent, but a tool ID cannot prove that a person actually said yes.
4. Placement checks ownership, expiry, revision, total and snapshot again. Above ₹2,000 the first attempt rotates the ID and returns CONFIRM_AGAIN. The original expiry still applies. A saved budget is a hard cap, even for large orders.
5. The transaction inserts one order, empties the cart and consumes the preview. Two simultaneous attempts cannot both commit. A client that loses the response should call track_order before retrying.

The simulator advances at 10, 30, 60 and 90 seconds to ACCEPTED, PREPARING, OUT_FOR_DELIVERY and DELIVERED. Cancellation is allowed only while PLACED or ACCEPTED. Simulated seconds are accelerated and independent of the displayed real-world ETA.

## Ask versus act

The local parser extracts cuisine, dish, spice, diet, exclusions, servings, price and ETA. It searches the eligible catalogue and can prepare a reversible cart edit. Browsing returns choices. A missing reference, vague request, or unidentified restaurant gets one question. A request for unavailable food gets an explanation. The optional language model may propose a search. Its output is schema checked and enters the same profile enforcement path. Checkout uses a separate explicit branch.

Each bearer session has independent chat consent state. A yes following an unavailable dish requests suggestions only. The search preserves quantity, dietary exclusions, price and ETA. Time-based suggestions rank up to 100 eligible matches using Asia/Kolkata time. No preference can override the profile.

Chat retains choices and preview state in memory for up to an hour of inactivity. The SQL cart survives a restart, but a fresh preview is required in chat. “My usual” reuses the latest non-cancelled single-item order only if the most recent order qualifies. It rechecks current profile rules. The grammar handles common phrases and has limited coverage of compound requests. It does not guarantee arbitrary natural language understanding.

## Demo sequence

Start with a vegetarian Bengaluru profile. Request a spicy meal under ₹300 within 30 minutes without peanuts. Expand the trace, inspect the price and ETA, and decline. Preview again, confirm, and watch status changes. Try a different account to show isolation. In MCP, preview twice and send the older ID. Show the failed attempt and explain why a model cannot override the database check.

For a failure discussion, inspect the original Unicode regression and the unresolved Pune example in the README. Explain the difference between meeting the requested meal and preserving a budget when the requested meal cannot be supplied.
