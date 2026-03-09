package edu.yu.dbimpl.record;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.ByteBuffer;
import java.nio.charset.Charset;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import edu.yu.dbimpl.file.BlockId;
import edu.yu.dbimpl.file.BlockIdBase;
import edu.yu.dbimpl.file.PageBase;
import edu.yu.dbimpl.tx.TxBase;

/** Tests for {@link RecordPage}. */
public class RecordPageTests {

  private Schema baseSchema;
  private Layout layout;
  private BlockId block;

  @BeforeEach
  void setupSchema() {
    baseSchema = new Schema();
    baseSchema.addIntField("id");
    baseSchema.addBooleanField("active");
    baseSchema.addDoubleField("score");
    baseSchema.addStringField("name", 5);
    layout = new Layout(baseSchema);
    block = new BlockId("file.tbl", 0);
  }

  @Test
  void constructorValidatesArgumentsAndEnsuresPin() {
    FakeTx tx = new FakeTx(256);
    assertThrows(IllegalArgumentException.class, () -> new RecordPage(null, block, layout));
    assertThrows(IllegalArgumentException.class, () -> new RecordPage(tx, null, layout));
    assertThrows(IllegalArgumentException.class, () -> new RecordPage(tx, block, null));

    RecordPage page = new RecordPage(tx, block, layout);
    assertTrue(tx.isPinned(block));
    assertSame(block, page.block());

    int slotSize = layout.slotSize();
    FakeTx smallTx = new FakeTx(slotSize - 1);
    assertThrows(IllegalArgumentException.class, () -> new RecordPage(smallTx, block, layout));
  }

  @Test
  void formatInitializesSlotsAndGettersSettersWorkForInUseSlots() {
    FakeTx tx = new FakeTx(256);
    RecordPage page = new RecordPage(tx, block, layout);
    page.format();

    int slot = page.insertAfter(RecordPageBase.BEFORE_FIRST_SLOT);
    assertEquals(0, slot);

    assertEquals(0, page.getInt(slot, "id"));
    assertFalse(page.getBoolean(slot, "active"));
    assertEquals(0.0, page.getDouble(slot, "score"));
    assertEquals("", page.getString(slot, "name"));

    page.setInt(slot, "id", 42);
    page.setBoolean(slot, "active", true);
    page.setDouble(slot, "score", 3.14);
    page.setString(slot, "name", "hello");

    assertEquals(42, page.getInt(slot, "id"));
    assertTrue(page.getBoolean(slot, "active"));
    assertEquals(3.14, page.getDouble(slot, "score"), 0.0);
    assertEquals("hello", page.getString(slot, "name"));
  }

  @Test
  void gettersAndSettersValidateFieldTypesAndNames() {
    FakeTx tx = new FakeTx(256);
    RecordPage page = new RecordPage(tx, block, layout);
    page.format();
    int slot = page.insertAfter(RecordPageBase.BEFORE_FIRST_SLOT);

    assertThrows(IllegalArgumentException.class, () -> page.getInt(slot, "unknown"));
    assertThrows(IllegalArgumentException.class, () -> page.getBoolean(slot, "unknown"));

    assertThrows(IllegalArgumentException.class, () -> page.getBoolean(slot, "id"));
    assertThrows(IllegalArgumentException.class, () -> page.getDouble(slot, "active"));

    assertThrows(IllegalArgumentException.class, () -> page.setInt(slot, "name", 1));
    assertThrows(IllegalArgumentException.class, () -> page.setBoolean(slot, "score", true));
  }

  @Test
  void stringSetterValidatesNullAndLogicalLength() {
    FakeTx tx = new FakeTx(256);
    RecordPage page = new RecordPage(tx, block, layout);
    page.format();
    int slot = page.insertAfter(RecordPageBase.BEFORE_FIRST_SLOT);

    assertThrows(IllegalArgumentException.class, () -> page.setString(slot, "name", null));
    assertThrows(IllegalArgumentException.class, () -> page.setString(slot, "name", "toolong"));

    page.setString(slot, "name", "12345");
    assertEquals("12345", page.getString(slot, "name"));
  }

  @Test
  void slotMustBeInUseForOperationsAndDeleteClearsFlag() {
    FakeTx tx = new FakeTx(256);
    RecordPage page = new RecordPage(tx, block, layout);
    page.format();

    assertThrows(IllegalStateException.class, () -> page.getInt(0, "id"));

    int slot = page.insertAfter(RecordPageBase.BEFORE_FIRST_SLOT);
    page.setInt(slot, "id", 7);
    assertEquals(7, page.getInt(slot, "id"));

    page.delete(slot);
    assertThrows(IllegalStateException.class, () -> page.getInt(slot, "id"));
    assertThrows(IllegalStateException.class, () -> page.delete(slot));
  }

  @Test
  void cursorNavigationHonorsBoundsAndSlotState() {
    FakeTx tx = new FakeTx(256);
    RecordPage page = new RecordPage(tx, block, layout);
    page.format();

    int first = page.insertAfter(RecordPageBase.BEFORE_FIRST_SLOT);
    int second = page.insertAfter(first);
    assertEquals(0, first);
    assertEquals(1, second);

    assertEquals(first, page.nextAfter(RecordPageBase.BEFORE_FIRST_SLOT));
    assertEquals(second, page.nextAfter(first));
    assertEquals(-1, page.nextAfter(second));

    assertThrows(IllegalArgumentException.class, () -> page.nextAfter(-2));
    assertThrows(IllegalArgumentException.class, () -> page.insertAfter(-2));

    int slotsAvailable = tx.blockSize() / layout.slotSize();
    int lastUsed = second;
    while (true) {
      int inserted = page.insertAfter(lastUsed);
      if (inserted == -1) {
        break;
      }
      lastUsed = inserted;
    }
    assertEquals(-1, page.insertAfter(lastUsed));
    assertThrows(IllegalArgumentException.class, () -> page.nextAfter(slotsAvailable));
  }

