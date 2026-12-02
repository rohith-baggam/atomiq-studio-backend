package com.database.utils.database;

import com.database.dto.request.connection.DatabaseTestConnectionRequest;
import com.database.model.DbUserEntity;
import com.database.repository.DbUserEntityRepository;
import com.database.services.connection.DatabaseTestConnectionService;
import com.database.utils.base.DatabaseProfileLoginBase;
import com.shared.exceptions.ValidationException;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.UUID;
import org.eclipse.microprofile.config.inject.ConfigProperty;

@ApplicationScoped
public class DatabaseConnectionUtility extends DatabaseProfileLoginBaseUtility {

  @Inject DbUserEntityRepository databaseUserEntityRepository;

  @Inject DatabaseTestConnectionService databaseTestConnectionService;

  // Bounds only the login handshake, so a dead/unreachable host fails fast
  // instead of blocking a worker thread. Query duration is unaffected — that's
  // governed by the per-statement query timeout, not this.
  @ConfigProperty(name = "atomiq.db.connect-timeout-seconds", defaultValue = "15")
  int connectTimeoutSeconds;

  public DbUserEntity getDbUserEntity(UUID dbUserEntityId) {
    DbUserEntity dbUserEntity =
        databaseUserEntityRepository
            .findByDbUserId(dbUserEntityId)
            .orElseThrow(() -> new ValidationException("Invalid Profile"));
    return dbUserEntity;
  }

  public String getJwtToken(UUID dbUserEntityId) {

    DbUserEntity dbUserEntity = this.getDbUserEntity(dbUserEntityId);

    return this.login(dbUserEntity).jwtToken;
  }

  // get database connection health with dbUserEntity id
  public boolean isConnected(UUID dbUserEntityId) {

    DbUserEntity dbUserEntity = this.getDbUserEntity(dbUserEntityId);
    DatabaseTestConnectionRequest request = this.getDatabaseTestConnectionRequest(dbUserEntity);
    boolean ok = this.isDatabaseRequestConnected(request);
    rememberHostKey(dbUserEntity, request);
    return ok;
  }

  public String getDatabaseConnectionString(DbUserEntity dbUserEntity) {

    DatabaseProfileLoginBase databaseTestConnectionBase = this.getDatabaseUtility(dbUserEntity);
    return databaseTestConnectionBase.buildJdbcUrl();
  }

  public String getDatabaseConnectionStringWithRequest(DatabaseTestConnectionRequest request) {

    String jdbcUrl = this.getDatabaseUtilityWithRequest(request).buildJdbcUrl();
    return jdbcUrl;
  }

  public Connection getDatabaseConnectionWithTestConnectionRequest(
      DatabaseTestConnectionRequest databaseTestConnectionRequest) throws SQLException {

    DatabaseTestConnectionRequest effective = routeThroughSsh(databaseTestConnectionRequest);
    String jdbcUrl = this.getDatabaseConnectionStringWithRequest(effective);
    // Global login timeout applied to every JDBC driver (covers Oracle/MSSQL,
    // whose URL param names differ). Only the handshake is bounded.
    DriverManager.setLoginTimeout(connectTimeoutSeconds);
    Connection connection =
        DriverManager.getConnection(
            jdbcUrl,
            databaseTestConnectionRequest.username,
            databaseTestConnectionRequest.password);
    return connection;
  }

  /**
   * Open a NEW connection for a saved profile (caller closes it). Used for run-query / import,
   * which execute arbitrary user SQL. Read-only profiles get {@code setReadOnly(true)} so engines
   * that honour it (Postgres, MySQL) reject writes server-side too.
   */
  public Connection getDatabaseConnection(DbUserEntity dbUserEntity) throws SQLException {
    DatabaseTestConnectionRequest request = this.getDatabaseTestConnectionRequest(dbUserEntity);
    Connection connection = this.getDatabaseConnectionWithTestConnectionRequest(request);
    rememberHostKey(dbUserEntity, request);
    if (Boolean.TRUE.equals(dbUserEntity.readOnly)) {
      try {
        connection.setReadOnly(true);
      } catch (SQLException e) {
        // Only a hint on some drivers (MSSQL); SqlWriteDetector is the hard gate.
      }
    }
    return connection;
  }

  @Inject SshTunnelManager sshTunnelManager;

