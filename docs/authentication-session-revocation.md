# Session revocation after a password change

Branch `fix/auth-browser-reliability`. Browser-side validation and the staging checklist live in the
frontend repository: `docs/authentication-browser-validation.md`.

## Problem

A password reset revoked trusted devices, but a JWT already issued to another browser stayed valid
until it expired (1 to 12 hours, per organisation). Pending e-mail sign-in codes and the user's other
reset links also stayed usable. There is no refresh token in Projectum, so the JWT is the only session.

## Design

Each user has a session generation, `users.auth_version` (`bigint not null default 0`).

- **Issue.** `AuthService` puts the generation in every JWT as the `authVersion` claim. It is the
  generation the password was checked against: `login` reads the user, checks the password, then
  compares the generation read before the check with the committed value
  (`UserRepository.findAuthVersionById`). If a password change committed in between, the login answers
  401 and issues neither a token nor a code. E-mail code challenges store the same value
  (`login_challenges.auth_version`); `verifyTwoFactor` refuses a code whose generation is no longer
  current.
- **Check.** `JwtAuthFilter` already loads the user on every authenticated request (one query, with
  the organisation fetched). `AccountSessionRules` now also requires `authVersion == users.auth_version`.
  No cache, so a revocation applies on the very next request. The ticket WebSocket applies the same
  rules at the handshake and again before each message, and the handler closes the user's open sockets
  (close code 4401) after the revoking transaction commits.
- **Revoke.** `AccountCredentialService` is the only code that changes a password or ends sessions.
  In the caller's transaction (`Propagation.MANDATORY`) it stores the new BCrypt hash exactly as typed,
  increments the generation with one atomic SQL update (`auth_version = auth_version + 1`, which takes
  the row lock, so concurrent revocations are never lost), revokes trusted devices, consumes open
  e-mail code challenges, and expires the user's other PENDING/APPROVED reset requests. Callers:
  - `PasswordResetService.resetPassword` (reset link)
  - `OrganisationAdminService.updateUser` / `updateCustomerUser` with a new password
  - deactivation: `updateUserStatus`, `updateUser`, `updateCustomerUser`, `deleteUser`,
    `ResourceService.updateResource` / `updateResourceStatus`

  Projectum has no self-service "change my password" endpoint and the platform-owner screens only
  create organisation admins (new users start at generation 0), so these are all the password-change
  paths.
- The JPA field is `insertable = false, updatable = false`: saving a stale `AppUser` can never move the
  generation back. Only `UserRepository.incrementAuthVersion` writes it.
- Other users are untouched: every statement is keyed by the user id. Tenant isolation, RBAC, rate
  limits, account locking and the JWT signature check are unchanged; the filter still also compares
  user id, roles and organisation with the database.

## Legacy JWTs (rollout and retirement)

Tokens issued before this deployment have no `authVersion` claim. They are accepted only while
`auth.jwt.accept-legacy-tokens` is true (default) **and** the user's generation is still 0. The first
revocation of a user (reset, admin password change, deactivation) therefore also ends that user's legacy
tokens.

Retirement: every legacy token has expired 12 hours after the deployment (longest organisation session
timeout). After that, set `AUTH_JWT_ACCEPT_LEGACY_TOKENS=false` in the environment (staging `.env`,
production compose) and restart; then remove the setting and the null branch of
`JwtService.authVersionMatches` in a later release. Users holding a legacy token only see the normal
"session expired" sign-in.

How to disable, per environment:

1. Note the deployment time T of this release.
2. After T + 12 h, set `AUTH_JWT_ACCEPT_LEGACY_TOKENS=false` in that environment's `.env` (staging) or
   compose environment (production) and recreate only the backend container
   (`docker compose ... up -d --no-deps backend`).
3. Check the startup property: signing in and using the app works; a token issued before T (if you kept
   one for testing) now gets 401.
4. Set it back to `true` only if you roll back and redeploy this release within 12 h of a rollback.

**Rolling back to the previous backend disables revocation.** The old backend does not read
`auth_version` or the claim: tokens revoked by a password reset or deactivation become valid again on
the old version until they expire (at most 12 h), and the old version does not revoke anything itself.
After an emergency rollback, ask users who reset their password because of a suspected compromise to
reset again once the fix is redeployed, or shorten the session timeout meanwhile.

## Database change

Hibernate `ddl-auto=update` applies it at startup (Flyway is not on the classpath). Generated DDL,
checked on H2: `auth_version bigint default 0 not null` on `users` and a nullable `auth_version bigint`
on `login_challenges`. On PostgreSQL, adding a column with a constant default fills existing rows
without rewriting the table. User ids, organisations, roles and permissions are not touched.
`src/main/resources/migration/V34__add_session_auth_version.sql` holds the same statements
(idempotent, `IF NOT EXISTS`) for applying them by hand before a deployment.

