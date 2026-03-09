// package edu.yu.dbimpl.record;

// import static org.junit.jupiter.api.Assertions.assertTrue;

// import java.io.File;
// import java.io.IOException;
// import java.nio.file.Files;
// import java.util.Objects;
// import java.util.Properties;
// import java.util.concurrent.ExecutorService;
// import java.util.concurrent.Executors;
// import java.util.concurrent.TimeUnit;
// import java.util.concurrent.atomic.AtomicInteger;

// import org.junit.jupiter.api.Test;

// import edu.yu.dbimpl.buffer.BufferMgr;
// import edu.yu.dbimpl.config.DBConfiguration;
// import edu.yu.dbimpl.file.BlockId;
// import edu.yu.dbimpl.file.BlockIdBase;
// import edu.yu.dbimpl.file.FileMgr;
// import edu.yu.dbimpl.log.LogMgr;
// import edu.yu.dbimpl.tx.TxBase;
// import edu.yu.dbimpl.tx.TxMgr;
// import edu.yu.dbimpl.tx.concurrency.LockAbortException;

// /** Stress test that exercises RecordPage concurrency using real infrastructure. */
// public class RecordPageHotspotLoadTest {

//   private static final int BLOCK_SIZE = 4000;
//   private static final int BUFFER_POOL_SIZE = 12;
//   private static final int TX_TIMEOUT_MS = 1_000;
//   private static final int TOTAL_TRANSACTIONS = 5_000;
//   private static final int CONCURRENCY_LEVEL = 6;
//   private static final double READ_WRITE_RATIO = 9.0 / 1.0;

//   @Test
//   void hotspotLoadProducesContentionMetrics() throws Exception {
//     configureDbStartup();
//     File tempDir = Files.createTempDirectory("record_hotspot").toFile();
//     TxMgr txMgr = null;
//     try {
//       FileMgr fileMgr = new FileMgr(tempDir, BLOCK_SIZE);
//       LogMgr logMgr = new LogMgr(fileMgr, "record_hotspot.log");
//       BufferMgr bufferMgr = new BufferMgr(fileMgr, logMgr, BUFFER_POOL_SIZE, TX_TIMEOUT_MS);
//       txMgr = new TxMgr(fileMgr, logMgr, bufferMgr, TX_TIMEOUT_MS);

//       Schema schema = new Schema();
//       schema.addIntField("hot");
//       Layout layout = new Layout(schema);
//       String filename = "hotspot.tbl";

//       BlockIdBase hotspotBlock = initializeHotspotBlock(txMgr, layout, filename);
//       executeLoad(txMgr, layout, hotspotBlock);
//     } finally {
//       if (txMgr != null) {
//         txMgr.resetAllLockState();
//       }
//       deleteDirectory(tempDir);
//     }
//   }

//   private static BlockIdBase initializeHotspotBlock(TxMgr txMgr, Layout layout, String filename) {
//     TxBase tx = txMgr.newTx();
//     try {
//       BlockIdBase blk = tx.append(filename);
//       RecordPage page = new RecordPage(tx, blk, layout);
//       page.format();
//       int slot = page.insertAfter(RecordPageBase.BEFORE_FIRST_SLOT);
//       if (slot != 0) {
//         throw new IllegalStateException("Expected first slot to be 0 but was " + slot);
//       }
//       page.setInt(slot, "hot", 0);
//       tx.unpin(page.block());
//       tx.commit();
//       return new BlockId(blk.fileName(), blk.number());
//     } catch (RuntimeException e) {
//       safeRollback(tx);
//       throw e;
//     }
//   }

//   private static void executeLoad(TxMgr txMgr, Layout layout, BlockIdBase block) throws InterruptedException {
//     ExecutorService executor = Executors.newFixedThreadPool(CONCURRENCY_LEVEL);
//     AtomicInteger readOps = new AtomicInteger();
//     AtomicInteger writeOps = new AtomicInteger();
//     AtomicInteger totalExceptions = new AtomicInteger();
//     AtomicInteger lockAbortExceptions = new AtomicInteger();

//     long start = System.currentTimeMillis();

//     for (int i = 0; i < TOTAL_TRANSACTIONS; i++) {
//       final int txIndex = i;
//       executor.submit(() -> {
//         TxBase tx = txMgr.newTx();
//         RecordPage page = null;
//         boolean isWrite = (txIndex % 10) == 0; // 9:1 read/write ratio
//         try {
//           page = new RecordPage(tx, block, layout);
//           if (isWrite) {
//             page.setInt(0, "hot", txIndex);
//             writeOps.incrementAndGet();
//           } else {
//             page.getInt(0, "hot");
//             readOps.incrementAndGet();
//             try {
//               Thread.sleep(2L);
//             } catch (InterruptedException e) {
//               Thread.currentThread().interrupt();
//             }
//           }
//           tx.unpin(page.block());
//           tx.commit();
//         } catch (Exception ex) {
//           totalExceptions.incrementAndGet();
//           if (ex instanceof LockAbortException || ex.getCause() instanceof LockAbortException) {
//             lockAbortExceptions.incrementAndGet();
//           }
//           safeUnpin(tx, page);
//           safeRollback(tx);
//         }
//       });
//     }

//     executor.shutdown();
//     assertTrue(executor.awaitTermination(180, TimeUnit.SECONDS), "load test tasks timed out");
//     long elapsed = System.currentTimeMillis() - start;

//     int completedOps = readOps.get() + writeOps.get();
//     double observedRatio = (writeOps.get() == 0) ? Double.POSITIVE_INFINITY
//         : (double) readOps.get() / writeOps.get();

//     System.out.printf(
//         "RecordPage hotspot load -- reads=%d, writes=%d, exceptions=%d (lockAbort=%d), elapsed=%dms%n",
//         readOps.get(), writeOps.get(), totalExceptions.get(), lockAbortExceptions.get(), elapsed);

//     assertTrue(completedOps > 0, "expected at least one successful operation");
//     assertTrue(observedRatio >= READ_WRITE_RATIO / 2,
//         "read/write ratio should heavily favor reads");
//     //assertTrue(totalExceptions.get() > 0,
//         //"contention on shared record page should produce aborts/timeouts");
//   }

//   private static void configureDbStartup() {
//     Properties props = new Properties();
//     props.setProperty(DBConfiguration.DB_STARTUP, Boolean.TRUE.toString());
//     DBConfiguration.INSTANCE.setConfiguration(props);
//   }

//   private static void safeRollback(TxBase tx) {
//     try {
//       tx.rollback();
//     } catch (Exception ignored) {
//       // best effort
//     }
//   }

//   private static void safeUnpin(TxBase tx, RecordPage page) {
//     if (page == null) {
//       return;
//     }
//     try {
//       tx.unpin(page.block());
//     } catch (Exception ignored) {
//     }
//   }

//   private static void deleteDirectory(File dir) {
//     if (dir == null || !dir.exists()) {
//       return;
//     }
//     for (File child : Objects.requireNonNullElse(dir.listFiles(), new File[0])) {
//       if (child.isDirectory()) {
//         deleteDirectory(child);
//       } else {
//         child.delete();
//       }
//     }
//     dir.delete();
//   }
// }
