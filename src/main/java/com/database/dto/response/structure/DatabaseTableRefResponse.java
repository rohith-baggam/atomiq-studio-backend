package com.database.dto.response.structure;

/** A schema-qualified table reference (MySQL: schema = database/catalog). */
public class DatabaseTableRefResponse {
  public String schema;
  public String table;

  public DatabaseTableRefResponse(String schema, String table) {
    this.schema = schema;
    this.table = table;
  }

  @Override
  public boolean equals(Object o) {
    if (!(o instanceof DatabaseTableRefResponse other)) return false;
    return java.util.Objects.equals(schema, other.schema)
        && java.util.Objects.equals(table, other.table);
  }

  @Override
  public int hashCode() {
    return java.util.Objects.hash(schema, table);
  }
}
