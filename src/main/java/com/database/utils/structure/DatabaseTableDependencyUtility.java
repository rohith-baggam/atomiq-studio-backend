package com.database.utils.structure;

import com.database.dto.response.er_diagram.DatabaseErDiagramRelationResponse;
import com.database.dto.response.er_diagram.DatabaseErDiagramResponse;
import com.database.dto.response.er_diagram.DatabaseErDiagramTableFieldQuickResponse;
import com.database.dto.response.er_diagram.DatabaseErDiagramTableResponse;
import com.database.dto.response.structure.DatabaseTableDependentTableResponse;
import com.database.dto.response.structure.DatabaseTableRefResponse;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Foreign-key relationships: per-table dependencies and ER diagrams. Every node and edge carries
 * its schema (MySQL: database) so same-named tables in different schemas stay distinct.
 */
@ApplicationScoped
public class DatabaseTableDependencyUtility {

  @Inject TableLocator tableLocator;
  @Inject DatabaseStructureUtility databaseStructureUtility;

  public DatabaseTableDependentTableResponse getDependencyTablesOnTable(
      Connection connection, String schema, String tableName) throws SQLException {
    ResolvedTable t = tableLocator.resolve(connection, schema, tableName);
    DatabaseMetaData meta = connection.getMetaData();
    Set<DatabaseTableRefResponse> dependentOn = new LinkedHashSet<>();
    Set<DatabaseTableRefResponse> dependentBy = new LinkedHashSet<>();
    if (!t.isView()) {
      try (ResultSet rs = meta.getImportedKeys(t.catalog, t.schema, t.name)) {
        while (rs.next()) dependentOn.add(ref(t.dialect, rs, "PK"));
      }
      try (ResultSet rs = meta.getExportedKeys(t.catalog, t.schema, t.name)) {
        while (rs.next()) dependentBy.add(ref(t.dialect, rs, "FK"));
      }
    }
    return new DatabaseTableDependentTableResponse(
        new ArrayList<>(dependentOn), new ArrayList<>(dependentBy));
  }

  /** Whole database: every user table (views have no FKs) as a node, every FK column as an edge. */
  public DatabaseErDiagramResponse getDbErDiagram(Connection connection) throws SQLException {
    DatabaseMetaData meta = connection.getMetaData();
    SqlDialect dialect = SqlDialect.of(connection);
    List<DatabaseErDiagramTableResponse> tables = new ArrayList<>();
    List<DatabaseErDiagramRelationResponse> relationships = new ArrayList<>();

    for (String ns : databaseStructureUtility.userNamespaces(connection)) {
      String catalog = dialect.namespacesByCatalog() ? ns : null;
      String schema = dialect.namespacesByCatalog() ? null : ns;
      String schemaPattern = TableLocator.escape(meta, schema);

      List<String> tableNames = new ArrayList<>();
      try (ResultSet rs = meta.getTables(catalog, schemaPattern, "%", new String[] {"TABLE"})) {
        while (rs.next()) tableNames.add(rs.getString("TABLE_NAME"));
      }
      // One getColumns call for the whole namespace instead of one per table.
      Map<String, List<String[]>> columnsByTable = new LinkedHashMap<>();
      try (ResultSet rs = meta.getColumns(catalog, schemaPattern, "%", "%")) {
        while (rs.next()) {
          columnsByTable
              .computeIfAbsent(rs.getString("TABLE_NAME"), k -> new ArrayList<>())
              .add(new String[] {rs.getString("COLUMN_NAME"), rs.getString("TYPE_NAME")});
        }
      }

      for (String tableName : tableNames) {
        Set<String> pkCols = new LinkedHashSet<>();
        try (ResultSet rs = meta.getPrimaryKeys(catalog, schema, tableName)) {
          while (rs.next()) pkCols.add(rs.getString("COLUMN_NAME"));
        }
        Set<String> fkCols = new LinkedHashSet<>();
        try (ResultSet rs = meta.getImportedKeys(catalog, schema, tableName)) {
          while (rs.next()) {
            fkCols.add(rs.getString("FKCOLUMN_NAME"));
            relationships.add(relation(dialect, rs));
          }
        }
        List<DatabaseErDiagramTableFieldQuickResponse> fields = new ArrayList<>();
        for (String[] c : columnsByTable.getOrDefault(tableName, List.of())) {
          fields.add(
              new DatabaseErDiagramTableFieldQuickResponse(
                  c[0], c[1], pkCols.contains(c[0]), fkCols.contains(c[0])));
        }
        tables.add(new DatabaseErDiagramTableResponse(ns, tableName, fields));
      }
    }
    return new DatabaseErDiagramResponse(tables, relationships);
  }

