package com.database.utils.structure;

/**
 * A table or view located exactly in JDBC metadata. {@code catalog}/{@code schema} are the raw
 * metadata values to pass back into DatabaseMetaData calls; {@code namespace} is the one users see
 * (schema, or the database for MySQL) and what qualifies the table in SQL.
 */
public final class ResolvedTable {
  public final String catalog;
  public final String schema;
  public final String name;

  /** "TABLE" or "VIEW". */
  public final String type;

  public final String remarks;
  public final SqlDialect dialect;

  ResolvedTable(
      String catalog, String schema, String name, String type, String remarks, SqlDialect dialect) {
    this.catalog = catalog;
    this.schema = schema;
    this.name = name;
    this.type = type;
    this.remarks = remarks;
    this.dialect = dialect;
  }

  public String namespace() {
    return dialect.namespacesByCatalog() ? catalog : schema;
  }

  public boolean isView() {
    return "VIEW".equals(type);
  }

  /** Quoted, namespace-qualified name for use in SQL text. */
  public String qualified() {
    return dialect.qualifiedName(namespace(), name);
  }
}
