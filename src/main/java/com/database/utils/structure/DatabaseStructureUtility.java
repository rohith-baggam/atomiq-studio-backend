package com.database.utils.structure;

import com.database.dto.request.info.DatabaseDbTableDataRequest;
import com.database.dto.request.info.table_properties.DatabaseTableDetailResponse;
import com.database.dto.request.info.table_properties.DatabaseTableIndexResponse;
import com.database.dto.request.info.table_properties.DatabaseTableInfoResponse;
import com.database.dto.response.info.DatabaseTableFieldsHelperListResponse;
import com.database.dto.response.structure.DatabaseSchemaTableListResponse;
import com.database.dto.response.structure.DatabaseTableColumnMeta;
import com.database.dto.response.structure.DatabaseTableDataResponse;
import com.database.dto.response.structure.DatabaseTableDependentTableResponse;
import com.database.dto.response.structure.DatabaseTableListResponse;
import com.database.dto.response.structure.DatabaseTablePropertiesColumnResource;
import com.shared.exceptions.ValidationException;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Collectors;

/**
 * Schema introspection + table data preview, for every supported engine.
 *
 * <p>Every per-table method takes a {@code schema} (MySQL: database) and resolves the table through
 * {@link TableLocator}, then passes the resolved catalog/schema into every DatabaseMetaData call.
 * Never call metadata with {@code (null, null, tableName)}: that merges same-named tables across
 * schemas and treats {@code _} / {@code %} in names as wildcards.
 */
@ApplicationScoped
public class DatabaseStructureUtility {

  @Inject TableLocator tableLocator;

  // --- table list -------------------------------------------------------------

  public List<DatabaseSchemaTableListResponse> getDatabaseTableList(Connection connection)
      throws SQLException {
    List<DatabaseSchemaTableListResponse> results = new ArrayList<>();
    DatabaseMetaData meta = connection.getMetaData();
    SqlDialect dialect = SqlDialect.of(connection);

    for (String ns : userNamespaces(connection)) {
      String catalog = dialect.namespacesByCatalog() ? ns : null;
      String schema = dialect.namespacesByCatalog() ? null : ns;
      results.add(
          new DatabaseSchemaTableListResponse(
              ns, collectTables(connection, meta, dialect, catalog, schema, ns)));
    }
    return results;
  }

  /**
   * The namespaces a user browses: the connected database for MySQL (databases are JDBC catalogs
   * and getSchemas() is empty); user-created schemas for Oracle (schemas = users, and the dozens of
   * Oracle-maintained ones can throw on access, e.g. ORA-22812); all non-system schemas otherwise.
   */
  public List<String> userNamespaces(Connection connection) throws SQLException {
    SqlDialect dialect = SqlDialect.of(connection);
    if (dialect.namespacesByCatalog()) {
      return List.of(connection.getCatalog());
    }
    Set<String> oracleUserSchemas = null;
    if (dialect == SqlDialect.ORACLE) {
      oracleUserSchemas = new HashSet<>();
      try (Statement st = connection.createStatement();
          ResultSet rs =
              st.executeQuery("SELECT USERNAME FROM ALL_USERS WHERE ORACLE_MAINTAINED = 'N'")) {
        while (rs.next()) oracleUserSchemas.add(rs.getString("USERNAME"));
      }
    }
    List<String> schemas = new ArrayList<>();
    try (ResultSet schemaRs = connection.getMetaData().getSchemas()) {
      while (schemaRs.next()) {
        String schemaName = schemaRs.getString("TABLE_SCHEM");
        if (TableLocator.isSystemSchema(schemaName)) continue;
        if (oracleUserSchemas != null && !oracleUserSchemas.contains(schemaName)) continue;
        schemas.add(schemaName);
      }
    }
    return schemas;
  }

