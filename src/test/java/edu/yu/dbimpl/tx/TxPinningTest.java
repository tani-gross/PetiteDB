package edu.yu.dbimpl.tx;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Field;
import java.util.Map;

import org.junit.jupiter.api.Test;

import edu.yu.dbimpl.buffer.BufferMgrBase;
import edu.yu.dbimpl.file.BlockId;
import edu.yu.dbimpl.file.BlockIdBase;

final class TxPinningTest extends TxTestBase {

  @Test
  void pinTracksCountsPerBlock() throws Exception {
    Tx tx = (Tx) txMgr.newTx();
    BlockIdBase blk1 = new BlockId("pin-test.data", 0);
    BlockIdBase blk2 = new BlockId("pin-test.data", 1);

    tx.pin(blk1);
    tx.pin(blk1);
    tx.pin(blk2);

    Map<BlockIdBase, Integer> pinCounts = pinCounts(tx);
    assertEquals(2, pinCounts.get(blk1));
    assertEquals(1, pinCounts.get(blk2));

    tx.unpin(blk1);
    assertEquals(1, pinCounts.get(blk1));
    tx.unpin(blk1);
    assertFalse(pinCounts.containsKey(blk1), "block should be removed after count hits zero");
    tx.unpin(blk2);
    assertFalse(pinCounts.containsKey(blk2));
  }

  @Test
  void commitAndRollbackReleasePinnedBlocks() throws Exception {
    TrackingBufferMgr tracking = new TrackingBufferMgr(bufferMgr);
    Tx tx = new Tx(1, txMgr, fileMgr, logMgr, tracking);
    BlockIdBase blk = new BlockId("commit-release.data", 0);

    tx.pin(blk);
    assertTrue(tracking.pinCount > 0, "buffer should be pinned");
    tx.commit();
    assertEquals(0, tracking.pinCount);

    Tx tx2 = new Tx(2, txMgr, fileMgr, logMgr, tracking);
    tx2.pin(blk);
    assertTrue(tracking.pinCount > 0);
    tx2.rollback();
    assertEquals(0, tracking.pinCount);
  }

  @SuppressWarnings("unchecked")
  private Map<BlockIdBase, Integer> pinCounts(Tx tx) throws Exception {
    Field field = Tx.class.getDeclaredField("pinCounts");
    field.setAccessible(true);
    return (Map<BlockIdBase, Integer>) field.get(tx);
  }

  private static final class TrackingBufferMgr extends BufferMgrBase {
    private final BufferMgrBase delegate;
    int pinCount = 0;

    TrackingBufferMgr(BufferMgrBase delegate) {
      super(null, null, 0, 1);
      this.delegate = delegate;
    }

    @Override
    public int available() {
      return 0;
    }

    @Override
    public void flushAll(int txnum) {
    }

    @Override
    public void unpin(edu.yu.dbimpl.buffer.BufferBase buffer) {
      pinCount--;
      delegate.unpin(buffer);
    }

    @Override
    public edu.yu.dbimpl.buffer.BufferBase pin(BlockIdBase blk) {
      pinCount++;
      return delegate.pin(blk);
    }

    @Override
    public EvictionPolicy getEvictionPolicy() {
      return delegate.getEvictionPolicy();
    }
  }
}
