package com.database.dto.request.generic;

import jakarta.validation.constraints.NotBlank;
import jakarta.ws.rs.QueryParam;

public class DatabaseDbTableNameGenericRequest {
  @QueryParam("tableName")
  @NotBlank(message = "Table name is required")
  public String tableName;

  /**
   * Owning schema (MySQL: database/catalog). Optional for backward compatibility, but callers
   * should always send it: without it a name that exists in several schemas is ambiguous.
   */
  @QueryParam("schema")
  public String schema;
}