  /**
   * Tables + views of one namespace with column counts (one bulk getColumns call, not one per
   * table) and estimated row counts from engine statistics (no COUNT(*) per table).
   */
  private List<DatabaseTableListResponse> collectTables(
      Connection connection,
      DatabaseMetaData meta,
      SqlDialect dialect,
      String catalog,
      String schema,
      String namespace)
      throws SQLException {
    String schemaPattern = TableLocator.escape(meta, schema);

    Map<String, Long> columnCounts = new HashMap<>();
    try (ResultSet rs = meta.getColumns(catalog, schemaPattern, "%", "%")) {
      while (rs.next()) columnCounts.merge(rs.getString("TABLE_NAME"), 1L, Long::sum);
    }
    Map<String, Long> estimates = RowCountEstimator.estimate(connection, dialect, namespace);

    List<DatabaseTableListResponse> tables = new ArrayList<>();
    try (ResultSet rs = meta.getTables(catalog, schemaPattern, "%", TableLocator.TABLE_AND_VIEW)) {
      while (rs.next()) {
        String tableName = rs.getString("TABLE_NAME");
        String type = TableLocator.normaliseType(rs.getString("TABLE_TYPE"));
        long rows = "VIEW".equals(type) ? -1L : estimates.getOrDefault(tableName, -1L);
        tables.add(
            new DatabaseTableListResponse(
                tableName, namespace, type, rows, columnCounts.getOrDefault(tableName, 0L)));
      }
    }
    return tables;
  }

  // --- columns ----------------------------------------------------------------

  public List<DatabaseTablePropertiesColumnResource> getDatabaseTableColumnPropertyDetails(
      Connection connection, String schema, String tableName) throws SQLException {
    ResolvedTable t = tableLocator.resolve(connection, schema, tableName);
    DatabaseMetaData meta = connection.getMetaData();
    KeySets keys = keySets(meta, t);

    List<DatabaseTablePropertiesColumnResource> results = new ArrayList<>();
    try (ResultSet rs = columns(meta, t)) {
      while (rs.next()) {
        // Read in the JDBC spec's physical order (COLUMN_NAME, TYPE_NAME, COLUMN_SIZE,
        // DECIMAL_DIGITS, NULLABLE, REMARKS, COLUMN_DEF, ORDINAL_POSITION, IS_AUTOINCREMENT).
        // Oracle exposes COLUMN_DEF as a forward-only LONG stream; reading out of order throws
        // ORA-17027 "Stream has already been closed".
        String columnName = rs.getString("COLUMN_NAME");
        String typeName = rs.getString("TYPE_NAME");
        int columnSize = rs.getInt("COLUMN_SIZE");
        int decimalDigits = rs.getInt("DECIMAL_DIGITS");
        boolean notNull = rs.getInt("NULLABLE") == DatabaseMetaData.columnNoNulls;
        String remarks = rs.getString("REMARKS");
        String columnDefault = rs.getString("COLUMN_DEF");
        int ordinalPosition = rs.getInt("ORDINAL_POSITION");
        String isAutoIncrement = rs.getString("IS_AUTOINCREMENT");

        results.add(
            new DatabaseTablePropertiesColumnResource(
                columnName,
                typeName,
                columnSize,
                decimalDigits,
                ordinalPosition,
                notNull,
                columnDefault,
                isAutoIncrement,
                remarks,
                keys.pk.contains(columnName),
                keys.fk.contains(columnName),
                keys.indexed.contains(columnName),
                keys.unique.contains(columnName)));
      }
    }
    return results;
  }

  public List<DatabaseTableFieldsHelperListResponse> tableFieldHelperList(
      Connection connection, String schema, String tableName) throws SQLException {
    ResolvedTable t = tableLocator.resolve(connection, schema, tableName);
    List<DatabaseTableFieldsHelperListResponse> results = new ArrayList<>();
    try (ResultSet rs = columns(connection.getMetaData(), t)) {
      while (rs.next()) {
        results.add(
            new DatabaseTableFieldsHelperListResponse(
                rs.getString("COLUMN_NAME"), rs.getString("TYPE_NAME")));
      }
    }
    return results;
  }

  // --- data preview -----------------------------------------------------------

