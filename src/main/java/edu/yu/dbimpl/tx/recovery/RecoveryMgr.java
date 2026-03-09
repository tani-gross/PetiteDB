package edu.yu.dbimpl.tx.recovery;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Set;

import edu.yu.dbimpl.buffer.BufferBase;
import edu.yu.dbimpl.buffer.BufferMgrBase;
import edu.yu.dbimpl.buffer.Buffer;
import edu.yu.dbimpl.file.BlockId;
import edu.yu.dbimpl.file.BlockIdBase;
import edu.yu.dbimpl.file.PageBase;
import edu.yu.dbimpl.log.LogMgrBase;
import edu.yu.dbimpl.tx.TxBase;

public class RecoveryMgr extends RecoveryMgrBase {

  // Record type tags for the log payloads we write
  private static final int OP_CHECKPOINT   = 0;
  private static final int OP_COMMIT       = 1;
  private static final int OP_ROLLBACK     = 2;
  private static final int OP_SET_INT      = 3;
  private static final int OP_SET_BOOLEAN  = 4;
  private static final int OP_SET_DOUBLE   = 5;
  private static final int OP_SET_STRING   = 6;
  private static final int OP_SET_BYTES    = 7;

  private final TxBase tx;
  private final LogMgrBase logMgr;
  private final BufferMgrBase bufferMgr;
  private final int txnum;

  public RecoveryMgr(TxBase tx, LogMgrBase logMgr, BufferMgrBase bufferMgr) {
    super(tx, logMgr, bufferMgr);

    if (tx == null || logMgr == null || bufferMgr == null) {
      throw new IllegalArgumentException("RecoveryMgr constructor arguments cannot be null");
    }

    this.tx = tx;
    this.logMgr = logMgr;
    this.bufferMgr = bufferMgr;
    this.txnum = tx.txnum();
  }

  @Override
  public void commit() {
    bufferMgr.flushAll(this.txnum);
    int lsn = appendSimpleRecord(OP_COMMIT, this.txnum);
    logMgr.flush(lsn);
  }

  @Override
  public void rollback() {
    // Undo only this tx’s changes
    undoSingleTx(this.txnum);
    // Then log and flush a rollback record
    int lsn = appendSimpleRecord(OP_ROLLBACK, this.txnum);
    logMgr.flush(lsn);
  }

  @Override
  public void recover() {
    // Undo all uncompleted txns and then write a quiescent checkpoint.
    // We scan the log backwards and undo updates for txns that never logged COMMIT/ROLLBACK.
    Set<Integer> finished = new HashSet<>();
    boolean reachedCheckpoint = false;

    Iterator<byte[]> it = logMgr.iterator();
    while (it.hasNext() && !reachedCheckpoint) {
      byte[] rec = it.next();
      if (rec == null || rec.length == 0) continue;

      ByteBuffer bb = ByteBuffer.wrap(rec);
      int op = bb.getInt();

      switch (op) {
        case OP_CHECKPOINT:
          // Quiescent checkpoint: everything before this point is consistent, so we can stop
          reachedCheckpoint = true;
          break;

        case OP_COMMIT:
        case OP_ROLLBACK: {
          int tid = bb.getInt();
          finished.add(tid);
          break;
        }

        case OP_SET_INT:
        case OP_SET_BOOLEAN:
        case OP_SET_DOUBLE:
        case OP_SET_STRING:
        case OP_SET_BYTES: {
          int tid = bb.getInt();
          // If this tx never committed/rolled back, it’s a loser → undo its update
          if (!finished.contains(tid)) {
            undoUpdate(op, bb, tid);
          }
          break;
        }

        default:
          // Unknown / future record types: ignore for now
          break;
      }
    }

    // Finally, write a new quiescent checkpoint record
    int lsn = appendCheckpointRecord();
    logMgr.flush(lsn);
  }

  @Override
  public int setInt(BufferBase buff, int offset, int newval) {
    if (buff == null) throw new IllegalArgumentException("buff cannot be null");

    Buffer buffer = (Buffer) buff;
    BlockIdBase blk = buffer.block();
    if (blk == null) {
      throw new IllegalStateException("Buffer has no associated block for logging");
    }

    PageBase p = buffer.contents();
    int oldVal = p.getInt(offset);

    BlockIdEncoding enc = encodeBlockId(blk);
    ByteBuffer bb = ByteBuffer.allocate(recordSize(enc, Integer.BYTES + Integer.BYTES));
    bb.putInt(OP_SET_INT);
    bb.putInt(this.txnum);
    writeBlockId(bb, enc);
    bb.putInt(offset);
    bb.putInt(oldVal);

    return appendRecord(bb);
  }

