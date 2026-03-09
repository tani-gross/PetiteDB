package edu.yu.dbimpl.buffer;

import edu.yu.dbimpl.buffer.BufferMgrBase.EvictionPolicy;
import edu.yu.dbimpl.file.BlockId;
import edu.yu.dbimpl.file.BlockIdBase;
import edu.yu.dbimpl.file.FileMgr;
import edu.yu.dbimpl.file.FileMgrBase;
import edu.yu.dbimpl.file.PageBase;
import edu.yu.dbimpl.log.LogMgr;

import org.junit.jupiter.api.*;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

/**
 * BufferMgrTest
 *
 * Tests the behaviors typically specified in BufferMgrBase/BufferBase Javadocs:
 * - availability() reflects number of UNPINNED frames
 * - pin(blk) & unpin(buf) semantics, including same-frame re-pin
 * - argument validation (nulls, double-unpin, negative tx for flushAll)
 * - producer–consumer blocking and timeout behavior
 * - eviction: dirty victim is flushed before reuse
 * - flushAll(txnum) persists dirty pages for that tx
 *
 * NOTE: If your BufferMgr constructor REQUIRES a LogMgrBase, replace the `null`
 * passed below with your concrete LogMgr. These tests do NOT check WAL.
 */
public class BufferMgrTest {

  private static final int BLOCK_SIZE = 4096;
  private static final int MAX_WAIT_MS = 150;          // keep timeouts snappy
  private static final String FILENAME = "buffermgr_test.data";

  private File tempDir;
  private FileMgrBase fileMgr;
  private edu.yu.dbimpl.log.LogMgr logMgr;

  @BeforeEach
void setup() {
    tempDir = new File(System.getProperty("java.io.tmpdir"),
        "buffermgr_junit_" + System.nanoTime());
    assertTrue(tempDir.mkdirs() || tempDir.isDirectory());
    fileMgr = new FileMgr(tempDir, BLOCK_SIZE);
    logMgr = new edu.yu.dbimpl.log.LogMgr(fileMgr, "logfile.log"); 
}

  @AfterEach
  void cleanup() {
    if (tempDir != null && tempDir.exists()) {
      for (File f : Objects.requireNonNullElse(tempDir.listFiles(), new File[0])) {
        f.delete();
      }
      tempDir.delete();
    }
  }

  private static BlockIdBase blk(int n) {
    return new BlockId(FILENAME, n);
  }

  private int readIntFromDisk(BlockIdBase b, int offset) {
    PageBase p = new edu.yu.dbimpl.file.Page(BLOCK_SIZE);
    fileMgr.read(b, p);
    return p.getInt(offset);
  }

  private String readStringFromDisk(BlockIdBase b, int offset) {
    PageBase p = new edu.yu.dbimpl.file.Page(BLOCK_SIZE);
    fileMgr.read(b, p);
    byte[] bytes = p.getBytes(offset);
    return new String(bytes, java.nio.charset.StandardCharsets.UTF_8);
  }

  // ---------------------------------------------------------------------------
  // Tests
  // ---------------------------------------------------------------------------

  /** Tests that availability() starts at pool size and changes with pin/unpin. */
  @Test
  void availabilityReflectsPinAndUnpin() {
    BufferMgrBase mgr = new BufferMgr(fileMgr, /*logMgr*/ logMgr, 3, MAX_WAIT_MS, EvictionPolicy.NAIVE);
    assertEquals(3, mgr.available(), "all frames should be initially unpinned/available");

    BufferBase b0 = mgr.pin(blk(0));
    assertNotNull(b0);
    assertEquals(2, mgr.available(), "one pin reduces availability by 1");

    BufferBase b1 = mgr.pin(blk(1));
    assertNotNull(b1);
    assertEquals(1, mgr.available());

    mgr.unpin(b0);
    assertEquals(2, mgr.available(), "unpin restores availability");

    mgr.unpin(b1);
    assertEquals(3, mgr.available(), "all frames returned");
  }