  public DatabaseTableDataResponse getDbTabledata(
      Connection connection, DatabaseDbTableDataRequest request) throws SQLException {
    ResolvedTable t = tableLocator.resolve(connection, request.schema, request.tableName);
    SqlDialect dialect = t.dialect;
    String table = t.qualified();

    List<DatabaseTableColumnMeta> columns = new ArrayList<>();
    Set<String> columnNames = new LinkedHashSet<>();
    try (ResultSet rs = columns(connection.getMetaData(), t)) {
      while (rs.next()) {
        String columnName = rs.getString("COLUMN_NAME");
        columns.add(new DatabaseTableColumnMeta(columnName, rs.getString("TYPE_NAME")));
        columnNames.add(columnName);
      }
    }

    // --- WHERE: global search + per-column filters ------------------------------
    // Column names are whitelisted against the table's real columns; every value is bound as a
    // prepared-statement parameter, so nothing user-supplied is concatenated into SQL.
    List<String> clauses = new ArrayList<>();
    List<Object> whereParams = new ArrayList<>();

    int filterCount = request.filterColumns == null ? 0 : request.filterColumns.size();
    for (int i = 0; i < filterCount; i++) {
      String col = request.filterColumns.get(i);
      if (col == null || !columnNames.contains(col)) {
        throw new ValidationException("Invalid filter column: " + col);
      }
      String op =
          (request.filterOps != null
                  && i < request.filterOps.size()
                  && request.filterOps.get(i) != null)
              ? request.filterOps.get(i)
              : "contains";
      String val =
          (request.filterValues != null && i < request.filterValues.size())
              ? request.filterValues.get(i)
              : "";
      if (val == null) val = "";
      String qcol = dialect.quoteIdent(col);
      String textCol = dialect.castToText(qcol);
      switch (op) {
        case "eq" -> {
          clauses.add("LOWER(" + textCol + ") = LOWER(?)");
          whereParams.add(val);
        }
        case "neq" -> {
          clauses.add("LOWER(" + textCol + ") <> LOWER(?)");
          whereParams.add(val);
        }
        case "isNull" -> clauses.add(qcol + " IS NULL");
        case "notNull" -> clauses.add(qcol + " IS NOT NULL");
        default -> {
          clauses.add("LOWER(" + textCol + ") LIKE ?");
          whereParams.add("%" + val.toLowerCase() + "%");
        }
      }
    }

    if (request.search != null && !request.search.isBlank()) {
      String needle = "%" + request.search.toLowerCase() + "%";
      List<String> orClauses = new ArrayList<>();
      for (String col : columnNames) {
        orClauses.add("LOWER(" + dialect.castToText(dialect.quoteIdent(col)) + ") LIKE ?");
        whereParams.add(needle);
      }
      if (!orClauses.isEmpty()) {
        clauses.add("(" + String.join(" OR ", orClauses) + ")");
      }
    }

    String whereSql = clauses.isEmpty() ? "" : " WHERE " + String.join(" AND ", clauses);

    boolean withCount = request.withCount == null || request.withCount;
    long count = -1;
    if (withCount) {
      try (PreparedStatement ps =
          connection.prepareStatement("SELECT COUNT(*) FROM " + table + whereSql)) {
        bind(ps, whereParams, 1);
        try (ResultSet rs = ps.executeQuery()) {
          rs.next();
          count = rs.getLong(1);
        }
      }
    }

    int limit = (request.limit == null || request.limit <= 0) ? 10 : Math.min(request.limit, 1000);
    int offset = (request.offset == null || request.offset < 0) ? 0 : request.offset;
    // Without a count, fetch one extra row to know whether a next page exists.
    int fetch = withCount ? limit : limit + 1;

    String orderBy = "";
    if (request.sortBy != null && !request.sortBy.isBlank()) {
      if (!columnNames.contains(request.sortBy)) {
        throw new ValidationException("Invalid sort column: " + request.sortBy);
      }
      String dir = "DESC".equalsIgnoreCase(request.sortDir) ? "DESC" : "ASC";
      orderBy = " ORDER BY " + dialect.quoteIdent(request.sortBy) + " " + dir;
    }

    String sql;
    if (dialect.usesOffsetFetch()) {
      // MSSQL requires ORDER BY for OFFSET/FETCH; Oracle doesn't, but a stable order avoids
      // depending on physical storage order.
      String effectiveOrderBy =
          (dialect == SqlDialect.MSSQL && orderBy.isEmpty()) ? " ORDER BY (SELECT NULL)" : orderBy;
      sql =
          "SELECT * FROM "
              + table
              + whereSql
              + effectiveOrderBy
              + " OFFSET ? ROWS FETCH NEXT ? ROWS ONLY";
    } else {
      sql = "SELECT * FROM " + table + whereSql + orderBy + " LIMIT ? OFFSET ?";
    }

    List<List<Object>> rows = new ArrayList<>();
    try (PreparedStatement ps = connection.prepareStatement(sql)) {
      int idx = bind(ps, whereParams, 1);
      if (dialect.usesOffsetFetch()) {
        ps.setInt(idx++, offset);
        ps.setInt(idx, fetch);
      } else {
        ps.setInt(idx++, fetch);
        ps.setInt(idx, offset);
      }
      try (ResultSet rs = ps.executeQuery()) {
        ResultSetMetaData rowMeta = rs.getMetaData();
        int colCount = rowMeta.getColumnCount();
        while (rs.next()) {
          List<Object> row = new ArrayList<>(colCount);
          for (int i = 1; i <= colCount; i++) row.add(JdbcValueReader.read(rs, rowMeta, i));
          rows.add(row);
        }
      }
    }

    boolean hasNext;
    if (withCount) {
      hasNext = offset + rows.size() < count;
    } else {
      hasNext = rows.size() > limit;
      if (hasNext) rows.remove(rows.size() - 1);
    }
    return new DatabaseTableDataResponse(columns, rows, hasNext, offset > 0, count);
  }

