package edu.yu.dbimpl.record;

import java.sql.Types;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import edu.yu.dbimpl.file.PageBase;

/** Concrete Layout implementation that follows the {@link LayoutBase}
 * contract.
 */
public final class Layout extends LayoutBase {

  private static final int IN_USE_FLAG_SIZE = 1;

  private final Schema schema;
  private final Map<String, Integer> offsets;
  private final int slotSize;

  public Layout(SchemaBase schema) {
    super(schema);
    if (schema == null) {
      throw new IllegalArgumentException("schema cannot be null");
    }

    this.schema = copySchema(schema);
    LayoutInfo info = computeLayout(schema);
    this.offsets = info.offsets;
    this.slotSize = info.slotSize;
  }

  public Layout(SchemaBase schema, Map<String, Integer> offsets, int slotSize) {
    super(schema, offsets, slotSize);
    if (schema == null) {
      throw new IllegalArgumentException("schema cannot be null");
    }
    if (offsets == null) {
      throw new IllegalArgumentException("offset map cannot be null");
    }
    if (slotSize <= 0) {
      throw new IllegalArgumentException("slot size must be positive");
    }

    this.schema = copySchema(schema);
    this.offsets = Collections.unmodifiableMap(new LinkedHashMap<>(offsets));
    this.slotSize = slotSize;
    validateOffsets();
  }

  @Override
  public SchemaBase schema() {
    Schema copy = new Schema();
    copy.addAll(this.schema);
    return copy;
  }

  @Override
  public int offset(String fldname) {
    validateFieldName(fldname);
    Integer off = offsets.get(fldname);
    if (off == null) {
      throw new IllegalArgumentException("unknown field: " + fldname);
    }
    return off;
  }

  @Override
  public int slotSize() {
    return slotSize;
  }

  private void validateOffsets() {
    List<String> schemaFields = this.schema.fields();
    Set<String> offsetFields = offsets.keySet();
    if (!offsetFields.containsAll(schemaFields) || offsetFields.size() != schemaFields.size()) {
      throw new IllegalArgumentException("offsets must match schema fields");
    }
  }

  private static Schema copySchema(SchemaBase original) {
    Schema copy = new Schema();
    copy.addAll(original);
    return copy;
  }

  private static LayoutInfo computeLayout(SchemaBase schema) {
    LinkedHashMap<String, Integer> offsetMap = new LinkedHashMap<>();
    int runningOffset = IN_USE_FLAG_SIZE;
    for (String fld : schema.fields()) {
      offsetMap.put(fld, runningOffset);
      runningOffset += fieldLength(schema, fld);
    }
    return new LayoutInfo(Collections.unmodifiableMap(offsetMap), runningOffset);
  }

  private static int fieldLength(SchemaBase schema, String fldname) {
    int type = schema.type(fldname);
    switch (type) {
      case Types.INTEGER:
        return Integer.BYTES;
      case Types.BOOLEAN:
        return 1;
      case Types.DOUBLE:
        return Double.BYTES;
      case Types.VARCHAR:
        int logical = schema.length(fldname);
        if (logical <= 0) {
          throw new IllegalArgumentException("varchar length must be positive");
        }
        return PageBase.maxLength(logical);
      default:
        throw new IllegalArgumentException("unsupported field type: " + type);
    }
  }

  private static void validateFieldName(String fldname) {
    if (fldname == null || fldname.trim().isEmpty()) {
      throw new IllegalArgumentException("field name must be non-empty");
    }
  }

  private static final class LayoutInfo {
    final Map<String, Integer> offsets;
    final int slotSize;

    LayoutInfo(Map<String, Integer> offsets, int slotSize) {
      this.offsets = offsets;
      this.slotSize = slotSize;
    }
  }

  @Override
  public int hashCode() {
    return Objects.hash(schema, offsets, slotSize);
  }

  @Override
  public boolean equals(Object obj) {
    if (this == obj) {
      return true;
    }
    if (!(obj instanceof Layout)) {
      return false;
    }
    Layout other = (Layout) obj;
    return this.slotSize == other.slotSize
        && Objects.equals(this.schema, other.schema)
        && Objects.equals(this.offsets, other.offsets);
  }

  @Override
  public String toString() {
    return "Layout{slotSize=" + slotSize + ", offsets=" + offsets + "}";
  }
}
