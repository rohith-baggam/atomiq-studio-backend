package com.database.utils.base;

import com.database.dto.response.transfer.DatabaseImportResponse;
import com.database.utils.structure.SqlWriteDetector;
import com.database.utils.structure.TableLocator;
import java.io.IOException;
import java.io.Reader;
import java.io.StringReader;
import java.io.UncheckedIOException;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Predicate;
import java.util.stream.Collectors;

/**
 * Dialect-aware JDBC connector for moving a database in and out as a portable SQL script.
 *
 * <p>Concrete subclasses (one per {@code DataBaseType}) supply only what differs between engines —
 * identifier quoting and boolean literals. Export and import both <b>stream</b>: export writes to
 * any {@link Appendable} (a String buffer for the inline preview, a file for downloads) reading
 * rows with a fetch size, and import reads statements one at a time from a {@link Reader}, so
 * multi-GB dumps never sit in memory.
 */
public abstract class DatabaseTransferConnectorBase {

  private static final int FETCH_SIZE = 500;

  protected final Connection connection;

  protected DatabaseTransferConnectorBase(Connection connection) {
    this.connection = connection;
  }

  // --- dialect-specific hooks ------------------------------------------------

  /** Quote an identifier (schema/table/column) for this dialect. */
  public abstract String quoteIdentifier(String identifier);

  /** Human-readable dialect name, used in the export file header. */
  public abstract String dialectName();

  /** Render a boolean literal — Postgres accepts TRUE/FALSE, most others want 1/0. */
  protected String formatBoolean(boolean value) {
    return value ? "TRUE" : "FALSE";
  }

  // --- export ----------------------------------------------------------------

  /** Outcome of an export run. */
  public static final class ExportStats {
    public int tableCount;

    /** True when a row or size cap cut the output short (inline preview only). */
    public boolean truncated;
  }

  /** Thrown internally when an inline preview reaches its size cap. */
  private static final class PreviewFull extends RuntimeException {
    PreviewFull() {
      super(null, null, false, false);
    }
  }

  /**
   * Appendable that stops (via {@link PreviewFull}) once {@code maxChars} are written — keeps the
   * inline preview small even when single rows are huge (a 17 MB "200 rows per table" preview froze
   * the UI on real data).
   */
  private static final class CappedAppendable implements Appendable {
    private final Appendable out;
    private final long maxChars;
    private long written;

    CappedAppendable(Appendable out, long maxChars) {
      this.out = out;
      this.maxChars = maxChars;
    }

    private void count(long n) {
      written += n;
      if (written > maxChars) throw new PreviewFull();
    }

    @Override
    public Appendable append(CharSequence csq) throws IOException {
      out.append(csq);
      count(csq == null ? 4 : csq.length());
      return this;
    }

    @Override
    public Appendable append(CharSequence csq, int start, int end) throws IOException {
      out.append(csq, start, end);
      count(end - start);
      return this;
    }

    @Override
    public Appendable append(char c) throws IOException {
      out.append(c);
      count(1);
      return this;
    }
  }

  /** Number of tables an export with this filter covers (metadata only, cheap). */
  public int countTables(List<String> tableFilter, List<String> namespaces) throws SQLException {
    Set<String> wanted = normaliseFilter(tableFilter);
    int n = 0;
    for (TableRef table : getUserTables(namespaces)) {
      if (matches(wanted, table)) n++;
    }
    return n;
  }

  /**
   * Inline preview: like {@link #export} but stops once {@code maxChars} characters are written
   * (and caps INSERTs per table), appending a note. {@code tableCount} is the full count.
   */
  public ExportStats exportPreview(
      StringBuilder out,
      boolean includeSchema,
      boolean includeData,
      List<String> tableFilter,
      List<String> namespaces,
      int rowCapPerTable,
      long maxChars)
      throws SQLException {
    int total = countTables(tableFilter, namespaces);
    ExportStats stats;
    try {
      stats =
          export(
              new CappedAppendable(out, maxChars),
              includeSchema,
              includeData,
              tableFilter,
              namespaces,
              rowCapPerTable);
    } catch (PreviewFull full) {
      stats = new ExportStats();
      stats.truncated = true;
      // Never end the preview half-way through a statement.
      int lastEnd = out.lastIndexOf(";\n");
      if (lastEnd >= 0) out.setLength(lastEnd + 2);
      out.append("\n\n-- … preview stopped at ")
          .append(maxChars / 1024)
          .append(" KB. Use “Export to file” for the complete dump.\n");
    }
    stats.tableCount = total;
    return stats;
  }

