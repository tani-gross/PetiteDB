package edu.yu.dbimpl.tx;

import java.util.HashMap;
import java.util.Map;

import edu.yu.dbimpl.buffer.BufferBase;
import edu.yu.dbimpl.buffer.BufferMgrBase;
import edu.yu.dbimpl.file.BlockIdBase;
import edu.yu.dbimpl.file.FileMgrBase;
import edu.yu.dbimpl.file.PageBase;
import edu.yu.dbimpl.log.LogMgrBase;
import edu.yu.dbimpl.tx.TxBase.Status;
import edu.yu.dbimpl.tx.concurrency.ConcurrencyMgr;
import edu.yu.dbimpl.tx.concurrency.ConcurrencyMgrBase;
import edu.yu.dbimpl.tx.recovery.RecoveryMgr;
import edu.yu.dbimpl.tx.recovery.RecoveryMgrBase;

public final class Tx implements TxBase {

    private final int txnum;
    private volatile Status status;

    private final FileMgrBase fileMgr;
    private final LogMgrBase logMgr;
    private final BufferMgrBase bufferMgr;
    private final TxMgrBase txMgr;

    private final ConcurrencyMgrBase concurrencyMgr;
    private final RecoveryMgrBase recoveryMgr;

    /** Per-tx pinned buffers and pin counts */
    private final Map<BlockIdBase, BufferBase> pinnedBuffers = new HashMap<>();
    private final Map<BlockIdBase, Integer> pinCounts = new HashMap<>();

    Tx(int txnum,
       TxMgrBase txMgr,
       FileMgrBase fileMgr,
       LogMgrBase logMgr,
       BufferMgrBase bufferMgr) {

        if (txMgr == null || fileMgr == null || logMgr == null || bufferMgr == null) {
            throw new IllegalArgumentException("Tx dependencies cannot be null");
        }
        if (txnum < 0) {
            throw new IllegalArgumentException("txnum must be non-negative");
        }

        this.txnum = txnum;
        this.txMgr = txMgr;
        this.fileMgr = fileMgr;
        this.logMgr = logMgr;
        this.bufferMgr = bufferMgr;

        this.status = Status.ACTIVE;

        this.concurrencyMgr = new ConcurrencyMgr(this.txMgr);
        this.recoveryMgr = new RecoveryMgr(this, this.logMgr, this.bufferMgr);
    }

    // -------------------------------------------------------------------------
    // Basic tx metadata
    // -------------------------------------------------------------------------

    @Override
    public Status getStatus() {
        return this.status;
    }

    @Override
    public int txnum() {
        return this.txnum;
    }

    // -------------------------------------------------------------------------
    // Lifespan: commit / rollback / recover
    // -------------------------------------------------------------------------

    @Override
    public void commit() {
        ensureActive();

        this.status = Status.COMMITTING;
        Thread.yield();

        // Recovery manager handles: flush dirty buffers + log commit record
        this.recoveryMgr.commit();

        // Release locks & pinned buffers
        this.concurrencyMgr.release();
        releaseAllPins();

        this.status = Status.COMMITTED;
    }

    @Override
    public void rollback() {
        ensureActive();

        this.status = Status.ROLLING_BACK;
        Thread.yield();

        // Recovery manager handles: undo, flush, rollback record
        this.recoveryMgr.rollback();

        // Release locks & pinned buffers
        this.concurrencyMgr.release();
        releaseAllPins();

        this.status = Status.ROLLED_BACK;
    }

    @Override
    public void recover() {
        ensureActive();

        this.status = Status.RECOVERING;
        Thread.yield();

        // System-wide recovery: rollback losers, write checkpoint
        this.recoveryMgr.recover();

        this.status = Status.RECOVERED;
    }

    // -------------------------------------------------------------------------
    // Pin / unpin
    // -------------------------------------------------------------------------

    @Override
    public void pin(BlockIdBase blk) {
        if (blk == null) {
            throw new IllegalArgumentException("BlockId cannot be null");
        }
        ensureActive();

        // Delegate actual buffer allocation to BufferMgr
        BufferBase buff = bufferMgr.pin(blk);

        BufferBase existing = pinnedBuffers.get(blk);
        if (existing == null) {
            pinnedBuffers.put(blk, buff);
            pinCounts.put(blk, 1);
        } else {
            // Same block should always map to the same Buffer instance
            pinnedBuffers.put(blk, buff);
            int count = pinCounts.get(blk);
            pinCounts.put(blk, count + 1);
        }
    }

