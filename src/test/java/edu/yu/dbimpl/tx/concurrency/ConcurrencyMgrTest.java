package edu.yu.dbimpl.tx.concurrency;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.util.Map;
import java.util.Objects;
import java.util.Properties;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import edu.yu.dbimpl.buffer.BufferMgr;
import edu.yu.dbimpl.buffer.BufferMgrBase.EvictionPolicy;
import edu.yu.dbimpl.config.DBConfiguration;
import edu.yu.dbimpl.file.BlockId;
import edu.yu.dbimpl.file.BlockIdBase;
import edu.yu.dbimpl.file.FileMgr;
import edu.yu.dbimpl.log.LogMgr;
import edu.yu.dbimpl.tx.Tx;
import edu.yu.dbimpl.tx.TxMgr;

final class ConcurrencyMgrTest {

  private static final int BLOCK_SIZE = 4096;
  private static final int BUFFER_POOL_SIZE = 8;
  private static final int MAX_WAIT_MS = 250;
  private static final String TEST_FILENAME = "concurrency_test.data";

  private File tempDir;
  private FileMgr fileMgr;
  private LogMgr logMgr;
  private BufferMgr bufferMgr;
  private TxMgr txMgr;

  @BeforeEach
  void setupInfrastructure() throws IOException {
    configureDbStartup(true);

    tempDir = Files.createTempDirectory("petitedb_concurrency_tests").toFile();
    fileMgr = new FileMgr(tempDir, BLOCK_SIZE);
    logMgr = new LogMgr(fileMgr, "concurrency_tests.log");
    bufferMgr = new BufferMgr(fileMgr, logMgr, BUFFER_POOL_SIZE, MAX_WAIT_MS, EvictionPolicy.NAIVE);
    txMgr = new TxMgr(fileMgr, logMgr, bufferMgr, MAX_WAIT_MS);
  }

  @AfterEach
  void tearDownInfrastructure() {
    if (txMgr != null) {
      txMgr.resetAllLockState();
    } else {
      LockTable.releaseAllLockState();
    }

    if (tempDir != null && tempDir.exists()) {
      for (File f : Objects.requireNonNullElse(tempDir.listFiles(), new File[0])) {
        f.delete();
      }
      tempDir.delete();
    }
  }

  @Test
  void txCreationFailsWhenMaxWaitIsZero() {
    TxMgr zeroWaitMgr = txMgrWithForcedWait(0);
    assertThrows(IllegalArgumentException.class, zeroWaitMgr::newTx);
  }

  @Test
  void txCreationFailsWhenMaxWaitIsNegative() {
    TxMgr negativeWaitMgr = txMgrWithForcedWait(-5);
    assertThrows(IllegalArgumentException.class, negativeWaitMgr::newTx);
  }

  @Test
  void txReadRecordsSharedLockForBlock() throws Exception {
    ensureBlockExists(TEST_FILENAME);
    Tx tx = (Tx) txMgr.newTx();
    BlockIdBase blk = new BlockId(TEST_FILENAME, 0);

    tx.pin(blk);
    tx.getInt(blk, 0); // triggers sLock acquisition

    ConcurrencyMgr mgr = concurrencyMgrOf(tx);
    Map<BlockIdBase, ?> locksHeld = locksHeldMap(mgr);
    assertNotNull(locksHeld.get(blk), "Shared lock acquisition should register the block");

    tx.unpin(blk);
    tx.commit();
  }

  @Test
  void repeatedSLockOnSameBlockIsNoOp() throws Exception {
    ensureBlockExists(TEST_FILENAME);
    Tx tx = (Tx) txMgr.newTx();
    BlockIdBase blk = new BlockId(TEST_FILENAME, 0);

    tx.pin(blk);
    tx.getInt(blk, 0);

    ConcurrencyMgr mgr = concurrencyMgrOf(tx);
    Map<BlockIdBase, ?> locksHeld = locksHeldMap(mgr);
    Object before = locksHeld.get(blk);
    int sizeBefore = locksHeld.size();

    mgr.sLock(blk); // second acquisition should have no effect

    assertEquals(before, locksHeld.get(blk), "existing lock entry should remain unchanged");
    assertEquals(sizeBefore, locksHeld.size(), "no new locks should be added for repeated sLock");

    tx.unpin(blk);
    tx.commit();
  }