  /**
   * Write CREATE TABLE DDL ({@code includeSchema}) and/or INSERT rows ({@code includeData}) for
   * every user table in {@code namespaces}, optionally filtered by {@code tableFilter} (entries
   * bare {@code orders} or qualified {@code sales.orders}, case-insensitive). {@code
   * rowCapPerTable} &gt; 0 limits INSERTs per table (inline preview); 0 = everything.
   */
  public ExportStats export(
      Appendable out,
      boolean includeSchema,
      boolean includeData,
      List<String> tableFilter,
      List<String> namespaces,
      int rowCapPerTable)
      throws SQLException {
    Set<String> wanted = normaliseFilter(tableFilter);
    ExportStats stats = new ExportStats();
    boolean previousAutoCommit = connection.getAutoCommit();
    try {
      // Postgres only streams a ResultSet (honours fetchSize) inside a transaction.
      if (includeData && previousAutoCommit) connection.setAutoCommit(false);
      for (TableRef table : getUserTables(namespaces)) {
        if (!matches(wanted, table)) continue;
        stats.tableCount++;
        if (includeSchema) {
          out.append(buildCreateTableDdl(table)).append("\n\n");
        }
        if (includeData) {
          if (writeInserts(out, table, rowCapPerTable)) {
            stats.truncated = true;
            out.append("-- … more rows not shown (preview capped at ")
                .append(String.valueOf(rowCapPerTable))
                .append(" per table). Download for the full export.\n");
          }
          out.append("\n");
        }
      }
      return stats;
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    } finally {
      if (includeData && previousAutoCommit) {
        try {
          connection.rollback(); // read-only work; just end the transaction
        } finally {
          connection.setAutoCommit(true);
        }
      }
    }
  }

  protected String buildCreateTableDdl(TableRef table) throws SQLException {
    DatabaseMetaData meta = connection.getMetaData();
    List<String> defs = new ArrayList<>();
    // Read columns in the JDBC spec's physical order; Oracle exposes COLUMN_DEF as a
    // forward-only stream, so reading it out of order throws ORA-17027.
    try (ResultSet rs =
        meta.getColumns(
            table.catalog,
            TableLocator.escape(meta, table.schema),
            TableLocator.escape(meta, table.name),
            "%")) {
      while (rs.next()) {
        String name = rs.getString("COLUMN_NAME");
        String type = rs.getString("TYPE_NAME");
        int size = rs.getInt("COLUMN_SIZE");
        int scale = rs.getInt("DECIMAL_DIGITS");
        boolean notNull = rs.getInt("NULLABLE") == DatabaseMetaData.columnNoNulls;
        String columnDefault = rs.getString("COLUMN_DEF");

        StringBuilder col = new StringBuilder();
        col.append("  ")
            .append(quoteIdentifier(name))
            .append(" ")
            .append(renderType(type, size, scale));
        if (columnDefault != null && !columnDefault.isBlank()) {
          col.append(" DEFAULT ").append(columnDefault);
        }
        if (notNull) col.append(" NOT NULL");
        defs.add(col.toString());
      }
    }

    Map<Short, String> pkBySeq = new TreeMap<>();
    try (ResultSet rs = meta.getPrimaryKeys(table.catalog, table.schema, table.name)) {
      while (rs.next()) pkBySeq.put(rs.getShort("KEY_SEQ"), rs.getString("COLUMN_NAME"));
    }
    if (!pkBySeq.isEmpty()) {
      String cols =
          pkBySeq.values().stream().map(this::quoteIdentifier).collect(Collectors.joining(", "));
      defs.add("  PRIMARY KEY (" + cols + ")");
    }
    return "CREATE TABLE " + qualify(table) + " (\n" + String.join(",\n", defs) + "\n);";
  }

