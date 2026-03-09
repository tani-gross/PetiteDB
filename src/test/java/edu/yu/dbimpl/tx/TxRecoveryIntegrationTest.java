package edu.yu.dbimpl.tx;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.Properties;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import edu.yu.dbimpl.buffer.BufferMgr;
import edu.yu.dbimpl.buffer.BufferMgrBase.EvictionPolicy;
import edu.yu.dbimpl.config.DBConfiguration;
import edu.yu.dbimpl.file.BlockId;
import edu.yu.dbimpl.file.BlockIdBase;
import edu.yu.dbimpl.file.FileMgr;
import edu.yu.dbimpl.file.Page;
import edu.yu.dbimpl.file.PageBase;
import edu.yu.dbimpl.log.LogMgr;
import edu.yu.dbimpl.tx.TxBase;

/**
 * Integration test that mirrors the professor's rmMicroRecoveryTest: phase 1
 * seeds two blocks plus loser tx log records, phase 2 restarts the system and
 * verifies recovery restores the committed values.
 */
final class TxRecoveryIntegrationTest {

  private static final int BLOCK_SIZE = 4096;
  private static final int BUFFER_POOL_SIZE = 8;
  private static final int MAX_WAIT_MS = 250;
  private static final String LOG_FILE = "rm-integration.log";
  private static final String DATA_FILE = "recovery_micro.data";

  private static final int[] INT_OFFSETS = {0, 4, 8, 12, 16, 20};
  private static final int[] INT_VALUES = {0, 4, 8, 12, 16, 20};
  private static final int BOOLEAN_OFFSET = 100;
  private static final int DOUBLE_OFFSET = 120;
  private static final int STRING_OFFSET = 30;
  private static final int BYTES_OFFSET = 182;
  private static final double DOUBLE_VALUE = 1.4142d;

  private File tempDir;

  @AfterEach
  void cleanup() {
    if (tempDir != null && tempDir.exists()) {
      for (File f : tempDir.listFiles()) {
        f.delete();
      }
      tempDir.delete();
    }
  }

  @Test
  void rmMicroRecoveryScenarioRestoresCommittedState() throws IOException {
    tempDir = Files.createTempDirectory("petitedb_rm_recovery").toFile();
    runInitializationPhase();
    runRecoveryPhase();
  }

  private void runInitializationPhase() {
    configureDbStartup(true);

    FileMgr fileMgr = new FileMgr(tempDir, BLOCK_SIZE);
    LogMgr logMgr = new LogMgr(fileMgr, LOG_FILE);
    BufferMgr bufferMgr =
        new BufferMgr(fileMgr, logMgr, BUFFER_POOL_SIZE, MAX_WAIT_MS, EvictionPolicy.NAIVE);
    TxMgr txMgr = new TxMgr(fileMgr, logMgr, bufferMgr, MAX_WAIT_MS);

    BlockIdBase blk0 = fileMgr.append(DATA_FILE);
    BlockIdBase blk1 = fileMgr.append(DATA_FILE);

    Tx tx1 = (Tx) txMgr.newTx();
    Tx tx2 = (Tx) txMgr.newTx();
    Tx tx3 = null;
    Tx tx4 = null;
    try {
      tx1.pin(blk0);
      tx2.pin(blk1);
      seedBlock(tx1, blk0, true, "abc", new byte[] {7, 13, 42});
      seedBlock(tx2, blk1, false, "def", new byte[] {42, 13, 7});
      tx1.unpin(blk0);
      tx2.unpin(blk1);
      tx1.commit();
      tx2.commit();

      tx3 = (Tx) txMgr.newTx();
      tx3.pin(blk0);
      overwriteBlock(tx3, blk0, 100, false, DOUBLE_VALUE + 100, "rolled-back", new byte[] {1, 2, 3});
      tx3.unpin(blk0);
      tx3.rollback(); // Explicit loser

      tx4 = (Tx) txMgr.newTx();
      tx4.pin(blk1);
      overwriteBlock(tx4, blk1, 200, true, DOUBLE_VALUE + 200, "crashed", new byte[] {4, 5, 6});
      tx4.unpin(blk1);
      bufferMgr.flushAll(tx4.txnum()); // Force loser changes to disk/log
      // Intentionally skip commit/rollback to simulate crash before completion.
    } finally {
      safeRollback(tx1);
      safeRollback(tx2);
      safeRollback(tx3);
      // tx4 intentionally left ACTIVE
    }

    txMgr.resetAllLockState(); // crash drops lock table
  }

