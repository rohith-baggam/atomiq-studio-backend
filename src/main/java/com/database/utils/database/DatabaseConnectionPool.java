package com.database.utils.database;

import jakarta.annotation.PreDestroy;
import jakarta.enterprise.context.ApplicationScoped;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.Deque;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedDeque;

/**
 * Tiny per-profile pool of idle target-DB connections for the read-mostly browse endpoints (table
 * list, structure, preview paging, ER, export). Without it every click paid a full TCP + auth
 * handshake. Deliberately NOT used by run-query / import: arbitrary user SQL can leave session
 * state behind (BEGIN, SET, USE, temp tables) that must not leak into the next request.
 *
 * <p>No dynamic proxies (GraalVM-native friendly): callers borrow through {@link
 * DatabaseConnectionUtility#withConnection}, which returns the connection here when done.
 */
@ApplicationScoped
public class DatabaseConnectionPool {

  static final int MAX_IDLE_PER_PROFILE = 4;
  static final long IDLE_TIMEOUT_MS = 5 * 60 * 1000L;
  private static final int VALIDATE_TIMEOUT_SECONDS = 3;

  private record Idle(Connection connection, long since) {}

  private final Map<UUID, Deque<Idle>> idle = new ConcurrentHashMap<>();

  /** Profile id → fingerprint of the credentials the pooled connections were opened with. */
  private final Map<UUID, String> fingerprints = new ConcurrentHashMap<>();

  /** An idle, still-valid connection for this profile, or null (caller opens a new one). */
  Connection borrow(UUID profileId, String fingerprint) {
    String previous = fingerprints.put(profileId, fingerprint);
    if (previous != null && !previous.equals(fingerprint)) {
      evict(profileId); // credentials / target changed since these were opened
    }
    Deque<Idle> queue = idle.get(profileId);
    if (queue == null) return null;
    long now = System.currentTimeMillis();
    Idle candidate;
    while ((candidate = queue.pollFirst()) != null) {
      if (now - candidate.since() < IDLE_TIMEOUT_MS && isUsable(candidate.connection())) {
        return candidate.connection();
      }
      closeQuietly(candidate.connection());
    }
    return null;
  }

  /** Return a connection after use; resets transaction state, or closes it if it can't be kept. */
  void giveBack(UUID profileId, String fingerprint, Connection connection) {
    try {
      if (connection.isClosed() || !fingerprint.equals(fingerprints.get(profileId))) {
        closeQuietly(connection);
        return;
      }
      if (!connection.getAutoCommit()) {
        connection.rollback();
        connection.setAutoCommit(true);
      }
    } catch (SQLException e) {
      closeQuietly(connection);
      return;
    }
    Deque<Idle> queue = idle.computeIfAbsent(profileId, k -> new ConcurrentLinkedDeque<>());
    queue.offerFirst(new Idle(connection, System.currentTimeMillis()));
    while (queue.size() > MAX_IDLE_PER_PROFILE) {
      Idle oldest = queue.pollLast();
      if (oldest != null) closeQuietly(oldest.connection());
    }
  }

  /** Drop every idle connection of a profile (profile edited, password changed, deleted). */
  public void evict(UUID profileId) {
    Deque<Idle> queue = idle.remove(profileId);
    if (queue != null) queue.forEach(i -> closeQuietly(i.connection()));
  }

  @PreDestroy
  void closeAll() {
    idle.keySet().forEach(this::evict);
  }

  private static boolean isUsable(Connection c) {
    try {
      return !c.isClosed() && c.isValid(VALIDATE_TIMEOUT_SECONDS);
    } catch (SQLException e) {
      return false;
    }
  }

  static void closeQuietly(Connection c) {
    try {
      c.close();
    } catch (SQLException ignored) {
      // already broken; nothing to do
    }
  }
}
