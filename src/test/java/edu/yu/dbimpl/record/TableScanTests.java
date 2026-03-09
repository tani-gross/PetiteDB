package edu.yu.dbimpl.record;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.ByteBuffer;
import java.nio.charset.Charset;
import java.sql.Types;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;

import edu.yu.dbimpl.file.BlockId;
import edu.yu.dbimpl.file.BlockIdBase;
import edu.yu.dbimpl.file.PageBase;
import edu.yu.dbimpl.query.Datum;
import edu.yu.dbimpl.query.DatumBase;
import edu.yu.dbimpl.tx.TxBase;

/** Tests for {@link TableScan}. */
public class TableScanTests {

  @Test
  void constructorNormalizesNameAndAppendsBlockForEmptyTable() {
    FakeTx tx = new FakeTx(256);
    TableScan scan = new TableScan(tx, "employees", layout());
    assertEquals("employees.tbl", scan.getTableFileName());
    assertEquals(1, tx.size("employees.tbl"));
    assertFalse(scan.next(), "empty table should immediately report no rows");
    scan.close();
    assertEquals(0, tx.pinnedCount(), "close should unpin the block");

    assertThrows(IllegalArgumentException.class, () -> new TableScan(tx, " ", layout()));
  }

  @Test
  void insertIterateAndGetValAcrossMultipleBlocks() {
    FakeTx tx = new FakeTx(60); // forces only a couple of slots per block
    TableScan scan = new TableScan(tx, "people", layout());
    for (int i = 0; i < 5; i++) {
      scan.insert();
      scan.setInt("id", i);
      scan.setBoolean("active", i % 2 == 0);
      scan.setDouble("score", i * 1.5);
      scan.setString("name", "n" + i);
    }

    scan.beforeFirst();
    int count = 0;
    while (scan.next()) {
      assertEquals(count, scan.getInt("id"));
      assertEquals(count % 2 == 0, scan.getBoolean("active"));
      assertEquals(count * 1.5, scan.getDouble("score"), 0.0);
      assertEquals("n" + count, scan.getString("name"));
      DatumBase val = scan.getVal("name");
      assertEquals("n" + count, val.asString());
      count++;
    }
    assertEquals(5, count);
    assertTrue(tx.size(scan.getTableFileName()) >= 3, "inserts should append new blocks as needed");
    scan.close();
  }

  @Test
  void deleteRemovesSlotFromScan() {
    FakeTx tx = new FakeTx(128);
    TableScan scan = new TableScan(tx, "dept", layout());
    scan.insert();
    scan.setInt("id", 1);
    scan.insert();
    scan.setInt("id", 2);

    scan.beforeFirst();
    assertTrue(scan.next());
    scan.delete();
    assertTrue(scan.next());
    assertEquals(2, scan.getInt("id"));
    scan.close();
  }

  @Test
  void moveToRidAndTypeValidation() {
    FakeTx tx = new FakeTx(128);
    TableScan scan = new TableScan(tx, "projects", layout());
    scan.insert();
    scan.setInt("id", 77);
    scan.setString("name", "alpha");
    RID rid = scan.getRid();

    scan.beforeFirst();
    assertTrue(scan.next());
    assertEquals(77, scan.getVal("id").asInt());

    scan.moveToRid(rid);
    assertEquals("alpha", scan.getString("name"));
    assertTrue(scan.hasField("name"));
    assertEquals(Types.INTEGER, scan.getType("id"));
    assertThrows(IllegalArgumentException.class, () -> scan.setVal("id", new Datum("wrong")));

    scan.delete();
    assertThrows(IllegalStateException.class, () -> scan.moveToRid(rid), "RID now points to empty slot");
    assertThrows(IllegalArgumentException.class, () -> scan.moveToRid(new RID(999, 0)));
    assertThrows(IllegalArgumentException.class, () -> scan.moveToRid(new RID(0, 999)));
    scan.close();
  }

  @Test
  void closePreventsFurtherUseAndPositioningIsRequired() {
    FakeTx tx = new FakeTx(128);
    TableScan scan = new TableScan(tx, "tasks", layout());

    scan.insert();
    scan.beforeFirst();
    assertThrows(IllegalStateException.class, () -> scan.getInt("id"),
        "must call next() or moveToRid() before reading values");

    scan.close();
    assertThrows(IllegalStateException.class, () -> scan.next());
    assertThrows(IllegalStateException.class, () -> scan.insert());
  }