  private void runRecoveryPhase() {
    configureDbStartup(false);

    FileMgr fileMgr = new FileMgr(tempDir, BLOCK_SIZE);
    LogMgr logMgr = new LogMgr(fileMgr, LOG_FILE);
    BufferMgr bufferMgr =
        new BufferMgr(fileMgr, logMgr, BUFFER_POOL_SIZE, MAX_WAIT_MS, EvictionPolicy.NAIVE);
    new TxMgr(fileMgr, logMgr, bufferMgr, MAX_WAIT_MS); // should auto-recover

    PageBase p0 = new Page(BLOCK_SIZE);
    PageBase p1 = new Page(BLOCK_SIZE);
    fileMgr.read(new BlockId(DATA_FILE, 0), p0);
    fileMgr.read(new BlockId(DATA_FILE, 1), p1);

    assertBlockState(p0, true, "abc", new byte[] {7, 13, 42});
    assertBlockState(p1, false, "def", new byte[] {42, 13, 7});
  }

  private void seedBlock(Tx tx, BlockIdBase blk, boolean boolVal, String strVal, byte[] bytesVal) {
    for (int i = 0; i < INT_OFFSETS.length; i++) {
      tx.setInt(blk, INT_OFFSETS[i], INT_VALUES[i], true);
    }
    tx.setBoolean(blk, BOOLEAN_OFFSET, boolVal, true);
    tx.setDouble(blk, DOUBLE_OFFSET, DOUBLE_VALUE, true);
    tx.setString(blk, STRING_OFFSET, strVal, true);
    tx.setBytes(blk, BYTES_OFFSET, bytesVal, true);
  }

  private void overwriteBlock(Tx tx, BlockIdBase blk, int base, boolean boolVal,
      double doubleVal, String label, byte[] bytesVal) {
    for (int i = 0; i < INT_OFFSETS.length; i++) {
      tx.setInt(blk, INT_OFFSETS[i], base + (i * 10), true);
    }
    tx.setBoolean(blk, BOOLEAN_OFFSET, boolVal, true);
    tx.setDouble(blk, DOUBLE_OFFSET, doubleVal, true);
    tx.setString(blk, STRING_OFFSET, label, true);
    tx.setBytes(blk, BYTES_OFFSET, bytesVal, true);
  }

  private void assertBlockState(PageBase page, boolean boolVal, String strVal, byte[] bytesVal) {
    for (int i = 0; i < INT_OFFSETS.length; i++) {
      assertEquals(INT_VALUES[i], page.getInt(INT_OFFSETS[i]),
          "int mismatch at offset " + INT_OFFSETS[i]);
    }
    assertEquals(boolVal, page.getBoolean(BOOLEAN_OFFSET), "boolean mismatch");
    assertEquals(DOUBLE_VALUE, page.getDouble(DOUBLE_OFFSET), 0.0001d, "double mismatch");
    assertEquals(strVal, page.getString(STRING_OFFSET), "string mismatch");
    assertArrayEquals(bytesVal, page.getBytes(BYTES_OFFSET), "bytes mismatch");
  }

  private void configureDbStartup(boolean startup) {
    Properties props = new Properties();
    props.setProperty(DBConfiguration.DB_STARTUP, Boolean.toString(startup));
    DBConfiguration.INSTANCE.setConfiguration(props);
  }

  private void safeRollback(Tx tx) {
    if (tx != null && tx.getStatus() == TxBase.Status.ACTIVE) {
      tx.rollback();
    }
  }
}
