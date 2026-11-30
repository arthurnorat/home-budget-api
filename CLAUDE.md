# Home Budget API — Project Context

## Goal
REST API for a household expense tracker shared by two users. Clients: a web app (Angular), native apps for iPhone (Swift), Mac (Swift) and Android (Kotlin). The clients live in their own repositories.

## Stack
- **Java 21 + Spring Boot 3.5** — REST API (Spring Web, Bean Validation)
- **Firestore** (native mode) — database, accessed with the native `google-cloud-firestore` SDK
- **Google Cloud Run** — hosting, built from source by Google buildpacks (`project.toml` pins Java 21)
- **Firestore emulator** — local development

## Features
- Create, list (by month), update and delete expenses: description, amount, date and category
- Categories: `FIXED` or `VARIABLE` (more categories may be added later)
- Monthly income: one amount per month
- Data shared between the two users, with no authorship

## Authentication
None yet. The API is public (`--allow-unauthenticated` on Cloud Run) and meant for private use between two known users.
Planned (Phase 3): Firebase Auth in the clients sending a bearer token, and Spring Security in the API validating it and allowing only the two known user ids.

## Data model
See the "Data model" section of `README.md` (Firestore collections `expenses` and `monthly_income`). It is internal to the API: clients only see the contract below.

## Conventions
- Monetary values stored in cents (integer), displayed as R$ 0,00
- Dates in ISO 8601 (`YYYY-MM-DD`), displayed as DD/MM/YYYY
- All code in English: variables, class and method names, comments
- Commits in English

## Architecture
- Controllers (`ExpenseController`, `MonthlyIncomeController`) only handle HTTP: validate input, call the services and return DTOs. They never contain business logic.
- Business logic lives only in the services (`ExpenseService`, `MonthlyIncomeService`).
- Data access only through the repositories (`ExpenseRepository`, `MonthlyIncomeRepository`), built on the Firestore SDK. `FirestoreSupport.await` turns SDK failures into `PersistenceException`.
- Entities (`Expense`, `MonthlyIncome`) and DTOs (`expense/dto`, `income/dto`) are kept separate: controllers never expose entities in responses.
- Domain exceptions (e.g. `ExpenseNotFoundException`, `PersistenceException`) and Spring MVC errors are mapped to HTTP responses in a single `GlobalExceptionHandler` (`@RestControllerAdvice`), not handled in each controller. Errors raised before Spring MVC runs (CORS rejection, URLs Tomcat cannot parse) are written by `JsonCorsProcessor` and `JsonErrorReportValve`, registered in `ErrorResponseConfig`. Every error body is an `ApiError` (see "Error responses").
- Packages are organized by feature (`expense`, `income`), not by layer, with a shared `exception` package.

## Out of scope
Besides the defaults of the global CLAUDE.md, there is no extra project-specific restriction at the moment.

## Project-specific rules
These rules are specific to this repository and prevail over the global rules where they conflict.
- Claude compiles the project, starts the local API together with the Firestore emulator, runs every verification case itself and commits one verified step at a time straight to `main` (Conventional Commits, in English).
- Claude **never pushes and never deploys**: `git push`, `gcloud run deploy` and any action on Google Cloud, Render or Neon are done only by Arthur.
- Test writes (`POST`, `PUT`, `DELETE`) only go to the local API backed by the emulator. Production only ever receives `GET` requests.

## Infrastructure
- **Cloud Run** (backend) — `https://home-budget-api-689350097433.southamerica-east1.run.app`, region `southamerica-east1`; environment variables: `GOOGLE_CLOUD_PROJECT` (Firestore project) and `JAVA_TOOL_OPTIONS` (`-XX:MaxRAMPercentage=75`); built by buildpacks (`project.toml`), see [step-16](docs/steps/step-16-cloud-run-deploy.md)
- **Firestore** (database) — native mode, region `southamerica-east1`; collections `expenses` and `monthly_income`
- **Vercel** (web frontend) — `https://home-budget-web-ten.vercel.app`
- **Render and Neon** (old infrastructure) — still exist as a fallback but are out of use: Render's Auto-Deploy is off. To be deleted later; Neon variables: `PGHOST`, `PGPORT`, `PGDATABASE`, `PGUSER`, `PGPASSWORD`
- **cron-job.org** — the keep-warm job was **disabled** (not deleted), see [step-17](docs/steps/step-17-cutover.md)

## Status
Current: step-18 done (standardized error responses): every error answers with the same JSON body, described in "Error responses" below. The four clients (web, Android, iOS, macOS) call Cloud Run; Firestore started empty, so the Neon data was not migrated. Step-18 is deployed (Cloud Run revision `home-budget-api-00002-7lg`).
Next: Phase 3, authentication (step-19 onwards). Pending after the rollback window: delete Render and Neon (only after the decision on the end of the Google Cloud free trial), turn on Firestore's delete protection and schedule Firestore backups.
Cancelled: Actuator liveness probe, Postgres on a home server, Neon quota monitoring and time-based ping (reasons in [step-12](docs/steps/step-12-keep-warm-workflow.md)).

## API Contract

This file is the source of truth for the API. The web frontend and the native clients import this CLAUDE.md with `@import` to get this contract without duplication.

