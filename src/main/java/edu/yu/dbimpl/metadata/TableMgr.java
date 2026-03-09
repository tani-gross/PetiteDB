package edu.yu.dbimpl.metadata;

import java.sql.Types;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;

import edu.yu.dbimpl.config.DBConfiguration;
import edu.yu.dbimpl.record.Layout;
import edu.yu.dbimpl.record.LayoutBase;
import edu.yu.dbimpl.record.Schema;
import edu.yu.dbimpl.record.SchemaBase;
import edu.yu.dbimpl.record.TableScan;
import edu.yu.dbimpl.tx.TxBase;

/** Table metadata manager implementation. */
public final class TableMgr extends TableMgrBase {

  private static final String SLOT_SIZE = "slotsize";
  private static final String FIELD_NAME = "fldname";
  private static final String FIELD_TYPE = "type";
  private static final String FIELD_LENGTH = "length";
  private static final String FIELD_OFFSET = "offset";

  private final Object catalogLock = new Object();

  private final Schema tableCatalogSchema;
  private final Layout tableCatalogLayout;
  private final Schema fieldCatalogSchema;
  private final Layout fieldCatalogLayout;

  private final Map<String, Layout> layouts = new ConcurrentHashMap<>();

  public TableMgr(TxBase tx) {
    super(tx);
    Objects.requireNonNull(tx, "tx");
    this.tableCatalogSchema = buildTableCatalogSchema();
    this.tableCatalogLayout = new Layout(tableCatalogSchema);
    this.fieldCatalogSchema = buildFieldCatalogSchema();
    this.fieldCatalogLayout = new Layout(fieldCatalogSchema);

    final boolean startup = DBConfiguration.INSTANCE.isDBStartup();
    synchronized (catalogLock) {
      if (startup) {
        registerSystemCatalogs(tx);
      } else {
        loadCatalogs(tx);
      }
      ensureSystemLayoutsPresent();
    }
  }

  @Override
  public LayoutBase getLayout(String tableName, TxBase tx) {
    Objects.requireNonNull(tx, "tx");
    final String normalized = normalizeTableName(tableName);
    Layout layout = layouts.get(normalized);
    if (layout != null) {
      return layout;
    }
    if (TABLE_META_DATA_TABLE.equals(normalized)) {
      return tableCatalogLayout;
    }
    if (FIELD_META_DATA_TABLE.equals(normalized)) {
      return fieldCatalogLayout;
    }
    return null;
  }

  @Override
  public LayoutBase createTable(String tableName, SchemaBase schema, TxBase tx) {
    Objects.requireNonNull(schema, "schema");
    Objects.requireNonNull(tx, "tx");
    synchronized (catalogLock) {
      return registerTableInternal(tableName, schema, tx, false, null);
    }
  }

  @Override
  public LayoutBase replace(String tableName, SchemaBase schema, TxBase tx) {
    Objects.requireNonNull(tx, "tx");
    final String normalized = normalizeTableName(tableName);
    synchronized (catalogLock) {
      Layout existing = layouts.get(normalized);
      if (existing == null) {
        throw new IllegalArgumentException("Unknown table: " + normalized);
      }
      if (isSystemTable(normalized)) {
        throw new IllegalArgumentException("Cannot replace system catalog table: " + normalized);
      }
      deleteTableMetadata(normalized, tx);
      layouts.remove(normalized);
      if (schema != null) {
        registerTableInternal(normalized, schema, tx, false, null);
      }
      return existing;
    }
  }

  private Layout registerTableInternal(
      String tableName, SchemaBase schema, TxBase tx, boolean systemTable, Layout overrideLayout) {
    Objects.requireNonNull(schema, "schema");
    Objects.requireNonNull(tx, "tx");
    final String normalized = normalizeTableName(tableName);
    if (!systemTable && isSystemTable(normalized)) {
      throw new IllegalArgumentException("System catalog tables are managed internally");
    }
    ensureSchemaFieldsValid(schema);
    if (layouts.containsKey(normalized)) {
      throw new IllegalArgumentException("Table already exists: " + normalized);
    }
    Layout layout = overrideLayout != null ? overrideLayout : new Layout(schema);
    persistTableMetadata(normalized, schema, layout, tx);
    layouts.put(normalized, layout);
    return layout;
  }

