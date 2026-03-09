package edu.yu.dbimpl.index;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

import edu.yu.dbimpl.metadata.TableMgrBase;
import edu.yu.dbimpl.record.Schema;
import edu.yu.dbimpl.record.SchemaBase;

final class IndexDescriptorTest {

  @Test
  void constructsAndReturnsMetadata() {
    Schema schema = sampleSchema();
    IndexDescriptor descriptor =
        new IndexDescriptor("users", schema, "user_idx", "id", IndexMgrBase.IndexType.STATIC_HASH);

    assertEquals("users", descriptor.getTableName());
    assertEquals("user_idx", descriptor.getIndexName());
    assertEquals("id", descriptor.getFieldName());
    assertEquals(IndexMgrBase.IndexType.STATIC_HASH, descriptor.getIndexType());

    SchemaBase copy = descriptor.getIndexedTableSchema();
    assertEquals(schema.fields(), copy.fields());
    assertNotSame(schema, copy);
  }

  @Test
  void rejectsNullOrInvalidArguments() {
    Schema schema = sampleSchema();
    assertThrows(IllegalArgumentException.class,
        () -> new IndexDescriptor(null, schema, "idx", "id", IndexMgrBase.IndexType.STATIC_HASH));
    assertThrows(IllegalArgumentException.class,
        () -> new IndexDescriptor("  ", schema, "idx", "id", IndexMgrBase.IndexType.STATIC_HASH));
    assertThrows(IllegalArgumentException.class,
        () -> new IndexDescriptor("users", null, "idx", "id", IndexMgrBase.IndexType.STATIC_HASH));
    assertThrows(IllegalArgumentException.class,
        () -> new IndexDescriptor("users", schema, null, "id", IndexMgrBase.IndexType.STATIC_HASH));
    assertThrows(IllegalArgumentException.class,
        () -> new IndexDescriptor("users", schema, "idx", null, IndexMgrBase.IndexType.STATIC_HASH));
    assertThrows(IllegalArgumentException.class,
        () -> new IndexDescriptor("users", schema, "idx", "id", null));
  }

  @Test
  void rejectsUnknownFieldOrOverlongNames() {
    Schema schema = sampleSchema();
    assertThrows(IllegalArgumentException.class,
        () -> new IndexDescriptor("users", schema, "idx", "missing", IndexMgrBase.IndexType.STATIC_HASH));

    String tooLong = generateName(TableMgrBase.MAX_LENGTH_PER_NAME + 1);
    assertThrows(IllegalArgumentException.class,
        () -> new IndexDescriptor(tooLong, schema, "idx", "id", IndexMgrBase.IndexType.STATIC_HASH));
    assertThrows(IllegalArgumentException.class,
        () -> new IndexDescriptor("users", schema, tooLong, "id", IndexMgrBase.IndexType.STATIC_HASH));
    assertThrows(IllegalArgumentException.class,
        () -> new IndexDescriptor("users", schema, "idx", tooLong, IndexMgrBase.IndexType.STATIC_HASH));
  }

  private static Schema sampleSchema() {
    Schema schema = new Schema();
    schema.addIntField("id");
    schema.addStringField("name", 10);
    return schema;
  }

  private static String generateName(int length) {
    StringBuilder builder = new StringBuilder(length);
    for (int i = 0; i < length; i++) {
      builder.append('a');
    }
    return builder.toString();
  }
}