  /** One table plus its direct parents and children, and the edges touching it. */
  public DatabaseErDiagramResponse getErDiagramOnTable(
      Connection connection, String schema, String tableName) throws SQLException {
    ResolvedTable focus = tableLocator.resolve(connection, schema, tableName);
    DatabaseMetaData meta = connection.getMetaData();
    SqlDialect dialect = focus.dialect;

    List<DatabaseErDiagramRelationResponse> relationships = new ArrayList<>();
    Map<DatabaseTableRefResponse, Boolean> scope = new LinkedHashMap<>();
    scope.put(new DatabaseTableRefResponse(focus.namespace(), focus.name), true);
    if (!focus.isView()) {
      try (ResultSet rs = meta.getImportedKeys(focus.catalog, focus.schema, focus.name)) {
        while (rs.next()) {
          relationships.add(relation(dialect, rs));
          scope.put(ref(dialect, rs, "PK"), true);
        }
      }
      try (ResultSet rs = meta.getExportedKeys(focus.catalog, focus.schema, focus.name)) {
        while (rs.next()) {
          relationships.add(relation(dialect, rs));
          scope.put(ref(dialect, rs, "FK"), true);
        }
      }
    }
    List<DatabaseErDiagramTableResponse> tables = new ArrayList<>();
    for (DatabaseTableRefResponse r : scope.keySet()) {
      tables.add(buildNode(connection, r.schema, r.table));
    }
    return new DatabaseErDiagramResponse(tables, relationships);
  }

  private DatabaseErDiagramTableResponse buildNode(
      Connection connection, String schema, String tableName) throws SQLException {
    ResolvedTable t = tableLocator.resolve(connection, schema, tableName);
    DatabaseMetaData meta = connection.getMetaData();
    Set<String> pkCols = new LinkedHashSet<>();
    Set<String> fkCols = new LinkedHashSet<>();
    if (!t.isView()) {
      try (ResultSet rs = meta.getPrimaryKeys(t.catalog, t.schema, t.name)) {
        while (rs.next()) pkCols.add(rs.getString("COLUMN_NAME"));
      }
      try (ResultSet rs = meta.getImportedKeys(t.catalog, t.schema, t.name)) {
        while (rs.next()) fkCols.add(rs.getString("FKCOLUMN_NAME"));
      }
    }
    List<DatabaseErDiagramTableFieldQuickResponse> fields = new ArrayList<>();
    try (ResultSet rs = DatabaseStructureUtility.columns(meta, t)) {
      while (rs.next()) {
        String col = rs.getString("COLUMN_NAME");
        fields.add(
            new DatabaseErDiagramTableFieldQuickResponse(
                col, rs.getString("TYPE_NAME"), pkCols.contains(col), fkCols.contains(col)));
      }
    }
    return new DatabaseErDiagramTableResponse(t.namespace(), t.name, fields);
  }

  /** Namespace of the PK side or FK side of an imported/exported-keys row. */
  private static String namespace(SqlDialect dialect, ResultSet rs, String side)
      throws SQLException {
    return dialect.namespacesByCatalog()
        ? rs.getString(side + "TABLE_CAT")
        : rs.getString(side + "TABLE_SCHEM");
  }

  private static DatabaseTableRefResponse ref(SqlDialect dialect, ResultSet rs, String side)
      throws SQLException {
    return new DatabaseTableRefResponse(
        namespace(dialect, rs, side), rs.getString(side + "TABLE_NAME"));
  }

  private static DatabaseErDiagramRelationResponse relation(SqlDialect dialect, ResultSet rs)
      throws SQLException {
    return new DatabaseErDiagramRelationResponse(
        namespace(dialect, rs, "FK"),
        rs.getString("FKTABLE_NAME"),
        rs.getString("FKCOLUMN_NAME"),
        namespace(dialect, rs, "PK"),
        rs.getString("PKTABLE_NAME"),
        rs.getString("PKCOLUMN_NAME"));
  }
}
