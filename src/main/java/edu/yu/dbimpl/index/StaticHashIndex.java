package edu.yu.dbimpl.index;

import java.sql.Types;
import edu.yu.dbimpl.query.DatumBase;
import edu.yu.dbimpl.record.Layout;
import edu.yu.dbimpl.record.LayoutBase;
import edu.yu.dbimpl.record.Schema;
import edu.yu.dbimpl.record.SchemaBase;
import edu.yu.dbimpl.record.TableScan;
import edu.yu.dbimpl.record.RID;
import edu.yu.dbimpl.tx.TxBase;

/** Static hashing Index implementation backed by per-bucket TableScans. */
public final class StaticHashIndex implements IndexBase {

  private static final String DATA_FIELD = "dataval";
  private static final String BLOCK_FIELD = "block";
  private static final String SLOT_FIELD = "slot";

  private final TxBase tx;
  private final IndexDescriptor descriptor;
  private final int indexId;
  private final int bucketCount;
  private final LayoutBase layout;
  private final int indexedType;
  private final int indexedLength;

  private DatumBase searchKey;
  private TableScan searchScan;
  private int searchBucket = -1;
  private TableScan insertScan;
  private int insertBucket = -1;
  private boolean closed;

  public StaticHashIndex(TxBase tx, IndexDescriptor descriptor, int indexId, int bucketCount) {
    if (tx == null) {
      throw new IllegalArgumentException("tx cannot be null");
    }
    if (descriptor == null) {
      throw new IllegalArgumentException("descriptor cannot be null");
    }
    if (indexId < 0) {
      throw new IllegalArgumentException("index id must be non-negative");
    }
    if (bucketCount <= 1) {
      throw new IllegalArgumentException("bucket count must be greater than 1");
    }
    this.tx = tx;
    this.descriptor = descriptor;
    this.indexId = indexId;
    this.bucketCount = bucketCount;
    this.layout = buildIndexLayout(descriptor);
    SchemaBase schema = descriptor.getIndexedTableSchema();
    this.indexedType = schema.type(descriptor.getFieldName());
    this.indexedLength = schema.length(descriptor.getFieldName());
  }

  @Override
  public void beforeFirst(DatumBase searchKey) {
    ensureOpen();
    validateSearchKey(searchKey);
    this.searchKey = searchKey;
    int bucket = bucketFor(searchKey);
    if (searchScan == null || searchBucket != bucket) {
      closeSearchScan();
      this.searchScan = new TableScan(tx, bucketFileName(bucket), layout);
      this.searchBucket = bucket;
    } else {
      searchScan.beforeFirst();
    }
  }

  @Override
  public boolean next() {
    ensureOpen();
    if (searchKey == null) {
      throw new IllegalStateException("search key not set, call beforeFirst() first");
    }
    while (searchScan.next()) {
      if (matchesSearchKey(searchKey)) {
        return true;
      }
    }
    return false;
  }

  @Override
  public RID getRID() {
    ensureOpen();
    if (searchScan == null) {
      throw new IllegalStateException("index is not positioned on a record");
    }
    int blk = searchScan.getInt(BLOCK_FIELD);
    int slot = searchScan.getInt(SLOT_FIELD);
    return new RID(blk, slot);
  }

  @Override
  public void insert(DatumBase value, RID rid) {
    ensureOpen();
    validateSearchKey(value);
    if (rid == null) {
      throw new IllegalArgumentException("rid cannot be null");
    }
    int bucket = bucketFor(value);
    TableScan scan = openBucketForWrite(bucket);
    scan.insert();
    scan.setInt(BLOCK_FIELD, rid.blockNumber());
    scan.setInt(SLOT_FIELD, rid.slot());
    setIndexedValue(scan, value);
  }

  @Override
  public void delete(DatumBase value, RID rid) {
    ensureOpen();
    validateSearchKey(value);
    if (rid == null) {
      throw new IllegalArgumentException("rid cannot be null");
    }
    beforeFirst(value);
    while (next()) {
      if (getRID().equals(rid) && matchesSearchKey(value)) {
        searchScan.delete();
        return;
      }
    }
  }

