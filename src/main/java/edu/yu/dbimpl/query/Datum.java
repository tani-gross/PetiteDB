package edu.yu.dbimpl.query;

import java.nio.charset.Charset;
import java.sql.Types;
import java.util.Arrays;
import java.util.Objects;

import edu.yu.dbimpl.file.PageBase;

/** Concrete Datum implementation that follows the {@link DatumBase} contract.
 */
public final class Datum extends DatumBase {

  private final Object value;
  private final int sqlType;
  private static final Charset CHARSET = PageBase.CHARSET;

  public Datum(final Integer ival) {
    super(ival);
    if (ival == null) {
      throw new IllegalArgumentException("integer value cannot be null");
    }
    this.value = ival;
    this.sqlType = Types.INTEGER;
  }

  public Datum(final String sval) {
    super(sval);
    if (sval == null) {
      throw new IllegalArgumentException("string value cannot be null");
    }
    this.value = sval;
    this.sqlType = Types.VARCHAR;
  }

  public Datum(final Boolean bval) {
    super(bval);
    if (bval == null) {
      throw new IllegalArgumentException("boolean value cannot be null");
    }
    this.value = bval;
    this.sqlType = Types.BOOLEAN;
  }

  public Datum(final Double dval) {
    super(dval);
    if (dval == null) {
      throw new IllegalArgumentException("double value cannot be null");
    }
    this.value = dval;
    this.sqlType = Types.DOUBLE;
  }

  public Datum(final byte[] array) {
    super(array);
    if (array == null) {
      throw new IllegalArgumentException("binary value cannot be null");
    }
    this.value = Arrays.copyOf(array, array.length);
    this.sqlType = Types.VARBINARY;
  }

  @Override
  public int asInt() {
    if (sqlType == Types.INTEGER) {
      return ((Integer) value).intValue();
    }
    if (sqlType == Types.DOUBLE) {
      return ((Double) value).intValue();
    }
    throw unexpectedType(Types.INTEGER);
  }

  @Override
  public boolean asBoolean() {
    ensureType(Types.BOOLEAN);
    return ((Boolean) value).booleanValue();
  }

  @Override
  public double asDouble() {
    if (sqlType == Types.DOUBLE) {
      return ((Double) value).doubleValue();
    }
    if (sqlType == Types.INTEGER) {
      return ((Integer) value).doubleValue();
    }
    throw unexpectedType(Types.DOUBLE);
  }

  @Override
  public String asString() {
    if (sqlType == Types.VARCHAR) {
      return (String) value;
    }
    if (sqlType == Types.VARBINARY) {
      byte[] bytes = (byte[]) value;
      return new String(bytes, CHARSET);
    }
    throw unexpectedType(Types.VARCHAR);
  }

  @Override
  public byte[] asBinaryArray() {
    if (sqlType == Types.VARBINARY) {
      byte[] bytes = (byte[]) value;
      return Arrays.copyOf(bytes, bytes.length);
    }
    if (sqlType == Types.VARCHAR) {
      return ((String) value).getBytes(CHARSET);
    }
    throw unexpectedType(Types.VARBINARY);
  }

  @Override
  public int getSQLType() {
    return sqlType;
  }

  @Override
  public int compareTo(DatumBase other) {
    if (other == null) {
      throw new NullPointerException("other Datum cannot be null");
    }
    if (this.sqlType != other.getSQLType()) {
      throw new ClassCastException("Cannot compare differing SQL types");
    }

    switch (sqlType) {
      case Types.INTEGER:
        return Integer.compare(this.asInt(), other.asInt());
      case Types.BOOLEAN:
        return Boolean.compare(this.asBoolean(), other.asBoolean());
      case Types.DOUBLE:
        return Double.compare(this.asDouble(), other.asDouble());
      case Types.VARCHAR:
        return this.asString().compareTo(other.asString());
      case Types.VARBINARY:
        return Arrays.compare(this.asBinaryArray(), other.asBinaryArray());
      default:
        throw new IllegalStateException("Unsupported SQL type: " + sqlType);
    }
  }

  @Override
  public boolean equals(Object obj) {
    if (this == obj) {
      return true;
    }
    if (!(obj instanceof Datum)) {
      return false;
    }
    Datum other = (Datum) obj;
    if (this.sqlType != other.sqlType) {
      return false;
    }
    if (this.sqlType == Types.VARBINARY) {
      return Arrays.equals(this.asBinaryArray(), other.asBinaryArray());
    }
    return Objects.equals(this.value, other.value);
  }

  @Override
  public int hashCode() {
    if (sqlType == Types.VARBINARY) {
      return 31 * sqlType + Arrays.hashCode(this.asBinaryArray());
    }
    return 31 * sqlType + Objects.hashCode(value);
  }

  @Override
  public String toString() {
    if (sqlType == Types.VARBINARY) {
      return "Datum[VARBINARY, length=" + ((byte[]) value).length + "]";
    }
    return "Datum[type=" + sqlType + ", value=" + value + "]";
  }

  private void ensureType(int expected) {
    if (this.sqlType != expected) {
      throw unexpectedType(expected);
    }
  }

  private ClassCastException unexpectedType(int expected) {
    return new ClassCastException("Expected SQL type " + expected + ", found " + this.sqlType);
  }
}
