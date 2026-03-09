package edu.yu.dbimpl.metadata;

import static edu.yu.dbimpl.metadata.MetadataTestFixtures.createEnv;
import static edu.yu.dbimpl.metadata.MetadataTestFixtures.deleteDirectory;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import java.io.File;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import edu.yu.dbimpl.record.LayoutBase;
import edu.yu.dbimpl.record.Schema;
import edu.yu.dbimpl.record.SchemaBase;
import edu.yu.dbimpl.record.TableScan;
import edu.yu.dbimpl.tx.TxBase;

/** Integration tests that mimic the sample metadata demo flows and end-to-end usage. */
final class TableMgrIntegrationTest {

  private static final String DEMO_TABLE = "TDemo";
  private static final String FIELD_A = "A";
  private static final String FIELD_B = "B";
  private static final int FIELD_B_LEN = 12;
  private static final int DEMO_RECORDS = 50;

  @Test
  void sampleMetadataDemoFlowHandlesStartupAndRestart() throws Exception {
    File sharedDir = Files.createTempDirectory("sample_metadata_demo_flow").toFile();
    try {
      runSampleDemoFlow(sharedDir, true);
      int read = runSampleDemoFlow(sharedDir, false);
      assertEquals(DEMO_RECORDS, read, "Restart run must observe all previously written demo rows");
    } finally {
      deleteDirectory(sharedDir);
    }
  }

  @Test
  void tableMetadataAndDataPersistAcrossRestart() throws Exception {
    File sharedDir = Files.createTempDirectory("table_end_to_end").toFile();
    try {
      List<String> names = new ArrayList<>();
      names.add("alice");
      names.add("bob");
      names.add("carol");
      names.add("dave");

      Schema schema = new Schema();
      schema.addIntField("id");
      schema.addStringField("name", 20);

      try (MetadataTestFixtures.DbTestEnv env = createEnv(true, sharedDir, false)) {
        TxBase tx = env.newTx();
        TableMgr tableMgr = new TableMgr(tx);
        LayoutBase layout = tableMgr.createTable("people", schema, tx);
        TableScan scan = new TableScan(tx, "people", layout);
        for (int i = 0; i < names.size(); i++) {
          scan.insert();
          scan.setInt("id", i);
          scan.setString("name", names.get(i));
        }
        scan.close();
        tx.commit();
      }

      try (MetadataTestFixtures.DbTestEnv env = createEnv(false, sharedDir, true)) {
        TxBase tx = env.newTx();
        TableMgr tableMgr = new TableMgr(tx);
        LayoutBase layout = tableMgr.getLayout("people", tx);
        assertNotNull(layout, "Restart must load table metadata");
        assertEquals(schema.fields(), layout.schema().fields(), "Schema should persist across restart");

        TableScan scan = new TableScan(tx, "people", layout);
        scan.beforeFirst();
        int read = 0;
        while (scan.next()) {
          assertEquals(read, scan.getInt("id"));
          assertEquals(names.get(read), scan.getString("name"));
          read++;
        }
        scan.close();
        tx.commit();

        assertEquals(names.size(), read, "All inserted rows must remain accessible after restart");
      }
    } finally {
      deleteDirectory(sharedDir);
    }
  }

  private static Schema demoSchema() {
    Schema schema = new Schema();
    schema.addIntField(FIELD_A);
    schema.addStringField(FIELD_B, FIELD_B_LEN);
    return schema;
  }

  private static int runSampleDemoFlow(File dbDir, boolean startup) throws Exception {
    try (MetadataTestFixtures.DbTestEnv env = createEnv(startup, dbDir, false)) {
      TxBase tx = env.newTx();
      TableMgr tableMgr = new TableMgr(tx);
      Schema schema = demoSchema();
      LayoutBase layout;
      if (startup) {
        layout = tableMgr.createTable(DEMO_TABLE, schema, tx);
        writeDemoRecords(tx, layout);
        tx.commit();
        return DEMO_RECORDS;
      }

      layout = tableMgr.getLayout(DEMO_TABLE, tx);
      assertNotNull(layout, "Restart must see existing demo table");
      assertEquals(schema.fields(), layout.schema().fields(), "Layout schema should match demo schema");
      int read = readDemoRecords(tx, layout);
      tx.commit();
      return read;
    }
  }

  private static void writeDemoRecords(TxBase tx, LayoutBase layout) {
    TableScan scan = new TableScan(tx, DEMO_TABLE, layout);
    for (int i = 0; i < DEMO_RECORDS; i++) {
      scan.insert();
      scan.setInt(FIELD_A, i);
      scan.setString(FIELD_B, "record" + i);
    }
    scan.close();
  }

  private static int readDemoRecords(TxBase tx, LayoutBase layout) {
    TableScan scan = new TableScan(tx, DEMO_TABLE, layout);
    scan.beforeFirst();
    int read = 0;
    while (scan.next()) {
      assertEquals(read, scan.getInt(FIELD_A));
      assertEquals("record" + read, scan.getString(FIELD_B));
      read++;
    }
    scan.close();
    return read;
  }
}
