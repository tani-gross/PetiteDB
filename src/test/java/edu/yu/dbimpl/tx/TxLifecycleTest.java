package edu.yu.dbimpl.tx;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Field;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;

import edu.yu.dbimpl.buffer.BufferBase;
import edu.yu.dbimpl.buffer.BufferMgrBase;
import edu.yu.dbimpl.file.BlockIdBase;
import edu.yu.dbimpl.tx.TxBase.Status;
import edu.yu.dbimpl.tx.concurrency.ConcurrencyMgr;
import edu.yu.dbimpl.tx.recovery.RecoveryMgr;
import edu.yu.dbimpl.tx.recovery.RecoveryMgrBase;

final class TxLifecycleTest extends TxTestBase {

  @Test
  void txStatusTransitionsAreCorrect() throws Exception {
    Tx tx = (Tx) txMgr.newTx();
    assertEquals(Status.ACTIVE, tx.getStatus(), "new tx must start ACTIVE");
    assertTrue(runAndTrack(tx, tx::commit, Status.COMMITTING, Status.COMMITTED),
        "commit should enter COMMITTING state");

    Tx tx2 = (Tx) txMgr.newTx();
    assertTrue(runAndTrack(tx2, tx2::rollback, Status.ROLLING_BACK, Status.ROLLED_BACK),
        "rollback should enter ROLLING_BACK state");

    Tx tx3 = (Tx) txMgr.newTx();
    assertTrue(runAndTrack(tx3, tx3::recover, Status.RECOVERING, Status.RECOVERED),
        "recover should enter RECOVERING state");
  }

  @Test
  void commitRequiresActiveStateAndReleasesResources() throws Exception {
    Tx tx = (Tx) txMgr.newTx();
    TrackingRecoveryMgr spy = installRecoverySpy(tx);
    BlockIdBase blk = fileMgr.append("commit-lifecycle.data");
    tx.pin(blk);
    tx.setInt(blk, 0, 99, true);

    assertTrue(runAndTrack(tx, tx::commit, Status.COMMITTING, Status.COMMITTED));
    assertEquals(1, spy.commitCalls.get(), "recoveryMgr.commit should be called once");
    assertTrue(locksHeld(tx).isEmpty(), "locks should be released after commit");
    assertTrue(pinnedBuffers(tx).isEmpty(), "pinned buffers should be cleared after commit");

    Tx reader = (Tx) txMgr.newTx();
    reader.pin(blk);
    assertEquals(99, reader.getInt(blk, 0), "committed value should be durable");
    reader.unpin(blk);
    reader.commit();

    Tx tx2 = (Tx) txMgr.newTx();
    tx2.commit();
    assertThrows(IllegalStateException.class, tx2::commit,
        "commit should be illegal after tx leaves ACTIVE state");
  }

  @Test
  void rollbackRequiresActiveStateAndRestoresValues() throws Exception {
    BlockIdBase blk = fileMgr.append("rollback-lifecycle.data");
    Tx seed = (Tx) txMgr.newTx();
    seed.pin(blk);
    seed.setInt(blk, 0, 50, true);
    seed.unpin(blk);
    seed.commit();

    Tx tx = (Tx) txMgr.newTx();
    TrackingRecoveryMgr spy = installRecoverySpy(tx);
    tx.pin(blk);
    tx.setInt(blk, 0, 99, true);
    assertTrue(runAndTrack(tx, tx::rollback, Status.ROLLING_BACK, Status.ROLLED_BACK));
    assertEquals(1, spy.rollbackCalls.get(), "recoveryMgr.rollback should be called once");
    assertTrue(locksHeld(tx).isEmpty(), "locks should be released after rollback");
    assertTrue(pinnedBuffers(tx).isEmpty(), "pinned buffers should be cleared after rollback");

    Tx reader = (Tx) txMgr.newTx();
    reader.pin(blk);
    assertEquals(50, reader.getInt(blk, 0), "rolled back change should restore previous value");
    reader.unpin(blk);
    reader.commit();

    Tx tx2 = (Tx) txMgr.newTx();
    tx2.rollback();
    assertThrows(IllegalStateException.class, tx2::rollback,
        "rollback should be illegal after leaving ACTIVE state");
  }

  private boolean runAndTrack(Tx tx,
                              Runnable action,
                              Status intermediate,
                              Status finalStatus) throws InterruptedException {
    AtomicBoolean sawIntermediate = new AtomicBoolean(false);
    Thread t = new Thread(action);
    t.start();
    while (t.isAlive()) {
      if (tx.getStatus() == intermediate) {
        sawIntermediate.set(true);
      }
      Thread.yield();
    }
    t.join();
    assertEquals(finalStatus, tx.getStatus(), "final status mismatch");
    return sawIntermediate.get();
  }

  private TrackingRecoveryMgr installRecoverySpy(Tx tx) throws Exception {
    TrackingRecoveryMgr spy = new TrackingRecoveryMgr(tx, logMgr, bufferMgr);
    Field field = Tx.class.getDeclaredField("recoveryMgr");
    field.setAccessible(true);
    field.set(tx, spy);
    return spy;
  }

  @SuppressWarnings("unchecked")
  private Map<BlockIdBase, BufferBase> pinnedBuffers(Tx tx) throws Exception {
    Field field = Tx.class.getDeclaredField("pinnedBuffers");
    field.setAccessible(true);
    return (Map<BlockIdBase, BufferBase>) field.get(tx);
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

  private static final class TrackingRecoveryMgr extends RecoveryMgrBase {
    final AtomicInteger commitCalls = new AtomicInteger();
    final AtomicInteger rollbackCalls = new AtomicInteger();
    private final RecoveryMgr delegate;

    TrackingRecoveryMgr(Tx tx, edu.yu.dbimpl.log.LogMgrBase logMgr, BufferMgrBase bufferMgr) {
      super(tx, logMgr, bufferMgr);
      this.delegate = new RecoveryMgr(tx, logMgr, bufferMgr);
    }

    @Override
    public int setInt(BufferBase buff, int offset, int newval) {
      return delegate.setInt(buff, offset, newval);
    }

    @Override
    public int setBoolean(BufferBase buff, int offset, boolean newval) {
      return delegate.setBoolean(buff, offset, newval);
    }

    @Override
    public int setDouble(BufferBase buff, int offset, double newval) {
      return delegate.setDouble(buff, offset, newval);
    }

    @Override
    public int setString(BufferBase buff, int offset, String newval) {
      return delegate.setString(buff, offset, newval);
    }

    @Override
    public int setBytes(BufferBase buff, int offset, byte[] newval) {
      return delegate.setBytes(buff, offset, newval);
    }

    @Override
    public void commit() {
      commitCalls.incrementAndGet();
      delegate.commit();
    }

    @Override
    public void rollback() {
      rollbackCalls.incrementAndGet();
      delegate.rollback();
    }

    @Override
    public void recover() {
      delegate.recover();
    }
  }
}
