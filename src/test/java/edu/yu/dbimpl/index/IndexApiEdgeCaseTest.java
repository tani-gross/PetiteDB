package edu.yu.dbimpl.index;

import static edu.yu.dbimpl.index.IndexTestFixtures.createEnv;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

import edu.yu.dbimpl.metadata.TableMgr;
import edu.yu.dbimpl.query.Datum;
import edu.yu.dbimpl.record.LayoutBase;
import edu.yu.dbimpl.record.RID;
import edu.yu.dbimpl.record.Schema;
import edu.yu.dbimpl.tx.TxBase;

final class IndexApiEdgeCaseTest {

  private static final int BUCKETS = 3;

  @Test
  void operationsThrowAfterClose() throws Exception {
    try (IndexTestFixtures.DbTestEnv env = createEnv(true, BUCKETS)) {
      TableMgr tableMgr = bootstrapTableMgr(env);
      IndexMgr indexMgr = bootstrapIndexMgr(env, tableMgr);
      createUserTable(tableMgr, env);

      TxBase tx = env.newTx();
      int id = indexMgr.persistIndexDescriptor(
          tx, "users", "id", IndexMgrBase.IndexType.STATIC_HASH);
      IndexBase index = indexMgr.instantiate(tx, id);

      index.close();

      assertThrows(IllegalStateException.class, () -> index.beforeFirst(new Datum(1)));
      assertThrows(IllegalStateException.class, index::next);
      assertThrows(IllegalStateException.class, index::getRID);
      assertThrows(IllegalStateException.class, () -> index.insert(new Datum(1), new RID(0, 0)));
      assertThrows(IllegalStateException.class, () -> index.delete(new Datum(1), new RID(0, 0)));
      assertThrows(IllegalStateException.class, index::deleteAll);

      tx.commit();
    }
  }

  @Test
  void indexMgrConstructorRejectsNulls() throws Exception {
    try (IndexTestFixtures.DbTestEnv env = createEnv(true, BUCKETS)) {
      TableMgr tableMgr = bootstrapTableMgr(env);
      TxBase tx = env.newTx();
      assertThrows(IllegalArgumentException.class, () -> new IndexMgr(null, tableMgr));
      assertThrows(IllegalArgumentException.class, () -> new IndexMgr(tx, null));
      tx.commit();
    }
  }

  private static void createUserTable(TableMgr tableMgr, IndexTestFixtures.DbTestEnv env) {
    TxBase tx = env.newTx();
    Schema schema = new Schema();
    schema.addIntField("id");
    schema.addStringField("name", 8);
    LayoutBase layout = tableMgr.createTable("users", schema, tx);
    if (layout == null) {
      throw new IllegalStateException("layout cannot be null");
    }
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