  @Override
  public void deleteAll() {
    ensureOpen();
    closeSearchScan();
    closeInsertScan();
    for (int bucket = 0; bucket < bucketCount; bucket++) {
      TableScan scan = null;
      try {
        scan = new TableScan(tx, bucketFileName(bucket), layout);
        scan.beforeFirst();
        while (scan.next()) {
          scan.delete();
        }
      } finally {
        if (scan != null) {
          scan.close();
        }
      }
    }
    searchKey = null;
  }

  @Override
  public void close() {
    if (closed) {
      return;
    }
    closeSearchScan();
    closeInsertScan();
    closed = true;
  }

  private void closeSearchScan() {
    if (searchScan != null) {
      searchScan.close();
      searchScan = null;
      searchBucket = -1;
    }
  }

  private void closeInsertScan() {
    if (insertScan != null) {
      insertScan.close();
      insertScan = null;
      insertBucket = -1;
    }
  }

  private TableScan openBucketForWrite(int bucket) {
    if (insertScan == null || insertBucket != bucket) {
      closeInsertScan();
      insertScan = new TableScan(tx, bucketFileName(bucket), layout);
      insertBucket = bucket;
    }
    return insertScan;
  }

  private boolean matchesSearchKey(DatumBase key) {
    switch (indexedType) {
      case Types.INTEGER:
        return searchScan.getInt(DATA_FIELD) == key.asInt();
      case Types.BOOLEAN:
        return searchScan.getBoolean(DATA_FIELD) == key.asBoolean();
      case Types.DOUBLE:
        return Double.compare(searchScan.getDouble(DATA_FIELD), key.asDouble()) == 0;
      case Types.VARCHAR:
        return searchScan.getString(DATA_FIELD).equals(key.asString());
      default:
        throw new IllegalStateException("Unsupported indexed field type");
    }
  }

  private void setIndexedValue(TableScan scan, DatumBase value) {
    switch (indexedType) {
      case Types.INTEGER:
        scan.setInt(DATA_FIELD, value.asInt());
        break;
      case Types.BOOLEAN:
        scan.setBoolean(DATA_FIELD, value.asBoolean());
        break;
      case Types.DOUBLE:
        scan.setDouble(DATA_FIELD, value.asDouble());
        break;
      case Types.VARCHAR:
        scan.setString(DATA_FIELD, value.asString());
        break;
      default:
        throw new IllegalStateException("Unsupported indexed field type");
    }
  }

  private void validateSearchKey(DatumBase key) {
    if (key == null) {
      throw new IllegalArgumentException("search key cannot be null");
    }
    if (key.getSQLType() != indexedType) {
      throw new IllegalArgumentException("search key type does not match index definition");
    }
    if (indexedType == Types.VARCHAR) {
      String value = key.asString();
      if (value.length() > indexedLength) {
        throw new IllegalArgumentException(
            "search key length exceeds indexed field length of " + indexedLength);
      }
    }
  }

  private LayoutBase buildIndexLayout(IndexDescriptor descriptor) {
    SchemaBase tableSchema = descriptor.getIndexedTableSchema();
    String field = descriptor.getFieldName();
    Schema schema = new Schema();
    schema.addIntField(BLOCK_FIELD);
    schema.addIntField(SLOT_FIELD);
    switch (tableSchema.type(field)) {
      case Types.INTEGER:
        schema.addIntField(DATA_FIELD);
        break;
      case Types.BOOLEAN:
        schema.addBooleanField(DATA_FIELD);
        break;
      case Types.DOUBLE:
        schema.addDoubleField(DATA_FIELD);
        break;
      case Types.VARCHAR:
        schema.addStringField(DATA_FIELD, tableSchema.length(field));
        break;
      default:
        throw new IllegalArgumentException("Unsupported indexed field type");
    }
    return new Layout(schema);
  }

  private int bucketFor(DatumBase key) {
    return Math.floorMod(key.hashCode(), bucketCount);
  }

  private String bucketFileName(int bucket) {
    return "idx" + indexId + "_" + bucket;
  }

  private void ensureOpen() {
    if (closed) {
      throw new IllegalStateException("index is closed");
    }
  }
}
