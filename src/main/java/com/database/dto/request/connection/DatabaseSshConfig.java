package com.database.dto.request.connection;

/**
 * SSH tunnel settings of a connection. Sent with test / add / update requests; returned (without
 * secrets) inside profile responses.
 *
 * <p>Auth is either {@code KEY} — a private key file on this machine such as an AWS {@code .pem}
 * (OpenSSH, PEM/RSA, ed25519, ECDSA; optional passphrase) — or {@code PASSWORD}.
 */
public class DatabaseSshConfig {
  public boolean enabled;
  public String host;
  public Integer port;
  public String user;

  /** "KEY" or "PASSWORD". */
  public String authType;

  /** Absolute path of the private key file (read on connect, never copied). */
  public String keyPath;

  /** Write-only: key passphrase (null = unchanged on update, "" = clear). */
  public String passphrase;

  /** Write-only: SSH password for PASSWORD auth (null = unchanged on update). */
  public String password;

  /** Trusted host-key fingerprint ("SHA256:…"); returned by test-connection, stored on save. */
  public String hostKey;

  /** Response-only: whether a passphrase / password is stored (secrets are never returned). */
  public Boolean hasPassphrase;

  public Boolean hasPassword;

  public DatabaseSshConfig() {}

  public int portOrDefault() {
    return port == null || port <= 0 ? 22 : port;
  }

  public boolean usesKey() {
    return !"PASSWORD".equalsIgnoreCase(authType);
  }
}
