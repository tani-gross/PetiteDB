package edu.yu.dbimpl.tx;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.Objects;
import java.util.Properties;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;

import edu.yu.dbimpl.buffer.BufferMgr;
import edu.yu.dbimpl.buffer.BufferMgrBase;
import edu.yu.dbimpl.buffer.BufferMgrBase.EvictionPolicy;
import edu.yu.dbimpl.config.DBConfiguration;
import edu.yu.dbimpl.file.FileMgr;
import edu.yu.dbimpl.file.FileMgrBase;
import edu.yu.dbimpl.log.LogMgr;
import edu.yu.dbimpl.log.LogMgrBase;

/**
 * Shared fixture for transaction-related tests.
 *
 * Creates a temporary database directory along with the file/log/buffer/tx
 * managers so that concrete Tx tests can inherit a ready-to-use environment.
 */
public abstract class TxTestBase {

  protected static final int BLOCK_SIZE = 4096;
  protected static final int BUFFER_POOL_SIZE = 8;
  protected static final int MAX_WAIT_MS = 250;

  protected File tempDir;
  protected FileMgrBase fileMgr;
  protected LogMgrBase logMgr;
  protected BufferMgrBase bufferMgr;
  protected TxMgr txMgr;

  @BeforeEach
  void setUpInfrastructure() throws IOException {
    configureDbStartup(true);

    tempDir = Files.createTempDirectory("petitedb_tx_tests").toFile();
    fileMgr = new FileMgr(tempDir, BLOCK_SIZE);
    logMgr = new LogMgr(fileMgr, "tx-tests.log");
    bufferMgr = new BufferMgr(fileMgr, logMgr, BUFFER_POOL_SIZE, MAX_WAIT_MS, EvictionPolicy.NAIVE);
    txMgr = new TxMgr(fileMgr, logMgr, bufferMgr, MAX_WAIT_MS);
  }

  @AfterEach
  void tearDownInfrastructure() {
    if (txMgr != null) {
      txMgr.resetAllLockState();
    }

    if (tempDir != null && tempDir.exists()) {
      for (File f : Objects.requireNonNullElse(tempDir.listFiles(), new File[0])) {
        f.delete();
      }
      tempDir.delete();
    }
  }


  protected void configureDbStartup(boolean dbStartup) {
    Properties props = new Properties();
    props.setProperty(DBConfiguration.DB_STARTUP, Boolean.toString(dbStartup));
    DBConfiguration.INSTANCE.setConfiguration(props);
  }
}
