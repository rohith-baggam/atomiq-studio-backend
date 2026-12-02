-- SSH tunnel per saved profile. The backend opens the tunnel itself (JSch) and
-- connects the JDBC driver through a local forwarded port.
ALTER TABLE users ADD COLUMN "sshEnabled" BOOLEAN NOT NULL DEFAULT 0;
ALTER TABLE users ADD COLUMN "sshHost" VARCHAR(255);
ALTER TABLE users ADD COLUMN "sshPort" INTEGER;
ALTER TABLE users ADD COLUMN "sshUser" VARCHAR(128);
-- KEY (private key file, e.g. an AWS .pem) or PASSWORD
ALTER TABLE users ADD COLUMN "sshAuthType" VARCHAR(16) CHECK ("sshAuthType" IN ('KEY','PASSWORD'));
-- Absolute path of the private key file on this machine (never copied).
ALTER TABLE users ADD COLUMN "sshKeyPath" VARCHAR(1024);
ALTER TABLE users ADD COLUMN "sshKeyPassphrase" VARCHAR(1024);
ALTER TABLE users ADD COLUMN "sshPassword" VARCHAR(1024);
-- Trust-on-first-use: SHA-256 fingerprint of the SSH server's host key, recorded
-- on the first successful connect; a different key later is refused.
ALTER TABLE users ADD COLUMN "sshHostKey" VARCHAR(255);
