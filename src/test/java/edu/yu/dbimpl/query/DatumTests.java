package edu.yu.dbimpl.query;

import static org.junit.jupiter.api.Assertions.*;

import java.sql.Types;

import org.junit.jupiter.api.Test;

/** Unit tests for {@link Datum}. */
public class DatumTests {

  @Test
  void integerDatumBehavesCorrectly() {
    Datum value = new Datum(42);

    assertEquals(Types.INTEGER, value.getSQLType());
    assertEquals(42, value.asInt());
    assertEquals(0, value.compareTo(new Datum(42)));
    assertTrue(value.compareTo(new Datum(43)) < 0);
    assertTrue(value.compareTo(new Datum(41)) > 0);
    assertThrows(ClassCastException.class, value::asString);
    assertThrows(ClassCastException.class, () -> value.compareTo(new Datum(42.0)));
  }

  @Test
  void stringDatumBehavesCorrectly() {
    Datum value = new Datum("hello");

    assertEquals(Types.VARCHAR, value.getSQLType());
    assertEquals("hello", value.asString());
    assertEquals(0, value.compareTo(new Datum("hello")));
    assertTrue(value.compareTo(new Datum("world")) < 0);
    assertThrows(ClassCastException.class, value::asBoolean);
  }

  @Test
  void booleanDatumBehavesCorrectly() {
    Datum value = new Datum(Boolean.TRUE);

    assertEquals(Types.BOOLEAN, value.getSQLType());
    assertTrue(value.asBoolean());
    assertEquals(0, value.compareTo(new Datum(Boolean.TRUE)));
    assertTrue(value.compareTo(new Datum(Boolean.FALSE)) > 0);
    assertThrows(ClassCastException.class, value::asDouble);
  }

  @Test
  void doubleDatumBehavesCorrectly() {
    Datum value = new Datum(3.14);

    assertEquals(Types.DOUBLE, value.getSQLType());
    assertEquals(3.14, value.asDouble(), 0.0);
    assertEquals(0, value.compareTo(new Datum(3.14)));
    assertTrue(value.compareTo(new Datum(3.1401)) < 0);
    //assertThrows(ClassCastException.class, value::asInt);
  }

  @Test
  void binaryDatumCopiesInputAndOutputArrays() {
    byte[] original = new byte[] {1, 2, 3};
    Datum datum = new Datum(original);

    original[0] = 9;
    assertArrayEquals(new byte[] {1, 2, 3}, datum.asBinaryArray());

    byte[] retrieved = datum.asBinaryArray();
    retrieved[1] = 8;
    assertArrayEquals(new byte[] {1, 2, 3}, datum.asBinaryArray());

    Datum other = new Datum(new byte[] {1, 2, 4});
    assertTrue(datum.compareTo(other) < 0);
  }

  @Test
  void constructorsRejectNullInputs() {
    assertThrows(IllegalArgumentException.class, () -> new Datum((Integer) null));
    assertThrows(IllegalArgumentException.class, () -> new Datum((String) null));
    assertThrows(IllegalArgumentException.class, () -> new Datum((Boolean) null));
    assertThrows(IllegalArgumentException.class, () -> new Datum((Double) null));
    assertThrows(IllegalArgumentException.class, () -> new Datum((byte[]) null));
  }

  @Test
  void compareToRejectsNullOrDifferentTypes() {
    Datum intDatum = new Datum(5);
    assertThrows(NullPointerException.class, () -> intDatum.compareTo(null));
    assertThrows(ClassCastException.class, () -> intDatum.compareTo(new Datum(5.0)));
  }

  @Test
  void equalsAndHashCodeMatchDatumContract() {
    Datum intDatum1 = new Datum(10);
    Datum intDatum2 = new Datum(10);
    Datum intDatum3 = new Datum(11);

    assertEquals(intDatum1, intDatum2);
    assertEquals(intDatum1.hashCode(), intDatum2.hashCode());
    assertNotEquals(intDatum1, intDatum3);
    assertNotEquals(intDatum1, new Datum(10.0));
    assertNotEquals(intDatum1, "not a datum");

    Datum binary1 = new Datum(new byte[] {1, 2});
    Datum binary2 = new Datum(new byte[] {1, 2});
    Datum binary3 = new Datum(new byte[] {1, 3});

    assertEquals(binary1, binary2);
    assertEquals(binary1.hashCode(), binary2.hashCode());
    assertNotEquals(binary1, binary3);
  }

  @Test
  void toStringContainsHelpfulInformation() {
    Datum stringDatum = new Datum("text");
    assertTrue(stringDatum.toString().contains("type=" + Types.VARCHAR));
    assertTrue(stringDatum.toString().contains("text"));

    Datum binaryDatum = new Datum(new byte[] {1, 2, 3, 4});
    assertTrue(binaryDatum.toString().contains("VARBINARY"));
    assertTrue(binaryDatum.toString().contains("length=4"));
  }
}
