package edu.yu.dbimpl.index;

import static edu.yu.dbimpl.index.IndexTestFixtures.createEnv;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import edu.yu.dbimpl.metadata.TableMgr;
import edu.yu.dbimpl.query.Datum;
import edu.yu.dbimpl.record.LayoutBase;
import edu.yu.dbimpl.record.RID;
import edu.yu.dbimpl.record.Schema;
import edu.yu.dbimpl.record.TableScan;
import edu.yu.dbimpl.tx.TxBase;

/** Sanity checks aligned with index performance discussion points. */
final class IndexPerformanceCharacteristicTest {

  private static final int BUCKETS = 13;

  @Test
  void indexBlocksRemainSmallerThanDataBlocksForLargeRecords() throws Exception {
    try (IndexTestFixtures.DbTestEnv env = createEnv(true, BUCKETS)) {
      TableMgr tableMgr = bootstrapTableMgr(env);
      IndexMgr indexMgr = bootstrapIndexMgr(env, tableMgr);

      Schema schema = new Schema();
      schema.addIntField("id");
      schema.addStringField("payload", 50);
      schema.addStringField("padding", 50);

      TxBase tx = env.newTx();
      LayoutBase layout = tableMgr.createTable("bigdata", schema, tx);
      tx.commit();

      TxBase insertTx = env.newTx();
      TableScan scan = new TableScan(insertTx, "bigdata", layout);
      for (int i = 0; i < 60; i++) {
        scan.insert();
        scan.setInt("id", i);
        scan.setString("payload", repeat('a', 50));
        scan.setString("padding", repeat('b', 50));
      }
      String dataFile = scan.getTableFileName();
      scan.close();
      insertTx.commit();

      TxBase indexTx = env.newTx();
      int indexId = indexMgr.persistIndexDescriptor(
          indexTx, "bigdata", "id", IndexMgrBase.IndexType.STATIC_HASH);
      IndexBase index = indexMgr.instantiate(indexTx, indexId);
      TableScan replay = new TableScan(indexTx, "bigdata", layout);
      replay.beforeFirst();
      while (replay.next()) {
        RID rid = replay.getRid();
        index.insert(new Datum(replay.getInt("id")), rid);
      }
      replay.close();
      index.close();

      int dataBlocks = indexTx.size(dataFile);
      int indexBlocks = countIndexBlocks(indexTx, indexId, BUCKETS);
      indexTx.commit();

      assertTrue(dataBlocks > 0, "data blocks should be non-zero");
      assertTrue(indexBlocks > 0, "index blocks should be non-zero");
      assertTrue(dataBlocks > indexBlocks,
          "with large records, data blocks should exceed index blocks");
    }
  }

  private static int countIndexBlocks(TxBase tx, int indexId, int buckets) {
    int total = 0;
    for (int i = 0; i < buckets; i++) {
      total += tx.size(bucketFileName(indexId, i));
    }
    return total;
  }

  private static String bucketFileName(int indexId, int bucket) {
    return "idx" + indexId + "_" + bucket + ".tbl";
  }

  private static String repeat(char value, int count) {
    StringBuilder builder = new StringBuilder(count);
    for (int i = 0; i < count; i++) {
      builder.append(value);
    }
    return builder.toString();
  }

  private static TableMgr bootstrapTableMgr(IndexTestFixtures.DbTestEnv env) {
    TxBase tx = env.newTx();
    TableMgr tableMgr = new TableMgr(tx);
    tx.commit();
    return tableMgr;
  }

  private static IndexMgr bootstrapIndexMgr(IndexTestFixtures.DbTestEnv env, TableMgr tableMgr) {
    TxBase tx = env.newTx();
    IndexMgr indexMgr = new IndexMgr(tx, tableMgr);
    tx.commit();
    return indexMgr;
  }
}
