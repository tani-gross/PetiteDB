package edu.yu.dbimpl.record;

import java.sql.Types;
import java.util.Objects;

import edu.yu.dbimpl.file.BlockId;
import edu.yu.dbimpl.file.BlockIdBase;
import edu.yu.dbimpl.query.Datum;
import edu.yu.dbimpl.query.DatumBase;
import edu.yu.dbimpl.tx.TxBase;

/** TableScan implementation responsible for iterating over and mutating table
 * records stored on disk.
 */
public final class TableScan extends TableScanBase {

  private static final String TABLE_FILE_SUFFIX = ".tbl";

  private final TxBase tx;
  private final LayoutBase layout;
  private final SchemaBase schema;
  private final String tableFileName;
  private final int slotSize;
  private final int slotsPerBlock;

  private RecordPage recordPage;
  private int currentBlockNumber;
  private int currentSlot = RecordPageBase.BEFORE_FIRST_SLOT;
  private boolean currentRecordValid;
  private boolean closed;

  public TableScan(TxBase tx, String tblname, LayoutBase layout) {
    super(tx, tblname, layout);
    if (tx == null || layout == null) {
      throw new IllegalArgumentException("tx and layout must be non-null");
    }
    String normalized = normalizeTableName(tblname);
    this.tx = tx;
    this.layout = layout;
    this.schema = layout.schema();
    this.tableFileName = normalized;
    this.slotSize = layout.slotSize();
    if (slotSize <= 0) {
      throw new IllegalArgumentException("slot size must be positive");
    }
    int blockSize = tx.blockSize();
    if (slotSize > blockSize) {
      throw new IllegalArgumentException("slot size exceeds block size");
    }
    int slots = blockSize / slotSize;
    if (slots <= 0) {
      throw new IllegalArgumentException("table slot metadata invalid for block size");
    }
    this.slotsPerBlock = slots;

    int numBlocks = tx.size(tableFileName);
    if (numBlocks == 0) {
      moveToNewBlock();
    } else {
      moveToBlock(0);
    }
  }

  @Override
  public void beforeFirst() {
    ensureOpen();
    moveToBlock(0);
  }

  @Override
  public boolean next() {
    ensureOpen();
    while (true) {
      int slot = recordPage.nextAfter(currentSlot);
      if (slot >= 0) {
        currentSlot = slot;
        currentRecordValid = true;
        return true;
      }
      if (currentBlockNumber == lastBlockNumber()) {
        currentRecordValid = false;
        currentSlot = RecordPageBase.BEFORE_FIRST_SLOT;
        return false;
      }
      moveToBlock(currentBlockNumber + 1);
    }
  }

  @Override
  public int getInt(String fldname) {
    ensureOpen();
    ensurePositioned();
    return recordPage.getInt(currentSlot, fldname);
  }

  @Override
  public boolean getBoolean(String fldname) {
    ensureOpen();
    ensurePositioned();
    return recordPage.getBoolean(currentSlot, fldname);
  }

  @Override
  public double getDouble(String fldname) {
    ensureOpen();
    ensurePositioned();
    return recordPage.getDouble(currentSlot, fldname);
  }

  @Override
  public String getString(String fldname) {
    ensureOpen();
    ensurePositioned();
    return recordPage.getString(currentSlot, fldname);
  }

  @Override
  public DatumBase getVal(String fldname) {
    ensureOpen();
    ensurePositioned();
    int type = schema.type(fldname);
    switch (type) {
      case Types.INTEGER:
        return new Datum(getInt(fldname));
      case Types.BOOLEAN:
        return new Datum(getBoolean(fldname));
      case Types.DOUBLE:
        return new Datum(getDouble(fldname));
      case Types.VARCHAR:
        return new Datum(getString(fldname));
      default:
        throw new IllegalArgumentException("Unsupported schema type for field " + fldname);
    }
  }

  @Override
  public boolean hasField(String fldname) {
    ensureOpen();
    return schema.hasField(fldname);
  }

  @Override
  public int getType(String fldname) {
    ensureOpen();
    return schema.type(fldname);
  }

  @Override
  public void close() {
    if (closed) {
      return;
    }
    unpinCurrentBlock();
    currentRecordValid = false;
    currentSlot = RecordPageBase.BEFORE_FIRST_SLOT;
    closed = true;
  }

  @Override
  public void setVal(String fldname, DatumBase val) {
    ensureOpen();
    Objects.requireNonNull(val, "value");
    int fieldType = schema.type(fldname);
    if (fieldType != val.getSQLType()) {
      throw new IllegalArgumentException("Type mismatch for field " + fldname);
    }
    switch (fieldType) {
      case Types.INTEGER:
        setInt(fldname, val.asInt());
        break;
      case Types.BOOLEAN:
        setBoolean(fldname, val.asBoolean());
        break;
      case Types.DOUBLE:
        setDouble(fldname, val.asDouble());
        break;
      case Types.VARCHAR:
        setString(fldname, val.asString());
        break;
      default:
        throw new IllegalArgumentException("Unsupported schema type for field " + fldname);
    }
  }

