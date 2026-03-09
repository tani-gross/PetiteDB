package edu.yu.dbimpl.tx;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Field;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;

import edu.yu.dbimpl.buffer.BufferBase;
import edu.yu.dbimpl.buffer.BufferMgrBase;
import edu.yu.dbimpl.file.BlockIdBase;
import edu.yu.dbimpl.tx.concurrency.ConcurrencyMgr;
import edu.yu.dbimpl.tx.concurrency.LockAbortException;
import edu.yu.dbimpl.tx.recovery.RecoveryMgrBase;

final class TxDataAccessTest extends TxTestBase {

  @Test
  void getXAcquiresSharedLockOncePerBlock() throws Exception {
    BlockIdBase blk = createBlock("get-int-lock.data");
    Tx writer = (Tx) txMgr.newTx();
    writer.pin(blk);
    writer.setInt(blk, 0, 123, true);
    writer.unpin(blk);
    writer.commit();

    Tx tx = (Tx) txMgr.newTx();
    tx.pin(blk);
    assertEquals(123, tx.getInt(blk, 0));

    Map<BlockIdBase, ?> locks = locksHeld(tx);
    int sizeBefore = locks.size();
    assertEquals("SHARED", locks.get(blk).toString(), "getInt should hold shared lock");

    tx.getInt(blk, 0);
    assertEquals(sizeBefore, locks.size(), "repeated getInt should not add new lock entries");
    assertEquals("SHARED", locks.get(blk).toString());

    tx.unpin(blk);
    tx.commit();
  }

  @Test
  void committedSetValuesVisibleToNewTransaction() {
    BlockIdBase blk = createBlock("tx-visibility.data");
    final int INT_OFFSET = 0;
    final int STRING_OFFSET = 64;

    Tx writer = (Tx) txMgr.newTx();
    writer.pin(blk);
    writer.setInt(blk, INT_OFFSET, 9876, true);
    writer.setString(blk, STRING_OFFSET, "Committed", true);
    writer.unpin(blk);
    writer.commit();

    Tx reader = (Tx) txMgr.newTx();
    reader.pin(blk);
    assertEquals(9876, reader.getInt(blk, INT_OFFSET));
    assertEquals("Committed", reader.getString(blk, STRING_OFFSET));
    reader.unpin(blk);
    reader.commit();
  }

  @Test
  void setXAcquiresExclusiveLockAndTimesOutWhenHeldByAnotherTx() {
    BlockIdBase blk = createBlock("tx-xlock.data");
    Tx holder = (Tx) txMgr.newTx();
    holder.pin(blk);
    holder.setInt(blk, 0, 1, true);

    Tx blocked = (Tx) txMgr.newTx();
    blocked.pin(blk);
    assertThrows(LockAbortException.class,
        () -> blocked.setInt(blk, 0, 2, true));
    blocked.unpin(blk);
    blocked.rollback();

    holder.unpin(blk);
    holder.commit();
  }

  @Test
  void repeatedSetXOnSameBlockDoesNotReacquireLock() throws Exception {
    BlockIdBase blk = createBlock("tx-xlock-reuse.data");
    Tx tx = (Tx) txMgr.newTx();
    tx.pin(blk);
    tx.setInt(blk, 0, 10, true);
    Map<BlockIdBase, ?> locks = locksHeld(tx);
    assertEquals("EXCLUSIVE", locks.get(blk).toString());
    int sizeBefore = locks.size();
    tx.setInt(blk, 0, 20, true);
    assertEquals(sizeBefore, locks.size(), "additional setInt should not add new lock entries");
    tx.unpin(blk);
    tx.commit();
  }

  @Test
  void setXWithLoggingInvokesRecoveryAndMarksBuffer() throws Exception {
    BlockIdBase blk = createBlock("tx-log-set.data");
    Tx tx = (Tx) txMgr.newTx();
    TrackingRecoveryMgr spy = installRecoverySpy(tx);
    tx.pin(blk);

    tx.setInt(blk, 0, 55, true);

    assertEquals(1, spy.intCalls.get(), "setInt should log exactly once");
    BufferBase buffer = pinnedBuffer(tx, blk);
    edu.yu.dbimpl.buffer.Buffer concrete = (edu.yu.dbimpl.buffer.Buffer) buffer;
    assertEquals(spy.lastReturnedLsn, concrete.lastLsn(), "buffer should capture returned LSN");
    tx.unpin(blk);
    tx.commit();
  }

