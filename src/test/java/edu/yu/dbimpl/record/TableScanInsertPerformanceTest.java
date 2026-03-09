// package edu.yu.dbimpl.record;

// import static org.junit.jupiter.api.Assertions.assertTrue;

// import java.io.File;
// import java.io.IOException;
// import java.nio.file.Files;
// import java.util.Objects;
// import java.util.Properties;

// import org.junit.jupiter.api.Test;

// import edu.yu.dbimpl.buffer.BufferMgr;
// import edu.yu.dbimpl.config.DBConfiguration;
// import edu.yu.dbimpl.file.FileMgr;
// import edu.yu.dbimpl.log.LogMgr;
// import edu.yu.dbimpl.tx.TxBase;
// import edu.yu.dbimpl.tx.TxMgr;

// /** Performance-oriented test that exercises bulk TableScan inserts. */
// public class TableScanInsertPerformanceTest {

//   private static final int BLOCK_SIZE = 400;
//   private static final int BUFFER_POOL_SIZE = 8;
//   private static final int TX_TIMEOUT_MS = 500;
//   private static final int RECORD_COUNT = 100_000;

//   @Test
//   void bulkInsertCompletesPromptly() throws Exception {
//     configureDbStartup();
//     File tempDir = Files.createTempDirectory("tablescan_insert_perf").toFile();
//     TxMgr txMgr = null;
//     try {
//       FileMgr fileMgr = new FileMgr(tempDir, BLOCK_SIZE);
//       LogMgr logMgr = new LogMgr(fileMgr, "tablescan_insert_perf.log");
//       BufferMgr bufferMgr = new BufferMgr(fileMgr, logMgr, BUFFER_POOL_SIZE, TX_TIMEOUT_MS);
//       txMgr = new TxMgr(fileMgr, logMgr, bufferMgr, TX_TIMEOUT_MS);

//       Schema schema = new Schema();
//       schema.addIntField("id");
//       schema.addStringField("name", 8);
//       schema.addBooleanField("active");
//       schema.addDoubleField("score");
//       Layout layout = new Layout(schema);

//       TxBase tx = txMgr.newTx();
//       TableScan scan = new TableScan(tx, "perf_table", layout);

//       long start = System.currentTimeMillis();
//       for (int i = 0; i < RECORD_COUNT; i++) {
//         scan.insert();
//         scan.setInt("id", i);
//         scan.setString("name", "user" + (i % 10_000));
//         scan.setBoolean("active", (i & 1) == 0);
//         scan.setDouble("score", i * 0.01);
//       }
//       scan.close();
//       tx.commit();
//       long elapsed = System.currentTimeMillis() - start;
//       System.out.println("Took " + elapsed + " time");
//       assertTrue(elapsed <= 15_000,
//           () -> "inserting " + RECORD_COUNT + " records took " + elapsed + "ms");
//     } finally {
//       if (txMgr != null) {
//         txMgr.resetAllLockState();
//       }
//       deleteDirectory(tempDir);
//     }
//   }

//   private static void configureDbStartup() {
//     Properties props = new Properties();
//     props.setProperty(DBConfiguration.DB_STARTUP, Boolean.TRUE.toString());
//     DBConfiguration.INSTANCE.setConfiguration(props);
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
