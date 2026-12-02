package com.database.utils.database;

import com.database.dto.request.connection.DatabaseSshConfig;
import com.jcraft.jsch.HostKey;
import com.jcraft.jsch.HostKeyRepository;
import com.jcraft.jsch.JSch;
import com.jcraft.jsch.JSchException;
import com.jcraft.jsch.KeyPair;
import com.jcraft.jsch.Session;
import com.jcraft.jsch.UserInfo;
import com.shared.exceptions.ValidationException;
import jakarta.annotation.PreDestroy;
import jakarta.enterprise.context.ApplicationScoped;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Base64;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import org.jboss.logging.Logger;

/**
 * Opens and caches SSH tunnels (local port forwards) so the JDBC driver can reach a database that
 * is only reachable through a bastion / jump host.
 *
 * <p>One tunnel per (SSH endpoint, credentials, target) — reused across requests, kept alive with
 * server-alive pings, rebuilt automatically if it dropped. Host keys are trust-on-first-use: the
 * first fingerprint is returned for the caller to store; afterwards a different key is refused
 * during key exchange, before any credentials are sent.
 */
@ApplicationScoped
public class SshTunnelManager {

  private static final Logger LOG = Logger.getLogger(SshTunnelManager.class);
  private static final int ALIVE_INTERVAL_MS = 30_000;

  /** Where the JDBC driver should connect, plus the SSH server's fingerprint. */
  public record Route(String host, int port, String hostKey) {}

  private record Tunnel(Session session, int localPort, String hostKey) {}

  private final Map<String, Tunnel> tunnels = new ConcurrentHashMap<>();

  /**
   * Ensure a tunnel to {@code targetHost:targetPort} through {@code ssh} and return the local
   * endpoint. {@code ssh.hostKey} is the trusted fingerprint (null = first use: accept & report).
   */
  public Route route(DatabaseSshConfig ssh, String targetHost, int targetPort, int timeoutSeconds) {
    validate(ssh);
    String key = cacheKey(ssh, targetHost, targetPort);
    synchronized (key.intern()) {
      Tunnel t = tunnels.get(key);
      if (t != null && t.session().isConnected()) {
        if (ssh.hostKey != null && !ssh.hostKey.equals(t.hostKey())) {
          close(key); // trusted key changed since this tunnel was opened → re-verify
        } else {
          return new Route("127.0.0.1", t.localPort(), t.hostKey());
        }
      } else if (t != null) {
        close(key); // dropped — rebuild
      }
      Tunnel fresh = open(ssh, targetHost, targetPort, timeoutSeconds);
      tunnels.put(key, fresh);
      return new Route("127.0.0.1", fresh.localPort(), fresh.hostKey());
    }
  }

  /** Drop every tunnel through this SSH endpoint (profile edited / deleted). */
  public void closeFor(DatabaseSshConfig ssh) {
    if (ssh == null) return;
    String prefix = endpoint(ssh) + "|";
    tunnels.keySet().stream().filter(k -> k.startsWith(prefix)).toList().forEach(this::close);
  }

  @PreDestroy
  void closeAll() {
    tunnels.keySet().stream().toList().forEach(this::close);
  }

  // --- internals -----------------------------------------------------------------

  private Tunnel open(
      DatabaseSshConfig ssh, String targetHost, int targetPort, int timeoutSeconds) {
    JSch jsch = new JSch();
    TofuHostKeys hostKeys = new TofuHostKeys(ssh.hostKey);
    jsch.setHostKeyRepository(hostKeys);
    Session session = null;
    try {
      if (ssh.usesKey()) {
        byte[] passphrase =
            ssh.passphrase == null || ssh.passphrase.isEmpty()
                ? null
                : ssh.passphrase.getBytes(StandardCharsets.UTF_8);
        // Load the key ourselves first: JSch accepts an encrypted key without (or with a wrong)
        // passphrase and only fails later with a generic auth error.
        KeyPair kp;
        try {
          kp = KeyPair.load(jsch, ssh.keyPath);
        } catch (JSchException e) {
          throw new ValidationException("Could not read the SSH key file: " + e.getMessage());
        }
        try {
          if (kp.isEncrypted()) {
            if (passphrase == null) {
              throw new ValidationException("The SSH key is encrypted — enter its passphrase");
            }
            if (!kp.decrypt(passphrase)) {
              throw new ValidationException("Could not decrypt the SSH key — wrong passphrase?");
            }
          }
        } finally {
          kp.dispose();
        }
        try {
          jsch.addIdentity(ssh.keyPath, passphrase);
        } catch (JSchException e) {
          throw new ValidationException(keyError(ssh, e));
        }
      }
      session = jsch.getSession(ssh.user, ssh.host, ssh.portOrDefault());
      if (!ssh.usesKey()) {
        session.setPassword(ssh.password == null ? "" : ssh.password);
        session.setUserInfo(new PasswordInfo(ssh.password));
      }
      session.setConfig("StrictHostKeyChecking", "yes");
      session.setConfig(
          "PreferredAuthentications",
          ssh.usesKey() ? "publickey" : "password,keyboard-interactive");
      session.setServerAliveInterval(ALIVE_INTERVAL_MS);
      session.setServerAliveCountMax(3);
      session.connect(Math.max(1, timeoutSeconds) * 1000);
      int localPort = session.setPortForwardingL("127.0.0.1", 0, targetHost, targetPort);
      LOG.infof(
          "SSH tunnel %s@%s:%d → %s:%d on 127.0.0.1:%d",
          ssh.user, ssh.host, ssh.portOrDefault(), targetHost, targetPort, localPort);
      return new Tunnel(session, localPort, hostKeys.observed);
    } catch (JSchException e) {
      if (session != null) session.disconnect();
      throw new ValidationException(friendly(ssh, e, hostKeys));
    }
  }

