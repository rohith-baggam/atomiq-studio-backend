package com.database.services.structure;

import com.database.dto.request.generic.DatabaseDbTableNameGenericRequest;
import com.database.dto.response.er_diagram.DatabaseErDiagramResponse;
import com.database.dto.response.structure.DatabaseTableDependentTableResponse;
import com.database.model.DbUserEntity;
import com.database.utils.database.DatabaseConnectionUtility;
import com.database.utils.structure.DatabaseTableDependencyUtility;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.sql.SQLException;

@ApplicationScoped
public class DatabaseTableDependencyService {

  @Inject DatabaseConnectionUtility databaseConnectionUtility;
  @Inject DatabaseTableDependencyUtility databaseTableDependencyUtility;

  public DatabaseTableDependentTableResponse getDependencyTables(
      DatabaseDbTableNameGenericRequest request, DbUserEntity dbUserEntity) throws SQLException {
    return databaseConnectionUtility.withConnection(
        dbUserEntity,
        c ->
            databaseTableDependencyUtility.getDependencyTablesOnTable(
                c, request.schema, request.tableName));
  }

  public DatabaseErDiagramResponse getDbErDiagram(DbUserEntity dbUserEntity) throws SQLException {
    return databaseConnectionUtility.withConnection(
        dbUserEntity, databaseTableDependencyUtility::getDbErDiagram);
  }

  public DatabaseErDiagramResponse getTableErDiagram(
      DatabaseDbTableNameGenericRequest request, DbUserEntity dbUserEntity) throws SQLException {
    return databaseConnectionUtility.withConnection(
        dbUserEntity,
        c ->
            databaseTableDependencyUtility.getErDiagramOnTable(
                c, request.schema, request.tableName));
  }
}
