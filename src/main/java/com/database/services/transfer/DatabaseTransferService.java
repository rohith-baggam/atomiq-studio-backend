package com.database.services.transfer;

import com.database.dto.request.transfer.DatabaseExportRequest;
import com.database.dto.request.transfer.DatabaseImportRequest;
import com.database.dto.response.transfer.DatabaseExportResponse;
import com.database.dto.response.transfer.DatabaseImportResponse;
import com.database.model.DbUserEntity;
import com.database.utils.database.DatabaseConnectionUtility;
import com.database.utils.structure.DatabaseStructureUtility;
import com.database.utils.transfer.DatabaseTransferUtility;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.sql.Connection;
import java.sql.SQLException;

@ApplicationScoped
public class DatabaseTransferService {

  @Inject DatabaseConnectionUtility databaseConnectionUtility;
  @Inject DatabaseTransferUtility databaseTransferUtility;
  @Inject DatabaseStructureUtility databaseStructureUtility;

  /** Export only reads, so it can use a pooled connection. */
  public DatabaseExportResponse exportDatabase(
      DbUserEntity dbUserEntity, DatabaseExportRequest request) throws SQLException {
    return databaseConnectionUtility.withConnection(
        dbUserEntity,
        c ->
            databaseTransferUtility.exportDatabase(
                c,
                dbUserEntity.databaseEntity.dbType,
                dbUserEntity.databaseEntity.dbName,
                databaseStructureUtility.userNamespaces(c),
                request));
  }

  /** Import runs user SQL → fresh connection; read-only profiles reject writes server-side. */
  public DatabaseImportResponse importDatabase(
      DbUserEntity dbUserEntity, DatabaseImportRequest request) throws SQLException {
    try (Connection connection = databaseConnectionUtility.getDatabaseConnection(dbUserEntity)) {
      return databaseTransferUtility.importDatabase(
          connection,
          dbUserEntity.databaseEntity.dbType,
          request,
          Boolean.TRUE.equals(dbUserEntity.readOnly));
    }
  }
}