  private void registerSystemCatalogs(TxBase tx) {
    registerTableInternal(TABLE_META_DATA_TABLE, tableCatalogSchema, tx, true, tableCatalogLayout);
    registerTableInternal(FIELD_META_DATA_TABLE, fieldCatalogSchema, tx, true, fieldCatalogLayout);
  }

  private void loadCatalogs(TxBase tx) {
    layouts.clear();
    Map<String, TableMetadata> tables = new LinkedHashMap<>();
    TableScan tableScan = null;
    try {
      tableScan = new TableScan(tx, TABLE_META_DATA_TABLE, tableCatalogLayout);
      tableScan.beforeFirst();
      while (tableScan.next()) {
        String name = normalizeLoadedName(tableScan.getString(TABLE_NAME));
        int slotSize = tableScan.getInt(SLOT_SIZE);
        tables.put(name, new TableMetadata(slotSize));
      }
    } finally {
      closeSilently(tableScan);
    }

    TableScan fieldScan = null;
    try {
      fieldScan = new TableScan(tx, FIELD_META_DATA_TABLE, fieldCatalogLayout);
      fieldScan.beforeFirst();
      while (fieldScan.next()) {
        String tbl = normalizeLoadedName(fieldScan.getString(TABLE_NAME));
        TableMetadata metadata = tables.get(tbl);
        if (metadata == null) {
          continue;
        }
        String fld = normalizeLoadedName(fieldScan.getString(FIELD_NAME));
        int type = fieldScan.getInt(FIELD_TYPE);
        int length = fieldScan.getInt(FIELD_LENGTH);
        int offset = fieldScan.getInt(FIELD_OFFSET);
        metadata.addField(fld, type, length, offset);
      }
    } finally {
      closeSilently(fieldScan);
    }

    for (Map.Entry<String, TableMetadata> entry : tables.entrySet()) {
      layouts.put(entry.getKey(), entry.getValue().toLayout());
    }
  }

  private void ensureSystemLayoutsPresent() {
    layouts.putIfAbsent(TABLE_META_DATA_TABLE, tableCatalogLayout);
    layouts.putIfAbsent(FIELD_META_DATA_TABLE, fieldCatalogLayout);
  }

  private void persistTableMetadata(String tableName, SchemaBase schema, Layout layout, TxBase tx) {
    TableScan tblScan = null;
    TableScan fldScan = null;
    try {
      tblScan = new TableScan(tx, TABLE_META_DATA_TABLE, tableCatalogLayout);
      tblScan.insert();
      tblScan.setString(TABLE_NAME, tableName);
      tblScan.setInt(SLOT_SIZE, layout.slotSize());

      fldScan = new TableScan(tx, FIELD_META_DATA_TABLE, fieldCatalogLayout);
      for (String fld : schema.fields()) {
        fldScan.insert();
        fldScan.setString(TABLE_NAME, tableName);
        fldScan.setString(FIELD_NAME, fld);
        int type = schema.type(fld);
        fldScan.setInt(FIELD_TYPE, type);
        int length = (type == Types.VARCHAR) ? schema.length(fld) : 0;
        fldScan.setInt(FIELD_LENGTH, length);
        fldScan.setInt(FIELD_OFFSET, layout.offset(fld));
      }
    } finally {
      closeSilently(fldScan);
      closeSilently(tblScan);
    }
  }

  private void deleteTableMetadata(String tableName, TxBase tx) {
    TableScan tblScan = null;
    try {
      tblScan = new TableScan(tx, TABLE_META_DATA_TABLE, tableCatalogLayout);
      tblScan.beforeFirst();
      while (tblScan.next()) {
        if (tableName.equals(normalizeLoadedName(tblScan.getString(TABLE_NAME)))) {
          tblScan.delete();
          break;
        }
      }
    } finally {
      closeSilently(tblScan);
    }

    TableScan fldScan = null;
    try {
      fldScan = new TableScan(tx, FIELD_META_DATA_TABLE, fieldCatalogLayout);
      fldScan.beforeFirst();
      while (fldScan.next()) {
        if (tableName.equals(normalizeLoadedName(fldScan.getString(TABLE_NAME)))) {
          fldScan.delete();
        }
      }
    } finally {
      closeSilently(fldScan);
    }
  }

  private static Schema buildTableCatalogSchema() {
    Schema schema = new Schema();
    schema.addStringField(TABLE_NAME, MAX_LENGTH_PER_NAME);
    schema.addIntField(SLOT_SIZE);
    return schema;
  }

