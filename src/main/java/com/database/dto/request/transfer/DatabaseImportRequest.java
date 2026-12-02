package com.database.dto.request.transfer;

/**
 * A SQL script to execute against the connected database: either inline ({@code script}) or a
 * {@code .sql} file on local disk ({@code filePath}, desktop app) streamed statement by statement
 * so multi-GB dumps never sit in memory. Exactly one of the two must be provided.
 *
 * <p>When {@code stopOnError} is true execution halts at the first failing statement; otherwise
 * every statement is attempted and per-statement errors are reported back in the response.
 */
public class DatabaseImportRequest {

  public String script;
  public String filePath;
  public boolean stopOnError = true;

  public DatabaseImportRequest() {}
}
