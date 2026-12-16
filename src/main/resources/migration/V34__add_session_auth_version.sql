-- Session revocation (password change / reset / deactivation ends every issued JWT).
--
-- NOT executed automatically: Flyway is not on the classpath (see application-staging.properties).
-- Hibernate ddl-auto=update adds the same columns at startup. Run this file by hand only to apply the
-- change ahead of the deployment (for example during the maintenance window); it is idempotent and
-- additive, keeps every existing row, and needs no backfill (existing users start at generation 0).
--
-- Rollback: the previous application version ignores both columns, so they can stay in place.
-- Dropping them is not required and would make the revocation of tokens issued meanwhile impossible.

ALTER TABLE users ADD COLUMN IF NOT EXISTS auth_version BIGINT NOT NULL DEFAULT 0;

-- Generation the password was checked against when an e-mail sign-in code was issued;
-- NULL for codes issued before this column existed (treated as generation 0, valid for 10 minutes).
ALTER TABLE login_challenges ADD COLUMN IF NOT EXISTS auth_version BIGINT;
