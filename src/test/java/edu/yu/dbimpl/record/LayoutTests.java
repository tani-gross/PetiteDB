package edu.yu.dbimpl.record;

import static org.junit.jupiter.api.Assertions.*;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import edu.yu.dbimpl.file.PageBase;

/** Tests for {@link Layout}. */
public class LayoutTests {

  @Test
  void defaultConstructorComputesSequentialOffsetsAndSlotSize() {
    Schema schema = new Schema();
    schema.addIntField("id");
    schema.addBooleanField("active");
    schema.addDoubleField("score");
    schema.addStringField("name", 5);

    Layout layout = new Layout(schema);

    assertEquals(1, layout.offset("id"), "first field must follow in-use flag");
    assertEquals(layout.offset("id") + Integer.BYTES, layout.offset("active"));
    assertEquals(layout.offset("active") + 1, layout.offset("score"));
    assertEquals(layout.offset("score") + Double.BYTES, layout.offset("name"));

    int expectedSlotSize = layout.offset("name") + PageBase.maxLength(5);
    assertEquals(expectedSlotSize, layout.slotSize());
  }

  @Test
  void layoutDefensiveCopiesSchemaAndSource() {
    Schema original = new Schema();
    original.addIntField("id");
    original.addStringField("name", 8);

    Layout layout = new Layout(original);

    original.addBooleanField("newField");
    assertThrows(IllegalArgumentException.class, () -> layout.offset("newField"));

    SchemaBase exported = layout.schema();
    exported.addIntField("other");
    assertThrows(IllegalArgumentException.class, () -> layout.offset("other"));

    assertEquals(List.of("id", "name"), layout.schema().fields());
  }

  @Test
  void explicitConstructorValidatesInputsAndCopiesOffsets() {
    Schema schema = new Schema();
    schema.addIntField("id");
    schema.addStringField("name", 4);

    Map<String, Integer> offsets = new LinkedHashMap<>();
    offsets.put("id", 1);
    offsets.put("name", 1 + Integer.BYTES);
    int slotSize = offsets.get("name") + PageBase.maxLength(4);

    Layout layout = new Layout(schema, offsets, slotSize);
    assertEquals(1, layout.offset("id"));
    assertEquals(slotSize, layout.slotSize());

    offsets.put("extra", 999);
    assertThrows(IllegalArgumentException.class, () -> layout.offset("extra"));

    assertThrows(IllegalArgumentException.class, () -> new Layout(null));
    assertThrows(IllegalArgumentException.class, () -> new Layout(null, offsets, slotSize));
    assertThrows(IllegalArgumentException.class, () -> new Layout(schema, null, slotSize));
    assertThrows(IllegalArgumentException.class, () -> new Layout(schema, offsets, 0));
  }

  @Test
  void explicitConstructorRequiresMatchingOffsetFields() {
    Schema schema = new Schema();
    schema.addIntField("id");
    schema.addStringField("name", 6);

    Map<String, Integer> missing = Map.of("id", 1);
    assertThrows(IllegalArgumentException.class,
        () -> new Layout(schema, missing, 1 + PageBase.maxLength(6)));

    Map<String, Integer> extra = new LinkedHashMap<>();
    extra.put("id", 1);
    extra.put("name", 1 + Integer.BYTES);
    extra.put("other", 99);
    assertThrows(IllegalArgumentException.class,
        () -> new Layout(schema, extra, 1 + Integer.BYTES + PageBase.maxLength(6)));
  }

  @Test
  void offsetRejectsInvalidNames() {
    Schema schema = new Schema();
    schema.addIntField("id");
    Layout layout = new Layout(schema);

    assertThrows(IllegalArgumentException.class, () -> layout.offset(null));
    assertThrows(IllegalArgumentException.class, () -> layout.offset(" "));
    assertThrows(IllegalArgumentException.class, () -> layout.offset("unknown"));
  }

  @Test
  void equalsHashCodeAndToStringAlignWithValueSemantics() {
    Schema base = new Schema();
    base.addIntField("id");
    base.addStringField("name", 3);

    Layout layout1 = new Layout(base);

    Schema otherSchema = new Schema();
    otherSchema.addIntField("id");
    otherSchema.addStringField("name", 3);
    Layout layout2 = new Layout(otherSchema);

    Schema thirdSchema = new Schema();
    thirdSchema.addIntField("id");
    thirdSchema.addStringField("nickname", 3);
    Layout layout3 = new Layout(thirdSchema);

    assertEquals(layout1, layout2);
    assertEquals(layout1.hashCode(), layout2.hashCode());
    assertNotEquals(layout1, layout3);
    assertTrue(layout1.toString().contains("slotSize"));
  }
}