  @Override
  public int setBoolean(BufferBase buff, int offset, boolean newval) {
    if (buff == null) throw new IllegalArgumentException("buff cannot be null");

    Buffer buffer = (Buffer) buff;
    BlockIdBase blk = buffer.block();
    if (blk == null) {
      throw new IllegalStateException("Buffer has no associated block for logging");
    }

    PageBase p = buffer.contents();
    boolean oldVal = p.getBoolean(offset);

    BlockIdEncoding enc = encodeBlockId(blk);
    ByteBuffer bb = ByteBuffer.allocate(recordSize(enc, Integer.BYTES + 1));
    bb.putInt(OP_SET_BOOLEAN);
    bb.putInt(this.txnum);
    writeBlockId(bb, enc);
    bb.putInt(offset);
    bb.put((byte) (oldVal ? 1 : 0));

    return appendRecord(bb);
  }

  @Override
  public int setDouble(BufferBase buff, int offset, double newval) {
    if (buff == null) throw new IllegalArgumentException("buff cannot be null");

    Buffer buffer = (Buffer) buff;
    BlockIdBase blk = buffer.block();
    if (blk == null) {
      throw new IllegalStateException("Buffer has no associated block for logging");
    }

    PageBase p = buffer.contents();
    double oldVal = p.getDouble(offset);

    BlockIdEncoding enc = encodeBlockId(blk);
    ByteBuffer bb = ByteBuffer.allocate(recordSize(enc, Integer.BYTES + Double.BYTES));
    bb.putInt(OP_SET_DOUBLE);
    bb.putInt(this.txnum);
    writeBlockId(bb, enc);
    bb.putInt(offset);
    bb.putDouble(oldVal);

    return appendRecord(bb);
  }

  @Override
  public int setString(BufferBase buff, int offset, String newval) {
    if (buff == null) throw new IllegalArgumentException("buff cannot be null");

    Buffer buffer = (Buffer) buff;
    BlockIdBase blk = buffer.block();
    if (blk == null) {
      throw new IllegalStateException("Buffer has no associated block for logging");
    }

    PageBase p = buffer.contents();
    String oldVal = p.getString(offset);

    byte[] oldBytes = (oldVal == null)
        ? new byte[0]
        : oldVal.getBytes(StandardCharsets.UTF_8);

    BlockIdEncoding enc = encodeBlockId(blk);
    int payload = Integer.BYTES /*offset*/ + Integer.BYTES /*length*/ + oldBytes.length;
    ByteBuffer bb = ByteBuffer.allocate(recordSize(enc, payload));
    bb.putInt(OP_SET_STRING);
    bb.putInt(this.txnum);
    writeBlockId(bb, enc);
    bb.putInt(offset);
    bb.putInt(oldBytes.length);
    bb.put(oldBytes);

    return appendRecord(bb);
  }

  @Override
  public int setBytes(BufferBase buff, int offset, byte[] newval) {
    if (buff == null) throw new IllegalArgumentException("buff cannot be null");

    Buffer buffer = (Buffer) buff;
    BlockIdBase blk = buffer.block();
    if (blk == null) {
      throw new IllegalStateException("Buffer has no associated block for logging");
    }

    PageBase p = buffer.contents();
    byte[] oldVal = p.getBytes(offset);
    if (oldVal == null) {
      oldVal = new byte[0];
    }

    BlockIdEncoding enc = encodeBlockId(blk);
    int payload = Integer.BYTES /*offset*/ + Integer.BYTES /*length*/ + oldVal.length;
    ByteBuffer bb = ByteBuffer.allocate(recordSize(enc, payload));
    bb.putInt(OP_SET_BYTES);
    bb.putInt(this.txnum);
    writeBlockId(bb, enc);
    bb.putInt(offset);
    bb.putInt(oldVal.length);
    bb.put(oldVal);

    return appendRecord(bb);
  }

  // ---------- Private helpers ----------

  /** Append a simple [op, txId] record. */
  private int appendSimpleRecord(int op, int tid) {
    ByteBuffer bb = ByteBuffer.allocate(Integer.BYTES * 2);
    bb.putInt(op);
    bb.putInt(tid);
    return appendRecord(bb);
  }

  /** Append a checkpoint record (no tx id). */
  private int appendCheckpointRecord() {
    ByteBuffer bb = ByteBuffer.allocate(Integer.BYTES);
    bb.putInt(OP_CHECKPOINT);
    return appendRecord(bb);
  }

