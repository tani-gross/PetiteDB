package edu.yu.dbimpl.index;

import static edu.yu.dbimpl.index.IndexTestFixtures.createEnv;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.util.Set;

import org.junit.jupiter.api.Test;

import edu.yu.dbimpl.metadata.TableMgr;
import edu.yu.dbimpl.record.LayoutBase;
import edu.yu.dbimpl.record.Schema;
import edu.yu.dbimpl.tx.TxBase;

final class IndexMgrContractTest {

  private static final int BUCKETS = 7;

  @Test
  void persistIndexDescriptorIsIdempotentAndRetrievable() throws Exception {
    try (IndexTestFixtures.DbTestEnv env = createEnv(true, BUCKETS)) {
      TableMgr tableMgr = bootstrapTableMgr(env);
      IndexMgr indexMgr = bootstrapIndexMgr(env, tableMgr);

      createUserTable(tableMgr, env);

      TxBase tx = env.newTx();
      int id1 = indexMgr.persistIndexDescriptor(
          tx, "users", "id", IndexMgrBase.IndexType.STATIC_HASH);
      int id2 = indexMgr.persistIndexDescriptor(
          tx, "users", "id", IndexMgrBase.IndexType.STATIC_HASH);
      tx.commit();

      assertEquals(id1, id2, "Persisting existing index should return same id");

      TxBase readTx = env.newTx();
      Set<Integer> ids = indexMgr.indexIds(readTx, "users");
      IndexDescriptorBase descriptor = indexMgr.get(readTx, id1);
      readTx.commit();

      assertTrue(ids.contains(id1));
      assertNotNull(descriptor);
      assertEquals("users", descriptor.getTableName());
      assertEquals("id", descriptor.getFieldName());
      assertEquals(IndexMgrBase.IndexType.STATIC_HASH, descriptor.getIndexType());
    }
  }

  @Test
  void indexIdsRejectsTablesWithoutPersistedIndices() throws Exception {
    try (IndexTestFixtures.DbTestEnv env = createEnv(true, BUCKETS)) {
      TableMgr tableMgr = bootstrapTableMgr(env);
      IndexMgr indexMgr = bootstrapIndexMgr(env, tableMgr);
      createUserTable(tableMgr, env);

      TxBase tx = env.newTx();
      assertThrows(IllegalArgumentException.class, () -> indexMgr.indexIds(tx, "users"));
      tx.rollback();
    }
  }

  @Test
  void getReturnsNullForUnknownIndexId() throws Exception {
    try (IndexTestFixtures.DbTestEnv env = createEnv(true, BUCKETS)) {
      TableMgr tableMgr = bootstrapTableMgr(env);
      IndexMgr indexMgr = bootstrapIndexMgr(env, tableMgr);
      createUserTable(tableMgr, env);

      TxBase tx = env.newTx();
      assertNull(indexMgr.get(tx, 9999));
      tx.commit();
    }
  }

  @Test
  void instantiateRequiresKnownIndexId() throws Exception {
    try (IndexTestFixtures.DbTestEnv env = createEnv(true, BUCKETS)) {
      TableMgr tableMgr = bootstrapTableMgr(env);
      IndexMgr indexMgr = bootstrapIndexMgr(env, tableMgr);
      createUserTable(tableMgr, env);

      TxBase tx = env.newTx();
      assertThrows(IllegalArgumentException.class, () -> indexMgr.instantiate(tx, 42));
      tx.rollback();
    }
  }

  @Test
  void persistIndexDescriptorRejectsUnknownTableOrField() throws Exception {
    try (IndexTestFixtures.DbTestEnv env = createEnv(true, BUCKETS)) {
      TableMgr tableMgr = bootstrapTableMgr(env);
      IndexMgr indexMgr = bootstrapIndexMgr(env, tableMgr);

      TxBase tx = env.newTx();
      assertThrows(IllegalArgumentException.class,
          () -> indexMgr.persistIndexDescriptor(
              tx, "missing", "id", IndexMgrBase.IndexType.STATIC_HASH));
      tx.rollback();

      createUserTable(tableMgr, env);
      TxBase tx2 = env.newTx();
      assertThrows(IllegalArgumentException.class,
          () -> indexMgr.persistIndexDescriptor(
              tx2, "users", "missing", IndexMgrBase.IndexType.STATIC_HASH));
      tx2.rollback();
    }
  }

