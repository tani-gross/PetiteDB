package edu.yu.dbimpl.index;

import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import edu.yu.dbimpl.config.DBConfiguration;
import edu.yu.dbimpl.metadata.TableMgrBase;
import edu.yu.dbimpl.record.LayoutBase;
import edu.yu.dbimpl.record.Schema;
import edu.yu.dbimpl.record.SchemaBase;
import edu.yu.dbimpl.record.TableScan;
import edu.yu.dbimpl.tx.TxBase;

/** Index metadata manager implementation. */
public final class IndexMgr extends IndexMgrBase {

  private static final String INDEX_CATALOG_TABLE = "idxcat";
  private static final String INDEX_ID_FIELD = "idxid";
  private static final String INDEX_TABLE_NAME_FIELD = "tblname";
  private static final String INDEX_FIELD_NAME_FIELD = "fldname";
  private static final String INDEX_TYPE_FIELD = "idxtype";

  private final Object catalogLock = new Object();

  private final TableMgrBase tableMgr;
  private final LayoutBase indexCatalogLayout;
  private final int bucketCount;

  private final Map<Integer, IndexDescriptor> descriptorsById = new HashMap<>();
  private final Map<String, Set<Integer>> idsByTable = new HashMap<>();
  private final Map<String, Map<String, Integer>> idByTableField = new HashMap<>();

  private int nextIndexId = 1;

  public IndexMgr(TxBase tx, TableMgrBase tableMgr) {
    super(tx, tableMgr);
    if (tx == null) {
      throw new IllegalArgumentException("tx cannot be null");
    }
    if (tableMgr == null) {
      throw new IllegalArgumentException("tableMgr cannot be null");
    }
    this.tableMgr = tableMgr;
    this.bucketCount = DBConfiguration.INSTANCE.nStaticHashBuckets();

    Schema schema = buildIndexCatalogSchema();
    LayoutBase layout = ensureIndexCatalog(tx, schema);
    this.indexCatalogLayout = layout;

    if (!DBConfiguration.INSTANCE.isDBStartup()) {
      loadIndexCatalog(tx);
    }
  }

  @Override
  public int persistIndexDescriptor(TxBase tx, String tableName, String fieldName,
                                    IndexType indexType) {
    Objects.requireNonNull(tx, "tx");
    String normalizedTable = normalizeTableName(tableName);
    String normalizedField = normalizeFieldName(fieldName);
    if (indexType == null) {
      throw new IllegalArgumentException("index type cannot be null");
    }

    LayoutBase tableLayout = tableMgr.getLayout(normalizedTable, tx);
    if (tableLayout == null) {
      throw new IllegalArgumentException("Unknown table: " + normalizedTable);
    }
    SchemaBase tableSchema = tableLayout.schema();
    if (!tableSchema.hasField(normalizedField)) {
      throw new IllegalArgumentException(
          "Table " + normalizedTable + " does not contain field: " + normalizedField);
    }

    synchronized (catalogLock) {
      Integer existing = lookupIndexId(normalizedTable, normalizedField);
      if (existing != null) {
        return existing;
      }

      int id = nextIndexId++;
      IndexDescriptor descriptor =
          new IndexDescriptor(normalizedTable, tableSchema, normalizedField, normalizedField,
              indexType);
      descriptorsById.put(id, descriptor);
      idsByTable.computeIfAbsent(normalizedTable, k -> new HashSet<>()).add(id);
      idByTableField.computeIfAbsent(normalizedTable, k -> new HashMap<>())
          .put(normalizedField, id);

      persistIndexCatalogRecord(tx, id, normalizedTable, normalizedField, indexType);
      return id;
    }
  }

  @Override
  public Set<Integer> indexIds(TxBase tx, String tableName) {
    Objects.requireNonNull(tx, "tx");
    String normalizedTable = normalizeTableName(tableName);
    synchronized (catalogLock) {
      Set<Integer> ids = idsByTable.get(normalizedTable);
      if (ids == null) {
        throw new IllegalArgumentException(
            "No indices defined for table: " + normalizedTable);
      }
      return Collections.unmodifiableSet(new HashSet<>(ids));
    }
  }

  @Override
  public IndexDescriptorBase get(TxBase tx, int indexId) {
    Objects.requireNonNull(tx, "tx");
    synchronized (catalogLock) {
      return descriptorsById.get(indexId);
    }
  }

  @Override
  public IndexBase instantiate(TxBase tx, int indexDescriptorId) {
    Objects.requireNonNull(tx, "tx");
    IndexDescriptor descriptor;
    synchronized (catalogLock) {
      descriptor = descriptorsById.get(indexDescriptorId);
    }
    if (descriptor == null) {
      throw new IllegalArgumentException(
          "No index descriptor exists for id: " + indexDescriptorId);
    }
    return new StaticHashIndex(tx, descriptor, indexDescriptorId, bucketCount);
  }