  /**
   * When the request has an enabled SSH tunnel, open/reuse it and return a copy pointing the JDBC
   * driver at the local forwarded port. The SSH server's fingerprint is written back into {@code
   * request.ssh.hostKey} so callers can show / store it (trust on first use).
   */
  DatabaseTestConnectionRequest routeThroughSsh(DatabaseTestConnectionRequest request) {
    if (request.ssh == null || !request.ssh.enabled) return request;
    SshTunnelManager.Route route =
        sshTunnelManager.route(request.ssh, request.host, request.port, connectTimeoutSeconds);
    request.ssh.hostKey = route.hostKey();
    DatabaseTestConnectionRequest via =
        new DatabaseTestConnectionRequest(
            request.dbName,
            request.dbType,
            request.username,
            route.host(),
            route.port(),
            request.password);
    via.ssh = null;
    return via;
  }

  /** First successful tunnelled connect of a saved profile → store the host key (TOFU). */
  void rememberHostKey(DbUserEntity entity, DatabaseTestConnectionRequest request) {
    if (request.ssh == null || request.ssh.hostKey == null) return;
    if (request.ssh.hostKey.equals(entity.sshHostKey)) return;
    if (entity.sshHostKey != null) return; // mismatches are refused before this point
    entity.sshHostKey = request.ssh.hostKey;
    UUID id = entity.id;
    String fp = request.ssh.hostKey;
    // The profile DB is SQLite with a single pooled connection: inside an active transaction
    // (login) write in it — a separate transaction would wait on that same connection.
    Runnable write =
        () -> DbUserEntity.update("sshHostKey = ?1 where id = ?2 and sshHostKey is null", fp, id);
    if (io.quarkus.narayana.jta.QuarkusTransaction.isActive()) write.run();
    else io.quarkus.narayana.jta.QuarkusTransaction.requiringNew().run(write);
  }

  /** Close tunnels of a profile (edited / deleted). */
  public void closeTunnels(DbUserEntity entity) {
    sshTunnelManager.closeFor(sshConfigOf(entity));
  }

  /** Work that needs a target-DB connection and may throw SQLException. */
  @FunctionalInterface
  public interface ConnectionWork<T> {
    T apply(Connection connection) throws SQLException;
  }

  @Inject DatabaseConnectionPool connectionPool;

  /**
   * Run {@code work} on a pooled connection for this profile (opening one if none is idle) and
   * return it to the pool afterwards. For read-mostly metadata/browse endpoints only — never for
   * user-supplied SQL. The work must not close the connection.
   */
  public <T> T withConnection(DbUserEntity dbUserEntity, ConnectionWork<T> work)
      throws SQLException {
    String fingerprint = fingerprint(dbUserEntity);
    Connection connection = connectionPool.borrow(dbUserEntity.id, fingerprint);
    if (connection == null) {
      connection = this.getDatabaseConnection(dbUserEntity);
    }
    try {
      return work.apply(connection);
    } finally {
      connectionPool.giveBack(dbUserEntity.id, fingerprint, connection);
    }
  }

  /** Drop pooled connections of a profile — call after editing, re-passwording or deleting it. */
  public void evictPooled(UUID profileId) {
    connectionPool.evict(profileId);
  }

  private static String fingerprint(DbUserEntity u) {
    return String.join(
        "\u0000",
        String.valueOf(u.databaseEntity.dbType),
        String.valueOf(u.databaseEntity.dbName),
        String.valueOf(u.host),
        String.valueOf(u.port),
        String.valueOf(u.username),
        String.valueOf(u.password),
        String.valueOf(u.readOnly),
        String.valueOf(u.sshEnabled),
        String.valueOf(u.sshHost),
        String.valueOf(u.sshPort),
        String.valueOf(u.sshUser),
        String.valueOf(u.sshKeyPath),
        String.valueOf(u.sshHostKey));
  }

  public boolean isDatabaseEntityConnected(DbUserEntity dbUserEntity) {
    try (Connection connection = this.getDatabaseConnection(dbUserEntity)) {
      return connection.isValid(10);
    } catch (SQLException | RuntimeException e) {
      return false; // health check: unreachable (incl. SSH tunnel failures)
    }
  }

  /**
   * Connect once and validate. SSH problems and database login errors are thrown as {@link
   * ValidationException} with the real reason (shown to the user), instead of a bare false.
   */
  public boolean isDatabaseRequestConnected(
      DatabaseTestConnectionRequest databaseTestConnectionRequest) {
    try (Connection connection =
        this.getDatabaseConnectionWithTestConnectionRequest(databaseTestConnectionRequest)) {
      return connection.isValid(10);
    } catch (SQLException e) {
      throw new ValidationException("Database connection failed: " + e.getMessage());
    }
  }
}
