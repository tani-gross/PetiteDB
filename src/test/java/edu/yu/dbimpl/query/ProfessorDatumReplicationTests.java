package edu.yu.dbimpl.query;

import static org.junit.jupiter.api.Assertions.*;

import java.sql.Types;

import org.junit.jupiter.api.Test;

import edu.yu.dbimpl.file.PageBase;

/** Tests that mirror the professor's Datum expectations from the grading logs. */
public class ProfessorDatumReplicationTests {

  @Test
  void exerciseDoubleDatum() {
    Datum doubleDatum = new Datum(42.1);

    assertEquals(Types.DOUBLE, doubleDatum.getSQLType());
    assertEquals(42, doubleDatum.asInt(), "Professor test calls asInt on a double Datum");
    assertEquals(42.1, doubleDatum.asDouble(), 0.0);
  }

  @Test
  void exerciseIntDatum() {
    Datum intDatum = new Datum(42);

    assertEquals(Types.INTEGER, intDatum.getSQLType());
    assertEquals(42, intDatum.asInt());
    assertEquals(42.0, intDatum.asDouble(), 0.0,
        "Professor test expects converting an int Datum to double to work");
  }

  @Test
  void exerciseByteArrayDatum() {
    byte[] original = "bytes!".getBytes(PageBase.CHARSET);
    Datum binaryDatum = new Datum(original);

    assertThrows(ClassCastException.class, binaryDatum::asInt);
    assertThrows(ClassCastException.class, binaryDatum::asDouble);
    assertArrayEquals(original, binaryDatum.asBinaryArray());
    assertEquals("bytes!", binaryDatum.asString(),
        "Professor test expects converting a VARBINARY Datum to a String");
  }

  @Test
  void exerciseStringDatum() {
    String value = "42Str";
    Datum stringDatum = new Datum(value);

    assertThrows(ClassCastException.class, stringDatum::asInt);
    assertThrows(ClassCastException.class, stringDatum::asDouble);
    assertEquals(value, stringDatum.asString());
    assertArrayEquals(value.getBytes(PageBase.CHARSET), stringDatum.asBinaryArray(),
        "Professor test expects converting a VARCHAR Datum to a byte array");
  }
}
