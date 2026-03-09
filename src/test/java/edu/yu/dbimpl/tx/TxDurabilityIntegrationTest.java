package edu.yu.dbimpl.tx;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

import edu.yu.dbimpl.file.BlockIdBase;
import edu.yu.dbimpl.file.Page;
import edu.yu.dbimpl.file.PageBase;
import edu.yu.dbimpl.tx.TxBase;

/**
 * Integration tests that mirror the professor's rmMicroTestPart1 expectations.
 *
 * The goal is to ensure that values written by committed transactions are
 * persisted to disk (not just left dirty inside the buffer pool) so that the
 * recovery tests read back the expected contents directly from FileMgr.
 */
final class TxDurabilityIntegrationTest extends TxTestBase {

  private static final String TEST_FILE = "rm-micro-integration.data";
  private static final int[] INT_OFFSETS = {0, 4, 8, 12, 16, 20};
  private static final int[] INT_VALUES = {0, 4, 8, 12, 16, 20};
  private static final int BOOLEAN_OFFSET = 100;
  private static final int DOUBLE_OFFSET = 120;
  private static final int STRING_OFFSET = 30;
  private static final int BYTES_OFFSET = 182;
  private static final double DOUBLE_VALUE = 1.4142d;

  @Test
  void committedInitializationMatchesProfessorMicroTest() {
    BlockIdBase blk0 = fileMgr.append(TEST_FILE);
    BlockIdBase blk1 = fileMgr.append(TEST_FILE);
    assertEquals(2, fileMgr.length(TEST_FILE), "micro test seeds two blocks");

    Tx tx0 = (Tx) txMgr.newTx();
    Tx tx1 = (Tx) txMgr.newTx();
    try {
      tx0.pin(blk0);
      tx1.pin(blk1);

      seedBlock(tx0, blk0, true, "abc", new byte[] {7, 13, 42});
      seedBlock(tx1, blk1, false, "def", new byte[] {42, 13, 7});

      tx0.unpin(blk0);
      tx1.unpin(blk1);

      tx0.commit();
      tx1.commit();
    } finally {
      safeRollback(tx0);
      safeRollback(tx1);
    }

    PageBase p0 = new Page(BLOCK_SIZE);
    PageBase p1 = new Page(BLOCK_SIZE);
    fileMgr.read(blk0, p0);
    fileMgr.read(blk1, p1);

    assertBlockState(p0, true, "abc", new byte[] {7, 13, 42});
    assertBlockState(p1, false, "def", new byte[] {42, 13, 7});
  }

  private void seedBlock(Tx tx, BlockIdBase blk, boolean boolVal, String strVal, byte[] bytesVal) {
    for (int i = 0; i < INT_OFFSETS.length; i++) {
      tx.setInt(blk, INT_OFFSETS[i], INT_VALUES[i], true);
    }
    tx.setBoolean(blk, BOOLEAN_OFFSET, boolVal, true);
    tx.setDouble(blk, DOUBLE_OFFSET, DOUBLE_VALUE, true);
    tx.setString(blk, STRING_OFFSET, strVal, true);
    tx.setBytes(blk, BYTES_OFFSET, bytesVal, true);
  }

  private void assertBlockState(PageBase page, boolean boolVal, String strVal, byte[] bytesVal) {
    for (int i = 0; i < INT_OFFSETS.length; i++) {
      assertEquals(INT_VALUES[i], page.getInt(INT_OFFSETS[i]),
          "int mismatch at offset " + INT_OFFSETS[i]);
    }
    assertEquals(boolVal, page.getBoolean(BOOLEAN_OFFSET), "boolean mismatch");
    assertEquals(DOUBLE_VALUE, page.getDouble(DOUBLE_OFFSET), 0.0001d, "double mismatch");
    assertEquals(strVal, page.getString(STRING_OFFSET), "string mismatch");
    assertArrayEquals(bytesVal, page.getBytes(BYTES_OFFSET), "bytes mismatch");
  }

  private void safeRollback(Tx tx) {
    if (tx != null && tx.getStatus() == TxBase.Status.ACTIVE) {
      tx.rollback();
    }
  }
}
