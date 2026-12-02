package com.database.dto.response.structure;

/**
 * One table or view in the schema list.
 *
 * <p>{@code rowCount} is the engine's <b>estimate</b> (pg_class.reltuples, information_schema
 * TABLE_ROWS, sys.partitions, ALL_TABLES.NUM_ROWS) so listing a large database never runs a
 * COUNT(*) per table. It is {@code -1} when unknown (views, never-analyzed tables).
 */
public class DatabaseTableListResponse {

  public String tableName;
  public String schemaName;

  /** "TABLE" or "VIEW". */
  public String tableType;

  public long rowCount;
  public boolean rowCountEstimated = true;
  public long columnCount;

  public DatabaseTableListResponse(String tableName, long rowCount, long columnCount) {
    this(tableName, null, "TABLE", rowCount, columnCount);
  }

  public DatabaseTableListResponse(
      String tableName, String schemaName, String tableType, long rowCount, long columnCount) {
    this.tableName = tableName;
    this.schemaName = schemaName;
    this.tableType = tableType;
    this.rowCount = rowCount;
    this.columnCount = columnCount;
  }
}
