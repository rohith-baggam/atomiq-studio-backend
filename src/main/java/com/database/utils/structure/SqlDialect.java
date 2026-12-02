package com.database.utils.structure;

import java.sql.Connection;
import java.sql.SQLException;

/** Engine-specific SQL rendering shared by the structure, preview and query utilities. */
public enum SqlDialect {
  POSTGRES,
  MYSQL,
  MSSQL,
  ORACLE;

  /** Detect from JDBC metadata (works for any connection, independent of the saved profile). */
  public static SqlDialect of(Connection connection) throws SQLException {
    String productName = connection.getMetaData().getDatabaseProductName();
    if (productName == null) return POSTGRES;
    String product = productName.toLowerCase();
    if (product.contains("microsoft")) return MSSQL;
    if (product.contains("oracle")) return ORACLE;
    if (product.contains("mysql") || product.contains("mariadb")) return MYSQL;
    return POSTGRES;
  }

  /** MySQL namespaces tables by JDBC catalog (= database); every other engine by schema. */
  public boolean namespacesByCatalog() {
    return this == MYSQL;
  }

  /**
   * Quote one identifier. MySQL needs backticks (ANSI quotes are string literals under its default
   * sql_mode); the others accept ANSI double quotes. Embedded quote chars are doubled.
   */
  public String quoteIdent(String name) {
    if (this == MYSQL) return "`" + name.replace("`", "``") + "`";
    return "\"" + name.replace("\"", "\"\"") + "\"";
  }

  /** Dialect-quoted, optionally namespace-qualified table reference. */
  public String qualifiedName(String namespace, String table) {
    return (namespace == null || namespace.isEmpty())
        ? quoteIdent(table)
        : quoteIdent(namespace) + "." + quoteIdent(table);
  }

  /** Cast an (already quoted) column to text so LIKE / = search works on any column type. */
  public String castToText(String quotedCol) {
    return switch (this) {
      case MYSQL -> "CAST(" + quotedCol + " AS CHAR)";
      case MSSQL -> "CAST(" + quotedCol + " AS NVARCHAR(MAX))";
      case ORACLE -> "TO_CHAR(" + quotedCol + ")";
      case POSTGRES -> "CAST(" + quotedCol + " AS TEXT)";
    };
  }

  /** OFFSET … FETCH paging (MSSQL / Oracle) vs LIMIT … OFFSET (Postgres / MySQL). */
  public boolean usesOffsetFetch() {
    return this == MSSQL || this == ORACLE;
  }
}
