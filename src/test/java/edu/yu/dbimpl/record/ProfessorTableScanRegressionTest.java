package edu.yu.dbimpl.record;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.Objects;
import java.util.Properties;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import edu.yu.dbimpl.buffer.BufferMgr;
import edu.yu.dbimpl.buffer.BufferMgrBase;
import edu.yu.dbimpl.config.DBConfiguration;
import edu.yu.dbimpl.file.FileMgr;
import edu.yu.dbimpl.file.FileMgrBase;
import edu.yu.dbimpl.log.LogMgr;
import edu.yu.dbimpl.log.LogMgrBase;
import edu.yu.dbimpl.query.Datum;
import edu.yu.dbimpl.tx.TxBase;
import edu.yu.dbimpl.tx.TxMgr;

/** Regression tests that mirror the professor's TableScan expectations. */
public class ProfessorTableScanRegressionTest {

  private static final int BLOCK_SIZE = 400;
  private static final int BUFFER_POOL_SIZE = 8;
  private static final int TX_TIMEOUT_MS = 500;

  private File tempDir;
  private FileMgrBase fileMgr;
  private LogMgrBase logMgr;
  private BufferMgrBase bufferMgr;
  private TxMgr txMgr;

  @BeforeEach
  void setUpInfrastructure() throws IOException {
    Properties props = new Properties();
    props.setProperty(DBConfiguration.DB_STARTUP, Boolean.TRUE.toString());
    DBConfiguration.INSTANCE.setConfiguration(props);

    tempDir = Files.createTempDirectory("prof_table_scan").toFile();
    fileMgr = new FileMgr(tempDir, BLOCK_SIZE);
    logMgr = new LogMgr(fileMgr, "prof_table_scan.log");
    bufferMgr = new BufferMgr(fileMgr, logMgr, BUFFER_POOL_SIZE, TX_TIMEOUT_MS);
    txMgr = new TxMgr(fileMgr, logMgr, bufferMgr, TX_TIMEOUT_MS);
  }

  @AfterEach
  void tearDownInfrastructure() {
    if (txMgr != null) {
      txMgr.resetAllLockState();
    }
    if (tempDir != null && tempDir.exists()) {
      for (File child : Objects.requireNonNullElse(tempDir.listFiles(), new File[0])) {
        if (!child.delete() && child.isDirectory()) {
          deleteDirectory(child);
        }
      }
      tempDir.delete();
    }
  }

  @Test
  void scanGetMissingFieldThrowsIAEProfessorScenario() {
    Schema schema = new Schema();
    schema.addIntField("intField");
    schema.addStringField("stringField", 20);
    schema.addBooleanField("booleanField");
    schema.addDoubleField("doubleField");
    Layout layout = new Layout(schema);

    RID rid;
    TxBase writerTx = txMgr.newTx();
    TableScan writer = new TableScan(writerTx, "prof_missing_field", layout);
    writer.insert();
    writer.setVal("intField", new Datum(1));
    writer.setVal("stringField", new Datum("hello"));
    writer.setVal("booleanField", new Datum(Boolean.TRUE));
    writer.setVal("doubleField", new Datum(2.5));
    rid = writer.getRid();
    writer.close();
    writerTx.commit();

    TxBase readerTx = txMgr.newTx();
    TableScan reader = new TableScan(readerTx, "prof_missing_field", layout);
    reader.moveToRid(rid);
    assertThrows(IllegalArgumentException.class, () -> reader.getVal("missingField"),
        "Expecting IAE when accessing field not in schema");
    reader.close();
    readerTx.commit();
  }

  @Test
  void deleteDoesntAdvanceScanProfessorScenario() {
    Schema schema = new Schema();
    schema.addIntField("intField");
    schema.addStringField("stringField", 20);
    schema.addBooleanField("booleanField");
    schema.addDoubleField("doubleField");
    Layout layout = new Layout(schema);

    TxBase writerTx = txMgr.newTx();
    TableScan scan = new TableScan(writerTx, "prof_delete_advances", layout);
    scan.insert();
    scan.setInt("intField", 0);
    scan.setString("stringField", "record0");
    scan.setBoolean("booleanField", true);
    scan.setDouble("doubleField", 0.0);
    scan.insert();
    scan.setInt("intField", 1);
    scan.setString("stringField", "record1");
    scan.setBoolean("booleanField", true);
    scan.setDouble("doubleField", 1.0);
    scan.close();
    writerTx.commit();

    TxBase readerTx = txMgr.newTx();
    TableScan reader = new TableScan(readerTx, "prof_delete_advances", layout);
    reader.beforeFirst();
    assertEquals(reader.next(), true);
    RID ridBeforeDelete = reader.getRid();
    reader.delete();
    assertDoesNotThrow(reader::getRid, "Deleting should not advance or invalidate the scan");
    assertEquals(ridBeforeDelete, reader.getRid(),
        "RID should remain the same immediately after delete");
    assertTrue(reader.next(), "delete should allow advancing to remaining records");
    assertEquals(1, reader.getInt("intField"));

    reader.close();
    readerTx.commit();
  }

  private static void deleteDirectory(File dir) {
    for (File file : Objects.requireNonNullElse(dir.listFiles(), new File[0])) {
      if (file.isDirectory()) {
        deleteDirectory(file);
      }
      file.delete();
    }
    dir.delete();
  }
}
