package com.database.services.structure;

import com.database.dto.request.generic.DatabaseDbTableNameGenericRequest;
import com.database.dto.request.info.DatabaseDbRunQueryRequest;
import com.database.dto.request.info.DatabaseDbTableDataRequest;
import com.database.dto.request.info.table_properties.DatabaseTableDetailResponse;
import com.database.dto.response.info.DatabaseTableFieldsHelperListResponse;
import com.database.dto.response.structure.DatabaseSchemaTableListResponse;
import com.database.dto.response.structure.DatabaseTableDataResponse;
import com.database.dto.response.structure.DatabaseTablePropertiesColumnResource;
import com.database.dto.response.structure.run_query.DatabaseQueryResultResponse;
import com.database.model.DbUserEntity;
import com.database.utils.database.DatabaseConnectionUtility;
import com.database.utils.structure.DatabaseQueryExecutionUtility;
import com.database.utils.structure.DatabaseStructureUtility;
import com.database.utils.structure.DatabaseTableDependencyUtility;
import com.database.utils.structure.SqlWriteDetector;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;

@ApplicationScoped
public class DatabaseTableStructureService {

  @Inject DatabaseConnectionUtility databaseConnectionUtility;
  @Inject DatabaseStructureUtility databaseStructureUtility;
  @Inject DatabaseTableDependencyUtility databaseTableDependencyUtility;
  @Inject DatabaseQueryExecutionUtility databaseQueryExecutionUtility;

  public List<DatabaseSchemaTableListResponse> getDatabaseTableList(DbUserEntity dbUserEntity)
      throws SQLException {
    return databaseConnectionUtility.withConnection(
        dbUserEntity, databaseStructureUtility::getDatabaseTableList);
  }

  public List<DatabaseTablePropertiesColumnResource> getDatabaseFieldProperties(
      DbUserEntity dbUserEntity, DatabaseDbTableNameGenericRequest request) throws SQLException {
    return databaseConnectionUtility.withConnection(
        dbUserEntity,
        c ->
            databaseStructureUtility.getDatabaseTableColumnPropertyDetails(
                c, request.schema, request.tableName));
  }

  public DatabaseTableDataResponse getDbTabledata(
      DbUserEntity dbUserEntity, DatabaseDbTableDataRequest request) throws SQLException {
    return databaseConnectionUtility.withConnection(
        dbUserEntity, c -> databaseStructureUtility.getDbTabledata(c, request));
  }

  public DatabaseTableDetailResponse getDbTableDetails(
      DbUserEntity dbUserEntity, DatabaseDbTableNameGenericRequest request) throws SQLException {
    return databaseConnectionUtility.withConnection(
        dbUserEntity,
        c ->
            databaseStructureUtility.getDbTableDetails(
                c,
                request.schema,
                request.tableName,
                databaseTableDependencyUtility.getDependencyTablesOnTable(
                    c, request.schema, request.tableName)));
  }

  public List<DatabaseTableFieldsHelperListResponse> tableFieldHelperList(
      DbUserEntity dbUserEntity, DatabaseDbTableNameGenericRequest request) throws SQLException {
    return databaseConnectionUtility.withConnection(
        dbUserEntity,
        c -> databaseStructureUtility.tableFieldHelperList(c, request.schema, request.tableName));
  }

  /**
   * Arbitrary user SQL → always a FRESH connection (never pooled: it may leave session state
   * behind). Read-only profiles are enforced here too, not just in the UI: write statements are
   * rejected before reaching the database, and the connection itself is opened read-only.
   */
  public List<DatabaseQueryResultResponse> runQuery(
      DbUserEntity dbUserEntity, DatabaseDbRunQueryRequest request) throws SQLException {
    if (Boolean.TRUE.equals(dbUserEntity.readOnly)) {
      String write = SqlWriteDetector.firstWriteKeyword(request.query);
      if (write != null) {
        return List.of(
            DatabaseQueryResultResponse.ofError(
                "Read-only connection: " + write + " is not allowed", null, 0));
      }
    }
    try (Connection connection = databaseConnectionUtility.getDatabaseConnection(dbUserEntity)) {
      return databaseQueryExecutionUtility.runQuery(connection, request);
    }
  }
}
