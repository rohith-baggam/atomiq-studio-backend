package com.database.dto.response.er_diagram;

import java.util.List;

public class DatabaseErDiagramTableResponse {

  public String tableName;
  public String schemaName;
  public List<DatabaseErDiagramTableFieldQuickResponse> fieldQuickResponses;

  public DatabaseErDiagramTableResponse(
      String schemaName,
      String tableName,
      List<DatabaseErDiagramTableFieldQuickResponse> fieldQuickResponses) {
    this.schemaName = schemaName;
    this.tableName = tableName;
    this.fieldQuickResponses = fieldQuickResponses;
  }
}
