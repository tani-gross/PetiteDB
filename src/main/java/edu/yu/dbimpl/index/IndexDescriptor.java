package edu.yu.dbimpl.index;

import edu.yu.dbimpl.metadata.TableMgrBase;
import edu.yu.dbimpl.record.Schema;
import edu.yu.dbimpl.record.SchemaBase;
import edu.yu.dbimpl.index.IndexMgrBase.IndexType;

/** Concrete IndexDescriptor implementation. */
public final class IndexDescriptor extends IndexDescriptorBase {

  private final String tableName;
  private final SchemaBase indexedTableSchema;
  private final String indexName;
  private final String fieldName;
  private final IndexType indexType;

  public IndexDescriptor(String tableName, SchemaBase indexedTableSchema,
                         String indexName, String fieldName,
                         IndexType indexType) {
    super(tableName, indexedTableSchema, indexName, fieldName, indexType);
    this.tableName = normalizeTableName(tableName);
    this.indexedTableSchema = copySchema(indexedTableSchema);
    this.indexName = normalizeIndexName(indexName);
    this.fieldName = normalizeFieldName(fieldName);
    if (indexType == null) {
      throw new IllegalArgumentException("index type cannot be null");
    }
    this.indexType = indexType;

    if (!this.indexedTableSchema.hasField(this.fieldName)) {
      throw new IllegalArgumentException("indexed table schema does not contain field: "
          + this.fieldName);
    }
  }

  @Override
  public String getTableName() {
    return tableName;
  }

  @Override
  public SchemaBase getIndexedTableSchema() {
    Schema copy = new Schema();
    copy.addAll(indexedTableSchema);
    return copy;
  }

  @Override
  public String getIndexName() {
    return indexName;
  }

  @Override
  public String getFieldName() {
    return fieldName;
  }

  @Override
  public IndexType getIndexType() {
    return indexType;
  }

  private static SchemaBase copySchema(SchemaBase schema) {
    if (schema == null) {
      throw new IllegalArgumentException("schema cannot be null");
    }
    Schema copy = new Schema();
    copy.addAll(schema);
    return copy;
  }

  private static String normalizeTableName(String tableName) {
    if (tableName == null) {
      throw new IllegalArgumentException("table name cannot be null");
    }
    String trimmed = tableName.trim();
    if (trimmed.isEmpty()) {
      throw new IllegalArgumentException("table name cannot be blank");
    }
    if (trimmed.length() > TableMgrBase.MAX_LENGTH_PER_NAME) {
      throw new IllegalArgumentException(
          "table name exceeds max length of " + TableMgrBase.MAX_LENGTH_PER_NAME + ": "
              + trimmed);
    }
    return trimmed;
  }

  private static String normalizeIndexName(String indexName) {
    if (indexName == null) {
      throw new IllegalArgumentException("index name cannot be null");
    }
    String trimmed = indexName.trim();
    if (trimmed.isEmpty()) {
      throw new IllegalArgumentException("index name cannot be blank");
    }
    if (trimmed.length() > TableMgrBase.MAX_LENGTH_PER_NAME) {
      throw new IllegalArgumentException(
          "index name exceeds max length of " + TableMgrBase.MAX_LENGTH_PER_NAME + ": "
              + trimmed);
    }
    if (!trimmed.equals(indexName)) {
      throw new IllegalArgumentException("index name cannot have leading/trailing whitespace");
    }
    return trimmed;
  }

  private static String normalizeFieldName(String fieldName) {
    if (fieldName == null) {
      throw new IllegalArgumentException("field name cannot be null");
    }
    String trimmed = fieldName.trim();
    if (trimmed.isEmpty()) {
      throw new IllegalArgumentException("field name cannot be blank");
    }
    if (trimmed.length() > TableMgrBase.MAX_LENGTH_PER_NAME) {
      throw new IllegalArgumentException(
          "field name exceeds max length of " + TableMgrBase.MAX_LENGTH_PER_NAME + ": "
              + trimmed);
    }
    if (!trimmed.equals(fieldName)) {
      throw new IllegalArgumentException("field name cannot have leading/trailing whitespace");
    }
    return trimmed;
  }
}