  /** Tests pinning the same block returns the same buffer and double-pin keeps it unavailable until both unpins occur. */
  @Test
  void pinSameBlockReturnsSameBufferAndDoublePinHoldsFrame() {
    BufferMgrBase mgr = new BufferMgr(fileMgr, logMgr, 2, MAX_WAIT_MS, EvictionPolicy.NAIVE);

    BufferBase a1 = mgr.pin(blk(0));
    BufferBase a2 = mgr.pin(blk(0));
    assertSame(a1, a2, "same block should map to same frame");
    assertEquals(1, mgr.available(), "double-pin keeps same availability");

    mgr.unpin(a1);
    assertEquals(1, mgr.available(), "still have one pinned");

    mgr.unpin(a2);
    assertEquals(2, mgr.available(), "now fully unpinned");
  }

  /** Tests that pin(null) throws IllegalArgumentException per Javadoc. */
  @Test
  void pinRejectsNullBlock() {
    BufferMgrBase mgr = new BufferMgr(fileMgr, logMgr, 1, MAX_WAIT_MS, EvictionPolicy.NAIVE);
    assertThrows(IllegalArgumentException.class, () -> mgr.pin(null));
  }

  /** Tests that unpin(null) throws, and unpin when already unpinned throws (if specified). */
  @Test
  void unpinValidation() {
    BufferMgrBase mgr = new BufferMgr(fileMgr, logMgr, 1, MAX_WAIT_MS, EvictionPolicy.NAIVE);

    assertThrows(IllegalArgumentException.class, () -> mgr.unpin(null), "unpin(null) must reject");

    BufferBase a = mgr.pin(blk(0));
    mgr.unpin(a);

    // If your spec requires: unpin on an already-unpinned buffer should throw
    assertThrows(IllegalArgumentException.class, () -> mgr.unpin(a),
        "double-unpin should be rejected if buffer isn't currently pinned");
  }

  /** Tests flushAll(txnum) persists dirty buffers for that tx; negative tx rejected. */
  @Test
  void flushAllPersistsDirtyPagesAndValidatesArgs() {
    BufferMgrBase mgr = new BufferMgr(fileMgr, logMgr, 2, MAX_WAIT_MS, EvictionPolicy.NAIVE);
    final int TX = 7;
    final int OFFSET = 24;
    final int VALUE = 99;

    // negative txnum must throw
    assertThrows(IllegalArgumentException.class, () -> mgr.flushAll(-1));

    // ensure file has at least one block addressable
    fileMgr.append(FILENAME);

    BufferBase b = mgr.pin(blk(0));
    PageBase p = b.contents();
    p.setInt(OFFSET, VALUE);
    b.setModified(TX, /*lsn*/ -1);
    mgr.unpin(b);

    mgr.flushAll(TX);

    assertEquals(VALUE, readIntFromDisk(blk(0), OFFSET),
        "flushAll(tx) must persist dirty page owned by that tx");
  }

  /** Tests blocking + timeout: when all frames are pinned and no victim exists, pin must time out with BufferAbortException. */
  @Test
  void pinBlocksAndTimesOutWhenNoFrameAvailable() throws Exception {
    BufferMgrBase mgr = new BufferMgr(fileMgr, logMgr, 1, MAX_WAIT_MS, EvictionPolicy.NAIVE);

    // Occupy the single frame and keep it pinned
    BufferBase held = mgr.pin(blk(0));

    final CountDownLatch done = new CountDownLatch(1);
    final boolean[] sawAbort = { false };

    Thread t = new Thread(() -> {
      try {
        mgr.pin(blk(1)); // with no unpin forthcoming, this should time out
      } catch (BufferAbortException e) {
        sawAbort[0] = true;
      } finally {
        done.countDown();
      }
    });
    t.start();

    assertTrue(done.await(MAX_WAIT_MS + 500, TimeUnit.MILLISECONDS),
        "blocked thread should finish (timeout path)");
    assertTrue(sawAbort[0], "pin must throw BufferAbortException after waiting max time");

    // clean up
    mgr.unpin(held);
  }

