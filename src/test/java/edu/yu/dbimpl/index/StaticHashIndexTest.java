package edu.yu.dbimpl.index;

import static edu.yu.dbimpl.index.IndexTestFixtures.createEnv;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import edu.yu.dbimpl.metadata.TableMgr;
import edu.yu.dbimpl.query.Datum;
import edu.yu.dbimpl.record.LayoutBase;
import edu.yu.dbimpl.record.RID;
import edu.yu.dbimpl.record.Schema;
import edu.yu.dbimpl.tx.TxBase;

final class StaticHashIndexTest {

  private static final int BUCKETS = 5;

  @Test
  void nextRequiresSearchKey() throws Exception {
    try (IndexTestFixtures.DbTestEnv env = createEnv(true, BUCKETS)) {
      TableMgr tableMgr = bootstrapTableMgr(env);
      IndexMgr indexMgr = bootstrapIndexMgr(env, tableMgr);
      createUserTable(tableMgr, env);

      TxBase tx = env.newTx();
      int id = indexMgr.persistIndexDescriptor(
          tx, "users", "id", IndexMgrBase.IndexType.STATIC_HASH);
      IndexBase index = indexMgr.instantiate(tx, id);

      assertThrows(IllegalStateException.class, index::next);

      index.close();
      tx.commit();
    }
  }

  @Test
  void beforeFirstRejectsIncompatibleKeys() throws Exception {
    try (IndexTestFixtures.DbTestEnv env = createEnv(true, BUCKETS)) {
      TableMgr tableMgr = bootstrapTableMgr(env);
      IndexMgr indexMgr = bootstrapIndexMgr(env, tableMgr);
      createUserTable(tableMgr, env);

      TxBase tx = env.newTx();
      int id = indexMgr.persistIndexDescriptor(
          tx, "users", "id", IndexMgrBase.IndexType.STATIC_HASH);
      IndexBase index = indexMgr.instantiate(tx, id);

      assertThrows(IllegalArgumentException.class, () -> index.beforeFirst(null));
      assertThrows(IllegalArgumentException.class, () -> index.beforeFirst(new Datum("bad")));

      index.close();
      tx.commit();
    }
  }

  @Test
  void insertAndSearchByKey() throws Exception {
    try (IndexTestFixtures.DbTestEnv env = createEnv(true, BUCKETS)) {
      TableMgr tableMgr = bootstrapTableMgr(env);
      IndexMgr indexMgr = bootstrapIndexMgr(env, tableMgr);
      createUserTable(tableMgr, env);

      TxBase tx = env.newTx();
      int id = indexMgr.persistIndexDescriptor(
          tx, "users", "id", IndexMgrBase.IndexType.STATIC_HASH);
      IndexBase index = indexMgr.instantiate(tx, id);

      RID rid = new RID(2, 3);
      index.insert(new Datum(7), rid);

      index.beforeFirst(new Datum(7));
      assertTrue(index.next());
      assertEquals(rid, index.getRID());
      assertFalse(index.next());

      index.close();
      tx.commit();
    }
  }

  @Test
  void getRidRequiresPositionedRecord() throws Exception {
    try (IndexTestFixtures.DbTestEnv env = createEnv(true, BUCKETS)) {
      TableMgr tableMgr = bootstrapTableMgr(env);
      IndexMgr indexMgr = bootstrapIndexMgr(env, tableMgr);
      createUserTable(tableMgr, env);

      TxBase tx = env.newTx();
      int id = indexMgr.persistIndexDescriptor(
          tx, "users", "id", IndexMgrBase.IndexType.STATIC_HASH);
      IndexBase index = indexMgr.instantiate(tx, id);

      index.beforeFirst(new Datum(3));
      assertThrows(IllegalStateException.class, index::getRID);

      index.close();
      tx.commit();
    }
  }