  /** Stream one table's rows as INSERTs. Returns true when {@code cap} cut it short. */
  protected boolean writeInserts(Appendable out, TableRef table, int cap)
      throws SQLException, IOException {
    String qualified = qualify(table);
    try (Statement st = connection.createStatement()) {
      st.setFetchSize(FETCH_SIZE);
      if (cap > 0) st.setMaxRows(cap + 1);
      try (ResultSet rs = st.executeQuery("SELECT * FROM " + qualified)) {
        ResultSetMetaData md = rs.getMetaData();
        int colCount = md.getColumnCount();
        List<String> colNames = new ArrayList<>(colCount);
        for (int i = 1; i <= colCount; i++) colNames.add(quoteIdentifier(md.getColumnLabel(i)));
        String prefix =
            "INSERT INTO " + qualified + " (" + String.join(", ", colNames) + ") VALUES (";
        int written = 0;
        while (rs.next()) {
          if (cap > 0 && written >= cap) return true;
          out.append(prefix);
          for (int i = 1; i <= colCount; i++) {
            if (i > 1) out.append(", ");
            out.append(formatValue(rs.getObject(i)));
          }
          out.append(");\n");
          written++;
        }
      }
    }
    return false;
  }

  /** Render a Java value as a SQL literal. Binary values are not portable and become NULL. */
  protected String formatValue(Object value) {
    if (value == null) return "NULL";
    if (value instanceof Boolean b) return formatBoolean(b);
    if (value instanceof Number) return value.toString();
    if (value instanceof byte[]) return "NULL";
    return "'" + value.toString().replace("'", "''") + "'";
  }

  private String renderType(String type, int size, int scale) {
    String t = type.toLowerCase(Locale.ROOT);
    if (t.contains("char") && size > 0 && size < Integer.MAX_VALUE) {
      return type + "(" + size + ")";
    }
    if ((t.equals("numeric") || t.equals("decimal")) && size > 0) {
      return scale > 0 ? type + "(" + size + ", " + scale + ")" : type + "(" + size + ")";
    }
    return type;
  }

  /** Base tables (not views) of the given namespaces (MySQL: catalogs, others: schemas). */
  protected List<TableRef> getUserTables(List<String> namespaces) throws SQLException {
    List<TableRef> tables = new ArrayList<>();
    DatabaseMetaData meta = connection.getMetaData();
    boolean byCatalog = isCatalogNamespaced();
    for (String ns : namespaces) {
      String catalog = byCatalog ? ns : null;
      String schemaPattern = byCatalog ? null : TableLocator.escape(meta, ns);
      try (ResultSet rs = meta.getTables(catalog, schemaPattern, "%", new String[] {"TABLE"})) {
        while (rs.next()) {
          String schema = rs.getString("TABLE_SCHEM");
          if (TableLocator.isSystemSchema(schema)) continue;
          tables.add(new TableRef(rs.getString("TABLE_CAT"), schema, rs.getString("TABLE_NAME")));
        }
      }
    }
    return tables;
  }

  /** MySQL-style engines namespace by catalog; overridden there. */
  protected boolean isCatalogNamespaced() {
    return false;
  }

  /** The namespace users see for this table (schema, or catalog for MySQL). */
  protected String namespaceOf(TableRef table) {
    return isCatalogNamespaced() ? table.catalog : table.schema;
  }

  protected String qualify(TableRef table) {
    String ns = namespaceOf(table);
    if (ns != null && !ns.isBlank()) {
      return quoteIdentifier(ns) + "." + quoteIdentifier(table.name);
    }
    return quoteIdentifier(table.name);
  }

  private boolean matches(Set<String> wanted, TableRef table) {
    if (wanted.isEmpty()) return true;
    String bare = table.name.toLowerCase(Locale.ROOT);
    String ns = namespaceOf(table);
    String qualified = ns == null ? bare : ns.toLowerCase(Locale.ROOT) + "." + bare;
    return wanted.contains(qualified) || wanted.contains(bare);
  }

  private Set<String> normaliseFilter(List<String> tableFilter) {
    Set<String> wanted = new LinkedHashSet<>();
    if (tableFilter != null) {
      for (String name : tableFilter) {
        if (name != null && !name.isBlank()) wanted.add(name.trim().toLowerCase(Locale.ROOT));
      }
    }
    return wanted;
  }

  // --- import ----------------------------------------------------------------

  public DatabaseImportResponse importFromSql(String script, boolean stopOnError, boolean readOnly)
      throws SQLException {
    return importFromSql(new StringReader(script), stopOnError, readOnly);
  }