  @Test
  void xLockOnFreeBlockIsRecordedAsExclusive() throws Exception {
    ensureBlockExists(TEST_FILENAME);
    Tx tx = (Tx) txMgr.newTx();
    BlockIdBase blk = new BlockId(TEST_FILENAME, 0);

    tx.pin(blk);
    tx.setInt(blk, 0, 111, true); 

    ConcurrencyMgr mgr = concurrencyMgrOf(tx);
    Map<BlockIdBase, ?> locksHeld = locksHeldMap(mgr);
    Object entry = locksHeld.get(blk);
    assertNotNull(entry, "entry should exist after xLock acquisition");
    assertEquals("EXCLUSIVE", entry.toString(),
        "lock map should record exclusive ownership");

    tx.unpin(blk);
    tx.commit();
  }

  @Test
  void repeatedXLockOnSameBlockIsNoOp() throws Exception {
    ensureBlockExists(TEST_FILENAME);
    Tx tx = (Tx) txMgr.newTx();
    BlockIdBase blk = new BlockId(TEST_FILENAME, 0);

    tx.pin(blk);
    tx.setInt(blk, 0, 5, true);

    ConcurrencyMgr mgr = concurrencyMgrOf(tx);
    Map<BlockIdBase, ?> locksHeld = locksHeldMap(mgr);
    Object before = locksHeld.get(blk);
    int sizeBefore = locksHeld.size();

    mgr.xLock(blk);

    assertEquals(sizeBefore, locksHeld.size(), "no additional lock entries expected");
    assertEquals(before, locksHeld.get(blk), "exclusive lock entry should remain unchanged");
    assertEquals("EXCLUSIVE", locksHeld.get(blk).toString());

    tx.unpin(blk);
    tx.commit();
  }

  @Test
  void upgradeSharedLockToExclusiveDoesNotDuplicateEntry() throws Exception {
    ensureBlockExists(TEST_FILENAME);
    Tx tx = (Tx) txMgr.newTx();
    BlockIdBase blk = new BlockId(TEST_FILENAME, 0);

    tx.pin(blk);
    tx.getInt(blk, 0); // shared lock first

    ConcurrencyMgr mgr = concurrencyMgrOf(tx);
    Map<BlockIdBase, ?> locksHeld = locksHeldMap(mgr);
    assertEquals("SHARED", locksHeld.get(blk).toString(), "initial lock should be shared");
    int sizeBefore = locksHeld.size();

    mgr.xLock(blk); // upgrade to exclusive

    assertEquals(sizeBefore, locksHeld.size(), "upgrade should not add entries");
    assertEquals("EXCLUSIVE", locksHeld.get(blk).toString(), "lock must upgrade to exclusive");

    tx.unpin(blk);
    tx.commit();
  }

  @Test
  void twoTransactionsCanBothHoldSharedLocksRegardlessOfOrder() throws Exception {
    ensureBlockExists(TEST_FILENAME);
    BlockIdBase blk = new BlockId(TEST_FILENAME, 0);

    Tx first = (Tx) txMgr.newTx();
    Tx second = (Tx) txMgr.newTx();
    assertSharedLocksForBoth(first, second, blk);

    Tx third = (Tx) txMgr.newTx();
    Tx fourth = (Tx) txMgr.newTx();
    assertSharedLocksForBoth(fourth, third, blk);
  }

  private static void configureDbStartup(boolean startup) {
    Properties props = new Properties();
    props.setProperty(DBConfiguration.DB_STARTUP, Boolean.toString(startup));
    DBConfiguration.INSTANCE.setConfiguration(props);
  }

