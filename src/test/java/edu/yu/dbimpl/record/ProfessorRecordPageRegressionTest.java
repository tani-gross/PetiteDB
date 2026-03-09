package edu.yu.dbimpl.record;

import static org.junit.jupiter.api.Assertions.assertThrows;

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
import edu.yu.dbimpl.file.BlockIdBase;
import edu.yu.dbimpl.file.FileMgr;
import edu.yu.dbimpl.file.FileMgrBase;
import edu.yu.dbimpl.log.LogMgr;
import edu.yu.dbimpl.log.LogMgrBase;
import edu.yu.dbimpl.tx.TxBase;
import edu.yu.dbimpl.tx.TxMgr;

/** Regression tests mirroring the professor's RecordPage scenarios. */
public class ProfessorRecordPageRegressionTest {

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

    tempDir = Files.createTempDirectory("prof_record_page").toFile();
    fileMgr = new FileMgr(tempDir, BLOCK_SIZE);
    logMgr = new LogMgr(fileMgr, "prof_record_page.log");
    bufferMgr = new BufferMgr(fileMgr, logMgr, BUFFER_POOL_SIZE, TX_TIMEOUT_MS);
    txMgr = new TxMgr(fileMgr, logMgr, bufferMgr, TX_TIMEOUT_MS);
  }

  @AfterEach
  void tearDownInfrastructure() {
    if (txMgr != null) {
      txMgr.resetAllLockState();
    }
    if (tempDir != null && tempDir.exists()) {
      deleteDirectory(tempDir);
    }
  }

  @Test
  void stringMustFitIntoRecordProfessorScenario() {
    Schema schema = new Schema();
    schema.addStringField("stringField", 9);
    Layout layout = new Layout(schema);

    TxBase tx = txMgr.newTx();
    BlockIdBase block = tx.append("temp_testfile");
    RecordPage page = new RecordPage(tx, block, layout);
    page.format();
    int slot = page.insertAfter(RecordPageBase.BEFORE_FIRST_SLOT);

    assertThrows(IllegalArgumentException.class,
        () -> page.setString(slot, "stringField", "0123456789"));

    tx.unpin(block);
    tx.commit();
  }

  private static void deleteDirectory(File dir) {
    for (File child : Objects.requireNonNullElse(dir.listFiles(), new File[0])) {
      if (child.isDirectory()) {
        deleteDirectory(child);
      }
      child.delete();
    }
    dir.delete();
  }
}
