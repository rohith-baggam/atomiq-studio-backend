package com.database.services.connection;

import com.database.dto.request.connection.DatabaseSshConfig;
import com.database.model.DbUserEntity;
import com.shared.exceptions.ValidationException;

/** Copies SSH tunnel settings between API DTOs and the profile entity. */
public final class ProfileSshMapper {
  private ProfileSshMapper() {}

  /**
   * Apply {@code ssh} to the profile. On create every field is taken as given; on update secrets
   * follow PATCH rules: null = keep, "" = clear. Changing the SSH endpoint forgets the trusted host
   * key (a new server has a new key).
   */
  public static void apply(DbUserEntity u, DatabaseSshConfig ssh, boolean create) {
    if (ssh == null) return;
    if (!ssh.enabled) {
      u.sshEnabled = false;
      return;
    }
    String authType = "PASSWORD".equalsIgnoreCase(ssh.authType) ? "PASSWORD" : "KEY";
    boolean endpointChanged =
        !create
            && (!eq(u.sshHost, ssh.host)
                || !eq(u.sshPort, ssh.portOrDefault())
                || !eq(u.sshUser, ssh.user));
    u.sshEnabled = true;
    u.sshHost = trim(ssh.host);
    u.sshPort = ssh.portOrDefault();
    u.sshUser = trim(ssh.user);
    u.sshAuthType = authType;
    u.sshKeyPath = "KEY".equals(authType) ? trim(ssh.keyPath) : null;
    if (create || ssh.passphrase != null) u.sshKeyPassphrase = emptyToNull(ssh.passphrase);
    if (create || ssh.password != null) u.sshPassword = emptyToNull(ssh.password);
    if (create) u.sshHostKey = emptyToNull(ssh.hostKey);
    else if (endpointChanged) u.sshHostKey = null;

    if (u.sshHost == null || u.sshUser == null) {
      throw new ValidationException("SSH host and user are required");
    }
    if ("KEY".equals(authType) && u.sshKeyPath == null) {
      throw new ValidationException("Choose the SSH private key file (.pem)");
    }
  }

  /** Response view: everything except secrets. */
  public static DatabaseSshConfig summary(DbUserEntity u) {
    if (!Boolean.TRUE.equals(u.sshEnabled)) return null;
    DatabaseSshConfig s = new DatabaseSshConfig();
    s.enabled = true;
    s.host = u.sshHost;
    s.port = u.sshPort;
    s.user = u.sshUser;
    s.authType = u.sshAuthType;
    s.keyPath = u.sshKeyPath;
    s.hostKey = u.sshHostKey;
    s.hasPassphrase = u.sshKeyPassphrase != null;
    s.hasPassword = u.sshPassword != null;
    return s;
  }

  private static boolean eq(Object a, Object b) {
    return a == null ? b == null : a.equals(b);
  }

  private static String trim(String s) {
    return s == null || s.isBlank() ? null : s.trim();
  }

  private static String emptyToNull(String s) {
    return s == null || s.isEmpty() ? null : s;
  }
}