  @Test
  void setXWithoutLoggingSkipsRecovery() throws Exception {
    BlockIdBase blk = createBlock("tx-no-log.data");
    Tx tx = (Tx) txMgr.newTx();
    TrackingRecoveryMgr spy = installRecoverySpy(tx);
    tx.pin(blk);

    tx.setInt(blk, 0, 77, false);

    assertEquals(0, spy.intCalls.get(), "setInt should not log when okToLog=false");
    BufferBase buffer = pinnedBuffer(tx, blk);
    edu.yu.dbimpl.buffer.Buffer concrete = (edu.yu.dbimpl.buffer.Buffer) buffer;
    assertEquals(-1, concrete.lastLsn(), "buffer should receive -1 LSN when not logging");
    tx.unpin(blk);
    tx.commit();
  }

  @Test
  void rollbackUndoesLoggedUpdates() {
    BlockIdBase blk = createBlock("tx-rollback-undo.data");
    Tx seed = (Tx) txMgr.newTx();
    seed.pin(blk);
    seed.setInt(blk, 0, 42, true);
    seed.unpin(blk);
    seed.commit();

    Tx writer = (Tx) txMgr.newTx();
    writer.pin(blk);
    writer.setInt(blk, 0, 99, true);
    writer.unpin(blk);
    writer.rollback();

    Tx reader = (Tx) txMgr.newTx();
    reader.pin(blk);
    assertEquals(42, reader.getInt(blk, 0), "rolled back change should restore previous value");
    reader.unpin(blk);
    reader.commit();
  }

  @Test
  void recoverAfterMixedTransactionsKeepsCommittedState() {
    BlockIdBase blk = createBlockShared("tx-recover.data");
    final int OFFSET = 0;

    Tx committed = (Tx) txMgr.newTx();
    committed.pin(blk);
    committed.setInt(blk, OFFSET, 111, true);
    committed.unpin(blk);
    committed.commit();

    Tx rolledBack = (Tx) txMgr.newTx();
    rolledBack.pin(blk);
    rolledBack.setInt(blk, OFFSET, 222, true);
    rolledBack.unpin(blk);
    rolledBack.rollback();

    Tx loser = (Tx) txMgr.newTx();
    loser.pin(blk);
    loser.setInt(blk, OFFSET, 333, true);
    loser.unpin(blk);
    // leave loser uncommitted

    txMgr.resetAllLockState();
    Tx systemTx = (Tx) txMgr.newTx();
    systemTx.recover();

    Tx reader = (Tx) txMgr.newTx();
    reader.pin(blk);
    assertEquals(111, reader.getInt(blk, OFFSET), "only committed value should remain after recover");
    reader.unpin(blk);
    reader.commit();
  }

  @Test
  void concurrentReadersBlockWriterUntilLocksReleased() {
    BlockIdBase blk = createBlock("tx-concurrent.data");
    final int OFFSET = 0;

    Tx seed = (Tx) txMgr.newTx();
    seed.pin(blk);
    seed.setInt(blk, OFFSET, 10, true);
    seed.unpin(blk);
    seed.commit();

    Tx readerA = (Tx) txMgr.newTx();
    readerA.pin(blk);
    assertEquals(10, readerA.getInt(blk, OFFSET));

    Tx readerB = (Tx) txMgr.newTx();
    readerB.pin(blk);
    assertEquals(10, readerB.getInt(blk, OFFSET));

    Tx writer = (Tx) txMgr.newTx();
    writer.pin(blk);
    assertThrows(LockAbortException.class, () -> writer.setInt(blk, OFFSET, 50, true),
        "writer should time out while readers hold shared locks");
    writer.unpin(blk);
    writer.rollback();

    readerA.unpin(blk);
    readerA.commit();
    readerB.unpin(blk);
    readerB.commit();

    Tx writer2 = (Tx) txMgr.newTx();
    writer2.pin(blk);
    writer2.setInt(blk, OFFSET, 75, true);
    writer2.unpin(blk);
    writer2.commit();

    Tx verifier = (Tx) txMgr.newTx();
    verifier.pin(blk);
    assertEquals(75, verifier.getInt(blk, OFFSET), "new writer should succeed after locks released");
    verifier.unpin(blk);
    verifier.commit();
  }