    @Override
    public void unpin(BlockIdBase blk) {
        if (blk == null) {
            throw new IllegalArgumentException("BlockId cannot be null");
        }
        ensureActive();

        BufferBase buff = pinnedBuffers.get(blk);
        Integer count = pinCounts.get(blk);

        if (buff == null || count == null || count <= 0) {
            // Note: spelling in Javadoc is "IllegalArgumenException", but the
            // actual type is IllegalArgumentException.
            throw new IllegalArgumentException("Block " + blk + " is not pinned by this tx");
        }

        bufferMgr.unpin(buff);

        if (count == 1) {
            pinCounts.remove(blk);
            pinnedBuffers.remove(blk);
        } else {
            pinCounts.put(blk, count - 1);
        }
    }

    // -------------------------------------------------------------------------
    // Getters (all require ACTIVE + pinned + sLock)
    // -------------------------------------------------------------------------

    @Override
    public int getInt(BlockIdBase blk, int offset) {
        ensureActive();
        BufferBase buff = requirePinned(blk);
        checkOffsetWithinBlock(offset, Integer.BYTES);

        // Will throw LockAbortException if timeout
        concurrencyMgr.sLock(blk);

        PageBase p = buff.contents();
        return p.getInt(offset);
    }

    @Override
    public boolean getBoolean(BlockIdBase blk, int offset) {
        ensureActive();
        BufferBase buff = requirePinned(blk);
        // Treat boolean as 1 persisted byte
        checkOffsetWithinBlock(offset, 1);

        concurrencyMgr.sLock(blk);

        PageBase p = buff.contents();
        return p.getBoolean(offset);
    }

    @Override
    public double getDouble(BlockIdBase blk, int offset) {
        ensureActive();
        BufferBase buff = requirePinned(blk);
        checkOffsetWithinBlock(offset, Double.BYTES);

        concurrencyMgr.sLock(blk);

        PageBase p = buff.contents();
        return p.getDouble(offset);
    }

    @Override
    public String getString(BlockIdBase blk, int offset) {
        ensureActive();
        BufferBase buff = requirePinned(blk);
        // We at least ensure a valid starting offset; Page enforces details
        checkOffsetWithinBlock(offset, 1);

        concurrencyMgr.sLock(blk);

        PageBase p = buff.contents();
        return p.getString(offset);
    }

    @Override
    public byte[] getBytes(BlockIdBase blk, int offset) {
        ensureActive();
        BufferBase buff = requirePinned(blk);
        // Same as above: valid start; underlying Page enforces full-length bounds
        checkOffsetWithinBlock(offset, 1);

        concurrencyMgr.sLock(blk);

        PageBase p = buff.contents();
        return p.getBytes(offset);
    }

    // -------------------------------------------------------------------------
    // Setters (all require ACTIVE + pinned + xLock + logging via RecoveryMgr)
    // -------------------------------------------------------------------------

    @Override
    public void setInt(BlockIdBase blk, int offset, int val, boolean okToLog) {
        ensureActive();
        BufferBase buff = requirePinned(blk);
        checkOffsetWithinBlock(offset, Integer.BYTES);

        concurrencyMgr.xLock(blk);

        int lsn = okToLog ? recoveryMgr.setInt(buff, offset, val) : -1;

        PageBase p = buff.contents();
        p.setInt(offset, val);
        buff.setModified(this.txnum, lsn);
    }

    @Override
    public void setBoolean(BlockIdBase blk, int offset, boolean val, boolean okToLog) {
        ensureActive();
        BufferBase buff = requirePinned(blk);
        // Treat boolean as 1 persisted byte
        checkOffsetWithinBlock(offset, 1);

        concurrencyMgr.xLock(blk);

        int lsn = okToLog ? recoveryMgr.setBoolean(buff, offset, val) : -1;

        PageBase p = buff.contents();
        p.setBoolean(offset, val);
        buff.setModified(this.txnum, lsn);
    }

