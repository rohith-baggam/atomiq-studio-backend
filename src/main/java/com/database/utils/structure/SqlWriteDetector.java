package com.database.utils.structure;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Server-side twin of the frontend's {@code sqlPermissions.findWriteStatements}: detects statements
 * that write (DML / DDL / admin). Used to enforce read-only profiles on the backend so the
 * guarantee no longer depends on every UI path remembering to check (Import didn't). Best-effort
 * static analysis, not a parser; backed up by {@code Connection.setReadOnly(true)}.
 */
public final class SqlWriteDetector {
  private SqlWriteDetector() {}

  private static final Set<String> WRITE_STARTERS =
      Set.of(
          "INSERT",
          "UPDATE",
          "DELETE",
          "MERGE",
          "UPSERT",
          "REPLACE",
          "CREATE",
          "ALTER",
          "DROP",
          "TRUNCATE",
          "RENAME",
          "GRANT",
          "REVOKE",
          "COMMENT",
          "CALL",
          "EXEC",
          "EXECUTE",
          "COPY",
          "IMPORT",
          "LOAD",
          "VACUUM",
          "REINDEX",
          "CLUSTER",
          "REFRESH");

  private static final Pattern FIRST_WORD = Pattern.compile("[A-Za-z]+");
  private static final Pattern CTE_WRITE =
      Pattern.compile("\\b(INSERT|UPDATE|DELETE|MERGE)\\b", Pattern.CASE_INSENSITIVE);
  private static final Pattern SELECT_INTO =
      Pattern.compile("\\bINTO\\b", Pattern.CASE_INSENSITIVE);

  /** Leading keyword of the first write statement in {@code sql}, or null if it only reads. */
  public static String firstWriteKeyword(String sql) {
    List<String> found = writeKeywords(sql);
    return found.isEmpty() ? null : found.get(0);
  }

  public static List<String> writeKeywords(String sql) {
    List<String> out = new ArrayList<>();
    if (sql == null) return out;
    String cleaned =
        sql.replaceAll("--[^\\n]*", " ")
            .replaceAll("(?s)/\\*.*?\\*/", " ")
            .replaceAll("'(?:[^']|'')*'", "''")
            .replaceAll("\"(?:[^\"]|\"\")*\"", "\"\"")
            .replaceAll("`[^`]*`", "``");
    for (String raw : cleaned.split(";")) {
      String stmt = raw.trim();
      if (stmt.isEmpty()) continue;
      Matcher m = FIRST_WORD.matcher(stmt);
      if (!m.find()) continue;
      String first = m.group().toUpperCase(Locale.ROOT);
      String keyword = WRITE_STARTERS.contains(first) ? first : null;
      if (keyword == null && first.equals("WITH")) {
        Matcher w = CTE_WRITE.matcher(stmt);
        if (w.find()) keyword = w.group(1).toUpperCase(Locale.ROOT);
      }
      if (keyword == null && first.equals("SELECT") && SELECT_INTO.matcher(stmt).find()) {
        keyword = "SELECT INTO";
      }
      if (keyword != null) out.add(keyword);
    }
    return out;
  }
}