  @Test
  void dirtyWritePreventedByExclusiveLocking() {
    BlockIdBase blk = createBlock("tx-dirty-write.data");
    final int OFFSET = 0;

    Tx writerA = (Tx) txMgr.newTx();
    writerA.pin(blk);
    writerA.setInt(blk, OFFSET, 1, true);

    Tx writerB = (Tx) txMgr.newTx();
    writerB.pin(blk);
    assertThrows(LockAbortException.class, () -> writerB.setInt(blk, OFFSET, 2, true),
        "second writer should time out while first holds XLock");
    writerB.unpin(blk);
    writerB.rollback();

    writerA.unpin(blk);
    writerA.commit();

    Tx writerC = (Tx) txMgr.newTx();
    writerC.pin(blk);
    writerC.setInt(blk, OFFSET, 3, true);
    writerC.unpin(blk);
    writerC.commit();

    Tx reader = (Tx) txMgr.newTx();
    reader.pin(blk);
    assertEquals(3, reader.getInt(blk, OFFSET), "value should reflect last successful writer");
    reader.unpin(blk);
    reader.commit();
  }

  private BlockIdBase createBlock(String fileName) {
    return fileMgr.append(fileName);
  }

  private BlockIdBase createBlockShared(String fileName) {
    return fileMgr.append(fileName);
  }

  @SuppressWarnings("unchecked")
  private Map<BlockIdBase, ?> locksHeld(Tx tx) throws Exception {
    Field cmField = Tx.class.getDeclaredField("concurrencyMgr");
    cmField.setAccessible(true);
    ConcurrencyMgr mgr = (ConcurrencyMgr) cmField.get(tx);
    Field locksField = ConcurrencyMgr.class.getDeclaredField("locksHeld");
    locksField.setAccessible(true);
    return (Map<BlockIdBase, ?>) locksField.get(mgr);
  }

  @SuppressWarnings("unchecked")
  private BufferBase pinnedBuffer(Tx tx, BlockIdBase blk) throws Exception {
    Field pinnedField = Tx.class.getDeclaredField("pinnedBuffers");
    pinnedField.setAccessible(true);
    Map<BlockIdBase, BufferBase> pinned = (Map<BlockIdBase, BufferBase>) pinnedField.get(tx);
    return pinned.get(blk);
  }

  private TrackingRecoveryMgr installRecoverySpy(Tx tx) throws Exception {
    TrackingRecoveryMgr spy = new TrackingRecoveryMgr(tx, logMgr, bufferMgr);
    Field field = Tx.class.getDeclaredField("recoveryMgr");
    field.setAccessible(true);
    field.set(tx, spy);
    return spy;
  }

  private static final class TrackingRecoveryMgr extends RecoveryMgrBase {
    final AtomicInteger intCalls = new AtomicInteger();
    volatile int nextLsn = 1234;
    volatile int lastReturnedLsn = -1;

    TrackingRecoveryMgr(Tx tx, edu.yu.dbimpl.log.LogMgrBase logMgr, BufferMgrBase bufferMgr) {
      super(tx, logMgr, bufferMgr);
    }

    @Override
    public int setInt(BufferBase buff, int offset, int newval) {
      intCalls.incrementAndGet();
      lastReturnedLsn = nextLsn++;
      return lastReturnedLsn;
    }

    @Override
    public int setBoolean(BufferBase buff, int offset, boolean newval) { return 0; }

    @Override
    public int setDouble(BufferBase buff, int offset, double newval) { return 0; }

    @Override
    public int setString(BufferBase buff, int offset, String newval) { return 0; }

    @Override
    public int setBytes(BufferBase buff, int offset, byte[] newval) { return 0; }

    @Override
    public void commit() {}

    @Override
    public void rollback() {}

    @Override
    public void recover() {}
  }
}
