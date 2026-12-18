# Phase 2: account identity and metadata

Status: implemented on 2026-12-18. The user authorized continued development
and incremental commits. The broader application remains in progress.

## Objective and approach

Create authenticated principals and owner-scoped account metadata before any
financial operation exists. Account creation remains `PENDING_LEDGER` until the
Ledger provisioning workflow is built; it cannot yet receive or send simulated
funds.

Account V2 adds users, a role table, account metadata, and refresh sessions.
Credentials use BCrypt with a cost of 12. Email is normalized with Unicode strip
and locale-independent lowercase, enforced unique in PostgreSQL. A duplicate
registration returns 409. Passwords are never returned or logged.

Access tokens use RSA signatures, a 15-minute lifetime, issuer and audience
validation, and a CUSTOMER role. Local keys are generated into the ignored `.env`
file; the setup script preserves existing database passwords. Refresh tokens are
256-bit random opaque strings. Only SHA-256 hashes are stored. They expire after
seven days and rotate under a PostgreSQL row lock. A second concurrent use of the
same token is rejected. Logout revokes the presented refresh session.

`POST /api/v1/auth/register`, `/login`, `/refresh`, `/logout` and account creation
and reads are available. Authenticated account queries include the owner ID in
their SQL predicate, so another user's account returns 404. `GET /accounts` has a
bounded limit of 1–100; cursor pagination is still future work. Invalid DTOs
return Problem Details. Public health routes remain available.

Main files: `services/account-service/src/main/resources/db/migration/V2__identity_and_account_metadata.sql`,
`services/account-service/src/main/java/com/payflow/account/auth/`,
`services/account-service/src/main/java/com/payflow/account/accounts/`,
`services/account-service/src/main/java/com/payflow/account/configuration/`,
`scripts/setup-local-env.sh`, and the account integration tests.

## Validation

`./mvnw verify` runs security slice tests plus real PostgreSQL integration tests
for both services. Account integration coverage includes migration V2, restricted
runtime database roles, password hashing, normalized duplicate email handling,
invalid input, login failure, signed token acceptance and rejection, account
ownership, refresh rotation, concurrent refresh attempts, and logout revocation.

The concurrent refresh test makes two requests start together and asserts that
exactly one succeeds and one receives 401. It also checks that one unrevoked
session remains. This tests the database lock and token lifecycle together.

## Failure modes and trade-offs

A stolen access token remains usable until its short expiration; logout revokes
refresh, not already issued access tokens. JWT key rotation, external key
distribution, brute-force rate limiting, and cross-service token validation are
still to be implemented. Refresh reuse is rejected but does not yet revoke every
session in a token family. Production deployments need managed signing keys and
TLS. Account registration currently does not verify email ownership.

Spring Data JPA remains available, but this slice uses JDBC for small, explicit
SQL operations and row-locked refresh rotation. This avoids hiding the lock and
ownership predicates behind an entity graph. The trade-off is more SQL in the
application and a need to maintain DTO mapping manually. SQL remains local to
the Account Service; no service reads another service's database.

Returning 404 for an account owned by another user reduces existence disclosure.
There is no admin account management API yet, so no bootstrap administrator is
created. No financial balance or availability claim is made from account metadata.

Interview prompts:

1. Why is the refresh token opaque and hashed while the access token is a JWT?
2. What prevents two concurrent refresh requests from creating two valid successors?
3. Why must account ownership be checked in the data query even with a valid JWT?
4. What remains possible after logout until an access token expires?
5. What can go wrong if Account marks an account active before Ledger provisions it?
