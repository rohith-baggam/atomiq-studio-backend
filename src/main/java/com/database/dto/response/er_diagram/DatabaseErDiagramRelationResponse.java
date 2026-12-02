package com.database.dto.response.er_diagram;

/** One FK column pair: fromSchema.fromTable.fromColumn (child) → toSchema.toTable.toColumn. */
public class DatabaseErDiagramRelationResponse {

  public String fromSchema;
  public String fromTable;
  public String fromColumn;
  public String toSchema;
  public String toTable;
  public String toColumn;

  public DatabaseErDiagramRelationResponse(
      String fromSchema,
      String fromTable,
      String fromColumn,
      String toSchema,
      String toTable,
      String toColumn) {
    this.fromSchema = fromSchema;
    this.fromTable = fromTable;
    this.fromColumn = fromColumn;
    this.toSchema = toSchema;
    this.toTable = toTable;
    this.toColumn = toColumn;
  }
}
