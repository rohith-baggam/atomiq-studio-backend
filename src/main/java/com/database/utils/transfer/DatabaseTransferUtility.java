package com.database.utils.transfer;

import com.database.dto.request.transfer.DatabaseExportRequest;
import com.database.dto.request.transfer.DatabaseImportRequest;
import com.database.dto.response.transfer.DatabaseExportResponse;
import com.database.dto.response.transfer.DatabaseImportResponse;
import com.database.utils.base.DatabaseTransferConnectorBase;
import com.database.utils.base.transfer.DatabaseMssqlTransfer;
import com.database.utils.base.transfer.DatabaseMySqlTransfer;
import com.database.utils.base.transfer.DatabaseOracleTransfer;
import com.database.utils.base.transfer.DatabasePostgresTransfer;
import com.shared.enums.DataBaseType;
import com.shared.exceptions.ValidationException;
import jakarta.enterprise.context.ApplicationScoped;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.Reader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;

/**
 * Picks the right {@link DatabaseTransferConnectorBase} for a connection's dialect and drives the
 * import / export flows on top of it — inline (small, shown in the UI) or streamed to/from a local
 * {@code .sql} file the user picked in a native dialog (desktop app).
 */
@ApplicationScoped
public class DatabaseTransferUtility {

  /** INSERTs per table in an inline export preview; downloads stream everything. */
  static final int INLINE_ROWS_PER_TABLE = 200;

  /** Size cap of an inline export preview (~1 MB); downloads stream everything. */
  static final long INLINE_MAX_CHARS = 1_000_000;

  public DatabaseTransferConnectorBase getConnector(Connection connection, DataBaseType dbType) {
    if (dbType == null) {
      throw new ValidationException("Unknown database type");
    }
    return switch (dbType) {
      case POSTGRES -> new DatabasePostgresTransfer(connection);
      case MYSQL -> new DatabaseMySqlTransfer(connection);
      case MSSQL -> new DatabaseMssqlTransfer(connection);
      case ORACLE -> new DatabaseOracleTransfer(connection);
    };
  }

  public DatabaseExportResponse exportDatabase(
      Connection connection,
      DataBaseType dbType,
      String dbName,
      List<String> namespaces,
      DatabaseExportRequest request)
      throws SQLException {
    if (!request.includeSchema && !request.includeData) {
      throw new ValidationException("Choose schema, data, or both to export");
    }
    DatabaseTransferConnectorBase connector = this.getConnector(connection, dbType);
    String generatedAt = OffsetDateTime.now().format(DateTimeFormatter.ISO_OFFSET_DATE_TIME);
    String header =
        "-- "
            + connector.dialectName()
            + " export of \""
            + dbName
            + "\" generated at "
            + generatedAt
            + "\n\n";

    DatabaseExportResponse response = new DatabaseExportResponse();
    response.fileName = dbName + "_export_" + OffsetDateTime.now().toEpochSecond() + ".sql";
    response.includeData = request.includeData;
    response.includeSchema = request.includeSchema;
    response.generatedAt = generatedAt;

    if (request.filePath != null && !request.filePath.isBlank()) {
      Path target = validateSqlPath(request.filePath, false);
      DatabaseTransferConnectorBase.ExportStats stats;
      try (BufferedWriter out = Files.newBufferedWriter(target, StandardCharsets.UTF_8)) {
        out.write(header);
        stats =
            connector.export(
                out, request.includeSchema, request.includeData, request.tableNames, namespaces, 0);
      } catch (IOException | UncheckedIOException e) {
        deleteQuietly(target);
        throw new ValidationException("Could not write " + target + ": " + e.getMessage());
      } catch (SQLException | RuntimeException e) {
        deleteQuietly(target); // never leave a half-written dump behind
        throw e;
      }
      response.filePath = target.toString();
      response.fileName = target.getFileName().toString();
      response.tableCount = stats.tableCount;
      try {
        response.byteCount = Files.size(target);
      } catch (IOException e) {
        response.byteCount = null;
      }
      return response;
    }

    StringBuilder sql = new StringBuilder(header);
    DatabaseTransferConnectorBase.ExportStats stats =
        connector.exportPreview(
            sql,
            request.includeSchema,
            request.includeData,
            request.tableNames,
            namespaces,
            INLINE_ROWS_PER_TABLE,
            INLINE_MAX_CHARS);
    response.sql = sql.toString();
    response.tableCount = stats.tableCount;
    response.truncated = stats.truncated;
    return response;
  }

  public DatabaseImportResponse importDatabase(
      Connection connection, DataBaseType dbType, DatabaseImportRequest request, boolean readOnly)
      throws SQLException {
    boolean hasScript = request.script != null && !request.script.isBlank();
    boolean hasFile = request.filePath != null && !request.filePath.isBlank();
    if (hasScript == hasFile) {
      throw new ValidationException("Provide either a script or a .sql file path");
    }
    DatabaseTransferConnectorBase connector = this.getConnector(connection, dbType);
    if (hasScript) {
      return connector.importFromSql(request.script, request.stopOnError, readOnly);
    }
    Path source = validateSqlPath(request.filePath, true);
    try (Reader reader = Files.newBufferedReader(source, StandardCharsets.UTF_8)) {
      return connector.importFromSql(reader, request.stopOnError, readOnly);
    } catch (IOException e) {
      throw new ValidationException("Could not read " + source + ": " + e.getMessage());
    }
  }

  /**
   * Only absolute {@code .sql} paths: the path comes from the desktop app's native dialog, and the
   * extension check keeps this endpoint from being usable to read or overwrite arbitrary files.
   */
  static Path validateSqlPath(String raw, boolean mustExist) {
    Path path = Path.of(raw).normalize();
    if (!path.isAbsolute()) {
      throw new ValidationException("File path must be absolute");
    }
    String name = path.getFileName() == null ? "" : path.getFileName().toString();
    if (!name.toLowerCase(Locale.ROOT).endsWith(".sql")) {
      throw new ValidationException("Only .sql files can be imported or exported");
    }
    if (mustExist) {
      if (!Files.isRegularFile(path) || !Files.isReadable(path)) {
        throw new ValidationException("File not found or not readable: " + path);
      }
    } else {
      Path parent = path.getParent();
      if (parent == null || !Files.isDirectory(parent)) {
        throw new ValidationException("Folder does not exist: " + parent);
      }
    }
    return path;
  }

  private static void deleteQuietly(Path p) {
    try {
      Files.deleteIfExists(p);
    } catch (IOException ignored) {
      // best effort
    }
  }
}
