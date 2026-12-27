# Architecture and walkthrough

## System diagram

```mermaid
flowchart LR
    U[Customer browser / React] -->|HTTPS REST and SSE| WEB[Spring Boot HTTP service]
    E[External MCP client] -->|JSON-RPC POST /mcp| GW[MCP gateway]
    WEB --> GEN[Chat planner and conversation state]
    GEN -->|Loopback MCP client| GW
    GEN -.->|Optional read-side proposals| LLM[Groq compatible model]
    GW --> VAL[Schema validation]
    WEB --> VAL
    VAL --> COM[Commerce and catalogue services]
    COM -->|JDBC transactions| DB[(PostgreSQL)]
    SEED[Organizer catalogue seed] --> DB
```

Both entry points use the same tool schemas and commerce enforcement. The optional model never owns order state or independently authorizes an order. The cloud host serves the UI and API; PostgreSQL holds persistent state rather than container-local storage.

## Data model (core relationships)

```mermaid
erDiagram
    ACCOUNTS ||--o{ SESSIONS : owns
    ACCOUNTS ||--o{ CART : owns
    DISHES ||--o{ CART : referenced_by
    RESTAURANTS ||--o{ DISHES : serves
    ACCOUNTS ||--o| PREVIEWS : creates
    ACCOUNTS ||--o{ ORDERS : places
    ORDERS ||--o| ORDER_DISCOUNTS : records
    ORDERS ||--o| ORDER_PROMOTION_CODES : records
    ACCOUNTS ||--o{ RESTAURANT_FAVORITES : saves
    RESTAURANTS ||--o{ RESTAURANT_FAVORITES : saved_as
    ACCOUNTS ||--o{ RESERVATIONS : requests
    RESTAURANTS ||--o{ RESERVATIONS : hosts
    RESTAURANTS ||--o{ RESTAURANT_REVIEWS : receives
    ORDERS ||--o| RESTAURANT_REVIEWS : verifies
    ACCOUNTS ||--o| PREFERENCE_MEMORY : opts_in
```

Primary and foreign keys are defined in [`src/main/resources/schema.sql`](src/main/resources/schema.sql). `cart` is keyed by account and dish; `previews` is keyed by account, with a unique nonce and cart revision. Orders retain immutable item snapshots. Sessions store token digests rather than raw bearer credentials. Additional per-account tables track guest status, food preference confirmation, promotions and welcome-coupon state.

## Deployment trade-offs

- A combined Java/React container keeps the web API same-origin and uses the same backend for web and MCP clients. It is simpler to deploy than separate frontend and backend services.
- PostgreSQL provides durable account and commerce state. Using a dedicated database and server-only credentials avoids committing secrets or storing production data on an ephemeral container filesystem.
- Chat choices and consent conversation state are transient, unlike persisted carts/orders. A serverless container can restart or scale across instances. New previews may be necessary after restart, and hosted multi-turn behavior must be tested. A single long-running service avoids cross-instance dialogue inconsistency.
- Rule-based validation makes constraints and consent auditable but may decline requests a model alone might improvise. Catalogue gaps are surfaced instead of inventing dishes.

## One service, three entry points

React posts a message to /api/chat and reads server-sent events with a bearer-authenticated fetch. Streams starts a virtual thread for each conversation turn. Genie uses McpClient to POST JSON-RPC requests to the bundled /mcp endpoint over loopback HTTP. External clients use the same endpoint through HTTPS. Each turn that uses tools starts with initialize, notifications/initialized and tools/list. Each tools/call uses that turn’s bearer credential. The shared transport never stores a user token. The server port comes from the embedded server and the host is fixed to 127.0.0.1.

Commerce REST clients use POST /api/tools/{toolName}. All eight tools share Schemas.validate and Commerce.call. The web controller handles profile limits, cancellation of a declined preview and delivery notifications locally. The chat client never automatically retries an uncertain purchase. The connection check verifies discovery and reads the cart. It does not verify remote routing, TLS or a third-party model.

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

The catalogue is loaded from SQL on startup. The 3,000 dishes fit in memory. The service uses the dataset's is_open flag, the source of truth in this simulator. Restaurant descriptions are discarded during import. Only structured fields can affect ranking and availability. React renders strings as text. The optional language provider receives user input and may receive recent search filters.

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

