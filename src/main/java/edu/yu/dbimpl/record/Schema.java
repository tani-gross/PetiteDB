package edu.yu.dbimpl.record;

import java.sql.Types;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Concrete Schema implementation that follows the contract defined by
 * {@link SchemaBase}.
 */
public final class Schema extends SchemaBase {

  private static final class FieldInfo {
    final int type;
    final int length;

    FieldInfo(int type, int length) {
      this.type = type;
      this.length = length;
    }

    @Override
    public boolean equals(Object obj) {
      if (this == obj) {
        return true;
      }
      if (!(obj instanceof FieldInfo)) {
        return false;
      }
      FieldInfo other = (FieldInfo) obj;
      return this.type == other.type && this.length == other.length;
    }

    @Override
    public int hashCode() {
      return Objects.hash(type, length);
    }
  }

  private final Map<String, FieldInfo> fields = new LinkedHashMap<>();

  public Schema() {
    super();
  }

  @Override
  public void addField(String fldname, int type, int length) {
    validateFieldName(fldname);
    validateType(type);

    if (type == Types.VARCHAR) {
      if (length <= 0) {
        throw new IllegalArgumentException("length must be positive for VARCHAR fields");
      }
    } else {
      length = fixedTypeLength(type);
    }

    fields.put(fldname, new FieldInfo(type, length));
  }

  @Override
  public void addIntField(String fldname) {
    addField(fldname, Types.INTEGER, 0);
  }

  @Override
  public void addBooleanField(String fldname) {
    addField(fldname, Types.BOOLEAN, 0);
  }

  @Override
  public void addDoubleField(String fldname) {
    addField(fldname, Types.DOUBLE, 0);
  }

  @Override
  public void addStringField(String fldname, int length) {
    addField(fldname, Types.VARCHAR, length);
  }

  @Override
  public void add(String fldname, SchemaBase sch) {
    if (sch == null) {
      throw new IllegalArgumentException("schema cannot be null");
    }
    if (!sch.hasField(fldname)) {
      throw new IllegalArgumentException("schema does not define field: " + fldname);
    }
    int type = sch.type(fldname);
    int length = (type == Types.VARCHAR) ? sch.length(fldname) : 0;
    addField(fldname, type, length);
  }

  @Override
  public void addAll(SchemaBase sch) {
    if (sch == null) {
      throw new IllegalArgumentException("schema cannot be null");
    }
    for (String fld : sch.fields()) {
      add(fld, sch);
    }
  }

  @Override
  public List<String> fields() {
    return Collections.unmodifiableList(new ArrayList<>(fields.keySet()));
  }

  @Override
  public boolean hasField(String fldname) {
    validateFieldName(fldname);
    return fields.containsKey(fldname);
  }

  @Override
  public int type(String fldname) {
    FieldInfo info = requireField(fldname);
    return info.type;
  }

  @Override
  public int length(String fldname) {
    FieldInfo info = requireField(fldname);
    return info.length;
  }

  private FieldInfo requireField(String fldname) {
    validateFieldName(fldname);
    FieldInfo info = fields.get(fldname);
    if (info == null) {
      throw new IllegalArgumentException("unknown field: " + fldname);
    }
    return info;
  }

  private static void validateFieldName(String fldname) {
    if (fldname == null || fldname.trim().isEmpty()) {
      throw new IllegalArgumentException("field name must be non-empty");
    }
  }

  private static int fixedTypeLength(int type) {
    switch (type) {
      case Types.INTEGER:
        return Integer.BYTES;
      case Types.BOOLEAN:
        return 1;
      case Types.DOUBLE:
        return Double.BYTES;
      default:
        return 0;
    }
  }

  private static void validateType(int type) {
    if (type != Types.INTEGER && type != Types.BOOLEAN && type != Types.DOUBLE
        && type != Types.VARCHAR) {
      throw new IllegalArgumentException("unsupported sql type: " + type);
    }
  }

  @Override
  public int hashCode() {
    return Objects.hash(fields);
  }

  @Override
  public boolean equals(Object obj) {
    if (this == obj) {
      return true;
    }
    if (!(obj instanceof Schema)) {
      return false;
    }
    Schema other = (Schema) obj;
    return Objects.equals(this.fields, other.fields);
  }

  @Override
  public String toString() {
    return "Schema" + fields;
  }
}
