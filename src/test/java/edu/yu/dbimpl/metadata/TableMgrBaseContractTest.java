package edu.yu.dbimpl.metadata;

import static edu.yu.dbimpl.metadata.MetadataTestFixtures.createEnv;
import static edu.yu.dbimpl.metadata.MetadataTestFixtures.deleteDirectory;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.nio.file.Files;
import java.util.HashSet;
import java.util.Set;

import org.junit.jupiter.api.Test;

import edu.yu.dbimpl.record.LayoutBase;
import edu.yu.dbimpl.record.Schema;
import edu.yu.dbimpl.record.SchemaBase;
import edu.yu.dbimpl.record.TableScan;
import edu.yu.dbimpl.tx.TxBase;

/** Regression tests that exercise every behavioral requirement documented in TableMgrBase. */
final class TableMgrBaseContractTest {

  @Test
  void tableCatalogExposesSystemTablesAndTableNameField() throws Exception {
    try (MetadataTestFixtures.DbTestEnv env = createEnv(true)) {
      TableMgr tableMgr = bootstrap(env);

      TxBase tx = env.newTx();
      LayoutBase layout = tableMgr.getLayout(TableMgrBase.TABLE_META_DATA_TABLE, tx);
      assertNotNull(layout, "System table layout must be available");

      TableScan scan = new TableScan(tx, TableMgrBase.TABLE_META_DATA_TABLE, layout);
      scan.beforeFirst();
      Set<String> tableNames = new HashSet<>();
      while (scan.next()) {
        String name = scan.getString(TableMgrBase.TABLE_NAME);
        assertNotNull(name);
        assertTrue(name.length() <= TableMgrBase.MAX_LENGTH_PER_NAME);
        tableNames.add(name);
      }
      scan.close();
      tx.commit();

      assertTrue(tableNames.contains(TableMgrBase.TABLE_META_DATA_TABLE),
          "Catalog must list the table metadata table");
      assertTrue(tableNames.contains(TableMgrBase.FIELD_META_DATA_TABLE),
          "Catalog must list the field metadata table");
    }
  }

  @Test
  void fieldCatalogSupportsTableScanIteration() throws Exception {
    try (MetadataTestFixtures.DbTestEnv env = createEnv(true)) {
      TableMgr tableMgr = bootstrap(env);

      TxBase tx = env.newTx();
      LayoutBase layout = tableMgr.getLayout(TableMgrBase.FIELD_META_DATA_TABLE, tx);
      assertNotNull(layout, "Field metadata layout must be available");

      TableScan scan = new TableScan(tx, TableMgrBase.FIELD_META_DATA_TABLE, layout);
      scan.beforeFirst();
      int rows = 0;
      while (scan.next()) {
        String owningTable = scan.getString(TableMgrBase.TABLE_NAME);
        assertNotNull(owningTable);
        rows++;
      }
      scan.close();
      tx.commit();

      assertTrue(rows > 0, "Field catalog should contain metadata for system tables");
    }
  }

  @Test
  void singletonTableMgrServesMultipleTransactions() throws Exception {
    try (MetadataTestFixtures.DbTestEnv env = createEnv(true)) {
      TableMgr tableMgr = bootstrap(env);
      Schema schema = basicSchema();

      TxBase writer = env.newTx();
      tableMgr.createTable("singleton", schema, writer);
      writer.commit();

      TxBase reader = env.newTx();
      LayoutBase layout = tableMgr.getLayout("singleton", reader);
      reader.commit();

      assertNotNull(layout, "Single TableMgr instance must manage catalog state across txs");
      assertEquals(schema.fields(), layout.schema().fields());
    }
  }