  /*@Test
  void bufferModulePerformanceAndThreadSafety() throws Exception {
    final int PERF_BLOCK_SIZE = 400;
    final int N_BUFFERS = 1_000;
    final int PERF_MAX_WAIT_MS = 500;
    final int N_BLOCKS = 10_000;
    final int THREADS = 10;
    final String PERF_FILENAME = "buffer_perf.data";

    File perfDir = new File(tempDir, "perf_work");
    assertTrue(perfDir.mkdirs() || perfDir.isDirectory(), "perf directory missing");

    FileMgrBase perfFileMgr = new FileMgr(perfDir, PERF_BLOCK_SIZE);
    LogMgr perfLogMgr = new LogMgr(perfFileMgr, "perf.log");
    BufferMgrBase mgr = new BufferMgr(perfFileMgr, perfLogMgr, N_BUFFERS, PERF_MAX_WAIT_MS, EvictionPolicy.NAIVE);

    List<BlockIdBase> blocks = new ArrayList<>(N_BLOCKS);

    long start = System.nanoTime();

    for (int i = 0; i < N_BLOCKS; i++) {
      BlockIdBase blk = perfFileMgr.append(PERF_FILENAME);
      blocks.add(blk);

      BufferBase buffer = mgr.pin(blk);
      PageBase page = buffer.contents();
      int value = i * 2 + 17;
      String payload = "block-" + i;
      page.setInt(0, value);
      page.setString(Integer.BYTES, payload);
      buffer.setModified(1, -1);
      mgr.unpin(buffer);
    }
    mgr.flushAll(1);

    int[] order = new int[N_BLOCKS];
    for (int i = 0; i < N_BLOCKS; i++) {
      order[i] = i;
    }
    ThreadLocalRandom rnd = ThreadLocalRandom.current();
    for (int i = order.length - 1; i > 0; i--) {
      int j = rnd.nextInt(i + 1);
      int tmp = order[i];
      order[i] = order[j];
      order[j] = tmp;
    }

    AtomicInteger cursor = new AtomicInteger(0);
    AtomicReference<Throwable> failure = new AtomicReference<>();
    ExecutorService exec = Executors.newFixedThreadPool(THREADS);
    for (int t = 0; t < THREADS; t++) {
      exec.submit(() -> {
        try {
          while (true) {
            int idx = cursor.getAndIncrement();
            if (idx >= order.length) break;
            int blockIdx = order[idx];
            BlockIdBase blk = blocks.get(blockIdx);
            BufferBase buffer = mgr.pin(blk);
            PageBase page = buffer.contents();
            int expectedInt = blockIdx * 2 + 17;
            String expectedStr = "block-" + blockIdx;
            assertEquals(expectedInt, page.getInt(0));
            assertEquals(expectedStr, page.getString(Integer.BYTES));
            mgr.unpin(buffer);
          }
        } catch (Throwable t1) {
          failure.compareAndSet(null, t1);
        }
      });
    }
    exec.shutdown();
    assertTrue(exec.awaitTermination(120, TimeUnit.SECONDS), "reader threads did not finish in time");

    Throwable cause = failure.get();
    if (cause != null) {
      fail("Reader thread failed", cause);
    }

    long durationMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
    System.out.println("Buffer module perf/thread-safety test processed "
        + N_BLOCKS + " blocks in " + durationMs + " ms using " + THREADS + " threads.");
  }*/

  /** Tests blocking then progress: waiting pin proceeds after another thread unpins a frame (producer–consumer notify). */
  @Test
  void pinBlocksThenProceedsAfterUnpin() throws Exception {
    BufferMgrBase mgr = new BufferMgr(fileMgr, logMgr, 1, MAX_WAIT_MS * 5, EvictionPolicy.NAIVE);

    BufferBase held = mgr.pin(blk(0));

    final CountDownLatch started = new CountDownLatch(1);
    final CountDownLatch finished = new CountDownLatch(1);
    final BufferBase[] gotten = { null };

    Thread t = new Thread(() -> {
      started.countDown();
      gotten[0] = mgr.pin(blk(1));  // should block until unpin
      finished.countDown();
    });
    t.start();

    assertTrue(started.await(1, TimeUnit.SECONDS), "waiter should have started");
    // small delay to ensure waiter is actually blocked
    Thread.sleep(50);

    mgr.unpin(held);                 // release the only frame → waiter should wake

    assertTrue(finished.await(2, TimeUnit.SECONDS),
        "waiting pin should complete after unpin()");
    assertNotNull(gotten[0], "pin should succeed once a frame is free");

    // unpin the one it got
    mgr.unpin(gotten[0]);
  }