  @Test
  void deleteRemovesEntry() throws Exception {
    try (IndexTestFixtures.DbTestEnv env = createEnv(true, BUCKETS)) {
      TableMgr tableMgr = bootstrapTableMgr(env);
      IndexMgr indexMgr = bootstrapIndexMgr(env, tableMgr);
      createUserTable(tableMgr, env);

      TxBase tx = env.newTx();
      int id = indexMgr.persistIndexDescriptor(
          tx, "users", "id", IndexMgrBase.IndexType.STATIC_HASH);
      IndexBase index = indexMgr.instantiate(tx, id);

      RID rid1 = new RID(1, 1);
      RID rid2 = new RID(1, 2);
      Datum key = new Datum(10);
      index.insert(key, rid1);
      index.insert(key, rid2);

      index.delete(key, rid1);

      index.beforeFirst(key);
      assertTrue(index.next());
      assertEquals(rid2, index.getRID());
      assertFalse(index.next());

      index.close();
      tx.commit();
    }
  }

  @Test
  void deleteRequiresMatchingKeyAndRid() throws Exception {
    try (IndexTestFixtures.DbTestEnv env = createEnv(true, BUCKETS)) {
      TableMgr tableMgr = bootstrapTableMgr(env);
      IndexMgr indexMgr = bootstrapIndexMgr(env, tableMgr);
      createUserTable(tableMgr, env);

      TxBase tx = env.newTx();
      int id = indexMgr.persistIndexDescriptor(
          tx, "users", "id", IndexMgrBase.IndexType.STATIC_HASH);
      IndexBase index = indexMgr.instantiate(tx, id);

      RID rid1 = new RID(1, 1);
      RID rid2 = new RID(1, 2);
      Datum key1 = new Datum(10);
      Datum key2 = new Datum(11);
      index.insert(key1, rid1);
      index.insert(key2, rid2);

      index.delete(key2, rid1);

      index.beforeFirst(key1);
      assertTrue(index.next());
      assertEquals(rid1, index.getRID());
      assertFalse(index.next());

      index.beforeFirst(key2);
      assertTrue(index.next());
      assertEquals(rid2, index.getRID());
      assertFalse(index.next());

      index.close();
      tx.commit();
    }
  }

  @Test
  void deleteAllClearsAllRecords() throws Exception {
    try (IndexTestFixtures.DbTestEnv env = createEnv(true, BUCKETS)) {
      TableMgr tableMgr = bootstrapTableMgr(env);
      IndexMgr indexMgr = bootstrapIndexMgr(env, tableMgr);
      createUserTable(tableMgr, env);

      TxBase tx = env.newTx();
      int id = indexMgr.persistIndexDescriptor(
          tx, "users", "id", IndexMgrBase.IndexType.STATIC_HASH);
      IndexBase index = indexMgr.instantiate(tx, id);

      index.insert(new Datum(5), new RID(0, 1));
      index.insert(new Datum(12), new RID(0, 2));
      index.deleteAll();

      index.beforeFirst(new Datum(5));
      assertFalse(index.next());
      index.beforeFirst(new Datum(12));
      assertFalse(index.next());

      index.close();
      tx.commit();
    }
  }

  @Test
  void insertRejectsTypeMismatchOrNullRid() throws Exception {
    try (IndexTestFixtures.DbTestEnv env = createEnv(true, BUCKETS)) {
      TableMgr tableMgr = bootstrapTableMgr(env);
      IndexMgr indexMgr = bootstrapIndexMgr(env, tableMgr);
      createUserTable(tableMgr, env);

      TxBase tx = env.newTx();
      int id = indexMgr.persistIndexDescriptor(
          tx, "users", "id", IndexMgrBase.IndexType.STATIC_HASH);
      IndexBase index = indexMgr.instantiate(tx, id);

      assertThrows(IllegalArgumentException.class, () -> index.insert(new Datum("bad"), new RID(0, 1)));
      assertThrows(IllegalArgumentException.class, () -> index.insert(new Datum(1), null));

      index.close();
      tx.commit();
    }
  }