  @Test
  void createTablePersistsMetadataAndLayoutRetrievable() throws Exception {
    try (MetadataTestFixtures.DbTestEnv env = createEnv(true)) {
      TableMgr tableMgr = bootstrap(env);
      String tableName = "users";
      Schema schema = schemaWithAllTypes();

      TxBase tx = env.newTx();
      LayoutBase layout = tableMgr.createTable(tableName, schema, tx);
      assertNotNull(layout);
      assertEquals(schema.fields(), layout.schema().fields());

      int tblcatMatches = countMatchingRows(tableMgr, tx, TableMgrBase.TABLE_META_DATA_TABLE, tableName);
      int fldcatMatches = countMatchingRows(tableMgr, tx, TableMgrBase.FIELD_META_DATA_TABLE, tableName);
      tx.commit();

      assertEquals(1, tblcatMatches, "Table catalog must store one record per table");
      assertEquals(schema.fields().size(), fldcatMatches,
          "Field catalog must store metadata for each field");
    }
  }

  @Test
  void createTableDoesNotRequirePhysicalTableFile() throws Exception {
    try (MetadataTestFixtures.DbTestEnv env = createEnv(true)) {
      TableMgr tableMgr = bootstrap(env);
      String tableName = "logicalOnly";

      TxBase tx = env.newTx();
      tableMgr.createTable(tableName, basicSchema(), tx);
      assertEquals(0, tx.size(tableFileName(tableName)),
          "Metadata creation must not require data file creation");
      tx.commit();
    }
  }

  @Test
  void createTableRejectsDuplicateNames() throws Exception {
    try (MetadataTestFixtures.DbTestEnv env = createEnv(true)) {
      TableMgr tableMgr = bootstrap(env);
      Schema schema = basicSchema();

      TxBase tx = env.newTx();
      tableMgr.createTable("dupe", schema, tx);
      tx.commit();

      TxBase dupTx = env.newTx();
      assertThrows(IllegalArgumentException.class,
          () -> tableMgr.createTable("dupe", schema, dupTx),
          "Catalog must reject duplicate table names");
      dupTx.rollback();
    }
  }

  @Test
  void createTableRejectsOverlongTableNames() throws Exception {
    try (MetadataTestFixtures.DbTestEnv env = createEnv(true)) {
      TableMgr tableMgr = bootstrap(env);
      Schema schema = basicSchema();
      String longName = generateName(TableMgrBase.MAX_LENGTH_PER_NAME + 1);

      TxBase tx = env.newTx();
      assertThrows(IllegalArgumentException.class,
          () -> tableMgr.createTable(longName, schema, tx),
          "Table names longer than MAX_LENGTH_PER_NAME need not be supported");
      tx.rollback();
    }
  }

  @Test
  void createTableRejectsOverlongFieldNames() throws Exception {
    try (MetadataTestFixtures.DbTestEnv env = createEnv(true)) {
      TableMgr tableMgr = bootstrap(env);
      Schema schema = new Schema();
      schema.addStringField(generateName(TableMgrBase.MAX_LENGTH_PER_NAME + 1), 10);

      TxBase tx = env.newTx();
      assertThrows(IllegalArgumentException.class,
          () -> tableMgr.createTable("valid", schema, tx),
          "Field names longer than MAX_LENGTH_PER_NAME need not be supported");
      tx.rollback();
    }
  }

  @Test
  void getLayoutReturnsNullForUnknownTable() throws Exception {
    try (MetadataTestFixtures.DbTestEnv env = createEnv(true)) {
      TableMgr tableMgr = bootstrap(env);

      TxBase tx = env.newTx();
      assertNull(tableMgr.getLayout("missing", tx),
          "Requesting layout for non-existent table must return null");
      tx.commit();
    }
  }

  @Test
  void replaceReturnsPreviousMetadataAndPersistsNewSchema() throws Exception {
    try (MetadataTestFixtures.DbTestEnv env = createEnv(true)) {
      TableMgr tableMgr = bootstrap(env);
      String tableName = "mutable";

      TxBase createTx = env.newTx();
      Schema schemaV1 = basicSchema();
      LayoutBase original = tableMgr.createTable(tableName, schemaV1, createTx);
      createTx.commit();

      Schema schemaV2 = new Schema();
      schemaV2.addIntField("id");
      schemaV2.addStringField("newField", 8);

      TxBase replaceTx = env.newTx();
      LayoutBase replaced = tableMgr.replace(tableName, schemaV2, replaceTx);
      LayoutBase newLayout = tableMgr.getLayout(tableName, replaceTx);
      replaceTx.commit();

      assertEquals(original, replaced, "replace must return previous metadata");
      assertEquals(schemaV2.fields(), newLayout.schema().fields(),
          "replace must persist new schema information");
    }
  }