  private void ensureBlockExists(String filename) {
    fileMgr.append(filename);
  }

  private TxMgr txMgrWithForcedWait(long wait) {
    try {
      TxMgr mgr = new TxMgr(fileMgr, logMgr, bufferMgr, MAX_WAIT_MS);
      Field field = TxMgr.class.getDeclaredField("maxWaitTimeInMillis");
      field.setAccessible(true);
      field.setLong(mgr, wait);
      return mgr;
    } catch (ReflectiveOperationException e) {
      throw new RuntimeException("Unable to override wait time for test", e);
    }
  }

  private static ConcurrencyMgr concurrencyMgrOf(Tx tx) throws Exception {
    Field field = Tx.class.getDeclaredField("concurrencyMgr");
    field.setAccessible(true);
    return (ConcurrencyMgr) field.get(tx);
  }

  @SuppressWarnings("unchecked")
  private static Map<BlockIdBase, ?> locksHeldMap(ConcurrencyMgr mgr) throws Exception {
    Field field = ConcurrencyMgr.class.getDeclaredField("locksHeld");
    field.setAccessible(true);
    return (Map<BlockIdBase, ?>) field.get(mgr);
  }

  private void assertSharedLocksForBoth(Tx first, Tx second, BlockIdBase blk) throws Exception {
    first.pin(blk);
    first.getInt(blk, 0);

    second.pin(blk);
    second.getInt(blk, 0);

    assertNotNull(locksHeldMap(concurrencyMgrOf(first)).get(blk),
        "first tx should hold shared lock");
    assertNotNull(locksHeldMap(concurrencyMgrOf(second)).get(blk),
        "second tx should hold shared lock");

    first.unpin(blk);
    second.unpin(blk);
    first.commit();
    second.commit();
  }

  @Test
  void sharedLockWaitsUntilExclusiveReleased() throws Exception {
    ensureBlockExists(TEST_FILENAME);
    BlockIdBase blk = new BlockId(TEST_FILENAME, 0);

    Tx holder = (Tx) txMgr.newTx();
    holder.pin(blk);
    holder.setInt(blk, 0, 42, true); // acquire exclusive lock

    Tx reader = (Tx) txMgr.newTx();
    CountDownLatch started = new CountDownLatch(1);
    CountDownLatch finished = new CountDownLatch(1);
    AtomicReference<Exception> failure = new AtomicReference<>();
    AtomicBoolean acquired = new AtomicBoolean(false);

    Thread t = new Thread(() -> {
      try {
        reader.pin(blk);
        started.countDown();
        reader.getInt(blk, 0);
        acquired.set(true);
        reader.unpin(blk);
        reader.commit();
      } catch (Exception e) {
        failure.set(e);
      } finally {
        finished.countDown();
      }
    });
    t.start();

    assertTrue(started.await(1, TimeUnit.SECONDS), "reader should attempt to lock");
    assertFalse(finished.await(150, TimeUnit.MILLISECONDS), "reader should be blocked while xLock held");

    holder.unpin(blk);
    holder.commit();

    assertTrue(finished.await(1, TimeUnit.SECONDS), "reader should finish after xLock released");
    assertNull(failure.get(), () -> "reader encountered exception: " + failure.get());
    assertTrue(acquired.get(), "reader should eventually acquire shared lock");
  }

  @Test
  void sharedLockRequestTimesOutWhenExclusiveNotReleased() throws Exception {
    ensureBlockExists(TEST_FILENAME);
    BlockIdBase blk = new BlockId(TEST_FILENAME, 0);

    TxMgr shortWaitMgr = txMgrWithForcedWait(25);
    Tx holder = (Tx) shortWaitMgr.newTx();
    Tx reader = (Tx) shortWaitMgr.newTx();

    holder.pin(blk);
    holder.setInt(blk, 0, 99, true);

    reader.pin(blk);
    try {
      assertThrows(LockAbortException.class, () -> reader.getInt(blk, 0),
          "reader should time out waiting for shared lock");
    } finally {
      try {
        reader.unpin(blk);
      } catch (Exception ignored) {
      }
      reader.rollback();
      holder.unpin(blk);
      holder.commit();
    }
  }

