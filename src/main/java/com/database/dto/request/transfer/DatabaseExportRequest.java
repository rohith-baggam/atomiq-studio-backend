package com.database.dto.request.transfer;

import java.util.List;

/**
 * Options for exporting the connected database to a portable SQL script.
 *
 * <p>{@code includeSchema} / {@code includeData} pick CREATE TABLE DDL and/or INSERT rows. {@code
 * tableNames} optionally restricts the export; entries may be bare ({@code orders}) or qualified
 * ({@code sales.orders}). When {@code filePath} is set (desktop app, chosen via a native save
 * dialog) the dump is streamed to that file instead of being returned inline.
 */
public class DatabaseExportRequest {

  public boolean includeData = true;
  public boolean includeSchema = true;
  public List<String> tableNames;
  public String filePath;

  public DatabaseExportRequest() {}
}
