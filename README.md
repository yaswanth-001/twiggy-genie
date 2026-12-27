# Twiggy Genie

Order food in chat or connect an MCP client to the same basket. This Round 2 project uses Java 21, Spring Boot 3.5, JDBC with SQL, and React 19. All orders are simulated. There are no payments or real deliveries.

## Submission quick start

**Status:** the source contains the React frontend, Java 21 / Spring Boot backend, MCP gateway, PostgreSQL-compatible schema and Docker build. Hosted deployment, external MCP interoperability and hosted account persistence must be tested against the final public URL before calling them verified.

- **Local:** follow the Build from source section below. Use Java 21, Maven 3.9, Node.js 22 and npm.
- **Hosted:** use a dedicated PostgreSQL database (for example Supabase or Neon). Configure the host's private environment variables using [`.env.example`](.env.example). Do not commit real credentials. Spring Boot reads process environment variables; copying the example file alone does not load them.
- **Vercel:** import this repository from GitHub, choose the Container preset (beta; see [Vercel container deployment](https://vercel.com/changelog/deploy-a-container-from-a-plain-dockerfile)), keep the root directory `./`, then set the server environment variables before deploying. The root Dockerfile builds and serves both React and Java. Use the PostgreSQL JDBC session-pooler connection, its role and password. Set `APP_ORIGIN` to the final public HTTPS origin for browser-origin MCP clients. Vercel may scale to zero or create multiple instances; transient dialogue state is not guaranteed to survive restarts or be shared between instances.
- **Render alternative:** import the same repository as a Docker web service or use `render.yaml`. Check the plan, limits and cold-start behavior. Both front end and back end are served by the Java process.
- **Verification:** visit the public HTTPS origin and `/api/health`, then open an incognito window, register and log in with a synthetic test profile, browse, preview a simulated basket and check the MCP connection. Do not place a real order; all orders here are simulated. Check deployment logs and confirm no credentials are exposed.

### Test login / evaluator access

There is no pre-seeded shared customer password. From the live or local homepage choose **Sign in → Create account**, register with a fresh synthetic email (e.g. `reviewer-demo@example.test` if accepted by the deployment) and your own temporary password, then use those same credentials to sign in. Choose Bengaluru, vegetarian, a ₹500 budget and explicit food preferences for testing. Do not enter actual address, personal or payment details.

For isolated automated evaluation, `POST /api/eval/token` generates a fresh account and a 24-hour bearer token. Use the sample body and MCP commands below. A verified shared hosted test login is pending until the public deployment is available; no unstaged credential is claimed to work.

### Feature status for the reviewer

| Feature | Source status |
| --- | --- |
| React chat/storefront, signup/login and guest browsing | Implemented |
| Eight required MCP tools, authenticated REST adapter | Implemented |
| PostgreSQL persistence, catalogue seeding, profile-based validation | Implemented; hosted verification pending |
| Budget/allergen filtering, explicit and high-value order confirmation | Implemented; locally regression-tested |
| Chat streaming, order tracking, voice options and Groq-assisted read-side planning | Implemented; cloud/provider behavior depends on configuration |
| Real payments, delivery or bookings | Not implemented; simulation only |
| Live public service and external MCP client | Deployment verification pending |

### AI usage log

| Usage | Tool/model | What it assisted with | Verification or limitation |
| --- | --- | --- | --- |
| Runtime food-intent interpretation and read-side suggestions | Optional Groq `openai/gpt-oss-20b` or configured compatible model | Suggests schema-validated read actions for catalogue/search, cart inspection and tracking | Java, SQL and the deterministic confirmation flow enforce restrictions and writes. Local fallback does not require an API key. |
| Runtime speech transcription (optional) | Groq Whisper when configured | Produces an editable transcript; does not send an order or message automatically | Browser speech recognition is a fallback. Provider availability, quota and microphone permission vary. |
| Development assistance, 27 Dec 2026 | ChatGPT | Reviewed the existing GitHub source, prepared submission documentation, an architecture/data-model diagram, environment-variable template and deployment configuration | Repository file contents and existing test history were checked; this documentation change does not constitute a new hosted evaluation. |
| Catalogue seed fix, 27 Dec 2026 | ChatGPT / Codex | Diagnosed concurrent insert attempts on R001. Added a transaction-scoped PostgreSQL lock, a second completeness check, missing-row inserts, rollback on checked exceptions and regression tests in commit `7f98dd5`. | The H2 test restored 120 restaurants and 3,000 dishes and preserved edits and an existing cart. The parallel PostgreSQL test was skipped because the disposable local cluster stalled during initialization. |
| Chat transport fix, 27–28 Dec 2026 | ChatGPT / Codex | Traced the ordering-service message to the internal HTTP client. Replaced the loopback request with shared authenticated JSON-RPC dispatch and updated the regression tests. External clients still use POST /mcp. | Java 21 and H2 with model calls disabled. Both reported prompts completed over local HTTP in 1,023 ms and 1,112 ms. The first produced a preview. The second preserved the cart. Zero orders were placed in this smoke test. Production behavior remains unverified. |

The local test results documented later in this README are historical measurements, not proof of a successful live deployment. Do not publish actual model keys, database passwords or bearer tokens.

## Run on Windows

The private distribution includes the organizer data and a compiled runtime. Extract the full archive first. Run **install-on-D.cmd** once to copy it to D:\twiggy-genie and start it, or **run.cmd** to start in place. The installer stops if the destination exists. Java 21 is required. Open http://localhost:8080 when Spring has finished starting. Use Sign in → Create account, or sign in to an existing account. A guest prompt stays in the input after registration. Press Send to submit it.

Existing accounts persist across upgrades. A repeated email returns HTTP 409 and opens Sign in. Profile validation returns HTTP 400 with a specific error. Failed registrations roll back the new account.

## Build from source

Install JDK 21, Maven 3.9, Node.js 22 and npm. From the repository root run

```sh
node scripts/seed.mjs
npm install
npm run build
mvn test
mvn spring-boot:run
```

The seed script retrieves the [organizer archive](https://d2ufls9ug2ki79.cloudfront.net/uploaded/1797832421911-twiggy_genie_v1.zip) and checks its SHA-256. To use a local ZIP, run `node scripts/seed.mjs "path/to/archive.zip"`. It needs PowerShell on Windows or unzip on Linux. At first startup the app loads 120 restaurants and 3,000 dishes from JSON. The matching CSVs remain available for inspection. IDs R001–R120 and D0001–D3000 are unchanged. Restart after changing the catalogue. Use a fresh database to reseed.

After editing sources, rebuild the frontend and run `mvn package` then `java -jar target/genie-1.0.0.jar`. The Windows launcher prefers its bundled runtime, so use Maven directly when developing. In STS, import the existing Maven project and run genie.App from the repository root.

## MySQL

By default H2 persists to data/genie.mv.db using MySQL compatibility mode. For MySQL 8, create a dedicated database and give the app account schema and data privileges only on that database. Use the following in Workbench

```sql
CREATE DATABASE twiggy_genie CHARACTER SET utf8mb4;
```

Set DB_URL to jdbc:mysql://localhost:3306/twiggy_genie, DB_USER to the database user and DB_PASSWORD to its password in your process environment. Restart the app. The schema is in src/main/resources/schema.sql. Verify the seed using

```sql
USE twiggy_genie;
SELECT city, COUNT(*) FROM restaurants GROUP BY city;
SELECT COUNT(*) FROM dishes;
SELECT status, total FROM orders ORDER BY created DESC LIMIT 5;
```

## Check the web agent

After sign-in, expand **MCP connected** above the cart. This is a real check of the bundled endpoint. GET /api/connection starts the MCP handshake, lists the eight tools and reads the current user’s cart. **Check again** repeats the test without placing an order. The planner indicator distinguishes the default local mode from a configured model key. A configured key alone does not verify provider availability. Expand the chat trace to see the actual model proposal, tool timings and summarized results.

## MCP and evaluation token

Request a fresh account from the running server. In PowerShell

```powershell
$base = 'http://localhost:8080'
$body = '{"diet":"veg","allergens":["peanut"],"city":"Bengaluru","budget":500}'
$token = (Invoke-RestMethod -Method Post -Uri "$base/api/eval/token" -ContentType 'application/json' -Body $body).token
$headers = @{Authorization="Bearer $token"}
Invoke-RestMethod -Method Post -Uri "$base/api/tools/view_cart" -Headers $headers -ContentType 'application/json' -Body '{}'
```

POST /api/eval/token returns {"token":"..."}. Use the token as a bearer secret for 24 hours. Every request to this endpoint creates a different user. Valid diets are veg, jain, eggetarian and nonveg. Budget defaults to ₹500. Cities are Bengaluru, Mumbai, Chennai, Delhi, Hyderabad and Pune.

Run `npx @modelcontextprotocol/inspector`. Select Streamable HTTP, enter http://localhost:8080/mcp and set Authorization to Bearer followed by a space and the token. Connect, list tools and try the sequence below. Use the Inspector proxy if using a browser. The server implements a stateless JSON response transport. GET /mcp returns 405. Accept application/json and text/event-stream on POST. No session ID is required.

| Tool | Sample arguments |
| --- | --- |
| search_restaurants | {"query":"dosa","max_price":400,"min_rating":4,"max_eta":60} |
| get_menu | {"restaurant_id":"R001"} |
| add_to_cart | {"dish_id":"D0001","quantity":1} |
| view_cart | {} |
| preview_order | {} |
| place_order | {"confirmation_id":"copy the latest preview ID after consent"} |
| track_order | {"order_id":"copy the returned order ID"} |
| cancel_order | {"order_id":"same ID before preparation"} |

To clear the basket, use add_to_cart with only mode clear and the current revision from view_cart. A stale revision is rejected. Use mode set, remove, or replace in add_to_cart for edits. With replace, provide replace_id for the old dish. Search also accepts city, cuisine, veg, diet, allergens, min_spice, max_spice and limit. Filters can narrow the saved profile. They cannot relax it. An empty menu means no eligible items. Prices are per serving. Minimum rating refers to the restaurant.

For the official SDK smoke test, start the server, then run `npm install --no-save @modelcontextprotocol/sdk@1` and `node scripts/mcp-smoke.mjs`. Set BASE_URL for a remote deployment. CI includes this check. On Windows with Node.js 22, start the app and run scripts\\verify-live.cmd in a second window. Set BASE_URL to your HTTPS app origin first to test deployment. This creates a fresh evaluation account and places then cancels one simulated order.

## Chat, Explore and My orders

Explore uses the authenticated search and cart endpoints. My orders uses GET /api/orders for the latest 25 orders belonging to the signed-in account. The latest receipt is restored on sign-in. Active orders receive status events. The listing refreshes every five seconds. The 90-second simulation is independent of the menu travel estimate.

Try “where is my order” or “I already ordered the food” after confirming a meal. “Hot” prompts a choice between spice and serving temperature. Only spice is documented by the dataset. Selecting an option or reviewing a cart never counts as placing the order.

A declined chat preview is revoked on the server. If a quantity edit exceeds the limit, Genie can offer cheaper replacements. The basket stays unchanged until the user picks one and checkout still requires a new preview. Changes made by another client invalidate older choices. A signed-in web page refreshes the cart on focus and polls while visible and idle.

## Try the chat

- “Order something spicy under ₹300 that arrives in 30 minutes, no peanuts, I am vegetarian” in Bengaluru.
- “Suggest food for right now” ranks eligible dishes by Indian local time. “Order pizza without dairy under ₹300” followed by “yes” shows alternatives while preserving the price and exclusion. Choosing a replacement still requires a separate preview and consent.
- “Show me mild dishes” then click an option. Try “make it two” within budget.
- “Order spicy paneer” then “swap the paneer for something less spicy”.
- “Something nice” prompts one question. “No” preserves the cart. “Preview order” restarts confirmation.
- “Track order”, “cancel order” or “my usual” for the latest single-item order.
- For double confirmation, set a ₹5,000 vegetarian Bengaluru profile, add D0001 through MCP with quantity 7 and preview. First consent returns CONFIRM_AGAIN for ₹2,401. Request another yes before using the rotated ID.

Mic input uses browser speech recognition and fills the editable composer. Spoken replies can be toggled. Browser support and microphone permission vary. Speech recognition may use the browser vendor's service. Simple Hinglish includes “do dosa”, “kam teekha”, “haan” and “nahi”.

The default agent uses a local grammar, structured tool calls and explicit conversation state. Optional GENIE_API_KEY enables model-assisted tool selection for discovery and unresolved questions. GENIE_URL accepts an HTTPS OpenAI-compatible chat completions endpoint and GENIE_MODEL selects its model. The planner sends the current message to that provider and accepts only validated proposals for search_restaurants, view_cart or track_order. Deterministic consent and cart checks remain in Java. Evaluation mode disables model calls. It cannot authorize an order. Avoid entering private information in chat. Leave these variables unset for reproducible local evaluations.

## Evaluation

Run `mvn test` with GENIE_API_KEY unset. FlowTest runs the HTTP controllers in Spring MockMvc, uses an isolated H2 database and records each task in target/eval.json. The web agent uses the same MCP client as the running app. Chat invokes the MCP dispatcher in-process. MockMvc separately exercises the external /mcp endpoint. Assertions check the handshake, tool discovery, bearer authentication and call results. The evaluation disables the artificial typing delay and external model calls. The sample set repeats some phrasings across different profiles.

| Previous release local measurement (before guest/coupon changes) | Result |
| --- | ---: |
| Supplied intents completed | 35 of 40 (87.5%) |
| Tasks with measured constraint violations | 0 |
| Mean agent tool calls | 3.10 |
| Mean task duration | 43.55 ms |
| External inference cost | $0 |

The separate **15/15** local challenge results are in target/challenges.json. These are author-designed cases, independent of the organizer’s hidden tests. They cover request tampering, budget rollback, account isolation, forged and superseded confirmations, all seven allergen labels, restaurant closure, combined filters and all 120 menus. Additional dialogue checks exercise two simultaneous sessions, changing spice level and accepting alternatives safely.

The timer includes the first chat request, verification calls, and successful confirmation turns. It excludes registration, server startup, network and rendering. Tool counts exclude scorer probes and JSON-RPC handshake messages. The scorer checks pre-consent order absence, diet, listed allergens and totals, plus task-specific outcomes. A match must preview, wait for yes and actually place the order. Clarifications, safe refusals and the unknown restaurant case have their own assertions. “Light” is not independently scored. No nutrition data is provided.

Five failures remain. Pune has no paneer biryani and intent 5 also gives a ₹400 budget for ten portions. Delhi and Pune lack an open biryani match for 15 and 29. Mumbai and Hyderabad lack eligible dessert matches for 20 and 34. Genie declines and offers options. These count as misses. Intent 6 names Spice House 7, while R007 is Dosa Junction 7. The scorer accepts a request to clarify. A separate regression test inspects the actual R007 menu for injected text.

An early run scored 24/40. Streaming replaced some Unicode characters with question marks, including punctuation used in refusal checks. Encoding each SSE JSON event with Unicode escapes fixed this. Regression tests check the exact rupee symbol, consent replay, concurrent placement, expired IDs, swaps, double confirmation, blocked diets and allergens, ownership, closed restaurants, cancellation and simulated lifecycle.

These figures cover the local deterministic mode. Live SDK interoperability, MySQL, deployment, browser speech and external inference require separate verification.

## Deployment

Build with `docker build -t twiggy-genie .` then run `docker run --rm -p 8080:8080 twiggy-genie`. For a hosted instance, use a persistent MySQL database, configure DB_URL, DB_USER and DB_PASSWORD as secrets, set APP_ORIGIN to the public HTTPS origin, and route PORT (default 8080) with streaming and buffering disabled at the proxy. Run one instance for in-memory chat state. The eval token route is intentionally open for grading. Rate limit it and login at the edge. Disable or isolate eval access outside the competition.

The private Windows bundle includes publish.cmd for GitHub CLI users. Review the staged source and commit history before publishing. The dataset, local database, generated frontend, packaged runtime and environment files are ignored. See [ARCHITECTURE.md](ARCHITECTURE.md) for design details.


## Conversation demo

On Windows with JDK 21, start Genie-Groq.cmd and enter the key at its hidden prompt. Food requests and recent search filters may go to Groq. Use test data. The launcher sets session variables only. Without a model, run.cmd uses local rules.

Try “hlo”, “I'm hungry”, “150”, “kuch spicy chahiye”, “something else”, “compare them”, and “pick 1”. Each search displays up to three choices. Asking for alternatives after a single-item preview preserves the basket until selection. Always review the new preview before confirming.

The model can suggest a read tool or ask a short food question. Java validates the response and handles writes. Local fallbacks also answer greetings. Check the planner trace for model participation. The evaluation results above use local rules with inference disabled.


## Guest browsing and welcome offer

A new browser starts an isolated temporary guest session through POST /api/guest. Guests can browse, ask Genie for recommendations and keep a basket after confirming food preferences in chat. A guest cannot place an order. Registration upgrades the guest account, revokes its old token and invalidates previews while retaining its basket. Returning customers keep their saved profile and basket; a guest basket transfers only when the saved basket is empty and the profile and catalogue checks pass. Otherwise the interface explains why items were not transferred.

FIRST100 is a simulated discount of ₹100 for a registered customer's first order with a subtotal of at least ₹199. It is opt-in using POST /api/offer or the chat command apply FIRST100. The service checks eligibility and computes the discount. The full subtotal must still meet the profile budget; if it exceeds ₹2,000, the second confirmation is still mandatory. Any coupon change invalidates an earlier confirmation. Evaluation tokens do not receive this promotion. Orders remain simulated.

Run mvn test for the sample, safety and guest/coupon regression checks. The updated frontend and Java source compiled successfully. The new full end-to-end evaluation is pending. The table above records the previous release and must not be presented as measurements of this update.


## Storefront navigation and promotions

Hash-based navigation supports home (Genie), restaurants, individual restaurant menus, explore, offers, order history, cart, checkout, and separate sign-in and registration views. The chat composer stays available on each customer view. A known food name is matched against dish titles before restaurant names; dosa, dossa and dosas are normalized to the same query. Food photos are generated illustrations for cuisine categories, not photos of the fictional dataset restaurants or exact dishes.

The app supports one optional simulated coupon per order: FIRST100 (₹100 off the first order, subtotal ≥ ₹199), MEAL50 (₹50 off, subtotal ≥ ₹349), and PARTNER75 (₹75 off, subtotal ≥ ₹399 at a participating restaurant, defined as price band ≤ 2 and rating ≥ 4). Eligibility and totals are calculated in Java, not the browser. The full subtotal must remain within the customer's budget. Evaluation tokens receive no offers. Checkout still requires preview and explicit confirmation.

An optional read-only promotion report at `/#/admin` shows aggregate redemptions, customer savings and simulated net order totals (not restaurant revenue or profit). To enable it, set a private random GENIE_ADMIN_TOKEN of at least 32 characters in the server environment before starting the app; provide that same value in the report UI. Do not commit or share the token. It is disabled by default.

The frontend and Java source (including a new dish-search regression check) compiled. The previous evaluation results above are historical; the full evaluation has not been rerun after this update.


## Restaurant discovery update

Restaurant listing and menu headers use separate illustrative exterior and dining interior photos. Dish and chat recommendation photos illustrate food categories. They are not verified photos of the fictional restaurant or exact dish. Browse by cuisine, delivery ETA (≤ 30 minutes), rating (4+), spice, price, and participating offers; sort the returned matches by ETA, rating or price. Saved restaurants are temporary in-memory bookmarks for the current browser session, reset on account change or reload. The menu retains the existing profile and allergy restrictions.

VALUE40 saves ₹40 on a subtotal of at least ₹249 at restaurants with price band ≤ 2. TOP80 saves ₹80 on a subtotal of at least ₹449 at restaurants rated 4.5 or higher. They complement FIRST100, MEAL50, and PARTNER75. Select only one offer per order. All promotions are simulated and enforced server side, and cart preview must be renewed after promotion changes. The admin aggregate report includes the new codes when redeemed.

Java and React compiled after this update. The updated full intent and regression suite has not been executed. Existing historical evaluation measurements are not new results.


## Advanced discovery and dining demo (current release)

The storefront adds a location-aware directory with delivery and dining modes; search suggestions for restaurant/cuisine/dish, selected search chips, cuisine and top-rated-kitchen strips, open/veg/offer/price-band/rating/distance/ETA filters, and verified catalogue data. Restaurant detail tabs show overview, profile-filtered ordering menu, verified-order reviews, food and ambience illustrations, and demo reservations. Dish categories and count navigation are derived from catalogue names; the customization dialog chooses existing dish variants and quantity, never invented toppings or prices. Favorites are now persistent per account in SQL, including an isolated guest session.

Demo reservations allow 1–8 guests, date within 14 days, lunch/dinner time slots, 12 simulated seats per slot, authenticated explicit confirmation, duplicate prevention and account-scoped cancellation. Reservations and deliveries are simulations only; no real bookings or payments occur. Reviews are only accepted from a signed-in customer's own delivered order, at most once per order, and are not supplied to the AI planner. Browser GPS is optional and resolves only to supported cities; no external geocoding service is used. Street addresses, separate dining ratings, amenities, real phone numbers, genuine popularity stats and real restaurant photos were not supplied and are not fabricated. Photos are category illustrations. Offer redemptions are simulated.

### Latest reproducible local evaluation

Start a **disposable** instance from the project folder using Java 21 and the project runtime jar:
```powershell
$env:GENIE_API_KEY=''
java -Dgenie.eval=true -jar runtime/genie.jar --server.address=127.0.0.1 --server.port=18123 '--spring.datasource.url=jdbc:h2:mem:discovery;MODE=MySQL;DATABASE_TO_LOWER=TRUE'
```
In another terminal run `python scripts/discovery-smoke.py` and `python scripts/eval-local.py`. The scripts communicate only with 127.0.0.1:18123 and are not intended for the customer's persistent database.

| Metric | Actual local HTTP result |
|---|---:|
| Sample intents | 40 |
| Successful | 35 (87.5%) |
| Constraint violations or unverified safety | 0 |
| Mean agent tool calls | 3.10 |
| Mean task latency | 197.0 ms |
| External inference cost | $0 |

These measurements used the local grammar, model calls disabled, a disposable H2 database, and actual HTTP requests to the running server. Latency includes account creation, chat, checks and confirmation where applicable. This is not a measurement of Groq or a deployed HTTPS instance. The initial evaluation incorrectly treated typographic apostrophes in safe refusals as failures; the evaluator now normalizes the apostrophe before checking refusal language. Five genuine expected-outcome misses (5, 15, 20, 29, 34) remain. In these cases the supplied city/diet/budget had no valid requested dish or combination. Case 5 also expects additional confirmation on an order above ₹2,000 despite a ₹400 profile budget: the implementation safely refuses rather than overriding the budget. Separately, a real local HTTP test of a permitted ₹2,401 cart verified two confirmations and no order after the first confirmation.

The local smoke checks passed catalogue discovery, persistent account isolation, all eight JSON-RPC MCP tools, dosa matching, allergy/diet rejection, invalid/reused/cross-account confirmation rejection, streaming order tracking, demo booking validation/duplicate prevention/cancellation isolation, and review authorization. The restaurant listing and restaurant detail route were opened in a browser. Full hosted-client verification and AccioJob hidden tests remain unrun. Detailed results: scripts/http-eval-results.json.

Group-order sharing, real weather integration, real restaurant inventory/booking, live payments, social follows/comments and toppings are not implemented. Existing voice input/output, Hinglish, time-of-day suggestions and past-order preference memory remain available.


## Restaurant navigation and connection recovery

Delivery restaurant cards open the Order menu directly; Dining Out cards open the overview. A chat request such as “no open taht restuarnt” resolves the selected restaurant, invokes the read-only get_menu MCP tool, and navigates to the menu without changing the cart. The directory provides a retry state and an approximate catalogue-coordinate map with clickable restaurant points, not live streets or turn-by-turn directions. GPS remains limited to the six supported cities. Network interruptions are explained; mutating chat requests are never automatically repeated.

Launch one server at a time using run.cmd or Genie-Groq.cmd and leave the server window open. Startup checks port 8080 and the health endpoint to avoid starting a second server when another is already listening. Open http://localhost:8080 only after Spring finishes starting. If the browser shows Failed to fetch, check that the server window is still running. The previous file-lock error is consistent with overlapping server starts; do not delete the H2 database.

The local isolated HTTP navigation smoke test passed the exact misspelled request, read-only get_menu trace, selected restaurant ID, unchanged cart and directory access. The duplicate-start guard returned code 10 on an already-running test server. Java and the frontend compiled. The 35/40 intent evaluation above is from the preceding discovery release and has not been rerun after the navigation patch.

## UI quality and safety regression

The no-match response uses catalogue-backed reasons (missing dish, profile/allergen, closed kitchen, or active filters) and retains the query name. Budget-rejected edits are transactional and retain the cart. The customization dialog stays open on rejection; variant identifiers, spice level, rating and ETA distinguish catalogue variants. The 30-minute filter is inclusive. The delivery coordinate picker is a schematic, not live streets or routing. Delivery is simulated and currently charged at INR 0; the free-delivery offer is flagged for food subtotal >= INR 300 or distance < 15 km. No new delivery surcharge has been introduced.

Run `python scripts/quality-regression.py` against a disposable server on port 18123 (or set `TWIGGY_TEST_URL`). It checks no-match causes, allergen and budget rejection, rollback, preview, offers and isolation without placing an order. Use a fresh browser session for UI checks.

### Browser regression checklist (manual)

In a fresh Chrome Incognito session: confirm no allergies, then reopen preferences and confirm the checkbox remains selected; select peanut and verify confirmation resets and the button has readable enabled/disabled/hover/focus states. Search for peanut chikki, pizza and fruit custard; inspect the no-match reasons and placeholder images. After choosing no restrictions, add five Dabeli at INR 92 and try a sixth; check that the modal stays open and the cart remains INR 460. Clear the basket, add a different dish, and verify the status message is replaced. Open offers from the cart and apply a coupon inline after signing in. Check page headings appear at the top and Genie alternatives/preview controls remain visible. Verify checkout explains sign-in and has a delivery estimate map. Do not click Yes on an order preview during this manual test.

Regression status: frontend bundle compiled; Java flow suite and local HTTP checks were run in an isolated H2 test environment. Chrome Incognito could not be controlled from this session, so visual and keyboard rechecks remain manual. No real orders, payment, or live navigation are provided.

Current isolated Java FlowTest execution: 35/40 supplied intents passed (87.5%), 0 constraint violations, mean 3.1 tools, mean 85.85 ms, USD 0 external inference (local planner). Five unmet expected outcomes: 5, 15, 20, 29, 34. Intent 5 conflicts with the strict INR 400 profile budget and the requested above-INR-2,000 confirmation. The other failures are absent matching items in their requested city/price constraints. These are not an LLM-provider benchmark; Chrome visual checks and live provider evaluation were not run.

## Common-food search regression

The planner normalizes common spelling differences (idly/idli/idlis, biriyani/biryani, eggs/egg). New discovery requests use the user's profile limits across the selected city rather than their existing basket's restaurant and remaining budget; selecting a dish from another restaurant still requires clearing the old basket. The user must explicitly confirm an order. Profile diet and allergens remain enforced. For example, chicken and egg dishes are available in the Bengaluru catalogue but are not orderable with a vegetarian profile. Biryani is listed only in Chennai, Hyderabad and Mumbai; in other cities Genie offers rice alternatives without inventing items or changing the city. The original dataset was not modified. Explicit search filters take precedence over model proposals, preventing unrelated filters from a previous turn. The model remains optional; `run.cmd` starts the Java planner, while `Genie-Groq.cmd` enables API-assisted read tool selection with the user-supplied key.

Re-run the regression with `python scripts/common-search-regression.py` against an isolated server on port 18125; it does not place an order. Current local Java FlowTest: 35/40 intents, 0 constraint violations, 3.1 mean tool calls, 65.95 ms mean latency, USD 0 external inference. The five unresolved dataset/budget-related intent outcomes remain documented above.

## Live Groq evaluation and context regression

On the existing running app, the Groq connection was confirmed with a model-generated greeting and model-proposed read-only MCP calls. The smoke check placed no order. This update separates fresh food requests (including Hinglish) from filter-only follow-ups, preserves previous allergy constraints and labels unverified food texture honestly. A new Java regression covers `show idly` followed by `Mujhe kuch teekha chahiye under 250, no peanuts`, and a snack request. The local Java suite passed with 35/40 sample outcomes, zero violations, 3.1 mean tools and 64.45 ms mean latency; 15/15 local adversarial checks passed. External inference was disabled for that suite.

When Groq is enabled, `model_usage` SSE events report provider status and the prompt/completion token counts returned by the provider, never the key. `python scripts/eval-live.py --run --cases 25` performs a live **preview-only** evaluation and never sends order confirmation. It reports provider successes, unknown usage and estimated token cost (not a bill); defaults use uncached GPT-OSS 20B rates from https://console.groq.com/docs/model/openai/gpt-oss-20b. Unknown usage is recorded as unknown rather than zero. Set rates explicitly if pricing changes. For full order-lifecycle testing use the isolated local suite; do not mix those measurements with live preview-only results. Live provider telemetry and its full evaluation must be rechecked after upgrading the running server.

## AI features extension (27 December 2026)

- Java still owns ordering state and safety. Groq GPT OSS proposes read-side actions; the Java planner uses the actual catalogue and will not bypass restrictions. Existing conversational edits and safe substitution remain.
- `Genie-Groq.cmd` launches 20B; `Genie-Groq-120B.cmd` selects 120B. Both prompt for a private session key. Compare on the same 40 samples by running `python scripts/eval-live.py --run --cases 40 --model openai/gpt-oss-20b` and then the same command with `--model openai/gpt-oss-120b` after restarting with 120B. Reports have model-specific names in target. Token-rate estimates are configurable; check provider pricing before running. Neither live run places orders. Gemini Hydrogen is not a verified integration.
- Voice: the microphone records up to 20 seconds with explicit permission, uploads audio only to Groq's authenticated Whisper endpoint when configured, and puts the transcript in the editable input; it never auto-sends. Browser speech recognition remains a fallback when Whisper is not configured. Speech output uses browser text-to-speech. HTTPS or localhost, browser permission, internet and quota are needed for cloud transcription.
- Profile has an opt-in, off-by-default preference-memory switch. Only authenticated registered users can toggle it. Suggestions rank previously delivered dishes only after restricting the current catalogue to the user's safety and budget. No history is sent to the provider for personalization. Turning it off stops ranking based on prior orders; order records remain.
- Ask "Suggest food for the weather" or "Suggest lunch". Estimated weather is requested for the selected city's centre from Open-Meteo, never the user's address or precise coordinates. Cache for 15 minutes; if unavailable, Genie says so and provides time-of-day suggestions instead. Time is Asia/Kolkata. Weather lookup is disabled in isolated tests. The free weather endpoint is suitable for a non-commercial prototype; review terms before commercial use.
- The free-delivery offer uses a food subtotal of at least INR 300 OR estimated distance strictly under 15 km. All deliveries still cost INR 0 in the simulation; this is not a payment integration.

### Suggested deployment and next checks

Keep the public project URL stable with GitHub-connected hosting, an always-on Java service, persistent SQL database and HTTPS remote MCP endpoint. Before selecting a host confirm pricing, region, uptime goals, database retention, provider quotas and backup/restore. Do not use ephemeral filesystem storage for the production database. Add health checks, alerts for provider errors and quotas, redact secrets, enable database backups and test a restoration. No deployment or uptime guarantee is implied. Pending: actual 20B/120B live comparison, external Whisper recording, city weather service, browser checks, and external MCP-client/deployment validation after installation.

## Weather and chat regression (27 December 2026)

The installed build reproduced a generic stream error on both weather requests. Weather lookup now obtains city through the authenticated Accounts service rather than reading an injected field directly on the transactional service proxy. Offline weather falls back to time-of-day suggestions and explicitly mentions unavailable current weather. The UI no longer opens food preferences after general browsing: preferences are required when attempting to add a dish, and the server still rejects unconfirmed guests. Chat follows new responses if at the bottom, preserves manual scrolling, offers Jump to latest and prevents overlapping sends.

The isolated `genie.WeatherChatRegression` passed both reported weather phrasings, time-of-day and lunch suggestions, vegetarian/peanut/budget constraints, empty cart and rejection of unconfirmed guest additions. It uses a disposable H2 memory database and disables provider calls. Real weather availability and Chrome visual/scroll behavior remain manual checks after installation. No order was placed in this regression.

## Conversation and private launcher update (27 December 2026)
Groq's read-only planner receives up to six recent food requests and the last short clarification, as well as current input and previous filters. Obvious credentials and personal-data phrases are excluded from the recent-request history. Its responses cannot execute writes or substitute catalogue facts. Unavailable sauce/chutney is explained without dropping the prior dish context. A quantity change first checks the same dish, then offers explicitly labeled cheaper alternatives only on request. Selecting multiple servings shows the multiplied price. Saving changed preferences refreshes previous choices with current constraints. Guest cart editing does not require sign-in; explicitly reviewing checkout does. Enforcement of budget, restrictions and confirmation remains on the backend.
The Windows Groq launcher asks for the API key once and saves it encrypted via Windows DPAPI under the current user's LOCALAPPDATA/TwiggyGenie, outside the repo. Subsequent run.cmd/Genie-Groq.cmd starts reuse it. Run `run.cmd --local` for local mode or `powershell.exe -NoProfile -File .\Genie-Groq.ps1 -ResetKey` from the project directory to replace the saved key. For remote hosting configure a secret in the host environment instead, never in source control. The key is not included in this package.
The isolated ConversationRegression passed sauce context, unavailable chutney handling, preferences refresh, quantity/budget matching, explicit alternatives, guest checkout and order guard. The frontend compiled; live Groq context quality, credential reuse and visual UI checks require verification after installing. Full sample-intent suite not rerun in this patch.

## Context and budget regression (27 December 2026)

Genie answers comparisons and variant ETA questions using the exact displayed search results, without adding or searching for a different dish. Explicit favorite cuisine statements are remembered in the current conversation (not across accounts and not persisted). The opt-in preference memory feature for delivered orders remains separate. "Set my budget to 800 rupees" is an authenticated account update, not a catalogue search; it preserves the cart if affordable, rejects a lower limit below the current subtotal, leaves diet/allergen confirmation unchanged, invalidates stale order confirmations, and sends the updated profile to the web client. An explicit budget change refreshes current pending search constraints while preserving the requested serving count. Soft food requests such as "I'd like idli" produce choices rather than an implicit add; explicit ordering actions and confirmation remain separate.
The isolated `genie.ContextBudgetRegression` passed the reported comparison, variant ETA, favorite cuisine recall, budget change and quantity refresh, guest preference preservation, signed-in browsing without adding, previous confirmation invalidation and user isolation. No real order was placed. Frontend compiled. The live Groq context and updated UI still need browser testing; no full 40-intent rerun was made. The user's previous manual restart verified the existing Windows-encrypted Groq credential reuse.


## Public deployment (free prototype)

The Docker image builds the React frontend and Java 21 service together. It retrieves the organizer's original dataset using its supplied URL and checks its SHA-256 before import. The dataset, local database, generated build output, and secrets are excluded from the public repository. For the hosted version use a dedicated PostgreSQL database, not an ephemeral local H2 file. Neon Free and Render Free are suitable for this prototype subject to quotas and cold starts; production availability is not guaranteed.

1. Create a dedicated free Neon PostgreSQL project/database. Copy the host, database, role and password privately. Set `DB_URL=jdbc:postgresql://HOST/DATABASE?sslmode=verify-full`, `DB_USER=ROLE`, and `DB_PASSWORD` to the database role password.
2. On Render, create a free Docker web service from the GitHub repository or use the included `render.yaml` Blueprint. No paid resources are required. Select Free; review all charges before creating the service.
3. In Render's secret environment configuration, enter the three database variables above, `SPRING_PROFILES_ACTIVE=cloud`, `GENIE_URL=https://api.groq.com/openai/v1/chat/completions`, `GENIE_MODEL=openai/gpt-oss-20b` and `GENIE_API_KEY` from your Groq account. Never put the key in public code. The Cloud profile does not fall back to local H2 when database configuration is missing.
4. Health check: `/api/health`. After deployment use the hosted HTTPS address, not localhost. Test signup, guest browsing, chat, restart persistence, and the MCP client at `/mcp`. For evaluation use `POST /api/eval/token` as documented above. The dataset is seeded once if the database is empty.
5. The free service can sleep after inactivity and may take around a minute to wake. Use the same URL for the evaluator; don't promise uninterrupted uptime. Set provider usage limits, monitor logs and quotas, and back up the database. A remote test run should use test profiles only.

The deployment configuration was prepared locally. A working public URL and cloud database connection must be verified after provisioning. The existing local H2 database is not migrated or uploaded.