Safe staging procedure:

1. Back up first: `docker compose ... exec -T db pg_dump -U "$STAGING_DB_USER" -Fc "$STAGING_DB_NAME" > pre-v34-$(date +%F).dump`
   and confirm the file is non-empty (`pg_restore -l pre-v34-*.dump | head`).
2. Record counts to compare afterwards:
   `select count(*) from users; select count(*) from user_roles; select role, count(*) from user_roles group by role;`
   and `select conname from pg_constraint where conrelid in ('users'::regclass, 'user_roles'::regclass);`
3. Apply V34 by hand (`psql -v ON_ERROR_STOP=1 -f V34__add_session_auth_version.sql`), or let Hibernate add
   the columns at startup. Both are idempotent; doing it by hand first takes the brief `ACCESS EXCLUSIVE`
   lock outside the application start.
4. Deploy the backend, then repeat step 2 and check: same counts, same constraints,
   `select count(*) from users where auth_version <> 0` is 0, and `\d users` shows
   `auth_version bigint not null default 0`.
5. Sign in with a test account: the new JWT carries `authVersion: 0`.

PostgreSQL 16 validation status: not yet run against a real PostgreSQL database (see the final report);
the statements were checked on H2 only.

Rollback: redeploy the previous image. The previous version ignores both columns and the extra claim,
so leave the columns in place (do not drop them). Tokens issued by the new version keep working on the
old version until they expire. Revocations made while the new version ran are not enforced by the old
version (it never was), which is the accepted limit of a rollback.

## H2 test failure involving PMO (fixed)

`./mvnw clean verify` failed on the staging baseline with 26 errors (ErcopacTrackerApplicationTests,
FinanceForecastWorkflowTest, TicketCustomerProjectFlowIntegrationTest,
TicketListProjectNumberIntegrationTest): `Value not permitted for column ... "PMO"`.

Cause: `RoleDatabaseCompatibilityMigration` (commit `b02e864`) compares `user_roles.role` with a list
that includes the database-only role `PMO`, which is not in the Java `Role` enum. Hibernate 6 maps
`@Enumerated(STRING)` columns to a native `ENUM` type on H2 (PostgreSQL gets `varchar` plus a CHECK
constraint), and H2 rejects comparing its ENUM column with a value outside the enum. PostgreSQL was
never affected. The comparisons and CHECK constraints now use `cast(role as varchar)` (and
`cast(licence_type as varchar)`): on PostgreSQL the cast changes nothing and the CHECK constraints allow
exactly the same values, PMO included. The full build now passes.

## Staging 2FA bypass (now version-controlled)

`StagingTwoFactorBypass` replaces the server-local edit of `AuthService.java` on the staging VPS.

- Off by default. It is on only with `PROJECTUM_SKIP_EMAIL_2FA=true` **and**
  `PROJECTUM_DEPLOYMENT_ENV=staging` **and** the Spring `staging` profile active **and** no `prod` /
  `production` profile. Any other combination with `PROJECTUM_SKIP_EMAIL_2FA=true` stops the
  application at startup (fail closed), so a copied staging `.env` cannot disable 2FA in production.
- It skips only the e-mail code. The password check, failed-attempt locking, account and organisation
  state, RBAC and tenancy all run first. The token is issued by `tokenResponse(user, authVersion)`, so a
  password reset revokes bypassed sessions like any other. A warning is logged at startup and an info
  line (user id only) per bypassed sign-in.
- `deploy/staging/compose.staging.yml` now passes `PROJECTUM_DEPLOYMENT_ENV=staging` and
  `PROJECTUM_SKIP_EMAIL_2FA` (default `false`) to the backend; set `PROJECTUM_SKIP_EMAIL_2FA=true` in
  the staging `.env` to keep today's behaviour.
- Tests: `StagingTwoFactorBypassTest` (production, missing or wrong environment and mixed profiles
  refuse to start; off by default), `AuthServiceTest` (bypass keeps the password check, locking and
  account state; issues the authVersion token) and `StagingBypassSessionRevocationIntegrationTest`
  (real backend on the `staging` profile: bypassed token works, is revoked by a reset, other users are
  unaffected, legacy tokens are refused with `AUTH_JWT_ACCEPT_LEGACY_TOKENS=false`).

**On the VPS:** discard the local `AuthService.java` edit (`git diff` it first and keep a copy) before
pulling this branch; otherwise the pull conflicts.
