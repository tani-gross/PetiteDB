package edu.yu.dbimpl.tx;

import java.util.concurrent.atomic.AtomicInteger;

import edu.yu.dbimpl.buffer.BufferMgrBase;
import edu.yu.dbimpl.config.DBConfiguration;
import edu.yu.dbimpl.file.FileMgrBase;
import edu.yu.dbimpl.log.LogMgrBase;
import edu.yu.dbimpl.tx.concurrency.LockTable;

public final class TxMgr extends TxMgrBase {

    private final FileMgrBase fileMgr;
    private final LogMgrBase logMgr;
    private final BufferMgrBase bufferMgr;
    private final long maxWaitTimeInMillis;

    private final AtomicInteger nextTxId = new AtomicInteger(0);

    public TxMgr(FileMgrBase fm,
                 LogMgrBase lm,
                 BufferMgrBase bm,
                 long maxWaitTimeInMillis) {

        super(fm, lm, bm, maxWaitTimeInMillis);

        if (fm == null || lm == null || bm == null) {
            throw new IllegalArgumentException("Managers cannot be null");
        }
        if (maxWaitTimeInMillis <= 0) {
            throw new IllegalArgumentException("maxWaitTimeInMillis must be > 0");
        }

        this.fileMgr = fm;
        this.logMgr = lm;
        this.bufferMgr = bm;
        this.maxWaitTimeInMillis = maxWaitTimeInMillis;

        // When opening an existing database (db.startup=false), run recovery
        // before allowing user transactions.
        if (!DBConfiguration.INSTANCE.isDBStartup()) {
            Tx systemTx = new Tx(Integer.MAX_VALUE,
                                 this,
                                 this.fileMgr,
                                 this.logMgr,
                                 this.bufferMgr);
            systemTx.recover();
        }
    }

    @Override
    public long getMaxWaitTimeInMillis() {
        return this.maxWaitTimeInMillis;
    }

    @Override
    public TxBase newTx() {
        int id = nextTxId.getAndIncrement();
        return new Tx(id, this, this.fileMgr, this.logMgr, this.bufferMgr);
    }

    @Override
    public void resetAllLockState() {
        // Delegate to the global lock table
        LockTable.releaseAllLockState();
    }
}