  // --- table detail + DDL -----------------------------------------------------

  public DatabaseTableDetailResponse getDbTableDetails(
      Connection connection,
      String schema,
      String tableName,
      DatabaseTableDependentTableResponse dependencies)
      throws SQLException {
    ResolvedTable t = tableLocator.resolve(connection, schema, tableName);
    DatabaseMetaData meta = connection.getMetaData();

    // indexes — group getIndexInfo rows by INDEX_NAME (views have none)
    Map<String, DatabaseTableIndexResponse> indexMap = new LinkedHashMap<>();
    if (!t.isView()) {
      // approximate=true reads existing stats instead of forcing ANALYZE; on Oracle false runs
      // DBMS_STATS and throws ORA-20000 on tables the user can't analyze.
      try (ResultSet rs = meta.getIndexInfo(t.catalog, t.schema, t.name, false, true)) {
        while (rs.next()) {
          String indexName = rs.getString("INDEX_NAME");
          String col = rs.getString("COLUMN_NAME");
          if (indexName == null || col == null) continue;
          boolean unique = !rs.getBoolean("NON_UNIQUE");
          indexMap
              .computeIfAbsent(
                  indexName,
                  n -> new DatabaseTableIndexResponse(n, new ArrayList<>(), unique, null))
              .columns
              .add(col);
        }
      }
    }
    List<DatabaseTableIndexResponse> indexes = new ArrayList<>(indexMap.values());

    // Exact count for tables (one table, on demand). Views: -1 — counting one can run an
    // arbitrarily expensive query.
    long rowCount = -1;
    if (!t.isView()) {
      try (Statement st = connection.createStatement();
          ResultSet rs = st.executeQuery("SELECT COUNT(*) FROM " + t.qualified())) {
        rs.next();
        rowCount = rs.getLong(1);
      }
    }

    int columnCount = 0;
    try (ResultSet rs = columns(meta, t)) {
      while (rs.next()) columnCount++;
    }

    DatabaseTableInfoResponse info =
        new DatabaseTableInfoResponse(
            t.name, t.namespace(), t.type, t.remarks, rowCount, columnCount, indexes.size());

    String ddl = t.isView() ? getCreateViewDdl(connection, t) : getCreateTableDdl(connection, t);
    return new DatabaseTableDetailResponse(info, indexes, dependencies, ddl);
  }

  public String getCreateTableDdl(Connection connection, ResolvedTable t) throws SQLException {
    DatabaseMetaData meta = connection.getMetaData();
    SqlDialect dialect = t.dialect;

    List<String> defs = new ArrayList<>();
    try (ResultSet rs = columns(meta, t)) {
      while (rs.next()) {
        String name = rs.getString("COLUMN_NAME");
        String type = rs.getString("TYPE_NAME");
        int size = rs.getInt("COLUMN_SIZE");
        int scale = rs.getInt("DECIMAL_DIGITS");
        boolean notNull = rs.getInt("NULLABLE") == DatabaseMetaData.columnNoNulls;
        String columnDefault = rs.getString("COLUMN_DEF");

        StringBuilder col = new StringBuilder();
        col.append("  ")
            .append(dialect.quoteIdent(name))
            .append(" ")
            .append(renderType(type, size, scale));
        if (columnDefault != null && !columnDefault.isBlank()) {
          col.append(" DEFAULT ").append(columnDefault);
        }
        if (notNull) col.append(" NOT NULL");
        defs.add(col.toString());
      }
    }

    Map<Short, String> pkBySeq = new TreeMap<>();
    String pkName = null;
    try (ResultSet rs = meta.getPrimaryKeys(t.catalog, t.schema, t.name)) {
      while (rs.next()) {
        pkBySeq.put(rs.getShort("KEY_SEQ"), rs.getString("COLUMN_NAME"));
        pkName = rs.getString("PK_NAME");
      }
    }
    if (!pkBySeq.isEmpty()) {
      String cols =
          pkBySeq.values().stream().map(dialect::quoteIdent).collect(Collectors.joining(", "));
      String constraint = pkName == null ? "" : "CONSTRAINT " + dialect.quoteIdent(pkName) + " ";
      defs.add("  " + constraint + "PRIMARY KEY (" + cols + ")");
    }

    return "CREATE TABLE " + t.qualified() + " (\n" + String.join(",\n", defs) + "\n);";
  }