    @Override
    public void setDouble(BlockIdBase blk, int offset, double val, boolean okToLog) {
        ensureActive();
        BufferBase buff = requirePinned(blk);
        checkOffsetWithinBlock(offset, Double.BYTES);

        concurrencyMgr.xLock(blk);

        int lsn = okToLog ? recoveryMgr.setDouble(buff, offset, val) : -1;

        PageBase p = buff.contents();
        p.setDouble(offset, val);
        buff.setModified(this.txnum, lsn);
    }

    @Override
    public void setString(BlockIdBase blk, int offset, String val, boolean okToLog) {
        if (val == null) {
            throw new IllegalArgumentException("String value cannot be null");
        }
        ensureActive();
        BufferBase buff = requirePinned(blk);

        // Strings are persisted using PageBase semantics (length prefix + encoded bytes)
        int requiredBytes = PageBase.maxLength(val.length());
        checkOffsetWithinBlock(offset, requiredBytes);

        concurrencyMgr.xLock(blk);

        int lsn = okToLog ? recoveryMgr.setString(buff, offset, val) : -1;

        PageBase p = buff.contents();
        p.setString(offset, val);
        buff.setModified(this.txnum, lsn);
    }

    @Override
    public void setBytes(BlockIdBase blk, int offset, byte[] val, boolean okToLog) {
        if (val == null) {
            throw new IllegalArgumentException("byte[] value cannot be null");
        }
        ensureActive();
        BufferBase buff = requirePinned(blk);

        // Conservative bound: 4 bytes length + payload
        int needed = Integer.BYTES + val.length;
        checkOffsetWithinBlock(offset, needed);

        concurrencyMgr.xLock(blk);

        int lsn = okToLog ? recoveryMgr.setBytes(buff, offset, val) : -1;

        PageBase p = buff.contents();
        p.setBytes(offset, val);
        buff.setModified(this.txnum, lsn);
    }

    // -------------------------------------------------------------------------
    // File-level helpers
    // -------------------------------------------------------------------------

    @Override
    public int size(String filename) {
        if (filename == null || filename.isEmpty()) {
            throw new IllegalArgumentException("filename cannot be null/empty");
        }
        ensureActive();
        // Simple delegation; fileMgr handles OS-level concurrency
        return fileMgr.length(filename);
    }

    @Override
    public BlockIdBase append(String filename) {
        if (filename == null || filename.isEmpty()) {
            throw new IllegalArgumentException("filename cannot be null/empty");
        }
        ensureActive();
        return fileMgr.append(filename);
    }

    @Override
    public int blockSize() {
        // Block size is a global property, no state restriction needed
        return fileMgr.blockSize();
    }

    @Override
    public int availableBuffs() {
        ensureActive();
        return bufferMgr.available();
    }

    // -------------------------------------------------------------------------
    // Internal helpers
    // -------------------------------------------------------------------------

    private void ensureActive() {
        if (this.status != Status.ACTIVE) {
            throw new IllegalStateException("Tx " + txnum + " is not ACTIVE: " + this.status);
        }
    }

    private BufferBase requirePinned(BlockIdBase blk) {
        if (blk == null) {
            throw new IllegalArgumentException("BlockId cannot be null");
        }
        BufferBase buff = pinnedBuffers.get(blk);
        if (buff == null || !pinCounts.containsKey(blk)) {
            throw new IllegalStateException("Block " + blk + " is not pinned by tx " + txnum);
        }
        return buff;
    }

    private void checkOffsetWithinBlock(int offset, int lengthBytes) {
        int blockSize = fileMgr.blockSize();
        if (offset < 0 || lengthBytes < 0 || offset + lengthBytes > blockSize) {
            throw new IllegalArgumentException(
                    "offset/length exceed block size: offset=" + offset +
                    ", length=" + lengthBytes + ", blockSize=" + blockSize);
        }
    }

    private void releaseAllPins() {
        for (Map.Entry<BlockIdBase, BufferBase> e : pinnedBuffers.entrySet()) {
            BlockIdBase blk = e.getKey();
            BufferBase buff = e.getValue();
            Integer count = pinCounts.get(blk);
            if (count == null || count <= 0) {
                continue;
            }
            for (int i = 0; i < count; i++) {
                bufferMgr.unpin(buff);
            }
        }
        pinnedBuffers.clear();
        pinCounts.clear();
    }
}
