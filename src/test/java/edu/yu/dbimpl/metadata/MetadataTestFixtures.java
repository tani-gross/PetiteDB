package edu.yu.dbimpl.metadata;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.Properties;

import edu.yu.dbimpl.buffer.BufferMgr;
import edu.yu.dbimpl.buffer.BufferMgrBase;
import edu.yu.dbimpl.config.DBConfiguration;
import edu.yu.dbimpl.file.FileMgr;
import edu.yu.dbimpl.file.FileMgrBase;
import edu.yu.dbimpl.log.LogMgr;
import edu.yu.dbimpl.log.LogMgrBase;
import edu.yu.dbimpl.tx.TxBase;
import edu.yu.dbimpl.tx.TxMgr;

/** Test utilities shared across metadata integration tests. */
final class MetadataTestFixtures {

  static final int BLOCK_SIZE = 400;
  static final int BUFFER_POOL_SIZE = 8;
  static final int TX_TIMEOUT_MS = 500;
  static final String LOG_FILE = "table_mgr_tests.log";

  private MetadataTestFixtures() {
  }

  static DbTestEnv createEnv(boolean startup) throws IOException {
    return createEnv(startup, null, true);
  }

  static DbTestEnv createEnv(boolean startup, File existingDir, boolean deleteOnClose) throws IOException {
    Properties props = new Properties();
    props.setProperty(DBConfiguration.DB_STARTUP, Boolean.toString(startup));
    DBConfiguration.INSTANCE.setConfiguration(props);

    File baseDir = (existingDir != null) ? existingDir : Files.createTempDirectory("table_mgr_db").toFile();
    FileMgrBase fileMgr = new FileMgr(baseDir, BLOCK_SIZE);
    LogMgrBase logMgr = new LogMgr(fileMgr, LOG_FILE);
    BufferMgrBase bufferMgr = new BufferMgr(fileMgr, logMgr, BUFFER_POOL_SIZE, TX_TIMEOUT_MS);
    TxMgr txMgr = new TxMgr(fileMgr, logMgr, bufferMgr, TX_TIMEOUT_MS);

    return new DbTestEnv(baseDir, deleteOnClose, fileMgr, logMgr, bufferMgr, txMgr);
  }

  static void deleteDirectory(File dir) {
    if (dir == null || !dir.exists()) {
      return;
    }
    File[] children = dir.listFiles();
    if (children != null) {
      for (File child : children) {
        if (child.isDirectory()) {
          deleteDirectory(child);
        } else {
          child.delete();
        }
      }
    }
    dir.delete();
  }

  static final class DbTestEnv implements AutoCloseable {
    private final File dbDir;
    private final boolean deleteOnClose;
    private final FileMgrBase fileMgr;
    private final LogMgrBase logMgr;
    private final BufferMgrBase bufferMgr;
    private final TxMgr txMgr;

    private DbTestEnv(File dbDir, boolean deleteOnClose, FileMgrBase fileMgr,
        LogMgrBase logMgr, BufferMgrBase bufferMgr, TxMgr txMgr) {
      this.dbDir = dbDir;
      this.deleteOnClose = deleteOnClose;
      this.fileMgr = fileMgr;
      this.logMgr = logMgr;
      this.bufferMgr = bufferMgr;
      this.txMgr = txMgr;
    }

    TxBase newTx() {
      return txMgr.newTx();
    }

    File dbDir() {
      return dbDir;
    }

    @Override
    public void close() {
      txMgr.resetAllLockState();
      if (deleteOnClose) {
        deleteDirectory(dbDir);
      }
      resetConfigurationToDefaultStartup();
    }
  }

  private static void resetConfigurationToDefaultStartup() {
    Properties props = new Properties();
    props.setProperty(DBConfiguration.DB_STARTUP, Boolean.TRUE.toString());
    DBConfiguration.INSTANCE.setConfiguration(props);
  }
}
