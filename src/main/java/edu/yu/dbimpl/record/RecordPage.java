package edu.yu.dbimpl.record;

import java.sql.Types;
import java.util.List;

import edu.yu.dbimpl.file.BlockIdBase;
import edu.yu.dbimpl.tx.TxBase;

/** Concrete {@link RecordPageBase} implementation that manages the slots
 * within a block according to the PetiteDB slotted-page specification.
 */
public final class RecordPage extends RecordPageBase {

  private static final int IN_USE_FLAG_SIZE = 1;

  private final TxBase tx;
  private final BlockIdBase blk;
  private final LayoutBase layout;
  private final SchemaBase schema;
  private final List<String> fields;
  private final int slotSize;
  private final int slotsPerPage;

  public RecordPage(TxBase tx, BlockIdBase blk, LayoutBase layout) {
    super(tx, blk, layout);
    if (tx == null || blk == null || layout == null) {
      throw new IllegalArgumentException("tx, block, and layout must be non-null");
    }

    this.slotSize = layout.slotSize();
    if (slotSize <= 0) {
      throw new IllegalArgumentException("slot size must be positive");
    }

    int blockSize = tx.blockSize();
    if (slotSize > blockSize) {
      throw new IllegalArgumentException("block too small to hold any records");
    }
    this.slotsPerPage = blockSize / slotSize;
    if (slotsPerPage <= 0) {
      throw new IllegalArgumentException("block too small to hold any records");
    }

    this.tx = tx;
    this.blk = blk;
    this.layout = layout;
    this.schema = layout.schema();
    this.fields = this.schema.fields();

    this.tx.pin(blk);
  }

  @Override
  public int getInt(int slot, String fldname) {
    ensureSlotInUse(slot);
    ensureFieldOfType(fldname, Types.INTEGER);
    return tx.getInt(blk, fieldOffset(slot, fldname));
  }

  @Override
  public String getString(int slot, String fldname) {
    ensureSlotInUse(slot);
    ensureFieldOfType(fldname, Types.VARCHAR);
    return tx.getString(blk, fieldOffset(slot, fldname));
  }

  @Override
  public boolean getBoolean(int slot, String fldname) {
    ensureSlotInUse(slot);
    ensureFieldOfType(fldname, Types.BOOLEAN);
    return tx.getBoolean(blk, fieldOffset(slot, fldname));
  }

  @Override
  public double getDouble(int slot, String fldname) {
    ensureSlotInUse(slot);
    ensureFieldOfType(fldname, Types.DOUBLE);
    return tx.getDouble(blk, fieldOffset(slot, fldname));
  }

  @Override
  public void setInt(int slot, String fldname, int val) {
    ensureSlotInUse(slot);
    ensureFieldOfType(fldname, Types.INTEGER);
    tx.setInt(blk, fieldOffset(slot, fldname), val, true);
  }

  @Override
  public void setString(int slot, String fldname, String val) {
    if (val == null) {
      throw new IllegalArgumentException("value cannot be null");
    }
    ensureFieldOfType(fldname, Types.VARCHAR);
    int maxLen = schema.length(fldname);
    if (val.length() > maxLen) {
      throw new IllegalArgumentException(
          "string logical length exceeds schema definition for field " + fldname);
    }
    ensureSlotInUse(slot);
    tx.setString(blk, fieldOffset(slot, fldname), val, true);
  }

  @Override
  public void setBoolean(int slot, String fldname, boolean val) {
    ensureSlotInUse(slot);
    ensureFieldOfType(fldname, Types.BOOLEAN);
    tx.setBoolean(blk, fieldOffset(slot, fldname), val, true);
  }

  @Override
  public void setDouble(int slot, String fldname, double val) {
    ensureSlotInUse(slot);
    ensureFieldOfType(fldname, Types.DOUBLE);
    tx.setDouble(blk, fieldOffset(slot, fldname), val, true);
  }

  @Override
  public void delete(int slot) {
    ensureValidSlot(slot);
    if (!isSlotInUse(slot)) {
      throw new IllegalStateException("slot " + slot + " is not in use");
    }
    setSlotInUse(slot, false, true);
  }

  @Override
  public void format() {
    for (int slot = 0; slot < slotsPerPage; slot++) {
      setSlotInUse(slot, false, false);
      for (String fld : fields) {
        int offset = fieldOffset(slot, fld);
        switch (schema.type(fld)) {
          case Types.INTEGER:
            tx.setInt(blk, offset, 0, false);
            break;
          case Types.BOOLEAN:
            tx.setBoolean(blk, offset, false, false);
            break;
          case Types.DOUBLE:
            tx.setDouble(blk, offset, 0.0, false);
            break;
          case Types.VARCHAR:
            tx.setString(blk, offset, "", false);
            break;
          default:
            throw new IllegalArgumentException("unsupported type for field " + fld);
        }
      }
    }
  }

  @Override
  public int nextAfter(int slot) {
    int start = ensureCursor(slot);
    for (int i = start + 1; i < slotsPerPage; i++) {
      if (isSlotInUse(i)) {
        return i;
      }
    }
    return -1;
  }

  @Override
  public int insertAfter(int slot) {
    int start = ensureCursor(slot);
    for (int i = start + 1; i < slotsPerPage; i++) {
      if (!isSlotInUse(i)) {
        setSlotInUse(i, true, true);
        return i;
      }
    }
    return -1;
  }

  @Override
  public BlockIdBase block() {
    return blk;
  }

  private void ensureSlotInUse(int slot) {
    ensureValidSlot(slot);
    if (!isSlotInUse(slot)) {
      throw new IllegalStateException("slot " + slot + " is not in use");
    }
  }

  private void ensureFieldOfType(String fldname, int type) {
    if (fldname == null || fldname.trim().isEmpty()) {
      throw new IllegalArgumentException("field name must be non-empty");
    }
    if (!schema.hasField(fldname)) {
      throw new IllegalArgumentException("unknown field: " + fldname);
    }
    if (schema.type(fldname) != type) {
      throw new IllegalArgumentException(
          "field " + fldname + " is not of expected SQL type " + type);
    }
  }

  private int ensureCursor(int slot) {
    if (slot != BEFORE_FIRST_SLOT) {
      ensureValidSlot(slot);
    }
    return slot;
  }

  private void ensureValidSlot(int slot) {
    if (slot < 0 || slot >= slotsPerPage) {
      throw new IllegalArgumentException("slot " + slot + " out of bounds");
    }
  }

  private boolean isSlotInUse(int slot) {
    return tx.getBoolean(blk, slotOffset(slot));
  }

  private void setSlotInUse(int slot, boolean inUse, boolean okToLog) {
    tx.setBoolean(blk, slotOffset(slot), inUse, okToLog);
  }

  private int slotOffset(int slot) {
    return slot * slotSize;
  }

  private int fieldOffset(int slot, String fldname) {
    return slotOffset(slot) + layout.offset(fldname);
  }
}