  private static final class FakeTx implements TxBase {
    private final int blockSize;
    private final Map<BlockIdBase, byte[]> pages = new HashMap<>();
    private final Set<BlockIdBase> pinned = new HashSet<>();
    private final Charset charset = PageBase.CHARSET;

    FakeTx(int blockSize) {
      this.blockSize = blockSize;
    }

    boolean isPinned(BlockIdBase blk) {
      return pinned.contains(blk);
    }

    @Override
    public Status getStatus() {
      return Status.ACTIVE;
    }

    @Override
    public int txnum() {
      return 1;
    }

    @Override
    public void commit() {
      throw new UnsupportedOperationException();
    }

    @Override
    public void rollback() {
      throw new UnsupportedOperationException();
    }

    @Override
    public void recover() {
      throw new UnsupportedOperationException();
    }

    @Override
    public void pin(BlockIdBase blk) {
      if (blk == null) {
        throw new IllegalArgumentException("block cannot be null");
      }
      pinned.add(blk);
      pages.computeIfAbsent(blk, k -> new byte[blockSize]);
    }

    @Override
    public void unpin(BlockIdBase blk) {
      if (!pinned.remove(blk)) {
        throw new IllegalArgumentException("block not pinned");
      }
    }

    @Override
    public int getInt(BlockIdBase blk, int offset) {
      byte[] page = pageFor(blk);
      checkBounds(offset, Integer.BYTES);
      return ByteBuffer.wrap(page).getInt(offset);
    }

    @Override
    public boolean getBoolean(BlockIdBase blk, int offset) {
      byte[] page = pageFor(blk);
      checkBounds(offset, 1);
      return page[offset] != 0;
    }

    @Override
    public double getDouble(BlockIdBase blk, int offset) {
      byte[] page = pageFor(blk);
      checkBounds(offset, Double.BYTES);
      return ByteBuffer.wrap(page).getDouble(offset);
    }

    @Override
    public String getString(BlockIdBase blk, int offset) {
      byte[] page = pageFor(blk);
      checkBounds(offset, Integer.BYTES);
      int len = ByteBuffer.wrap(page).getInt(offset);
      checkBounds(offset, Integer.BYTES + len);
      byte[] slice = Arrays.copyOfRange(page, offset + Integer.BYTES, offset + Integer.BYTES + len);
      return new String(slice, charset);
    }

    @Override
    public byte[] getBytes(BlockIdBase blk, int offset) {
      byte[] page = pageFor(blk);
      checkBounds(offset, Integer.BYTES);
      int len = ByteBuffer.wrap(page).getInt(offset);
      checkBounds(offset, Integer.BYTES + len);
      return Arrays.copyOfRange(page, offset + Integer.BYTES, offset + Integer.BYTES + len);
    }

    @Override
    public void setInt(BlockIdBase blk, int offset, int val, boolean okToLog) {
      byte[] page = pageFor(blk);
      checkBounds(offset, Integer.BYTES);
      ByteBuffer.wrap(page).putInt(offset, val);
    }

    @Override
    public void setBoolean(BlockIdBase blk, int offset, boolean val, boolean okToLog) {
      byte[] page = pageFor(blk);
      checkBounds(offset, 1);
      page[offset] = (byte) (val ? 1 : 0);
    }

    @Override
    public void setDouble(BlockIdBase blk, int offset, double val, boolean okToLog) {
      byte[] page = pageFor(blk);
      checkBounds(offset, Double.BYTES);
      ByteBuffer.wrap(page).putDouble(offset, val);
    }

    @Override
    public void setString(BlockIdBase blk, int offset, String val, boolean okToLog) {
      byte[] data = val.getBytes(charset);
      byte[] page = pageFor(blk);
      checkBounds(offset, Integer.BYTES + data.length);
      ByteBuffer.wrap(page).putInt(offset, data.length);
      System.arraycopy(data, 0, page, offset + Integer.BYTES, data.length);
    }

    @Override
    public void setBytes(BlockIdBase blk, int offset, byte[] val, boolean okToLog) {
      byte[] page = pageFor(blk);
      checkBounds(offset, Integer.BYTES + val.length);
      ByteBuffer.wrap(page).putInt(offset, val.length);
      System.arraycopy(val, 0, page, offset + Integer.BYTES, val.length);
    }

    @Override
    public int size(String filename) {
      return 0;
    }

    @Override
    public BlockIdBase append(String filename) {
      throw new UnsupportedOperationException();
    }

    @Override
    public int blockSize() {
      return blockSize;
    }

    @Override
    public int availableBuffs() {
      return 0;
    }

    private byte[] pageFor(BlockIdBase blk) {
      if (!pinned.contains(blk)) {
        throw new IllegalStateException("block not pinned");
      }
      return pages.computeIfAbsent(blk, k -> new byte[blockSize]);
    }

    private void checkBounds(int offset, int length) {
      if (offset < 0 || length < 0 || offset + length > blockSize) {
        throw new IllegalArgumentException("invalid offset/length");
      }
    }
  }
}