  /**
   * Execute a SQL script statement by statement, collecting a per-statement outcome. When {@code
   * stopOnError} is set the first failure halts execution. On a read-only profile any write
   * statement is rejected (and stops the import) before it reaches the database.
   */
  public DatabaseImportResponse importFromSql(Reader script, boolean stopOnError, boolean readOnly)
      throws SQLException {
    DatabaseImportResponse response = new DatabaseImportResponse();
    long start = System.nanoTime();
    int[] index = {0};
    try {
      splitStatements(
          script,
          statement -> {
            index[0]++;
            String preview = preview(statement);
            String write = readOnly ? SqlWriteDetector.firstWriteKeyword(statement) : null;
            if (write != null) {
              response.add(
                  DatabaseImportResponse.StatementResult.ofError(
                      index[0],
                      preview,
                      "Read-only connection: " + write + " is not allowed",
                      null,
                      0));
              response.stoppedOnError = true;
              return false;
            }
            try (Statement st = connection.createStatement()) {
              boolean isResultSet = st.execute(statement);
              int affected = isResultSet ? 0 : st.getUpdateCount();
              response.add(
                  DatabaseImportResponse.StatementResult.ofSuccess(
                      index[0], preview, Math.max(affected, 0)));
              return true;
            } catch (SQLException e) {
              response.add(
                  DatabaseImportResponse.StatementResult.ofError(
                      index[0], preview, e.getMessage(), e.getSQLState(), e.getErrorCode()));
              if (stopOnError) {
                response.stoppedOnError = true;
                return false;
              }
              return true;
            }
          });
    } catch (IOException e) {
      throw new SQLException("Could not read the import script: " + e.getMessage(), e);
    }
    response.durationMs = (System.nanoTime() - start) / 1_000_000;
    return response;
  }

  private String preview(String statement) {
    String flat = statement.replaceAll("\\s+", " ").trim();
    return flat.length() > 120 ? flat.substring(0, 120) + "…" : flat;
  }

  /**
   * Stream a script into statements on top-level semicolons, respecting single/double quoted
   * strings, backtick identifiers, line comments ({@code --}, {@code #}) and block comments. Each
   * statement goes to {@code sink}; returning false stops reading.
   */
  protected void splitStatements(Reader script, Predicate<String> sink) throws IOException {
    StringBuilder current = new StringBuilder();
    boolean inSingle = false;
    boolean inDouble = false;
    boolean inBacktick = false;
    boolean inLineComment = false;
    boolean inBlockComment = false;

    Reader in = script.markSupported() ? script : new java.io.BufferedReader(script, 1 << 16);
    int ci = in.read();
    while (ci != -1) {
      char c = (char) ci;
      int ni = in.read();
      char next = ni == -1 ? '\0' : (char) ni;
      boolean consumedNext = false;

      if (inLineComment) {
        if (c == '\n') {
          inLineComment = false;
          current.append(c);
        }
      } else if (inBlockComment) {
        if (c == '*' && next == '/') {
          inBlockComment = false;
          consumedNext = true;
        }
      } else if (!inSingle && !inDouble && !inBacktick && c == '-' && next == '-') {
        inLineComment = true;
        consumedNext = true;
      } else if (!inSingle && !inDouble && !inBacktick && c == '#') {
        inLineComment = true;
      } else if (!inSingle && !inDouble && !inBacktick && c == '/' && next == '*') {
        inBlockComment = true;
        consumedNext = true;
      } else if (c == ';' && !inSingle && !inDouble && !inBacktick) {
        String statement = current.toString().trim();
        current.setLength(0);
        if (!statement.isEmpty() && !sink.test(statement)) return;
      } else {
        if (c == '\'' && !inDouble && !inBacktick) inSingle = !inSingle;
        else if (c == '"' && !inSingle && !inBacktick) inDouble = !inDouble;
        else if (c == '`' && !inSingle && !inDouble) inBacktick = !inBacktick;
        current.append(c);
      }

      ci = consumedNext ? in.read() : ni;
    }
    String tail = current.toString().trim();
    if (!tail.isEmpty()) sink.test(tail);
  }

  /** Catalog/schema/name triple identifying one table in a dialect-neutral way. */
  protected static class TableRef {
    public final String catalog;
    public final String schema;
    public final String name;

    public TableRef(String catalog, String schema, String name) {
      this.catalog = catalog;
      this.schema = schema;
      this.name = name;
    }
  }
}