  @Test
  void deleteRejectsTypeMismatchOrNullRid() throws Exception {
    try (IndexTestFixtures.DbTestEnv env = createEnv(true, BUCKETS)) {
      TableMgr tableMgr = bootstrapTableMgr(env);
      IndexMgr indexMgr = bootstrapIndexMgr(env, tableMgr);
      createUserTable(tableMgr, env);

      TxBase tx = env.newTx();
      int id = indexMgr.persistIndexDescriptor(
          tx, "users", "id", IndexMgrBase.IndexType.STATIC_HASH);
      IndexBase index = indexMgr.instantiate(tx, id);

      assertThrows(IllegalArgumentException.class, () -> index.delete(new Datum("bad"), new RID(0, 1)));
      assertThrows(IllegalArgumentException.class, () -> index.delete(new Datum(1), null));

      index.close();
      tx.commit();
    }
  }

  @Test
  void varcharLengthChecksAreEnforced() throws Exception {
    try (IndexTestFixtures.DbTestEnv env = createEnv(true, BUCKETS)) {
      TableMgr tableMgr = bootstrapTableMgr(env);
      IndexMgr indexMgr = bootstrapIndexMgr(env, tableMgr);
      createNameTable(tableMgr, env);

      TxBase tx = env.newTx();
      int id = indexMgr.persistIndexDescriptor(
          tx, "names", "name", IndexMgrBase.IndexType.STATIC_HASH);
      IndexBase index = indexMgr.instantiate(tx, id);

      assertThrows(IllegalArgumentException.class,
          () -> index.beforeFirst(new Datum("toolong")));
      assertThrows(IllegalArgumentException.class,
          () -> index.insert(new Datum("toolong"), new RID(0, 1)));

      index.close();
      tx.commit();
    }
  }

  @Test
  void supportsBooleanAndDoubleKeys() throws Exception {
    try (IndexTestFixtures.DbTestEnv env = createEnv(true, BUCKETS)) {
      TableMgr tableMgr = bootstrapTableMgr(env);
      IndexMgr indexMgr = bootstrapIndexMgr(env, tableMgr);
      createFlagsTable(tableMgr, env);

      TxBase tx = env.newTx();
      int boolId = indexMgr.persistIndexDescriptor(
          tx, "flags", "active", IndexMgrBase.IndexType.STATIC_HASH);
      int dblId = indexMgr.persistIndexDescriptor(
          tx, "flags", "score", IndexMgrBase.IndexType.STATIC_HASH);
      IndexBase boolIndex = indexMgr.instantiate(tx, boolId);
      IndexBase dblIndex = indexMgr.instantiate(tx, dblId);

      RID rid1 = new RID(0, 0);
      RID rid2 = new RID(0, 1);
      boolIndex.insert(new Datum(true), rid1);
      boolIndex.insert(new Datum(false), rid2);
      dblIndex.insert(new Datum(3.14), rid1);

      boolIndex.beforeFirst(new Datum(true));
      assertTrue(boolIndex.next());
      assertEquals(rid1, boolIndex.getRID());

      dblIndex.beforeFirst(new Datum(3.14));
      assertTrue(dblIndex.next());
      assertEquals(rid1, dblIndex.getRID());

      boolIndex.close();
      dblIndex.close();
      tx.commit();
    }
  }

  private static void createUserTable(TableMgr tableMgr, IndexTestFixtures.DbTestEnv env) {
    TxBase tx = env.newTx();
    Schema schema = new Schema();
    schema.addIntField("id");
    schema.addStringField("name", 12);
    LayoutBase layout = tableMgr.createTable("users", schema, tx);
    assertNotNull(layout);
    tx.commit();
  }

  private static void createNameTable(TableMgr tableMgr, IndexTestFixtures.DbTestEnv env) {
    TxBase tx = env.newTx();
    Schema schema = new Schema();
    schema.addStringField("name", 3);
    LayoutBase layout = tableMgr.createTable("names", schema, tx);
    assertNotNull(layout);
    tx.commit();
  }

  private static void createFlagsTable(TableMgr tableMgr, IndexTestFixtures.DbTestEnv env) {
    TxBase tx = env.newTx();
    Schema schema = new Schema();
    schema.addBooleanField("active");
    schema.addDoubleField("score");
    LayoutBase layout = tableMgr.createTable("flags", schema, tx);
    assertNotNull(layout);
    tx.commit();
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