  /** CREATE VIEW from the engine's stored definition; a comment when it can't be read. */
  public String getCreateViewDdl(Connection connection, ResolvedTable t) {
    String ns = t.namespace();
    String sql =
        switch (t.dialect) {
          case POSTGRES ->
              "SELECT pg_get_viewdef(c.oid, true) FROM pg_class c"
                  + " JOIN pg_namespace n ON n.oid = c.relnamespace"
                  + " WHERE n.nspname = ? AND c.relname = ?";
          case MYSQL ->
              "SELECT VIEW_DEFINITION FROM information_schema.VIEWS"
                  + " WHERE TABLE_SCHEMA = ? AND TABLE_NAME = ?";
          case MSSQL ->
              "SELECT m.definition FROM sys.sql_modules m JOIN sys.views v"
                  + " ON v.object_id = m.object_id JOIN sys.schemas s ON s.schema_id = v.schema_id"
                  + " WHERE s.name = ? AND v.name = ?";
          case ORACLE -> "SELECT TEXT FROM ALL_VIEWS WHERE OWNER = ? AND VIEW_NAME = ?";
        };
    try (PreparedStatement ps = connection.prepareStatement(sql)) {
      ps.setString(1, ns);
      ps.setString(2, t.name);
      try (ResultSet rs = ps.executeQuery()) {
        if (rs.next() && rs.getString(1) != null) {
          String body = rs.getString(1).trim();
          if (t.dialect == SqlDialect.MSSQL) return body; // already a full CREATE VIEW
          if (body.endsWith(";")) body = body.substring(0, body.length() - 1);
          return "CREATE VIEW " + t.qualified() + " AS\n" + body + ";";
        }
      }
    } catch (SQLException e) {
      // fall through to the placeholder
    }
    return "-- View definition for " + t.qualified() + " is not available to this user.";
  }

  // --- helpers ----------------------------------------------------------------

  /** getColumns scoped to exactly one resolved table (patterns escaped). */
  static ResultSet columns(DatabaseMetaData meta, ResolvedTable t) throws SQLException {
    return meta.getColumns(
        t.catalog, TableLocator.escape(meta, t.schema), TableLocator.escape(meta, t.name), "%");
  }

  private record KeySets(Set<String> pk, Set<String> fk, Set<String> indexed, Set<String> unique) {}

  private static KeySets keySets(DatabaseMetaData meta, ResolvedTable t) throws SQLException {
    Set<String> pk = new HashSet<>();
    Set<String> fk = new HashSet<>();
    Set<String> indexed = new HashSet<>();
    Set<String> unique = new HashSet<>();
    if (t.isView()) return new KeySets(pk, fk, indexed, unique);
    try (ResultSet rs = meta.getPrimaryKeys(t.catalog, t.schema, t.name)) {
      while (rs.next()) pk.add(rs.getString("COLUMN_NAME"));
    }
    try (ResultSet rs = meta.getImportedKeys(t.catalog, t.schema, t.name)) {
      while (rs.next()) fk.add(rs.getString("FKCOLUMN_NAME"));
    }
    try (ResultSet rs = meta.getIndexInfo(t.catalog, t.schema, t.name, false, true)) {
      while (rs.next()) {
        String col = rs.getString("COLUMN_NAME");
        if (col == null) continue;
        indexed.add(col);
        if (!rs.getBoolean("NON_UNIQUE")) unique.add(col);
      }
    }
    return new KeySets(pk, fk, indexed, unique);
  }

  private static int bind(PreparedStatement ps, List<Object> params, int start)
      throws SQLException {
    int idx = start;
    for (Object p : params) ps.setObject(idx++, p);
    return idx;
  }

  private static String renderType(String type, int size, int scale) {
    String t = type.toLowerCase();
    if (t.contains("char") && size > 0 && size < Integer.MAX_VALUE) {
      return type + "(" + size + ")";
    }
    if ((t.equals("numeric") || t.equals("decimal")) && size > 0) {
      return scale > 0 ? type + "(" + size + ", " + scale + ")" : type + "(" + size + ")";
    }
    return type;
  }
}
