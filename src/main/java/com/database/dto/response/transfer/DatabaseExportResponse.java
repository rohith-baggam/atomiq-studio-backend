package com.database.dto.response.transfer;

/** The generated SQL dump plus metadata describing it. */
public class DatabaseExportResponse {

  public String fileName;

  /** The dump text for an inline export; null when it was streamed to {@link #filePath}. */
  public String sql;

  /** Where the dump was written, when streamed to disk. */
  public String filePath;

  /** Size of the written file in bytes, when streamed to disk. */
  public Long byteCount;

  /** True when an inline export capped the INSERTs per table (download streams the full dump). */
  public boolean truncated;

  public int tableCount;
  public boolean includeData;
  public boolean includeSchema = true;
  public String generatedAt;

  public DatabaseExportResponse() {}
}