  private static Schema buildFieldCatalogSchema() {
    Schema schema = new Schema();
    schema.addStringField(TABLE_NAME, MAX_LENGTH_PER_NAME);
    schema.addStringField(FIELD_NAME, MAX_LENGTH_PER_NAME);
    schema.addIntField(FIELD_TYPE);
    schema.addIntField(FIELD_LENGTH);
    schema.addIntField(FIELD_OFFSET);
    return schema;
  }

  private static String normalizeTableName(String tableName) {
    if (tableName == null) {
      throw new IllegalArgumentException("table name cannot be null");
    }
    String trimmed = tableName.trim();
    if (trimmed.isEmpty()) {
      throw new IllegalArgumentException("table name cannot be blank");
    }
    if (trimmed.length() > MAX_LENGTH_PER_NAME) {
      throw new IllegalArgumentException(
          "table name exceeds max length of " + MAX_LENGTH_PER_NAME + ": " + trimmed);
    }
    return trimmed;
  }

  private static void ensureSchemaFieldsValid(SchemaBase schema) {
    for (String field : schema.fields()) {
      validateFieldName(field);
    }
  }

  private static void validateFieldName(String fieldName) {
    if (fieldName == null) {
      throw new IllegalArgumentException("field name cannot be null");
    }
    String trimmed = fieldName.trim();
    if (trimmed.isEmpty()) {
      throw new IllegalArgumentException("field name cannot be blank");
    }
    if (trimmed.length() > MAX_LENGTH_PER_NAME) {
      throw new IllegalArgumentException(
          "field name exceeds max length of " + MAX_LENGTH_PER_NAME + ": " + trimmed);
    }
    if (!trimmed.equals(fieldName)) {
      throw new IllegalArgumentException("field name cannot have leading/trailing whitespace");
    }
  }

  private static String normalizeLoadedName(String raw) {
    if (raw == null) {
      throw new IllegalStateException("Catalog stored null name");
    }
    String trimmed = raw.trim();
    if (trimmed.isEmpty()) {
      throw new IllegalStateException("Catalog stored blank name");
    }
    if (trimmed.length() > MAX_LENGTH_PER_NAME) {
      throw new IllegalStateException(
          "Catalog stored name exceeding max length of " + MAX_LENGTH_PER_NAME + ": " + trimmed);
    }
    return trimmed;
  }

  private static boolean isSystemTable(String name) {
    return TABLE_META_DATA_TABLE.equals(name) || FIELD_META_DATA_TABLE.equals(name);
  }

  private static void closeSilently(TableScan scan) {
    if (scan != null) {
      scan.close();
    }
  }

  private static final class FieldMetadata {
    final String name;
    final int type;
    final int length;
    final int offset;

    FieldMetadata(String name, int type, int length, int offset) {
      this.name = name;
      this.type = type;
      this.length = length;
      this.offset = offset;
    }
  }

  private static final class TableMetadata {
    final int slotSize;
    final Map<String, FieldMetadata> fields = new LinkedHashMap<>();

    TableMetadata(int slotSize) {
      if (slotSize <= 0) {
        throw new IllegalStateException("slot size must be positive");
      }
      this.slotSize = slotSize;
    }

    void addField(String name, int type, int length, int offset) {
      fields.put(name, new FieldMetadata(name, type, length, offset));
    }

    Layout toLayout() {
      Schema schema = new Schema();
      List<FieldMetadata> ordered = new ArrayList<>(fields.values());
      ordered.sort(Comparator.comparingInt(f -> f.offset));
      Map<String, Integer> offsets = new LinkedHashMap<>();
      for (FieldMetadata fm : ordered) {
        switch (fm.type) {
          case Types.INTEGER:
            schema.addIntField(fm.name);
            break;
          case Types.BOOLEAN:
            schema.addBooleanField(fm.name);
            break;
          case Types.DOUBLE:
            schema.addDoubleField(fm.name);
            break;
          case Types.VARCHAR:
            if (fm.length <= 0) {
              throw new IllegalStateException("varchar length must be positive for " + fm.name);
            }
            schema.addStringField(fm.name, fm.length);
            break;
          default:
            throw new IllegalStateException("Unknown field type for " + fm.name + ": " + fm.type);
        }
        offsets.put(fm.name, fm.offset);
      }
      return new Layout(schema, offsets, slotSize);
    }
  }
}