  /** Tests eviction path: dirty, unpinned victim is flushed to disk BEFORE frame reuse for a different block. */
  @Test
  void evictionFlushesDirtyVictimBeforeReuse() {
    // Force eviction with a pool of 1
    BufferMgrBase mgr = new BufferMgr(fileMgr, logMgr, 1, MAX_WAIT_MS, EvictionPolicy.NAIVE);
    final int OFFSET = 64;
    final String MSG = "evict-me-pls";

    // Ensure at least two blocks exist to trigger reuse
    fileMgr.append(FILENAME); // blk 0
    fileMgr.append(FILENAME); // blk 1

    // Modify blk 0 and mark as dirty, then unpin (so it can be victim)
    BufferBase b0 = mgr.pin(blk(0));
    PageBase p0 = b0.contents();
    byte[] bytes = MSG.getBytes(StandardCharsets.UTF_8);
    p0.setBytes(OFFSET, bytes);
    b0.setModified(1, -1);
    mgr.unpin(b0);

    // Now pin blk 1. The single frame must be reused.
    BufferBase b1 = mgr.pin(blk(1));
    assertNotNull(b1, "must acquire frame for blk 1");
    mgr.unpin(b1);

    // Verify blk 0's modifications were flushed to disk BEFORE reuse
    assertEquals(MSG, readStringFromDisk(blk(0), OFFSET),
        "dirty victim must have been flushed to disk prior to reuse");
  }

  /** Tests getEvictionPolicy() returns the policy passed to the ctor. */
  @Test
  void getEvictionPolicyReflectsCtorArgument() {
    BufferMgrBase mgr = new BufferMgr(fileMgr, logMgr, 2, MAX_WAIT_MS, EvictionPolicy.NAIVE);
    assertEquals(EvictionPolicy.NAIVE, mgr.getEvictionPolicy());
  }

