package edu.yu.dbimpl.index;

import static edu.yu.dbimpl.index.IndexTestFixtures.createEnv;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.HashSet;

import org.junit.jupiter.api.Test;

import edu.yu.dbimpl.metadata.TableMgr;
import edu.yu.dbimpl.query.Datum;
import edu.yu.dbimpl.record.LayoutBase;
import edu.yu.dbimpl.record.RID;
import edu.yu.dbimpl.record.Schema;
import edu.yu.dbimpl.record.TableScan;
import edu.yu.dbimpl.tx.TxBase;

final class StaticHashIndexIntegrationTest {

  private static final int BUCKETS = 11;

  @Test
  void indexRoundTripOverTableRecords() throws Exception {
    try (IndexTestFixtures.DbTestEnv env = createEnv(true, BUCKETS)) {
      TableMgr tableMgr = bootstrapTableMgr(env);
      IndexMgr indexMgr = bootstrapIndexMgr(env, tableMgr);

      Schema schema = new Schema();
      schema.addIntField("id");
      schema.addStringField("name", 12);
      schema.addBooleanField("active");
      schema.addDoubleField("score");

      TxBase tx = env.newTx();
      LayoutBase layout = tableMgr.createTable("people", schema, tx);
      tx.commit();

      Map<String, List<RID>> expectedByName = new HashMap<>();
      Map<Integer, RID> expectedById = new HashMap<>();

      TxBase insertTx = env.newTx();
      TableScan scan = new TableScan(insertTx, "people", layout);
      insertRecord(scan, 1, "alice", true, 9.5, expectedByName, expectedById);
      insertRecord(scan, 2, "bob", false, 7.0, expectedByName, expectedById);
      insertRecord(scan, 3, "alice", true, 8.1, expectedByName, expectedById);
      scan.close();
      insertTx.commit();

      TxBase indexTx = env.newTx();
      int nameIndexId = indexMgr.persistIndexDescriptor(
          indexTx, "people", "name", IndexMgrBase.IndexType.STATIC_HASH);
      int idIndexId = indexMgr.persistIndexDescriptor(
          indexTx, "people", "id", IndexMgrBase.IndexType.STATIC_HASH);

      IndexBase nameIndex = indexMgr.instantiate(indexTx, nameIndexId);
      IndexBase idIndex = indexMgr.instantiate(indexTx, idIndexId);

      TableScan replay = new TableScan(indexTx, "people", layout);
      replay.beforeFirst();
      while (replay.next()) {
        RID rid = replay.getRid();
        nameIndex.insert(new Datum(replay.getString("name")), rid);
        idIndex.insert(new Datum(replay.getInt("id")), rid);
      }
      replay.close();

      List<RID> aliceRids = collectRids(nameIndex, new Datum("alice"));
      assertEquals(new HashSet<>(expectedByName.get("alice")), new HashSet<>(aliceRids));

      RID id2 = expectedById.get(2);
      idIndex.beforeFirst(new Datum(2));
      assertTrue(idIndex.next());
      assertEquals(id2, idIndex.getRID());
      assertFalse(idIndex.next());

      nameIndex.delete(new Datum("alice"), aliceRids.get(0));
      List<RID> remaining = collectRids(nameIndex, new Datum("alice"));
      assertEquals(1, remaining.size());

      nameIndex.close();
      idIndex.close();
      indexTx.commit();
    }
  }

  @Test
  void indexLookupReturnsRidUsableByTableScan() throws Exception {
    try (IndexTestFixtures.DbTestEnv env = createEnv(true, BUCKETS)) {
      TableMgr tableMgr = bootstrapTableMgr(env);
      IndexMgr indexMgr = bootstrapIndexMgr(env, tableMgr);

      Schema schema = new Schema();
      schema.addIntField("id");
      schema.addStringField("name", 10);
      schema.addDoubleField("score");

      TxBase tx = env.newTx();
      LayoutBase layout = tableMgr.createTable("scores", schema, tx);
      tx.commit();

      TxBase insertTx = env.newTx();
      TableScan scan = new TableScan(insertTx, "scores", layout);
      scan.insert();
      scan.setInt("id", 42);
      scan.setString("name", "alice");
      scan.setDouble("score", 9.25);
      RID aliceRid = scan.getRid();
      scan.close();
      insertTx.commit();

      TxBase indexTx = env.newTx();
      int indexId = indexMgr.persistIndexDescriptor(
          indexTx, "scores", "id", IndexMgrBase.IndexType.STATIC_HASH);
      IndexBase index = indexMgr.instantiate(indexTx, indexId);
      index.insert(new Datum(42), aliceRid);

      index.beforeFirst(new Datum(42));
      assertTrue(index.next());
      RID rid = index.getRID();

      TableScan lookup = new TableScan(indexTx, "scores", layout);
      lookup.moveToRid(rid);
      assertEquals(42, lookup.getInt("id"));
      assertEquals("alice", lookup.getString("name"));
      assertEquals(9.25, lookup.getDouble("score"));
      lookup.close();

      index.close();
      indexTx.commit();
    }
  }

  @Test
  void indexDataPersistsAcrossRestart() throws Exception {
    File dbDir;
    int indexId;
    try (IndexTestFixtures.DbTestEnv env = createEnv(true, null, false, BUCKETS)) {
      dbDir = env.dbDir();
      TableMgr tableMgr = bootstrapTableMgr(env);
      IndexMgr indexMgr = bootstrapIndexMgr(env, tableMgr);

      Schema schema = new Schema();
      schema.addIntField("id");
      schema.addStringField("name", 8);

      TxBase tx = env.newTx();
      LayoutBase layout = tableMgr.createTable("users", schema, tx);
      tx.commit();

      TxBase insertTx = env.newTx();
      TableScan scan = new TableScan(insertTx, "users", layout);
      scan.insert();
      scan.setInt("id", 1);
      scan.setString("name", "ann");
      RID rid = scan.getRid();
      scan.close();

      indexId = indexMgr.persistIndexDescriptor(
          insertTx, "users", "id", IndexMgrBase.IndexType.STATIC_HASH);
      IndexBase index = indexMgr.instantiate(insertTx, indexId);
      index.insert(new Datum(1), rid);
      index.close();
      insertTx.commit();
    }

    try (IndexTestFixtures.DbTestEnv env = createEnv(false, dbDir, true, BUCKETS)) {
      TableMgr tableMgr = bootstrapTableMgr(env);
      IndexMgr indexMgr = bootstrapIndexMgr(env, tableMgr);

      TxBase tx = env.newTx();
      IndexBase index = indexMgr.instantiate(tx, indexId);
      index.beforeFirst(new Datum(1));
      assertTrue(index.next());
      index.close();
      tx.commit();
    }
  }

  private static void insertRecord(TableScan scan, int id, String name, boolean active,
                                   double score, Map<String, List<RID>> byName,
                                   Map<Integer, RID> byId) {
    scan.insert();
    scan.setInt("id", id);
    scan.setString("name", name);
    scan.setBoolean("active", active);
    scan.setDouble("score", score);
    RID rid = scan.getRid();
    byName.computeIfAbsent(name, k -> new ArrayList<>()).add(rid);
    byId.put(id, rid);
  }

  private static List<RID> collectRids(IndexBase index, Datum key) {
    List<RID> rids = new ArrayList<>();
    index.beforeFirst(key);
    while (index.next()) {
      rids.add(index.getRID());
    }
    return rids;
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
