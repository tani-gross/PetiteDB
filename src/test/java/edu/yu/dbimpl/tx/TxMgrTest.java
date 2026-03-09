package edu.yu.dbimpl.tx;

import static org.junit.jupiter.api.Assertions.*;

import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Files;

import org.junit.jupiter.api.Test;

import edu.yu.dbimpl.buffer.BufferMgr;
import edu.yu.dbimpl.buffer.BufferMgrBase.EvictionPolicy;
import edu.yu.dbimpl.config.DBConfiguration;
import edu.yu.dbimpl.file.BlockIdBase;
import edu.yu.dbimpl.file.FileMgr;
import edu.yu.dbimpl.log.LogMgr;
import edu.yu.dbimpl.tx.concurrency.LockAbortException;
import edu.yu.dbimpl.tx.TxBase;
import edu.yu.dbimpl.tx.TxBase.Status;
import edu.yu.dbimpl.tx.recovery.RecoveryMgr;

final class TxMgrTest {

  private static final int BLOCK_SIZE = 4096;
  private static final int BUFFER_POOL_SIZE = 4;
  private static final int MAX_WAIT_MS = 200;
  private static final String LOG_FILE = "txmgr-test.log";

  @Test
  void existingDbInvokesRecoverOnce() throws Exception {
    TestEnv env = setupEnv(false);
    try {
      new TxMgr(env.fileMgr, env.logMgr, env.bufferMgr, MAX_WAIT_MS);
      var iter = env.logMgr.iterator();
      assertTrue(iter.hasNext(), "recover should append checkpoint record");
      ByteBuffer bb = ByteBuffer.wrap(iter.next());
      assertTrue(bb.getInt() == opCode("OP_CHECKPOINT"), "first record should be checkpoint");
    } finally {
      env.cleanup();
    }
  }

  @Test
  void startupModeDoesNotCallRecover() throws Exception {
    TestEnv env = setupEnv(true);
    try {
      new TxMgr(env.fileMgr, env.logMgr, env.bufferMgr, MAX_WAIT_MS);
      assertFalse(env.logMgr.iterator().hasNext(), "log should remain empty during cold startup");
    } finally {
      env.cleanup();
    }
  }

  @Test
  void newTxCreatesMonotonicActiveTransactions() throws Exception {
    TestEnv env = setupEnv(false);
    try {
      TxMgr mgr = new TxMgr(env.fileMgr, env.logMgr, env.bufferMgr, MAX_WAIT_MS);
      TxBase tx1 = mgr.newTx();
      TxBase tx2 = mgr.newTx();
      assertEquals(tx1.txnum() + 1, tx2.txnum(), "tx numbers should be monotonic");
      assertEquals(Status.ACTIVE, tx1.getStatus());
      assertEquals(Status.ACTIVE, tx2.getStatus());
    } finally {
      env.cleanup();
    }
  }

  @Test
  void resetAllLockStateClearsLockTable() throws Exception {
    TestEnv env = setupEnv(false);
    try {
      TxMgr mgr = new TxMgr(env.fileMgr, env.logMgr, env.bufferMgr, MAX_WAIT_MS);
      Tx holder = (Tx) mgr.newTx();
      BlockIdBase blk = env.fileMgr.append("reset-locks.data");
      holder.pin(blk);
      holder.setInt(blk, 0, 5, true);

      Tx blocked = (Tx) mgr.newTx();
      blocked.pin(blk);
      assertThrows(LockAbortException.class, () -> blocked.setInt(blk, 0, 6, true));
      mgr.resetAllLockState();
      blocked.setInt(blk, 0, 7, true);
      blocked.unpin(blk);
      blocked.commit();

      holder.unpin(blk);
      holder.rollback();
    } finally {
      env.cleanup();
    }
  }

  private TestEnv setupEnv(boolean startup) throws IOException {
    configureStartup(startup);
    File tempDir = Files.createTempDirectory("txmgr_tests").toFile();
    FileMgr fileMgr = new FileMgr(tempDir, BLOCK_SIZE);
    if (!startup) {
      fileMgr.append(LOG_FILE);
    }
    LogMgr logMgr = new LogMgr(fileMgr, LOG_FILE);
    BufferMgr bufferMgr = new BufferMgr(fileMgr, logMgr, BUFFER_POOL_SIZE, MAX_WAIT_MS, EvictionPolicy.NAIVE);
    return new TestEnv(tempDir, fileMgr, logMgr, bufferMgr);
  }

  private void configureStartup(boolean startup) {
    java.util.Properties props = new java.util.Properties();
    props.setProperty(DBConfiguration.DB_STARTUP, Boolean.toString(startup));
    DBConfiguration.INSTANCE.setConfiguration(props);
  }

private int opCode(String fieldName) throws Exception {
    var field = RecoveryMgr.class.getDeclaredField(fieldName);
    field.setAccessible(true);
    return field.getInt(null);
  }

  private static final class TestEnv {
    final File tempDir;
    final FileMgr fileMgr;
    final LogMgr logMgr;
    final BufferMgr bufferMgr;

    TestEnv(File tempDir, FileMgr fileMgr, LogMgr logMgr, BufferMgr bufferMgr) {
      this.tempDir = tempDir;
      this.fileMgr = fileMgr;
      this.logMgr = logMgr;
      this.bufferMgr = bufferMgr;
    }

    void cleanup() {
      if (tempDir != null && tempDir.exists()) {
        for (File f : tempDir.listFiles()) {
          f.delete();
        }
        tempDir.delete();
      }
    }
  }
}