  @Override
  public void deleteAll(TxBase tx, String tableName) {
    Objects.requireNonNull(tx, "tx");
    String normalizedTable = normalizeTableName(tableName);

    Set<Integer> ids;
    synchronized (catalogLock) {
      ids = idsByTable.get(normalizedTable);
      if (ids == null || ids.isEmpty()) {
        return;
      }
    }

    for (Integer id : ids) {
      IndexDescriptor descriptor;
      synchronized (catalogLock) {
        descriptor = descriptorsById.get(id);
      }
      if (descriptor == null) {
        continue;
      }
      IndexBase index = new StaticHashIndex(tx, descriptor, id, bucketCount);
      try {
        index.deleteAll();
      } finally {
        index.close();
      }
    }

    synchronized (catalogLock) {
      deleteIndexCatalogRecords(tx, normalizedTable);
      idsByTable.remove(normalizedTable);
      idByTableField.remove(normalizedTable);
      for (Integer id : ids) {
        descriptorsById.remove(id);
      }
    }
  }

  private void loadIndexCatalog(TxBase tx) {
    synchronized (catalogLock) {
      descriptorsById.clear();
      idsByTable.clear();
      idByTableField.clear();
      nextIndexId = 1;

      TableScan scan = null;
      int maxId = -1;
      try {
        scan = new TableScan(tx, INDEX_CATALOG_TABLE, indexCatalogLayout);
        scan.beforeFirst();
        while (scan.next()) {
          int id = scan.getInt(INDEX_ID_FIELD);
          String table = normalizeLoadedName(scan.getString(INDEX_TABLE_NAME_FIELD));
          String field = normalizeLoadedName(scan.getString(INDEX_FIELD_NAME_FIELD));
          String typeName = normalizeLoadedName(scan.getString(INDEX_TYPE_FIELD));
          IndexType type = IndexType.valueOf(typeName);

          LayoutBase tableLayout = tableMgr.getLayout(table, tx);
          if (tableLayout == null) {
            throw new IllegalStateException("Missing layout for indexed table: " + table);
          }
          SchemaBase tableSchema = tableLayout.schema();
          IndexDescriptor descriptor =
              new IndexDescriptor(table, tableSchema, field, field, type);

          descriptorsById.put(id, descriptor);
          idsByTable.computeIfAbsent(table, k -> new HashSet<>()).add(id);
          idByTableField.computeIfAbsent(table, k -> new HashMap<>()).put(field, id);
          if (id > maxId) {
            maxId = id;
          }
        }
      } finally {
        if (scan != null) {
          scan.close();
        }
      }
      nextIndexId = Math.max(1, maxId + 1);
    }
  }

  private void persistIndexCatalogRecord(
      TxBase tx, int id, String tableName, String fieldName, IndexType indexType) {
    TableScan scan = null;
    try {
      scan = new TableScan(tx, INDEX_CATALOG_TABLE, indexCatalogLayout);
      scan.insert();
      scan.setInt(INDEX_ID_FIELD, id);
      scan.setString(INDEX_TABLE_NAME_FIELD, tableName);
      scan.setString(INDEX_FIELD_NAME_FIELD, fieldName);
      scan.setString(INDEX_TYPE_FIELD, indexType.name());
    } finally {
      if (scan != null) {
        scan.close();
      }
    }
  }

  private void deleteIndexCatalogRecords(TxBase tx, String tableName) {
    TableScan scan = null;
    try {
      scan = new TableScan(tx, INDEX_CATALOG_TABLE, indexCatalogLayout);
      scan.beforeFirst();
      while (scan.next()) {
        String table = normalizeLoadedName(scan.getString(INDEX_TABLE_NAME_FIELD));
        if (tableName.equals(table)) {
          scan.delete();
        }
      }
    } finally {
      if (scan != null) {
        scan.close();
      }
    }
  }

  private LayoutBase ensureIndexCatalog(TxBase tx, Schema schema) {
    LayoutBase layout = tableMgr.getLayout(INDEX_CATALOG_TABLE, tx);
    if (layout == null) {
      return tableMgr.createTable(INDEX_CATALOG_TABLE, schema, tx);
    }
    return layout;
  }

  private static Schema buildIndexCatalogSchema() {
    Schema schema = new Schema();
    schema.addIntField(INDEX_ID_FIELD);
    schema.addStringField(INDEX_TABLE_NAME_FIELD, TableMgrBase.MAX_LENGTH_PER_NAME);
    schema.addStringField(INDEX_FIELD_NAME_FIELD, TableMgrBase.MAX_LENGTH_PER_NAME);
    schema.addStringField(INDEX_TYPE_FIELD, TableMgrBase.MAX_LENGTH_PER_NAME);
    return schema;
  }

  private Integer lookupIndexId(String tableName, String fieldName) {
    Map<String, Integer> byField = idByTableField.get(tableName);
    if (byField == null) {
      return null;
    }
    return byField.get(fieldName);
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

  private static String normalizeLoadedName(String raw) {
    if (raw == null) {
      throw new IllegalStateException("Catalog stored null name");
    }
    String trimmed = raw.trim();
    if (trimmed.isEmpty()) {
      throw new IllegalStateException("Catalog stored blank name");
    }
    if (trimmed.length() > TableMgrBase.MAX_LENGTH_PER_NAME) {
      throw new IllegalStateException(
          "Catalog stored name exceeding max length of " + TableMgrBase.MAX_LENGTH_PER_NAME
              + ": " + trimmed);
    }
    return trimmed;
  }
}