  private void close(String key) {
    Tunnel t = tunnels.remove(key);
    if (t != null) t.session().disconnect();
  }

  private static void validate(DatabaseSshConfig ssh) {
    if (ssh.host == null || ssh.host.isBlank())
      throw new ValidationException("SSH host is required");
    if (ssh.user == null || ssh.user.isBlank())
      throw new ValidationException("SSH user is required");
    if (ssh.usesKey()) {
      if (ssh.keyPath == null || ssh.keyPath.isBlank()) {
        throw new ValidationException("Choose the SSH private key file (.pem)");
      }
      Path p = Path.of(ssh.keyPath);
      if (!Files.isRegularFile(p) || !Files.isReadable(p)) {
        throw new ValidationException("SSH key file not found or not readable: " + ssh.keyPath);
      }
    }
  }

  private static String endpoint(DatabaseSshConfig ssh) {
    return ssh.user + "@" + ssh.host + ":" + ssh.portOrDefault();
  }

  private static String cacheKey(DatabaseSshConfig ssh, String targetHost, int targetPort) {
    int secret = Objects.hash(ssh.authType, ssh.keyPath, ssh.passphrase, ssh.password);
    return endpoint(ssh) + "|" + secret + "|" + targetHost + ":" + targetPort;
  }

  private static String keyError(DatabaseSshConfig ssh, JSchException e) {
    String m = String.valueOf(e.getMessage()).toLowerCase();
    if (m.contains("passphrase") || m.contains("decrypt") || m.contains("invalid privatekey")) {
      return ssh.passphrase == null || ssh.passphrase.isEmpty()
          ? "The SSH key is encrypted — enter its passphrase"
          : "Could not decrypt the SSH key — wrong passphrase?";
    }
    return "Could not read the SSH key file: " + e.getMessage();
  }

  private static String friendly(DatabaseSshConfig ssh, JSchException e, TofuHostKeys hostKeys) {
    String m = String.valueOf(e.getMessage());
    String lower = m.toLowerCase();
    if (hostKeys.mismatch) {
      return "SSH host key for "
          + ssh.host
          + " has CHANGED (expected "
          + hostKeys.expected
          + ", got "
          + hostKeys.observed
          + "). Refusing to connect — if the server was legitimately re-keyed, reset the trusted"
          + " host key in the profile.";
    }
    if (lower.contains("auth fail")
        || lower.contains("auth cancel")
        || lower.contains("too many authentication failures")) {
      return ssh.usesKey()
          ? "SSH authentication failed for " + ssh.user + "@" + ssh.host + " — key not accepted"
          : "SSH authentication failed for " + ssh.user + "@" + ssh.host + " — wrong password";
    }
    if (lower.contains("timeout") || lower.contains("timed out")) {
      return "SSH connection to " + ssh.host + ":" + ssh.portOrDefault() + " timed out";
    }
    if (lower.contains("unknownhost") || lower.contains("unknown host")) {
      return "SSH host not found: " + ssh.host;
    }
    if (lower.contains("connection refused")) {
      return "SSH connection refused by " + ssh.host + ":" + ssh.portOrDefault();
    }
    return "SSH error: " + m;
  }

  /** SHA-256 fingerprint in OpenSSH's format ("SHA256:<base64, no padding>"). */
  static String fingerprint(byte[] key) {
    try {
      byte[] d = MessageDigest.getInstance("SHA-256").digest(key);
      return "SHA256:" + Base64.getEncoder().withoutPadding().encodeToString(d);
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException(e);
    }
  }

  /** Trust-on-first-use host-key repository for one connection attempt. */
  static final class TofuHostKeys implements HostKeyRepository {
    final String expected;
    String observed;
    boolean mismatch;

    TofuHostKeys(String expected) {
      this.expected = expected == null || expected.isBlank() ? null : expected;
    }

    @Override
    public int check(String host, byte[] key) {
      observed = fingerprint(key);
      if (expected == null || expected.equals(observed)) return OK;
      mismatch = true;
      return CHANGED;
    }

    @Override
    public void add(HostKey hostkey, UserInfo ui) {}

    @Override
    public void remove(String host, String type) {}

    @Override
    public void remove(String host, String type, byte[] key) {}

    @Override
    public String getKnownHostsRepositoryID() {
      return "atomiq-tofu";
    }

    @Override
    public HostKey[] getHostKey() {
      return new HostKey[0];
    }

    @Override
    public HostKey[] getHostKey(String host, String type) {
      return new HostKey[0];
    }
  }

  /** Answers keyboard-interactive password prompts with the configured password. */
  private record PasswordInfo(String password) implements UserInfo {
    @Override
    public String getPassphrase() {
      return null;
    }

    @Override
    public String getPassword() {
      return password;
    }

    @Override
    public boolean promptPassword(String message) {
      return password != null;
    }

    @Override
    public boolean promptPassphrase(String message) {
      return false;
    }

    @Override
    public boolean promptYesNo(String message) {
      return false;
    }

    @Override
    public void showMessage(String message) {}
  }
}