  private BlockIdEncoding encodeBlockId(BlockIdBase blk) {
    byte[] nameBytes = blk.fileName().getBytes(StandardCharsets.UTF_8);
    return new BlockIdEncoding(nameBytes, blk.number());
  }

  private int recordSize(BlockIdEncoding enc, int payloadBytes) {
    // op + tx + filename length + bytes + block num + payload
    return Integer.BYTES   // op
        + Integer.BYTES    // tx id
        + Integer.BYTES    // filename length prefix
        + enc.nameBytes.length
        + Integer.BYTES    // block number
        + payloadBytes;
  }

  /** Serialize the given BlockIdBase (filename + block number). */
  private void writeBlockId(ByteBuffer bb, BlockIdEncoding enc) {
    bb.putInt(enc.nameBytes.length);
    bb.put(enc.nameBytes);
    bb.putInt(enc.blockNum);
  }

  /** Deserialize a BlockId (filename + block number) from the buffer. */
  private BlockIdBase readBlockId(ByteBuffer bb) {
    int len = bb.getInt();
    byte[] nameBytes = new byte[len];
    bb.get(nameBytes);
    String fileName = new String(nameBytes, StandardCharsets.UTF_8);
    int blkNum = bb.getInt();
    return new BlockId(fileName, blkNum);
  }

  /** Utility to append a ByteBuffer as a log record. */
  private int appendRecord(ByteBuffer bb) {
    bb.flip();
    byte[] arr = new byte[bb.remaining()];
    bb.get(arr);
    return logMgr.append(arr);
  }

  /** Undo all updates belonging to a single tx (used by rollback()). */
  private void undoSingleTx(int targetTx) {
    Iterator<byte[]> it = logMgr.iterator();

    while (it.hasNext()) {
      byte[] rec = it.next();
      if (rec == null || rec.length == 0) continue;

      ByteBuffer bb = ByteBuffer.wrap(rec);
      int op = bb.getInt();

      switch (op) {
        case OP_COMMIT:
        case OP_ROLLBACK: {
          int tid = bb.getInt();
          if (tid == targetTx) {
            // Once we hit this tx’s COMMIT/ROLLBACK marker going backwards,
            // we’re done undoing for this tx.
            return;
          }
          break;
        }

        case OP_SET_INT:
        case OP_SET_BOOLEAN:
        case OP_SET_DOUBLE:
        case OP_SET_STRING:
        case OP_SET_BYTES: {
          int tid = bb.getInt();
          if (tid == targetTx) {
            undoUpdate(op, bb, tid);
          }
          break;
        }

        default:
          // Ignore others
          break;
      }
    }
  }

  /**
   * Undo a single update record given its already-parsed op code and tx id.
   * The ByteBuffer's position is right after [op, txId].
   */
  private void undoUpdate(int op, ByteBuffer bb, int tid) {
    BlockIdBase blk = readBlockId(bb);
    int offset = bb.getInt();

    BufferBase buff = bufferMgr.pin(blk);
    try {
      Buffer buffer = (Buffer) buff;
      PageBase p = buffer.contents();

      switch (op) {
        case OP_SET_INT: {
          int oldVal = bb.getInt();
          p.setInt(offset, oldVal);
          break;
        }
        case OP_SET_BOOLEAN: {
          boolean oldVal = bb.get() != 0;
          p.setBoolean(offset, oldVal);
          break;
        }
        case OP_SET_DOUBLE: {
          double oldVal = bb.getDouble();
          p.setDouble(offset, oldVal);
          break;
        }
        case OP_SET_STRING: {
          int len = bb.getInt();
          byte[] data = new byte[len];
          bb.get(data);
          String oldVal = new String(data, StandardCharsets.UTF_8);
          p.setString(offset, oldVal);
          break;
        }
        case OP_SET_BYTES: {
          int len = bb.getInt();
          byte[] data = new byte[len];
          bb.get(data);
          p.setBytes(offset, data);
          break;
        }
        default:
          // Shouldn't happen for update ops
          return;
      }

      // Mark as modified and flush the page so the undo is durable.
      // We use lsn = -1 so Buffer.flush won't try to flush any new log rec.
      buffer.setModified(tid, -1);
      buffer.flush();
    }
    finally {
      bufferMgr.unpin(buff);
    }
  }
  private static final class BlockIdEncoding {
    final byte[] nameBytes;
    final int blockNum;

    BlockIdEncoding(byte[] nameBytes, int blockNum) {
      this.nameBytes = nameBytes;
      this.blockNum = blockNum;
    }
  }
}
