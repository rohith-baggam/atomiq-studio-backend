package com.database.utils.structure;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.HashMap;
import java.util.Map;

/**
 * Per-namespace row-count <b>estimates</b> from engine statistics, so listing tables never runs a
 * COUNT(*) per table (which scans every table on big databases). Missing / unknown → absent from
 * the map; callers report -1. Any failure (permissions, engine version) degrades to an empty map.
 */
final class RowCountEstimator {
  private RowCountEstimator() {}

  static Map<String, Long> estimate(Connection connection, SqlDialect dialect, String namespace) {
    String sql =
        switch (dialect) {
          case POSTGRES ->
              "SELECT c.relname, CASE WHEN c.reltuples >= 0 THEN c.reltuples::bigint"
                  + " ELSE COALESCE(s.n_live_tup, -1) END"
                  + " FROM pg_class c JOIN pg_namespace n ON n.oid = c.relnamespace"
                  + " LEFT JOIN pg_stat_all_tables s ON s.relid = c.oid"
                  + " WHERE n.nspname = ? AND c.relkind IN ('r', 'p', 'm')";
          case MYSQL ->
              "SELECT TABLE_NAME, TABLE_ROWS FROM information_schema.TABLES"
                  + " WHERE TABLE_SCHEMA = ? AND TABLE_TYPE = 'BASE TABLE'";
          case MSSQL ->
              "SELECT t.name, SUM(p.rows) FROM sys.tables t"
                  + " JOIN sys.schemas s ON s.schema_id = t.schema_id"
                  + " JOIN sys.partitions p ON p.object_id = t.object_id AND p.index_id IN (0, 1)"
                  + " WHERE s.name = ? GROUP BY t.name";
          case ORACLE -> "SELECT TABLE_NAME, NUM_ROWS FROM ALL_TABLES WHERE OWNER = ?";
        };
    Map<String, Long> out = new HashMap<>();
    try (PreparedStatement ps = connection.prepareStatement(sql)) {
      ps.setString(1, namespace);
      try (ResultSet rs = ps.executeQuery()) {
        while (rs.next()) {
          long n = rs.getLong(2);
          out.put(rs.getString(1), rs.wasNull() ? -1L : n);
        }
      }
    } catch (SQLException e) {
      // Statistics are a nicety; never fail the table list because of them.
      return Map.of();
    }
    return out;
  }
}