  @Test
  void insertAppendsNewBlocksWhenCurrentFull() {
    FakeTx tx = new FakeTx(30); // layout slot size is 23 bytes
    TableScan scan = new TableScan(tx, "tiny", layout());
    for (int i = 0; i < 3; i++) {
      scan.insert();
      scan.setInt("id", i);
    }
    assertEquals(3, tx.size(scan.getTableFileName()), "each insert should force new block");
    scan.close();
  }

  @Test
  void deleteDoesntAdvanceScan() {
    FakeTx tx = new FakeTx(256);
    Layout layout = layout();

    TableScan scan = new TableScan(tx, "deleteTest", layout);
    scan.insert();
    scan.setInt("id", 0);
    scan.insert();
    scan.setInt("id", 1);
    scan.close();

    TableScan reader = new TableScan(tx, "deleteTest", layout);
    reader.beforeFirst();
    assertTrue(reader.next());
    RID firstRid = reader.getRid();
    reader.delete();
    assertEquals(firstRid, reader.getRid(), "delete should not advance scan position");
    assertTrue(reader.next(), "delete should allow advancing to next record immediately");
    assertEquals(1, reader.getInt("id"));
    reader.close();
  }

  @Test
  void scanGetMissingFieldThrowsIAE() {
    FakeTx tx = new FakeTx(400);
    Schema schema = new Schema();
    schema.addIntField("intField");
    schema.addStringField("stringField", 5);
    schema.addBooleanField("boolField");
    schema.addDoubleField("doubleField");
    Layout layout = new Layout(schema);

    TableScan writer = new TableScan(tx, "missingField", layout);
    writer.insert();
    writer.setVal("intField", new Datum(1));
    writer.setVal("stringField", new Datum("value"));
    RID rid = writer.getRid();
    writer.close();

    TableScan reader = new TableScan(tx, "missingField", layout);
    reader.moveToRid(rid);
    assertThrows(IllegalArgumentException.class, () -> reader.getVal("missing"));
    reader.close();
  }

  private static Layout layout() {
    Schema schema = new Schema();
    schema.addIntField("id");
    schema.addBooleanField("active");
    schema.addDoubleField("score");
    schema.addStringField("name", 5);
    return new Layout(schema);
  }

  private static final class FakeTx implements TxBase {
    private final int blockSize;
    private final Map<String, Integer> fileSizes = new HashMap<>();
    private final Map<BlockIdBase, byte[]> pages = new HashMap<>();
    private final Set<BlockIdBase> pinned = new HashSet<>();
    private final Charset charset = PageBase.CHARSET;

    FakeTx(int blockSize) {
      this.blockSize = blockSize;
    }

    int pinnedCount() {
      return pinned.size();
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
      ensureBlockExists(blk);
      pinned.add(blk);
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
      if (val == null) {
        throw new IllegalArgumentException("string cannot be null");
      }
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
      return fileSizes.getOrDefault(filename, 0);
    }

    @Override
    public BlockIdBase append(String filename) {
      if (filename == null || filename.trim().isEmpty()) {
        throw new IllegalArgumentException("file name must be provided");
      }
      int blknum = fileSizes.getOrDefault(filename, 0);
      BlockId blk = new BlockId(filename, blknum);
      fileSizes.put(filename, blknum + 1);
      pages.put(blk, new byte[blockSize]);
      return blk;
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
        throw new IllegalStateException("block not pinned: " + blk);
      }
      byte[] page = pages.get(blk);
      if (page == null) {
        page = new byte[blockSize];
        pages.put(blk, page);
      }
      return page;
    }

    private void ensureBlockExists(BlockIdBase blk) {
      int current = fileSizes.getOrDefault(blk.fileName(), 0);
      if (blk.number() >= current) {
        throw new IllegalArgumentException("block not part of file");
      }
      pages.computeIfAbsent(blk, b -> new byte[blockSize]);
    }

    private void checkBounds(int offset, int length) {
      if (offset < 0 || length < 0 || offset + length > blockSize) {
        throw new IllegalArgumentException("invalid offset/length");
      }
    }
  }
}
