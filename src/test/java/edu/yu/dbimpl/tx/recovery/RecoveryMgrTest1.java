package edu.yu.dbimpl.tx.recovery;

import static org.junit.jupiter.api.Assertions.*;

import java.io.File;
import java.io.IOException;
import java.lang.reflect.Method;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Iterator;
import java.util.Objects;
import java.util.Properties;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiConsumer;
import java.util.function.Supplier;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import edu.yu.dbimpl.buffer.BufferBase;
import edu.yu.dbimpl.buffer.BufferMgr;
import edu.yu.dbimpl.buffer.BufferMgrBase.EvictionPolicy;
import edu.yu.dbimpl.config.DBConfiguration;
import edu.yu.dbimpl.file.BlockIdBase;
import edu.yu.dbimpl.file.FileMgr;
import edu.yu.dbimpl.file.PageBase;
import edu.yu.dbimpl.log.LogMgr;
import edu.yu.dbimpl.tx.Tx;
import edu.yu.dbimpl.tx.TxMgr;

final class RecoveryMgrTest1 {

  private static final int BLOCK_SIZE = 4096;
  private static final int BUFFER_POOL_SIZE = 8;
  private static final int MAX_WAIT_MS = 250;
  private static final String LOG_FILE = "recovery-tests.log";
  private static final String DATA_FILE_PREFIX = "recovery_mgr_data_";

  private File tempDir;
  private FileMgr fileMgr;
  private LogMgr logMgr;
  private BufferMgr bufferMgr;
  private TxMgr txMgr;

  @BeforeEach
  void setup() throws IOException {
    configureDbStartup(true);

    tempDir = Files.createTempDirectory("petitedb_recovery_tests").toFile();
    fileMgr = new FileMgr(tempDir, BLOCK_SIZE);
    logMgr = new LogMgr(fileMgr, LOG_FILE);
    bufferMgr = new BufferMgr(fileMgr, logMgr, BUFFER_POOL_SIZE, MAX_WAIT_MS, EvictionPolicy.NAIVE);
    txMgr = new TxMgr(fileMgr, logMgr, bufferMgr, MAX_WAIT_MS);
  }

