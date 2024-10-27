# open-reconcile

Open source bank reconciliation: a Spring Boot REST API on PostgreSQL, with a React frontend to follow.

## Quick start

```
docker compose up --build
```

The API listens on http://localhost:8080. Check it with:

```
curl http://localhost:8080/api/health
```

Files are exchanged through three folders mounted into the backend container: `inbound/` (statements and ledger exports), `outbound/` (generated output) and `plugins/` (parser plugins).

Session cookie settings: set `SESSION_COOKIE_SECURE=true` when serving over HTTPS (default `false` for local use), and `FORWARD_HEADERS_STRATEGY` (default `native`) so the app honours `X-Forwarded-*` headers from a TLS-terminating proxy.

## Development

Requires JDK 21 or newer and Docker (the tests start PostgreSQL through Testcontainers).

```
mvn test
```
