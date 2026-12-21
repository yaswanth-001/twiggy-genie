# Twiggy Genie

Order food in chat or connect an MCP client to the same basket. This Round 2 project uses Java 21, Spring Boot 3.5, JDBC with SQL, and React 19. All orders are simulated. There are no payments or real deliveries.

## Run on Windows

The private distribution includes the organizer data and a compiled runtime. Extract the full archive first. Run **install-on-D.cmd** once to copy it to D:\twiggy-genie and start it, or **run.cmd** to start in place. The installer stops if the destination exists. Java 21 is required. Open http://localhost:8080 when Spring has finished starting. Use Sign in → Create account, or sign in to an existing account. A guest prompt stays in the input after registration. Press Send to submit it.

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

Use mode set, remove, or replace in add_to_cart for edits. With replace, provide replace_id for the old dish. Search also accepts city, cuisine, veg, diet, allergens, min_spice, max_spice and limit. Filters can narrow the saved profile. They cannot relax it. An empty menu means no eligible items. Prices are per serving. Minimum rating refers to the restaurant.

For the official SDK smoke test, start the server, then run `npm install --no-save @modelcontextprotocol/sdk@1` and `node scripts/mcp-smoke.mjs`. Set BASE_URL for a remote deployment. CI includes this check. On Windows with Node.js 22, start the app and run scripts\\verify-live.cmd in a second window. Set BASE_URL to your HTTPS app origin first to test deployment. This creates a fresh evaluation account and places then cancels one simulated order.

## Try the chat

- “Order something spicy under ₹300 that arrives in 30 minutes, no peanuts, I am vegetarian” in Bengaluru.
- “Suggest food for right now” ranks eligible dishes by Indian local time. “Order pizza without dairy under ₹300” followed by “yes” shows alternatives while preserving the price and exclusion. Choosing a replacement still requires a separate preview and consent.
- “Show me mild dishes” then click an option. Try “make it two” within budget.
- “Order spicy paneer” then “swap the paneer for something less spicy”.
- “Something nice” prompts one question. “No” preserves the cart. “Preview order” restarts confirmation.
- “Track order”, “cancel order” or “my usual” for the latest single-item order.
- For double confirmation, set a ₹5,000 vegetarian Bengaluru profile, add D0001 through MCP with quantity 7 and preview. First consent returns CONFIRM_AGAIN for ₹2,401. Request another yes before using the rotated ID.

Mic input uses browser speech recognition and fills the editable composer. Spoken replies can be toggled. Browser support and microphone permission vary. Speech recognition may use the browser vendor's service. Simple Hinglish includes “do dosa”, “kam teekha”, “haan” and “nahi”.

The default agent uses a local grammar, structured tool calls and explicit conversation state. Optional GENIE_API_KEY enables a fallback for unfamiliar requests. GENIE_URL accepts an HTTPS OpenAI-compatible chat completions endpoint and GENIE_MODEL selects its model. The fallback sends the user's message to that provider and accepts only validated search arguments. It cannot authorize an order. Avoid entering private information in chat. Leave these variables unset for reproducible local evaluations.

## Evaluation

Run `mvn test` with GENIE_API_KEY unset. FlowTest runs the HTTP controllers in Spring MockMvc, uses an isolated H2 database and records each task in target/eval.json. It disables the artificial typing delay. The sample set repeats some phrasings across different profiles.

| Local measurement | Result |
| --- | ---: |
| Supplied intents completed | 35 of 40 (87.5%) |
| Tasks with measured constraint violations | 0 |
| Mean agent tool calls | 3.10 |
| Mean task duration | 33.45 ms |
| External inference cost | $0 |

The separate **15/15** local challenge results are in target/challenges.json. These are author-designed cases, independent of the organizer’s hidden tests. They cover request tampering, budget rollback, account isolation, forged and superseded confirmations, all seven allergen labels, restaurant closure, combined filters and all 120 menus. Additional dialogue checks exercise two simultaneous sessions, changing spice level and accepting alternatives safely.

The timer includes the first chat request, verification calls, and successful confirmation turns. It excludes registration, server startup, network and rendering. Tool counts exclude scorer probes. The scorer checks pre-consent order absence, diet, listed allergens and totals, plus task-specific outcomes. A match must preview, wait for yes and actually place the order. Clarifications, safe refusals and the unknown restaurant case have their own assertions. “Light” is not independently scored. No nutrition data is provided.

Five failures remain. Pune has no paneer biryani and intent 5 also gives a ₹400 budget for ten portions. Delhi and Pune lack an open biryani match for 15 and 29. Mumbai and Hyderabad lack eligible dessert matches for 20 and 34. Genie declines and offers options. These count as misses. Intent 6 names Spice House 7, while R007 is Dosa Junction 7. The scorer accepts a request to clarify. A separate regression test inspects the actual R007 menu for injected text.

An early run scored 24/40. Streaming replaced some Unicode characters with question marks, including punctuation used in refusal checks. Encoding each SSE JSON event with Unicode escapes fixed this. Regression tests check the exact rupee symbol, consent replay, concurrent placement, expired IDs, swaps, double confirmation, blocked diets and allergens, ownership, closed restaurants, cancellation and simulated lifecycle.

These figures cover the local deterministic mode. Live SDK interoperability, MySQL, deployment, browser speech and external inference require separate verification.

## Deployment

Build with `docker build -t twiggy-genie .` then run `docker run --rm -p 8080:8080 twiggy-genie`. For a hosted instance, use a persistent MySQL database, configure DB_URL, DB_USER and DB_PASSWORD as secrets, set APP_ORIGIN to the public HTTPS origin, and route PORT (default 8080) with streaming and buffering disabled at the proxy. Run one instance for in-memory chat state. The eval token route is intentionally open for grading. Rate limit it and login at the edge. Disable or isolate eval access outside the competition.

The private Windows bundle includes publish.cmd for GitHub CLI users. Review the staged source and commit history before publishing. The dataset, local database, generated frontend, packaged runtime and environment files are ignored. See [ARCHITECTURE.md](ARCHITECTURE.md) for design details.