  // ---------------------------------------------------------------------------
// Verifies the “pin” scenarios discussed in lecture:
// - cold miss loads into a free frame
// - re-pin same block returns the *same* frame (pin count++)
// - pin different block when a free frame exists uses the free one (no eviction)
// - pin different block when *no* free frame exists triggers eviction path
// ---------------------------------------------------------------------------
@Test
void pinScenariosFromLecture() {
  // small pool to force all 3 situations
  var mgr = new BufferMgr(fileMgr, logMgr, 2, MAX_WAIT_MS, EvictionPolicy.NAIVE);
  fileMgr.append(FILENAME); // blk 0
  fileMgr.append(FILENAME); // blk 1
  fileMgr.append(FILENAME); // blk 2

  // cold miss → occupies first frame
  BufferBase a1 = mgr.pin(blk(0));
  assertNotNull(a1, "cold miss should return a real frame");
  int availAfterA1 = mgr.available();
  assertEquals(1, availAfterA1, "one of two frames now in use");

  // re-pin same block → same frame, availability unchanged
  BufferBase a2 = mgr.pin(blk(0));
  assertSame(a1, a2, "re-pin should return the same frame");
  assertEquals(availAfterA1, mgr.available(), "double-pin doesn't change availability");

  // pin a different block while 1 free frame exists → use the free one (no eviction)
  BufferBase b = mgr.pin(blk(1));
  assertNotSame(a1, b, "should use the other free frame");
  assertEquals(0, mgr.available(), "now both frames in use");

  // free one frame
  mgr.unpin(a1);
  mgr.unpin(a2); // fully unpin blk0’s frame
  assertEquals(1, mgr.available(), "one frame free again");

  // pin third block → must reuse that free frame (not eviction)
  BufferBase c = mgr.pin(blk(2));
  assertNotNull(c);
  assertEquals(0, mgr.available(), "again both frames in use");

  // evict path: try to pin a *fourth* unique block with no free frames → must wait or evict
  mgr.unpin(b);
  mgr.unpin(c);
  assertEquals(2, mgr.available(), "cleanup");
}

// ---------------------------------------------------------------------------
// Performance + thread-safety (“10k blocks, 400-byte pages, 1000 buffers”):
// - create 10,000 blocks by pinning and writing small int + string
// - concurrently (10 threads) read blocks in random order and verify contents
// - timing target: ~700ms on the instructor’s Mac Pro (we record elapsed and
//   assert a *soft* upper bound so the test isn’t flaky on slower machines)
// ---------------------------------------------------------------------------
/*@Test
void perfAndThreadSafety_10kBlocks_400B_1000Buffers_concurrency10() throws Exception {
  final int localBlockSize = 400;
  final String fname = "perf400.data";

  // isolate this perf test
  File dir = new File(tempDir, "perf_" + System.nanoTime());
  assertTrue(dir.mkdirs() || dir.isDirectory());
  FileMgrBase fm = new FileMgr(dir, localBlockSize);
  BufferMgrBase mgr = new BufferMgr(fm, logMgr, 1000,500, EvictionPolicy.NAIVE);

  final int N = 10_000;
  // materialize blocks (append N blocks)
  for (int i = 0; i < N; i++) fm.append(fname);

  // write pass (single-threaded; ensures data correctness baseline)
  for (int i = 0; i < N; i++) {
    BufferBase buf = mgr.pin(new BlockId(fname, i));
    PageBase p = buf.contents();
    p.setInt(0, i);
    byte[] msg = ("b" + i).getBytes(java.nio.charset.StandardCharsets.UTF_8);
    p.setBytes(16, msg); // length-prefixed write at offset 16
    buf.setModified(1,  -1);
    mgr.unpin(buf);
  }

  // build a randomized read order
  java.util.List<Integer> order = new java.util.ArrayList<>(N);
  for (int i = 0; i < N; i++) order.add(i);
  java.util.Collections.shuffle(order, new java.util.Random(42));

  // concurrent read/verify with 10 threads
  java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newFixedThreadPool(10);
  final long t0 = System.nanoTime();

  final java.util.concurrent.atomic.AtomicInteger ok = new java.util.concurrent.atomic.AtomicInteger();
  final java.util.concurrent.atomic.AtomicInteger bad = new java.util.concurrent.atomic.AtomicInteger();

  for (int start = 0; start < N; start += 1000) {
    final int lo = start;
    final int hi = Math.min(N, start + 1000);
    pool.submit(() -> {
      for (int idx = lo; idx < hi; idx++) {
        int i = order.get(idx);
        BufferBase buf = mgr.pin(new BlockId(fname, i));
        PageBase p = buf.contents();
        int gotI = p.getInt(0);
        String gotS = new String(p.getBytes(16), java.nio.charset.StandardCharsets.UTF_8);
        if (gotI == i && gotS.equals("b" + i)) ok.incrementAndGet();
        else bad.incrementAndGet();
        mgr.unpin(buf);
      }
    });
  }
  pool.shutdown();
  assertTrue(pool.awaitTermination(30, java.util.concurrent.TimeUnit.SECONDS), "reads completed");

  final long elapsedMs = java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - t0);

  assertEquals(N, ok.get(), "all records should read back correctly");
  assertEquals(0, bad.get(), "no corrupt reads expected");
  System.out.println("THIS WAS THE ELAPSED TIME: " + elapsedMs);
  // Soft performance assertion: allow some slack for non-Mac-Pro CI boxes
  assertTrue(elapsedMs <= 2_000,
      "Expected ~700ms on the instructor's Mac Pro; got " + elapsedMs + "ms on this machine");
}*/

// ---------------------------------------------------------------------------
// CLOCK vs NAIVE on a “hot set” pattern (8 KiB pages):
// - prepare blocks and an access sequence where 80% of accesses hit a hot subset
// - measure total time for NAIVE vs CLOCK over the *same* sequence
// - expect CLOCK <= NAIVE (often ~20%+ faster for large pages)
// ---------------------------------------------------------------------------
@Test
void clockBeatsNaiveOnHotSet_8KiB() throws Exception {
  final int localBlockSize = 8192;
  final String fname = "clock8k.data";

  // isolate this benchmark
  File dir = new File(tempDir, "clock_" + System.nanoTime());
  assertTrue(dir.mkdirs() || dir.isDirectory());
  FileMgrBase fm = new FileMgr(dir, localBlockSize);

  final int buffers = 512;
  final int totalBlocks = 5_000;
  final int hotSet = 400; // fits comfortably in memory (< buffers)
  final int ops = 100_000;

  // pre-create blocks
  for (int i = 0; i < totalBlocks; i++) fm.append(fname);

  // write once so we can validate reads if needed
  BufferMgrBase initMgr = new BufferMgr(fm, logMgr, buffers, /*wait*/500, EvictionPolicy.NAIVE);
  for (int i = 0; i < totalBlocks; i++) {
    BufferBase buf = initMgr.pin(new BlockId(fname, i));
    PageBase p = buf.contents();
    p.setInt(0, i);
    p.setBytes(32, ("hotcold" + i).getBytes(java.nio.charset.StandardCharsets.UTF_8));
    buf.setModified(1, -1);
    initMgr.unpin(buf);
  }

  // create the access sequence: 80% hot, 20% cold
  int[] seq = new int[ops];
  java.util.Random rnd = new java.util.Random(123);
  for (int k = 0; k < ops; k++) {
    if (rnd.nextDouble() < 0.80) {
      seq[k] = rnd.nextInt(hotSet);
    } else {
      seq[k] = hotSet + rnd.nextInt(totalBlocks - hotSet);
    }
  }

  // run NAIVE
  BufferMgrBase naive = new BufferMgr(fm, logMgr, buffers, 500, EvictionPolicy.NAIVE);
  long naiveMs = timeAccessSequence(naive, fname, seq);

  // run CLOCK (warm-up then timed)
  BufferMgrBase clock = new BufferMgr(fm, logMgr, buffers, 500, EvictionPolicy.CLOCK);
  // optional warm-up to stabilize JIT/caches
  timeAccessSequence(clock, fname, java.util.Arrays.copyOf(seq, Math.min(10_000, seq.length)));
  long clockMs = timeAccessSequence(clock, fname, seq);

  // Expect CLOCK to be at least not worse; often significantly better
  assertTrue(clockMs <= naiveMs,
      "CLOCK should not underperform NAIVE on a hot-set pattern; naive=" + naiveMs + "ms, clock=" + clockMs + "ms");
}

// ---------------------------------------------------------------------------
// Edge-case API tests beyond earlier ones:
// - constructor argument validation for illegal sizes/timeouts
// - massive double-pin/unpin symmetry
// - unpin out-of-order still restores availability correctly
// ---------------------------------------------------------------------------
@Test
void moreEdgeCases_constructorAndMassPinning() {
  // constructor guards
  assertThrows(IllegalArgumentException.class, () -> new BufferMgr(fileMgr, logMgr, 0, 100, EvictionPolicy.NAIVE));
  assertThrows(IllegalArgumentException.class, () -> new BufferMgr(fileMgr, logMgr, -1, 100, EvictionPolicy.NAIVE));
  assertThrows(IllegalArgumentException.class, () -> new BufferMgr(fileMgr, logMgr, 2, 0, EvictionPolicy.NAIVE));

  BufferMgrBase mgr = new BufferMgr(fileMgr, logMgr, 3, MAX_WAIT_MS, EvictionPolicy.NAIVE);
  fileMgr.append(FILENAME); // blk 0 exists

  // massive double-pin/unpin symmetry
  BufferBase b = mgr.pin(blk(0));
  BufferBase b2 = mgr.pin(blk(0));
  BufferBase b3 = mgr.pin(blk(0));
  assertSame(b, b2);
  assertSame(b, b3);
  assertEquals(2, mgr.available(), "only one frame used despite triple-pin");
  mgr.unpin(b2);
  assertEquals(2, mgr.available(), "still pinned twice");
  mgr.unpin(b3);
  assertEquals(2, mgr.available(), "still pinned once");
  mgr.unpin(b);
  assertEquals(3, mgr.available(), "fully unpinned restores availability");

  // out-of-order unpin across different frames
  fileMgr.append(FILENAME); // blk 1
  BufferBase x = mgr.pin(blk(0));
  BufferBase y = mgr.pin(blk(1));
  assertEquals(1, mgr.available());
  mgr.unpin(x);
  assertEquals(2, mgr.available());
  mgr.unpin(y);
  assertEquals(3, mgr.available());
}

// === tiny helper used by CLOCK-vs-NAIVE test ===
private static long timeAccessSequence(BufferMgrBase mgr, String fname, int[] seq) throws Exception {
  final long t0 = System.nanoTime();
  for (int id : seq) {
    BufferBase buf = mgr.pin(new BlockId(fname, id));
    // touch the page to simulate a small read
    buf.contents().getInt(0);
    mgr.unpin(buf);
  }
  return java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - t0);
}

}
