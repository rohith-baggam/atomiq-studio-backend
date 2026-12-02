package com.database.dto.response.structure;

import java.util.List;

public class DatabaseTableDependentTableResponse {
  /** Bare names of parent tables (kept for older clients; ambiguous across schemas). */
  public List<String> dependentOnTables;

  /** Bare names of child tables (kept for older clients; ambiguous across schemas). */
  public List<String> dependentByTables;

  /** Schema-qualified parents: tables this table's foreign keys point to. */
  public List<DatabaseTableRefResponse> dependentOn;

  /** Schema-qualified children: tables whose foreign keys point to this table. */
  public List<DatabaseTableRefResponse> dependentBy;

  public DatabaseTableDependentTableResponse(
      List<DatabaseTableRefResponse> dependentOn, List<DatabaseTableRefResponse> dependentBy) {
    this.dependentOn = dependentOn;
    this.dependentBy = dependentBy;
    this.dependentOnTables = dependentOn.stream().map(r -> r.table).distinct().toList();
    this.dependentByTables = dependentBy.stream().map(r -> r.table).distinct().toList();
  }
}