  @Test
  void xLockWaitsForExistingLocksOrTimesOut() throws Exception {
    ensureBlockExists(TEST_FILENAME);
    BlockIdBase blk = new BlockId(TEST_FILENAME, 0);

    TxMgr shortWaitMgr = txMgrWithForcedWait(50);

    // Case 1: holder has only shared lock, requester should upgrade after release
    Tx holderS = (Tx) txMgr.newTx();
    holderS.pin(blk);
    holderS.getInt(blk, 0);

    Tx requesterS = (Tx) txMgr.newTx();
    CountDownLatch requesterStarted = new CountDownLatch(1);
    CountDownLatch requesterFinished = new CountDownLatch(1);
    AtomicBoolean upgraded = new AtomicBoolean(false);

    Executors.newSingleThreadExecutor().submit(() -> {
      try {
        requesterS.pin(blk);
        requesterStarted.countDown();
        requesterS.setInt(blk, 0, 7, true);
        upgraded.set(true);
        requesterS.unpin(blk);
        requesterS.commit();
      } catch (Exception e) {
        throw new RuntimeException(e);
      } finally {
        requesterFinished.countDown();
      }
    });

    assertTrue(requesterStarted.await(1, TimeUnit.SECONDS));
    assertFalse(requesterFinished.await(100, TimeUnit.MILLISECONDS));
    holderS.unpin(blk);
    holderS.commit();
    assertTrue(requesterFinished.await(1, TimeUnit.SECONDS));
    assertTrue(upgraded.get(), "requester should upgrade to exclusive after release");

    // Case 2: holder has XLock and short wait requester times out
    Tx holderX = (Tx) shortWaitMgr.newTx();
    Tx requesterX = (Tx) shortWaitMgr.newTx();
    holderX.pin(blk);
    holderX.setInt(blk, 0, 22, true);

    requesterX.pin(blk);
    assertThrows(LockAbortException.class, () -> requesterX.setInt(blk, 0, 33, true),
        "requester should time out waiting for exclusive lock");

    requesterX.rollback();
    holderX.unpin(blk);
    holderX.commit();
  }

  @Test
  void releaseClearsLockStateAndFreesBlocks() throws Exception {
    ensureBlockExists(TEST_FILENAME);
    BlockIdBase blk1 = new BlockId(TEST_FILENAME, 0);
    BlockIdBase blk2 = new BlockId(TEST_FILENAME, 1);
    fileMgr.append(TEST_FILENAME); // ensure second block exists

    Tx tx = (Tx) txMgr.newTx();
    tx.pin(blk1);
    tx.pin(blk2);
    tx.getInt(blk1, 0); // shared lock blk1
    tx.setInt(blk2, 0, 777, true); // exclusive lock blk2

    ConcurrencyMgr mgr = concurrencyMgrOf(tx);
    Map<BlockIdBase, ?> locksHeld = locksHeldMap(mgr);
    assertEquals(2, locksHeld.size(), "locks should exist before release");

    mgr.release();

    assertTrue(locksHeldMap(mgr).isEmpty(), "release should clear lock map");

    Tx other = (Tx) txMgr.newTx();
    other.pin(blk1);
    other.getInt(blk1, 0);
    other.unpin(blk1);
    other.commit();

    Tx otherExclusive = (Tx) txMgr.newTx();
    otherExclusive.pin(blk2);
    otherExclusive.setInt(blk2, 0, 888, true);
    otherExclusive.unpin(blk2);
    otherExclusive.commit();

    tx.unpin(blk1);
    tx.unpin(blk2);
    tx.commit();
  }

