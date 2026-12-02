package com.database.dto.request.info;

import jakarta.validation.constraints.NotBlank;

public class DatabaseDbRunQueryRequest {

  @NotBlank(message = "query is required")
  public String query;

  public Integer maxRows;
  public Integer timeoutSeconds;

  /**
   * Optional default schema for unqualified names (Postgres search_path, MySQL USE, Oracle
   * CURRENT_SCHEMA). Null = the connection's own default. Not supported on SQL Server.
   */
  public String schema;

  public DatabaseDbRunQueryRequest() {}
}
