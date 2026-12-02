package com.database.utils.structure;

import com.shared.exceptions.ValidationException;
import jakarta.enterprise.context.ApplicationScoped;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Resolves a (schema, table) pair to exactly one table or view.
 *
 * <p>Before this existed every lookup called {@code getTables(null, null, name)}: no schema, and
 * the name used as a LIKE pattern. Two tables with the same name in different schemas were merged
 * (columns of both returned) and only one could ever be opened, and names with {@code _} matched
 * other tables. This class escapes the patterns, compares names exactly, and scopes by schema.
 */
@ApplicationScoped
public class TableLocator {

  public static final String[] TABLE_AND_VIEW = {"TABLE", "VIEW"};

  /** Schemas that belong to the engine, never to the user. */
  private static final Set<String> SYSTEM_SCHEMAS =
      Set.of(
          "information_schema",
          "pg_catalog",
          "pg_toast",
          "sys",
          "mysql",
          "performance_schema",
          "sysaux");

  public static boolean isSystemSchema(String schema) {
    if (schema == null) return false;
    String s = schema.toLowerCase(Locale.ROOT);
    return s.startsWith("pg_") || SYSTEM_SCHEMAS.contains(s);
  }

  /** Escape LIKE wildcards so a metadata "pattern" argument matches one literal name. */
  public static String escape(DatabaseMetaData meta, String value) throws SQLException {
    if (value == null) return null;
    String esc = meta.getSearchStringEscape();
    if (esc == null || esc.isEmpty()) return value;
    return value.replace(esc, esc + esc).replace("_", esc + "_").replace("%", esc + "%");
  }

  public ResolvedTable resolve(Connection connection, String schema, String table)
      throws SQLException {
    if (table == null || table.isBlank()) {
      throw new ValidationException("Table name is required");
    }
    SqlDialect dialect = SqlDialect.of(connection);
    DatabaseMetaData meta = connection.getMetaData();
    String wantedSchema = (schema == null || schema.isBlank()) ? null : schema;

    String catalogArg = null;
    String schemaArg = null;
    if (dialect.namespacesByCatalog()) {
      catalogArg = wantedSchema != null ? wantedSchema : connection.getCatalog();
    } else {
      schemaArg = escape(meta, wantedSchema);
    }

    List<ResolvedTable> matches = new ArrayList<>();
    try (ResultSet rs =
        meta.getTables(catalogArg, schemaArg, escape(meta, table), TABLE_AND_VIEW)) {
      while (rs.next()) {
        String name = rs.getString("TABLE_NAME");
        String cat = rs.getString("TABLE_CAT");
        String sch = rs.getString("TABLE_SCHEM");
        if (!table.equals(name)) continue;
        String ns = dialect.namespacesByCatalog() ? cat : sch;
        if (wantedSchema != null && !wantedSchema.equals(ns)) continue;
        if (wantedSchema == null && isSystemSchema(ns)) continue;
        matches.add(
            new ResolvedTable(
                cat,
                sch,
                name,
                normaliseType(rs.getString("TABLE_TYPE")),
                rs.getString("REMARKS"),
                dialect));
      }
    }
    if (matches.isEmpty()) {
      String where = wantedSchema == null ? "" : " in schema \"" + wantedSchema + "\"";
      throw new ValidationException("Table \"" + table + "\" not found" + where);
    }
    if (matches.size() == 1 || wantedSchema != null) {
      return matches.get(0);
    }
    // Ambiguous bare name: prefer the session's current schema, then the engine default.
    String current = safeCurrentSchema(connection);
    for (String preferred : new String[] {current, "public", "dbo"}) {
      if (preferred == null) continue;
      for (ResolvedTable t : matches) {
        if (preferred.equalsIgnoreCase(t.namespace())) return t;
      }
    }
    return matches.get(0);
  }

  /** "TABLE" for base/partitioned tables, "VIEW" for views and materialized views. */
  public static String normaliseType(String jdbcType) {
    if (jdbcType == null) return "TABLE";
    return jdbcType.toUpperCase(Locale.ROOT).contains("VIEW") ? "VIEW" : "TABLE";
  }

  private static String safeCurrentSchema(Connection connection) {
    try {
      return connection.getSchema();
    } catch (SQLException | AbstractMethodError e) {
      return null;
    }
  }
}