  @Test
  void replaceWithNullSchemaDeletesMetadata() throws Exception {
    try (MetadataTestFixtures.DbTestEnv env = createEnv(true)) {
      TableMgr tableMgr = bootstrap(env);
      String tableName = "deletable";

      TxBase createTx = env.newTx();
      LayoutBase original = tableMgr.createTable(tableName, basicSchema(), createTx);
      createTx.commit();

      TxBase deleteTx = env.newTx();
      LayoutBase removed = tableMgr.replace(tableName, null, deleteTx);
      deleteTx.commit();
      assertEquals(original, removed);

      TxBase verifyTx = env.newTx();
      assertNull(tableMgr.getLayout(tableName, verifyTx),
          "replace with null schema must delete metadata");
      verifyTx.commit();
    }
  }

  @Test
  void replaceUnknownTableThrows() throws Exception {
    try (MetadataTestFixtures.DbTestEnv env = createEnv(true)) {
      TableMgr tableMgr = bootstrap(env);
      Schema schema = basicSchema();

      TxBase tx = env.newTx();
      assertThrows(IllegalArgumentException.class,
          () -> tableMgr.replace("missing", schema, tx),
          "Replacing metadata for unknown table must throw");
      tx.rollback();
    }
  }

  @Test
  void tableMgrLoadsPersistedCatalogWhenDbIsNotStartup() throws Exception {
    File sharedDir = Files.createTempDirectory("table_mgr_restart").toFile();
    try {
      try (MetadataTestFixtures.DbTestEnv env = MetadataTestFixtures.createEnv(true, sharedDir, false)) {
        TableMgr tableMgr = bootstrap(env);
        TxBase tx = env.newTx();
        tableMgr.createTable("persisted", basicSchema(), tx);
        tx.commit();
      }

      try (MetadataTestFixtures.DbTestEnv env = MetadataTestFixtures.createEnv(false, sharedDir, true)) {
        TxBase bootstrapTx = env.newTx();
        TableMgr tableMgr = new TableMgr(bootstrapTx);
        bootstrapTx.commit();

        TxBase verifyTx = env.newTx();
        LayoutBase layout = tableMgr.getLayout("persisted", verifyTx);
        verifyTx.commit();

        assertNotNull(layout,
            "Existing metadata must be loaded before servicing client requests");
      }
    } finally {
      deleteDirectory(sharedDir);
    }
  }

  private static int countMatchingRows(TableMgr tableMgr, TxBase tx, String catalogTable, String targetName) {
    LayoutBase layout = tableMgr.getLayout(catalogTable, tx);
    TableScan scan = new TableScan(tx, catalogTable, layout);
    scan.beforeFirst();
    int count = 0;
    while (scan.next()) {
      if (targetName.equals(scan.getString(TableMgrBase.TABLE_NAME))) {
        count++;
      }
    }
    scan.close();
    return count;
  }

  private static TableMgr bootstrap(MetadataTestFixtures.DbTestEnv env) {
    TxBase tx = env.newTx();
    TableMgr tableMgr = new TableMgr(tx);
    tx.commit();
    return tableMgr;
  }

  private static Schema basicSchema() {
    Schema schema = new Schema();
    schema.addIntField("id");
    schema.addStringField("name", 12);
    return schema;
  }

  private static Schema schemaWithAllTypes() {
    Schema schema = new Schema();
    schema.addIntField("id");
    schema.addStringField("name", 20);
    schema.addBooleanField("active");
    schema.addDoubleField("score");
    return schema;
  }

  private static String generateName(int length) {
    StringBuilder sb = new StringBuilder(length);
    for (int i = 0; i < length; i++) {
      sb.append('N');
    }
    return sb.toString();
  }

  private static String tableFileName(String tableName) {
    return tableName.endsWith(".tbl") ? tableName : tableName + ".tbl";
  }

}