  @AfterEach
  void cleanup() {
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

  @Test
  void constructorRejectsNullTx() {
    assertThrows(IllegalArgumentException.class,
        () -> new RecoveryMgr(null, logMgr, bufferMgr));
  }

  @Test
  void constructorRejectsNullLogMgr() {
    Tx tx = (Tx) txMgr.newTx();
    try {
      assertThrows(IllegalArgumentException.class,
          () -> new RecoveryMgr(tx, null, bufferMgr));
    } finally {
      tx.commit();
    }
  }

  @Test
  void constructorRejectsNullBufferMgr() {
    Tx tx = (Tx) txMgr.newTx();
    try {
      assertThrows(IllegalArgumentException.class,
          () -> new RecoveryMgr(tx, logMgr, null));
    } finally {
      tx.commit();
    }
  }

  @Test
  void setIntLogsOldValueAndStructure() {
    Tx tx = (Tx) txMgr.newTx();
    BufferContext ctx = pinFreshBlock("int");
    try {
      PageBase page = ctx.buffer.contents();
      int offset = 8;
      int oldVal = 42;
      int newVal = 999;
      page.setInt(offset, oldVal);

      RecoveryMgr mgr = new RecoveryMgr(tx, logMgr, bufferMgr);
      int before = currentNextLsn();
      int lsn = mgr.setInt(ctx.buffer, offset, newVal);
      assertEquals(before, lsn);
      assertEquals(before + 1, currentNextLsn());
      assertEquals(oldVal, page.getInt(offset), "RecoveryMgr should not apply new value");

      DataLogRecord record = latestDataRecord();
      assertEquals(opCode("OP_SET_INT"), record.op);
      assertEquals(tx.txnum(), record.txId);
      assertEquals(ctx.fileName, record.fileName);
      assertEquals(ctx.block.number(), record.blockNum);
      assertEquals(offset, record.offset);
      assertEquals(oldVal, record.payload.getInt());
    } finally {
      bufferMgr.unpin(ctx.buffer);
      tx.commit();
    }
  }

  @Test
  void setBooleanLogsOldValueAndStructure() {
    Tx tx = (Tx) txMgr.newTx();
    BufferContext ctx = pinFreshBlock("bool");
    try {
      PageBase page = ctx.buffer.contents();
      int offset = 0;
      boolean oldVal = true;
      boolean newVal = false;
      page.setBoolean(offset, oldVal);

      RecoveryMgr mgr = new RecoveryMgr(tx, logMgr, bufferMgr);
      int before = currentNextLsn();
      int lsn = mgr.setBoolean(ctx.buffer, offset, newVal);
      assertEquals(before, lsn);
      assertEquals(before + 1, currentNextLsn());
      assertEquals(oldVal, page.getBoolean(offset));

      DataLogRecord record = latestDataRecord();
      assertEquals(opCode("OP_SET_BOOLEAN"), record.op);
      assertEquals(tx.txnum(), record.txId);
      assertEquals(ctx.fileName, record.fileName);
      assertEquals(ctx.block.number(), record.blockNum);
      assertEquals(offset, record.offset);
      assertEquals(oldVal ? 1 : 0, record.payload.get() & 0xFF);
    } finally {
      bufferMgr.unpin(ctx.buffer);
      tx.commit();
    }
  }

  @Test
  void setDoubleLogsOldValueAndStructure() {
    Tx tx = (Tx) txMgr.newTx();
    BufferContext ctx = pinFreshBlock("double");
    try {
      PageBase page = ctx.buffer.contents();
      int offset = 16;
      double oldVal = 12.25d;
      double newVal = 99.75d;
      page.setDouble(offset, oldVal);

      RecoveryMgr mgr = new RecoveryMgr(tx, logMgr, bufferMgr);
      int before = currentNextLsn();
      int lsn = mgr.setDouble(ctx.buffer, offset, newVal);
      assertEquals(before, lsn);
      assertEquals(before + 1, currentNextLsn());
      assertEquals(oldVal, page.getDouble(offset));

      DataLogRecord record = latestDataRecord();
      assertEquals(opCode("OP_SET_DOUBLE"), record.op);
      assertEquals(tx.txnum(), record.txId);
      assertEquals(ctx.fileName, record.fileName);
      assertEquals(ctx.block.number(), record.blockNum);
      assertEquals(offset, record.offset);
      assertEquals(oldVal, record.payload.getDouble(), 0.0001d);
    } finally {
      bufferMgr.unpin(ctx.buffer);
      tx.commit();
    }
  }

  @Test
  void setStringLogsOldValueAndStructure() {
    Tx tx = (Tx) txMgr.newTx();
    BufferContext ctx = pinFreshBlock("string");
    try {
      PageBase page = ctx.buffer.contents();
      int offset = 64;
      String oldVal = "hello world";
      String newVal = "NEW";
      page.setString(offset, oldVal);

      RecoveryMgr mgr = new RecoveryMgr(tx, logMgr, bufferMgr);
      int before = currentNextLsn();
      int lsn = mgr.setString(ctx.buffer, offset, newVal);
      assertEquals(before, lsn);
      assertEquals(before + 1, currentNextLsn());
      assertEquals(oldVal, page.getString(offset));

      DataLogRecord record = latestDataRecord();
      assertEquals(opCode("OP_SET_STRING"), record.op);
      assertEquals(tx.txnum(), record.txId);
      assertEquals(ctx.fileName, record.fileName);
      assertEquals(ctx.block.number(), record.blockNum);
      assertEquals(offset, record.offset);
      int len = record.payload.getInt();
      byte[] bytes = new byte[len];
      record.payload.get(bytes);
      assertEquals(oldVal.getBytes(StandardCharsets.UTF_8).length, len);
      assertEquals(oldVal, new String(bytes, StandardCharsets.UTF_8));
    } finally {
      bufferMgr.unpin(ctx.buffer);
      tx.commit();
    }
  }

  @Test
  void setBytesLogsOldValueAndStructure() {
    Tx tx = (Tx) txMgr.newTx();
    BufferContext ctx = pinFreshBlock("bytes");
    try {
      PageBase page = ctx.buffer.contents();
      int offset = 128;
      byte[] oldVal = new byte[] { 1, 2, 3, 4 };
      byte[] newVal = new byte[] { 9, 9 };
      page.setBytes(offset, oldVal);

      RecoveryMgr mgr = new RecoveryMgr(tx, logMgr, bufferMgr);
      int before = currentNextLsn();
      int lsn = mgr.setBytes(ctx.buffer, offset, newVal);
      assertEquals(before, lsn);
      assertEquals(before + 1, currentNextLsn());
      assertArrayEquals(oldVal, page.getBytes(offset));

      DataLogRecord record = latestDataRecord();
      assertEquals(opCode("OP_SET_BYTES"), record.op);
      assertEquals(tx.txnum(), record.txId);
      assertEquals(ctx.fileName, record.fileName);
      assertEquals(ctx.block.number(), record.blockNum);
      assertEquals(offset, record.offset);
      int len = record.payload.getInt();
      byte[] bytes = new byte[len];
      record.payload.get(bytes);
      assertEquals(oldVal.length, len);
      assertArrayEquals(oldVal, bytes);
    } finally {
      bufferMgr.unpin(ctx.buffer);
      tx.commit();
    }
  }

  @Test
  void recoveryMgrCapturesTxMetadata() {
    Tx tx = (Tx) txMgr.newTx();
    try {
      RecoveryMgr mgr = new RecoveryMgr(tx, logMgr, bufferMgr);
      assertEquals(tx.txnum(), getPrivateInt(mgr, "txnum"),
          "RecoveryMgr should use tx.txnum()");
      assertEquals(tx.blockSize(), getPrivateInt(mgr, "pageSize"),
          "RecoveryMgr should allocate buffers using tx.blockSize()");
    } finally {
      tx.commit();
    }
  }

  @Test
  void commitAppendsDurableCommitRecordWithoutBufferFlush() throws Exception {
    TrackingBufferMgr tracking = new TrackingBufferMgr(fileMgr, logMgr,
        BUFFER_POOL_SIZE, MAX_WAIT_MS, EvictionPolicy.NAIVE);
    TxMgr localTxMgr = new TxMgr(fileMgr, logMgr, tracking, MAX_WAIT_MS);
    Tx tx = (Tx) localTxMgr.newTx();
    RecoveryMgr mgr = new RecoveryMgr(tx, logMgr, tracking);

    int before = currentNextLsn();
    mgr.commit();
    assertEquals(before + 1, currentNextLsn(), "commit should append exactly one record");

    byte[] raw = latestBytes();
    ByteBuffer bb = ByteBuffer.wrap(raw);
    assertEquals(opCode("OP_COMMIT"), bb.getInt());
    assertEquals(tx.txnum(), bb.getInt());
    assertFalse(bb.hasRemaining(), "commit record should contain only op + txId");
    assertEquals(0, tracking.flushAllCount.get(), "RecoveryMgr.commit should not flush buffers directly");

    configureDbStartup(false);
    LogMgr reloaded = new LogMgr(fileMgr, LOG_FILE);
    Iterator<byte[]> it = reloaded.iterator();
    assertTrue(it.hasNext(), "durable log should contain commit record");
    ByteBuffer persisted = ByteBuffer.wrap(it.next());
    assertEquals(opCode("OP_COMMIT"), persisted.getInt());
    assertEquals(tx.txnum(), persisted.getInt());
    assertFalse(persisted.hasRemaining());

  }

  @Test
  void rollbackRestoresOldValuesAndAppendsRecord() throws Exception {
    TrackingBufferMgr tracking = new TrackingBufferMgr(fileMgr, logMgr,
        BUFFER_POOL_SIZE, MAX_WAIT_MS, EvictionPolicy.NAIVE);
    TxMgr localTxMgr = new TxMgr(fileMgr, logMgr, tracking, MAX_WAIT_MS);
    Tx tx = (Tx) localTxMgr.newTx();
    RecoveryMgr mgr = new RecoveryMgr(tx, logMgr, tracking);

    BufferContext ctx = pinFreshBlockUsing(tracking, "rollback");
    int intOffset = 0;
    int stringOffset = 64;
    int oldInt = 777;
    String oldString = "pre-image";
    try {
      PageBase page = ctx.buffer.contents();
      page.setInt(intOffset, oldInt);
      page.setString(stringOffset, oldString);

      mgr.setInt(ctx.buffer, intOffset, 1111);
      page.setInt(intOffset, 1111);

      mgr.setString(ctx.buffer, stringOffset, "updated");
      page.setString(stringOffset, "updated");
    } finally {
      tracking.unpin(ctx.buffer);
    }

    int before = currentNextLsn();
    mgr.rollback();
    assertEquals(before + 1, currentNextLsn(), "rollback should append exactly one record");
    assertEquals(0, tracking.flushAllCount.get(), "rollback should not flush bufferMgr directly");

    BufferBase verify = tracking.pin(ctx.block);
    try {
      PageBase verifyPage = verify.contents();
      assertEquals(oldInt, verifyPage.getInt(intOffset), "int value should be restored");
      assertEquals(oldString, verifyPage.getString(stringOffset), "string value should be restored");
    } finally {
      tracking.unpin(verify);
    }

    byte[] raw = latestBytes();
    ByteBuffer bb = ByteBuffer.wrap(raw);
    assertEquals(opCode("OP_ROLLBACK"), bb.getInt());
    assertEquals(tx.txnum(), bb.getInt());
    assertFalse(bb.hasRemaining());

    configureDbStartup(false);
    LogMgr reloaded = new LogMgr(fileMgr, LOG_FILE);
    Iterator<byte[]> it = reloaded.iterator();
    assertTrue(it.hasNext(), "rollback record should be durable");
    ByteBuffer persisted = ByteBuffer.wrap(it.next());
    assertEquals(opCode("OP_ROLLBACK"), persisted.getInt());
    assertEquals(tx.txnum(), persisted.getInt());
    assertFalse(persisted.hasRemaining());
  }

  @Test
  void rollbackWithoutUpdatesStillLogsRollbackRecord() {
    TrackingBufferMgr tracking = new TrackingBufferMgr(fileMgr, logMgr,
        BUFFER_POOL_SIZE, MAX_WAIT_MS, EvictionPolicy.NAIVE);
    TxMgr localTxMgr = new TxMgr(fileMgr, logMgr, tracking, MAX_WAIT_MS);
    Tx tx = (Tx) localTxMgr.newTx();
    RecoveryMgr mgr = new RecoveryMgr(tx, logMgr, tracking);

    int before = currentNextLsn();
    mgr.rollback();
    assertEquals(before + 1, currentNextLsn(), "rollback should append rollback record even without updates");
    assertEquals(0, tracking.flushAllCount.get(), "rollback should not flush buffers");

    byte[] raw = latestBytes();
    ByteBuffer bb = ByteBuffer.wrap(raw);
    assertEquals(opCode("OP_ROLLBACK"), bb.getInt());
    assertEquals(tx.txnum(), bb.getInt());
    assertFalse(bb.hasRemaining());
  }

  @Test
  void recoverUndoesOnlyUnfinishedTransactions() throws Exception {
    TrackingBufferMgr tracking = new TrackingBufferMgr(fileMgr, logMgr,
        BUFFER_POOL_SIZE, MAX_WAIT_MS, EvictionPolicy.NAIVE);
    TxMgr localTxMgr = new TxMgr(fileMgr, logMgr, tracking, MAX_WAIT_MS);

    BufferContext ctx = pinFreshBlockUsing(tracking, "recover");
    int intOffset = 0;
    int stringOffset = 64;
    int baseInt = 10;
    String baseString = "base";
    try {
      PageBase page = ctx.buffer.contents();
      page.setInt(intOffset, baseInt);
      page.setString(stringOffset, baseString);
    } finally {
      tracking.unpin(ctx.buffer);
    }

    Tx committed = (Tx) localTxMgr.newTx();
    Tx rolledBack = (Tx) localTxMgr.newTx();
    Tx incomplete = (Tx) localTxMgr.newTx();
    RecoveryMgr committedMgr = new RecoveryMgr(committed, logMgr, tracking);
    RecoveryMgr rolledMgr = new RecoveryMgr(rolledBack, logMgr, tracking);
    RecoveryMgr incompleteMgr = new RecoveryMgr(incomplete, logMgr, tracking);

    applyUpdate(tracking, ctx.block, committedMgr, intOffset, () -> baseInt + 100,
        (p, val) -> p.setInt(intOffset, val));
    applyUpdate(tracking, ctx.block, rolledMgr, stringOffset, () -> "rolled",
        (p, val) -> p.setString(stringOffset, val));
    applyUpdate(tracking, ctx.block, incompleteMgr, intOffset, () -> baseInt + 200,
        (p, val) -> p.setInt(intOffset, val));

    committedMgr.commit();
    rolledMgr.rollback();
    RecoveryMgr recovery = new RecoveryMgr(incomplete, logMgr, tracking);
    recovery.recover();

    BufferBase verify = tracking.pin(ctx.block);
    try {
      PageBase verifyPage = verify.contents();
      assertEquals(baseInt + 100, verifyPage.getInt(intOffset), "committed change should remain");
      assertEquals(baseString, verifyPage.getString(stringOffset), "rolled-back change should remain reverted");
    } finally {
      tracking.unpin(verify);
    }

    Iterator<byte[]> it = logMgr.iterator();
    assertTrue(it.hasNext(), "recover should append checkpoint");
  }

  @Test
  void recoverStopsAtCheckpointAndWritesNewCheckpoint() throws Exception {
    TrackingBufferMgr tracking = new TrackingBufferMgr(fileMgr, logMgr,
        BUFFER_POOL_SIZE, MAX_WAIT_MS, EvictionPolicy.NAIVE);
    TxMgr localTxMgr = new TxMgr(fileMgr, logMgr, tracking, MAX_WAIT_MS);

    BufferContext ctx = pinFreshBlockUsing(tracking, "ckpt");
    int offset = 0;
    try {
      PageBase page = ctx.buffer.contents();
      page.setInt(offset, 5);
    } finally {
      tracking.unpin(ctx.buffer);
    }

    Tx finishedTx = (Tx) localTxMgr.newTx();
    RecoveryMgr finishedMgr = new RecoveryMgr(finishedTx, logMgr, tracking);
    applyUpdate(tracking, ctx.block, finishedMgr, offset, () -> 25,
        (p, val) -> p.setInt(offset, val));
    finishedMgr.commit();

    RecoveryMgr tmp = new RecoveryMgr(finishedTx, logMgr, tracking);
    var checkpointField = RecoveryMgr.class.getDeclaredMethod("appendCheckpointRecord");
    checkpointField.setAccessible(true);
    int checkpointLsn = (int) checkpointField.invoke(tmp);
    logMgr.flush(checkpointLsn);

    Tx loserTx = (Tx) localTxMgr.newTx();
    RecoveryMgr loserMgr = new RecoveryMgr(loserTx, logMgr, tracking);
    applyUpdate(tracking, ctx.block, loserMgr, offset, () -> 99,
        (p, val) -> p.setInt(offset, val));

    RecoveryMgr recovery = new RecoveryMgr(loserTx, logMgr, tracking);
    recovery.recover();

    BufferBase verify = tracking.pin(ctx.block);
    try {
      PageBase page = verify.contents();
      assertEquals(25, page.getInt(offset), "state before checkpoint should remain");
    } finally {
      tracking.unpin(verify);
    }

    Iterator<byte[]> it = logMgr.iterator();
    assertTrue(it.hasNext(), "recover should append checkpoint");
    ByteBuffer bb = ByteBuffer.wrap(it.next());
    assertEquals(opCode("OP_CHECKPOINT"), bb.getInt());
    assertFalse(bb.hasRemaining());
  }

  @Test
  void recoverIsIdempotentOnCleanState() throws Exception {
    TrackingBufferMgr tracking = new TrackingBufferMgr(fileMgr, logMgr,
        BUFFER_POOL_SIZE, MAX_WAIT_MS, EvictionPolicy.NAIVE);
    TxMgr localTxMgr = new TxMgr(fileMgr, logMgr, tracking, MAX_WAIT_MS);

    BufferContext ctx = pinFreshBlockUsing(tracking, "idempotent");
    int offset = 0;
    try {
      PageBase page = ctx.buffer.contents();
      page.setInt(offset, 123);
    } finally {
      tracking.unpin(ctx.buffer);
    }

    Tx tx = (Tx) localTxMgr.newTx();
    RecoveryMgr mgr = new RecoveryMgr(tx, logMgr, tracking);
    applyUpdate(tracking, ctx.block, mgr, offset, () -> 999,
        (p, val) -> p.setInt(offset, val));
    RecoveryMgr recovery = new RecoveryMgr(tx, logMgr, tracking);
    recovery.recover();
    BufferBase verify = tracking.pin(ctx.block);
    try {
      PageBase page = verify.contents();
      assertEquals(123, page.getInt(offset));
    } finally {
      tracking.unpin(verify);
    }

    recovery.recover();
    BufferBase verifyAgain = tracking.pin(ctx.block);
    try {
      PageBase page = verifyAgain.contents();
      assertEquals(123, page.getInt(offset), "second recover should be no-op");
    } finally {
      tracking.unpin(verifyAgain);
    }
  }

  private static void configureDbStartup(boolean startup) {
    Properties props = new Properties();
    props.setProperty(DBConfiguration.DB_STARTUP, Boolean.toString(startup));
    DBConfiguration.INSTANCE.setConfiguration(props);
  }

  private static int getPrivateInt(RecoveryMgr mgr, String fieldName) {
    try {
      var field = RecoveryMgr.class.getDeclaredField(fieldName);
      field.setAccessible(true);
      return field.getInt(mgr);
    } catch (ReflectiveOperationException e) {
      throw new AssertionError("Unable to read field " + fieldName, e);
    }
  }

  private byte[] latestBytes() {
    Iterator<byte[]> it = logMgr.iterator();
    assertTrue(it.hasNext(), "expected log record");
    return it.next();
  }

  private DataLogRecord latestDataRecord() {
    return parseDataRecord(latestBytes());
  }

  private DataLogRecord parseDataRecord(byte[] bytes) {
    ByteBuffer bb = ByteBuffer.wrap(bytes);
    int op = bb.getInt();
    int txId = bb.getInt();
    int nameLen = bb.getInt();
    byte[] nameBytes = new byte[nameLen];
    bb.get(nameBytes);
    String fileName = new String(nameBytes, StandardCharsets.UTF_8);
    int blockNum = bb.getInt();
    int offset = bb.getInt();
    ByteBuffer payload = bb.slice();
    return new DataLogRecord(op, txId, fileName, blockNum, offset, payload);
  }

  private static int opCode(String fieldName) {
    try {
      var field = RecoveryMgr.class.getDeclaredField(fieldName);
      field.setAccessible(true);
      return field.getInt(null);
    } catch (ReflectiveOperationException e) {
      throw new AssertionError("Unable to read opcode: " + fieldName, e);
    }
  }

  private int currentNextLsn() {
    try {
      var field = LogMgr.class.getDeclaredField("nextLSN");
      field.setAccessible(true);
      return field.getInt(logMgr);
    } catch (ReflectiveOperationException e) {
      throw new AssertionError("Unable to read LogMgr nextLSN", e);
    }
  }

  private BufferContext pinFreshBlock(String suffix) {
    return pinFreshBlockUsing(this.bufferMgr, suffix);
  }

  private BufferContext pinFreshBlockUsing(BufferMgr mgr, String suffix) {
    String fileName = DATA_FILE_PREFIX + suffix + "_" + System.nanoTime() + ".data";
    BlockIdBase blk = fileMgr.append(fileName);
    BufferBase buffer = mgr.pin(blk);
    return new BufferContext(fileName, blk, buffer);
  }

  private static final class DataLogRecord {
    final int op;
    final int txId;
    final String fileName;
    final int blockNum;
    final int offset;
    final ByteBuffer payload;

    DataLogRecord(int op, int txId, String fileName, int blockNum, int offset, ByteBuffer payload) {
      this.op = op;
      this.txId = txId;
      this.fileName = fileName;
      this.blockNum = blockNum;
      this.offset = offset;
      this.payload = payload;
    }
  }

  private static final class BufferContext {
    final String fileName;
    final BlockIdBase block;
    final BufferBase buffer;

    BufferContext(String fileName, BlockIdBase block, BufferBase buffer) {
      this.fileName = fileName;
      this.block = block;
      this.buffer = buffer;
    }
  }

  private static final class TrackingBufferMgr extends BufferMgr {
    final AtomicInteger flushAllCount = new AtomicInteger();

    TrackingBufferMgr(FileMgr fileMgr, LogMgr logMgr, int nBuffers, int maxWaitTime, EvictionPolicy policy) {
      super(fileMgr, logMgr, nBuffers, maxWaitTime, policy);
    }

    @Override
    public void flushAll(int txnum) {
      flushAllCount.incrementAndGet();
      super.flushAll(txnum);
    }
  }

  private <T> void applyUpdate(BufferMgr mgr,
                              BlockIdBase blk,
                              RecoveryMgr mgrInstance,
                              int offset,
                              Supplier<T> supplier,
                              BiConsumer<PageBase, T> applier) {
    BufferBase buffer = mgr.pin(blk);
    try {
      PageBase page = buffer.contents();
      T value = supplier.get();
      if (value instanceof Integer) {
        mgrInstance.setInt(buffer, offset, (Integer) value);
      } else if (value instanceof String) {
        mgrInstance.setString(buffer, offset, (String) value);
      }
      applier.accept(page, value);
    } finally {
      mgr.unpin(buffer);
    }
  }
}