The local parser extracts cuisine, dish, spice, diet, exclusions, servings, price and ETA. It searches the eligible catalogue and can prepare a reversible cart edit. Browsing returns choices. A missing reference, vague request, or unidentified restaurant gets one question. A request for unavailable food gets an explanation. The optional language model may propose search, cart inspection or latest-order tracking. Model-only suggestions default to browsing. OrderLanguage handles common delivery questions locally, and GET /api/orders restores up to 25 authenticated receipts. Its output is schema checked and enters the same profile enforcement path. Checkout uses a separate explicit branch.

Each bearer session has independent chat consent state. A yes following an unavailable dish requests suggestions only. The search preserves quantity, dietary exclusions, price and ETA. Time-based suggestions rank up to 100 eligible matches using Asia/Kolkata time. No preference can override the profile.

Chat retains choices and preview state in memory for up to an hour of inactivity. The SQL cart survives a restart, but a fresh preview is required in chat. “My usual” reuses the latest non-cancelled single-item order only if the most recent order qualifies. It rechecks current profile rules. The grammar handles common phrases and has limited coverage of compound requests. It does not guarantee arbitrary natural language understanding.

## Demo sequence

Start with a vegetarian Bengaluru profile. Request a spicy meal under ₹300 within 30 minutes without peanuts. Expand the trace, inspect the price and ETA, and decline. Preview again, confirm, and watch status changes. Try a different account to show isolation. In MCP, preview twice and send the older ID. Show the failed attempt and explain why a model cannot override the database check.

For a failure discussion, inspect the original Unicode regression and the unresolved Pune example in the README. Explain the difference between meeting the requested meal and preserving a budget when the requested meal cannot be supplied.


## Guest and offer boundaries

The guest marker is distinct from the anonymous evaluation-token accounts. A guest can discover catalogue items and edit its own basket after confirming dietary preferences. The order placement service rejects guest accounts even if a confirmation ID is supplied. Registering upgrades the same guest account and invalidates sessions and previews. The profile endpoint stores explicit confirmation of food preferences; changing them invalidates the cart and preview.

Coupon activation is a separate authenticated app REST operation, preserving the eight MCP tool names and input schemas. The commerce transaction computes the subtotal, discount and payable total from trusted catalogue prices. Account locking serializes checkout and coupon mutations. Eligibility requires a registered account without prior orders. The previous preview revision is invalidated on coupon edits. Gross subtotal enforces existing budget and high-value confirmation rules. A separate order discount record preserves receipt totals.


## Storefront promotion extension

The active_promotions and order_promotion_codes tables allow a single non-stacking offer selection and an immutable order receipt label. The commerce service validates eligibility and computes discounts. Coupon edits invalidate the existing preview revision. The optional promotion report is authenticated with a distinct server-only admin secret and returns aggregate values only. No additional MCP tools are added. Catalogue dish-title matching prevents unrelated dishes from appearing solely because a matching term appears in a restaurant name.


## Discovery and restaurant promotions

The catalogue exposes eligible promotion flags derived from immutable restaurant price band and rating, and the minimum matching dish price. The storefront filters through existing MCP calls and sorts returned matches locally. All promotion eligibility and payable totals are revalidated in Commerce; no discounts relax profile budgets, diet or allergy constraints. Session bookmarks are UI-only and do not change catalog or order state.


## Discovery and dining extension

Discovery is a separate authenticated REST controller. Directory cards derive menu price ranges, pure-veg status, straight-line distance and filtered eligible dish counts from the existing SQL catalogue. No free-form dataset descriptions, reviews, or user-supplied text enter the MCP/LLM context. Actual ordering remains exclusively on the original eight commerce tools and confirmation service. SQL tables restaurant_favorites, restaurant_reviews and reservations support per-user favorite isolation, delivered-order verification, and simulated reservations. Reservation writes lock the restaurant row and validate slot capacity, registration, date, party size, and duplicate requests; cancellation requires the booking owner. No third-party booking, maps, or payments are implied.

## Optional AI extension
The authenticated voice API (/api/voice/status and /api/voice/transcribe) uses a fixed Groq URL, per-user throttling, bounded audio size and timeouts. Audio is transient and a transcript never triggers an order by itself. The preference_memory table contains only an opt-in user reference; delivered order snapshots supply local ranking candidates. WeatherAdvice requests city-centre forecasts with a bounded timeout and short cache; failure falls back to local time-based ranking. Both personalization and weather ranking run after catalogue safety filters. Existing MCP schema and validated confirmation lifecycle remain unchanged.