  @Test
  void releaseOnTxWithNoLocksIsNoOp() throws Exception {
    Tx tx = (Tx) txMgr.newTx();
    ConcurrencyMgr mgr = concurrencyMgrOf(tx);
    mgr.release();
    assertTrue(locksHeldMap(mgr).isEmpty(), "release with no locks should remain empty");
    tx.commit();
  }

  @Test
  void resetAllLockStateUnblocksMultipleWaiters() throws Exception {
    ensureBlockExists(TEST_FILENAME);
    BlockIdBase blk = new BlockId(TEST_FILENAME, 0);

    Tx holder = (Tx) txMgr.newTx();
    holder.pin(blk);
    holder.setInt(blk, 0, 11, true);

    CountDownLatch started = new CountDownLatch(2);
    CountDownLatch finished = new CountDownLatch(2);
    AtomicReference<Exception> unexpected = new AtomicReference<>();
    Thread t1 = new Thread(waiterTask(blk, started, finished, unexpected));
    Thread t2 = new Thread(waiterTask(blk, started, finished, unexpected));
    t1.start();
    t2.start();

    assertTrue(started.await(1, TimeUnit.SECONDS), "waiters should attempt lock acquisition");
    assertFalse(finished.await(150, TimeUnit.MILLISECONDS), "waiters should still be blocked");

    txMgr.resetAllLockState();

    assertTrue(finished.await(1, TimeUnit.SECONDS), "waiters should finish after reset");
    assertNull(unexpected.get(), () -> "unexpected exception: " + unexpected.get());

    Tx verifier = (Tx) txMgr.newTx();
    verifier.pin(blk);
    verifier.setInt(blk, 0, 222, true);
    verifier.unpin(blk);
    verifier.commit();

    holder.unpin(blk);
    holder.commit();

    t1.join();
    t2.join();
  }

  @Test
  void resetAllLockStateClearsGlobalLocks() throws Exception {
    ensureBlockExists(TEST_FILENAME);
    BlockIdBase blk = new BlockId(TEST_FILENAME, 0);

    Tx holdingTx = (Tx) txMgr.newTx();
    holdingTx.pin(blk);
    holdingTx.setInt(blk, 0, 5, true);

    // Before reset, trying to read should block/timeout. Use short wait mgr to confirm.
    TxMgr shortWait = txMgrWithForcedWait(25);
    Tx shouldTimeout = (Tx) shortWait.newTx();
    shouldTimeout.pin(blk);
    assertThrows(LockAbortException.class, () -> shouldTimeout.getInt(blk, 0),
        "lock should not be granted while existing exclusive lock held");
    shouldTimeout.unpin(blk);
    shouldTimeout.rollback();

    // Reset global state and ensure fresh tx can now acquire locks without blocking.
    txMgr.resetAllLockState();

    Tx fresh = (Tx) txMgr.newTx();
    fresh.pin(blk);
    fresh.setInt(blk, 0, 1234, true);
    fresh.unpin(blk);
    fresh.commit();

    holdingTx.unpin(blk);
    holdingTx.commit();
  }

  private Runnable waiterTask(BlockIdBase blk,
                              CountDownLatch started,
                              CountDownLatch finished,
                              AtomicReference<Exception> unexpected) {
    return () -> {
      Tx tx = (Tx) txMgr.newTx();
      try {
        tx.pin(blk);
        started.countDown();
        tx.setInt(blk, 0, 500, true);
        tx.unpin(blk);
        tx.commit();
      } catch (Exception e) {
        if (!(e instanceof LockAbortException)) {
          unexpected.compareAndSet(null, e);
        }
        try {
          tx.unpin(blk);
        } catch (Exception ignored) {
        }
        try {
          tx.rollback();
        } catch (Exception ignored) {
        }
      } finally {
        finished.countDown();
      }
    };
  }
}