  @Override
  public void setInt(String fldname, int val) {
    ensureOpen();
    ensurePositioned();
    recordPage.setInt(currentSlot, fldname, val);
  }

  @Override
  public void setDouble(String fldname, double val) {
    ensureOpen();
    ensurePositioned();
    recordPage.setDouble(currentSlot, fldname, val);
  }

  @Override
  public void setBoolean(String fldname, boolean val) {
    ensureOpen();
    ensurePositioned();
    recordPage.setBoolean(currentSlot, fldname, val);
  }

  @Override
  public void setString(String fldname, String val) {
    ensureOpen();
    ensurePositioned();
    recordPage.setString(currentSlot, fldname, val);
  }

  @Override
  public void insert() {
    ensureOpen();
    while (true) {
      int slot = recordPage.insertAfter(currentSlot);
      if (slot >= 0) {
        currentSlot = slot;
        currentRecordValid = true;
        return;
      }
      if (currentBlockNumber == lastBlockNumber()) {
        moveToNewBlock();
      } else {
        moveToBlock(currentBlockNumber + 1);
      }
    }
  }

  @Override
  public void delete() {
    ensureOpen();
    ensurePositioned();
    recordPage.delete(currentSlot);
  }

  @Override
  public RID getRid() {
    ensureOpen();
    ensurePositioned();
    return new RID(currentBlockNumber, currentSlot);
  }

  @Override
  public void moveToRid(RID rid) {
    ensureOpen();
    if (rid == null) {
      throw new IllegalArgumentException("RID cannot be null");
    }
    int blknum = rid.blockNumber();
    int slot = rid.slot();
    if (blknum < 0 || slot < 0 || slot >= slotsPerBlock) {
      throw new IllegalArgumentException("RID is out of bounds: " + rid);
    }
    if (blknum >= tx.size(tableFileName)) {
      throw new IllegalArgumentException("Block " + blknum + " not present for table");
    }
    moveToBlock(blknum);
    this.currentSlot = slot;
    this.currentRecordValid = isSlotInUse(slot);
    if (!currentRecordValid) {
      throw new IllegalStateException("RID does not reference an in-use slot: " + rid);
    }
  }

  @Override
  public String getTableFileName() {
    return tableFileName;
  }

  private static String normalizeTableName(String tblname) {
    if (tblname == null) {
      throw new IllegalArgumentException("table name cannot be null");
    }
    String trimmed = tblname.trim();
    if (trimmed.isEmpty()) {
      throw new IllegalArgumentException("table name cannot be empty");
    }
    if (trimmed.endsWith(TABLE_FILE_SUFFIX)) {
      return trimmed;
    }
    return trimmed + TABLE_FILE_SUFFIX;
  }

  private void moveToBlock(int blockNumber) {
    if (blockNumber < 0 || blockNumber >= tx.size(tableFileName)) {
      throw new IllegalArgumentException("block number out of range: " + blockNumber);
    }
    if (recordPage != null && blockNumber == currentBlockNumber) {
      currentSlot = RecordPageBase.BEFORE_FIRST_SLOT;
      currentRecordValid = false;
      return;
    }
    unpinCurrentBlock();
    BlockIdBase blk = new BlockId(tableFileName, blockNumber);
    recordPage = new RecordPage(tx, blk, layout);
    currentBlockNumber = blockNumber;
    currentSlot = RecordPageBase.BEFORE_FIRST_SLOT;
    currentRecordValid = false;
  }

  private void moveToNewBlock() {
    unpinCurrentBlock();
    BlockIdBase blk = tx.append(tableFileName);
    recordPage = new RecordPage(tx, blk, layout);
    recordPage.format();
    currentBlockNumber = blk.number();
    currentSlot = RecordPageBase.BEFORE_FIRST_SLOT;
    currentRecordValid = false;
  }

  private void unpinCurrentBlock() {
    if (recordPage != null) {
      tx.unpin(recordPage.block());
      recordPage = null;
    }
  }

  private int lastBlockNumber() {
    return tx.size(tableFileName) - 1;
  }

  private boolean isSlotInUse(int slot) {
    if (slot < 0) {
      return false;
    }
    int offset = slot * slotSize;
    return tx.getBoolean(recordPage.block(), offset);
  }

  private void ensureOpen() {
    if (closed) {
      throw new IllegalStateException("TableScan is closed");
    }
  }

  private void ensurePositioned() {
    if (!currentRecordValid) {
      throw new IllegalStateException("scan is not positioned on a record");
    }
  }
}