  @Test
  void supportsMultipleIndicesPerTable() throws Exception {
    try (IndexTestFixtures.DbTestEnv env = createEnv(true, BUCKETS)) {
      TableMgr tableMgr = bootstrapTableMgr(env);
      IndexMgr indexMgr = bootstrapIndexMgr(env, tableMgr);

      TxBase tx = env.newTx();
      Schema schema = new Schema();
      schema.addIntField("id");
      schema.addStringField("name", 8);
      tableMgr.createTable("multi", schema, tx);
      tx.commit();

      TxBase indexTx = env.newTx();
      int idIndex = indexMgr.persistIndexDescriptor(
          indexTx, "multi", "id", IndexMgrBase.IndexType.STATIC_HASH);
      int nameIndex = indexMgr.persistIndexDescriptor(
          indexTx, "multi", "name", IndexMgrBase.IndexType.STATIC_HASH);
      indexTx.commit();

      TxBase readTx = env.newTx();
      Set<Integer> ids = indexMgr.indexIds(readTx, "multi");
      readTx.commit();

      assertTrue(ids.contains(idIndex));
      assertTrue(ids.contains(nameIndex));
      assertEquals(2, ids.size());
    }
  }

  @Test
  void deleteAllNoopWhenNoIndicesDefined() throws Exception {
    try (IndexTestFixtures.DbTestEnv env = createEnv(true, BUCKETS)) {
      TableMgr tableMgr = bootstrapTableMgr(env);
      IndexMgr indexMgr = bootstrapIndexMgr(env, tableMgr);
      createUserTable(tableMgr, env);

      TxBase tx = env.newTx();
      indexMgr.deleteAll(tx, "users");
      tx.commit();
    }
  }

  @Test
  void deleteAllRemovesMetadata() throws Exception {
    try (IndexTestFixtures.DbTestEnv env = createEnv(true, BUCKETS)) {
      TableMgr tableMgr = bootstrapTableMgr(env);
      IndexMgr indexMgr = bootstrapIndexMgr(env, tableMgr);
      createUserTable(tableMgr, env);

      TxBase tx = env.newTx();
      int id = indexMgr.persistIndexDescriptor(
          tx, "users", "id", IndexMgrBase.IndexType.STATIC_HASH);
      tx.commit();

      TxBase deleteTx = env.newTx();
      indexMgr.deleteAll(deleteTx, "users");
      deleteTx.commit();

      TxBase readTx = env.newTx();
      assertNull(indexMgr.get(readTx, id));
      assertThrows(IllegalArgumentException.class, () -> indexMgr.indexIds(readTx, "users"));
      readTx.rollback();
    }
  }

  @Test
  void loadsPersistedMetadataOnStartupFalse() throws Exception {
    File dbDir;
    try (IndexTestFixtures.DbTestEnv env = createEnv(true, null, false, BUCKETS)) {
      dbDir = env.dbDir();
      TableMgr tableMgr = bootstrapTableMgr(env);
      IndexMgr indexMgr = bootstrapIndexMgr(env, tableMgr);
      createUserTable(tableMgr, env);

      TxBase tx = env.newTx();
      int id = indexMgr.persistIndexDescriptor(
          tx, "users", "id", IndexMgrBase.IndexType.STATIC_HASH);
      tx.commit();
    }

    try (IndexTestFixtures.DbTestEnv env = createEnv(false, dbDir, true, BUCKETS)) {
      TableMgr tableMgr = bootstrapTableMgr(env);
      IndexMgr indexMgr = bootstrapIndexMgr(env, tableMgr);

      TxBase tx = env.newTx();
      Set<Integer> ids = indexMgr.indexIds(tx, "users");
      IndexDescriptorBase descriptor = indexMgr.get(tx, ids.iterator().next());
      tx.commit();

      assertEquals(1, ids.size());
      assertNotNull(descriptor);
      assertEquals("users", descriptor.getTableName());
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