### URLs
- **Development:** `http://localhost:8080`
- **Production:** `https://home-budget-api-689350097433.southamerica-east1.run.app`

### Endpoints

**POST /expenses** — Create an expense (201)
```json
// Request
{ "description": "Supermercado", "amount": 15000, "date": "2026-04-25", "category": "VARIABLE" }

// Response
{ "expenseId": "uuid", "description": "Supermercado", "amount": 15000, "date": "2026-04-25", "category": "VARIABLE", "createdAt": "2026-04-25T10:30:00Z" }
```

**GET /expenses?month=yyyy-MM** — List the month's expenses (200)
```json
// Response — array of expenses in the same format as above
```

**PUT /expenses/{id}** — Update an expense (200)
```json
// Request — same format as POST
// Response — the updated expense in the same format as above
```

**DELETE /expenses/{id}** — Delete an expense (204, no body)

**GET /income?month=yyyy-MM** — Get the month's income (200)
```json
// Response
{ "month": "2026-06", "amount": 500000 }
// Returns amount=0 if no income was registered for the month
```

**PUT /income?month=yyyy-MM** — Save or update the month's income (200)
```json
// Request
{ "amount": 500000 }
// Response
{ "month": "2026-06", "amount": 500000 }
```

### Fields and types
| Field | Type | Note |
|-------|------|------|
| `expenseId` | UUID (string) | Generated automatically |
| `description` | string | Required, at least 1 character |
| `amount` | integer | In **cents** (R$ 1,00 = 100) |
| `date` | ISO 8601 string | Format `YYYY-MM-DD` |
| `category` | string enum | `"FIXED"` or `"VARIABLE"` |
| `createdAt` | ISO 8601 string | UTC timestamp, generated automatically |

### Error responses
Every error answers with `Content-Type: application/json` and the same body:

```json
{
  "status": 422,
  "code": "VALIDATION_FAILED",
  "message": "One or more fields are invalid",
  "errors": { "amount": "must be greater than 0", "description": "must not be blank" }
}
```

| Field | Type | Note |
|-------|------|------|
| `status` | integer | The HTTP status code, repeated in the body |
| `code` | string | Stable identifier of the error. **Clients branch on this** (and on the HTTP status) |
| `message` | string | Human-readable summary in English, for developers. May change; do not parse or show it to users |
| `errors` | object (string → string) | Always present. Maps a body field or a parameter name (`id`, `month`) to its problem, in English. Empty (`{}`) when the error is not about a specific field |

| Situation | Status | `code` | `errors` |
|-----------|--------|--------|----------|
| A body field breaks a rule: `description` blank, `amount` missing or not positive (negative for income), `date` or `category` missing | 422 | `VALIDATION_FAILED` | one entry per invalid field |
| Body missing, malformed JSON or not a JSON object | 400 | `INVALID_REQUEST_BODY` | empty |
| A body field has the wrong type: unknown `category` or a number instead of its name (`0`), `date` not a real `YYYY-MM-DD` date, `amount` not a JSON integer (`10.5`, `"100"` and `"abc"` are rejected) | 400 | `INVALID_REQUEST_BODY` | the offending field |
| `{id}` is not a UUID in `PUT`/`DELETE /expenses/{id}` | 400 | `INVALID_PARAMETER` | `id` |
| `month` is missing, empty or not a valid `yyyy-MM` month in `/expenses` or `/income` | 400 | `INVALID_PARAMETER` | `month` |
| Expense id does not exist (`PUT`/`DELETE /expenses/{id}`) | 404 | `EXPENSE_NOT_FOUND` | empty |
| No endpoint at the path | 404 | `ROUTE_NOT_FOUND` | empty |
| HTTP method not supported by the path (the `Allow` header lists the supported ones) | 405 | `METHOD_NOT_ALLOWED` | empty |
| `Accept` header excludes JSON | 406 | `NOT_ACCEPTABLE` | empty |
| Request `Content-Type` is not `application/json` | 415 | `UNSUPPORTED_MEDIA_TYPE` | empty |
| Browser request from an origin that is not allowed, or a preflight asking for a method or header that is not allowed (see "CORS") | 403 | `CORS_REQUEST_REJECTED` | empty |
| URL the server cannot parse (for example an unencoded `[` or an invalid `%` escape) | 400 | `BAD_REQUEST` | empty |
| Unexpected failure in the API (a bug) | 500 | `INTERNAL_ERROR` | empty |
| Firestore unavailable or failing | 503 | `DATA_STORE_UNAVAILABLE` | empty |

Notes:
- Any other error raised by the framework uses the name of its HTTP status as `code` (for example `BAD_REQUEST`), with the same body.
- `month` is required in every `/expenses` listing and every `/income` call: the API never guesses the month from the server clock.
- Browsers hide the body of a CORS rejection from JavaScript, so the web client only sees a network error; the body helps when calling the API with other tools.

### CORS
Currently allowed origins: `http://localhost:4200`, `https://home-budget-web-ten.vercel.app`

Only browser clients need an allowed origin (add it in `WebConfig.java`). Native apps (iOS, macOS, Android) are not subject to CORS.

### Authentication
None yet. The API is public and meant for private use (see "Authentication" above).
