package edu.yu.dbimpl.record;

import static org.junit.jupiter.api.Assertions.*;

import java.sql.Types;
import java.util.List;

import org.junit.jupiter.api.Test;

/** Tests for {@link Schema}. */
public class SchemaTests {

  @Test
  void addAndRetrieveAllSupportedTypes() {
    Schema schema = new Schema();
    schema.addIntField("intField");
    schema.addBooleanField("boolField");
    schema.addDoubleField("doubleField");
    schema.addStringField("strField", 16);

    assertTrue(schema.hasField("intField"));
    assertEquals(Types.INTEGER, schema.type("intField"));
    assertEquals(Integer.BYTES, schema.length("intField"));

    assertTrue(schema.hasField("boolField"));
    assertEquals(Types.BOOLEAN, schema.type("boolField"));
    assertEquals(1, schema.length("boolField"));

    assertTrue(schema.hasField("doubleField"));
    assertEquals(Types.DOUBLE, schema.type("doubleField"));
    assertEquals(Double.BYTES, schema.length("doubleField"));

    assertTrue(schema.hasField("strField"));
    assertEquals(Types.VARCHAR, schema.type("strField"));
    assertEquals(16, schema.length("strField"));
  }

  @Test
  void stringLengthMustBePositive() {
    Schema schema = new Schema();
    assertThrows(IllegalArgumentException.class, () -> schema.addStringField("bad", 0));
    assertThrows(IllegalArgumentException.class, () -> schema.addField("bad", Types.VARCHAR, -10));
  }

  @Test
  void nonStringFieldIgnoresCallerLengthAndRejectsBadType() {
    Schema schema = new Schema();
    schema.addField("doubleField", Types.DOUBLE, 999);
    assertEquals(Double.BYTES, schema.length("doubleField"));
    assertThrows(IllegalArgumentException.class, () -> schema.addField("weird", Types.DATE, 0));
  }

  @Test
  void duplicateFieldDefinitionOverwritesPreviousOne() {
    Schema schema = new Schema();
    schema.addStringField("name", 5);
    schema.addStringField("name", 10);
    assertEquals(10, schema.length("name"));
  }

  @Test
  void addCopiesFieldMetadataFromOtherSchema() {
    Schema source = new Schema();
    source.addStringField("title", 20);
    source.addBooleanField("active");

    Schema target = new Schema();
    target.add("title", source);
    target.add("active", source);

    assertEquals(Types.VARCHAR, target.type("title"));
    assertEquals(20, target.length("title"));
    assertEquals(Types.BOOLEAN, target.type("active"));
    assertEquals(1, target.length("active"));

    assertThrows(IllegalArgumentException.class, () -> target.add("missing", source));
    assertThrows(IllegalArgumentException.class, () -> target.add("title", null));
  }

  @Test
  void addAllCopiesFieldsInOrder() {
    Schema source = new Schema();
    source.addIntField("a");
    source.addDoubleField("b");
    source.addStringField("c", 8);

    Schema target = new Schema();
    target.addAll(source);

    assertEquals(List.of("a", "b", "c"), target.fields());
    assertThrows(IllegalArgumentException.class, () -> target.addAll(null));
  }

  @Test
  void fieldsListIsUnmodifiableAndReflectsOrder() {
    Schema schema = new Schema();
    schema.addIntField("one");
    schema.addBooleanField("two");

    List<String> fields = schema.fields();
    assertEquals(List.of("one", "two"), fields);
    assertThrows(UnsupportedOperationException.class, () -> fields.add("nope"));
  }

  @Test
  void queriesRequireExistingFieldsAndValidNames() {
    Schema schema = new Schema();
    schema.addIntField("id");

    assertThrows(IllegalArgumentException.class, () -> schema.hasField(""));
    assertThrows(IllegalArgumentException.class, () -> schema.hasField(null));
    assertThrows(IllegalArgumentException.class, () -> schema.type("unknown"));
    assertThrows(IllegalArgumentException.class, () -> schema.length("unknown"));
  }

  @Test
  void equalsHashCodeAndToStringBehaveLikeValueObject() {
    Schema schema1 = new Schema();
    schema1.addIntField("id");
    schema1.addStringField("name", 32);

    Schema schema2 = new Schema();
    schema2.addIntField("id");
    schema2.addStringField("name", 32);

    Schema schema3 = new Schema();
    schema3.addIntField("id");
    schema3.addStringField("name", 16);

    assertEquals(schema1, schema2);
    assertEquals(schema1.hashCode(), schema2.hashCode());
    assertNotEquals(schema1, schema3);
    assertTrue(schema1.toString().contains("id"));
    assertTrue(schema1.toString().contains("name"));
  }
}
