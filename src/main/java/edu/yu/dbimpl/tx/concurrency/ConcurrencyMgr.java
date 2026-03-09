package edu.yu.dbimpl.tx.concurrency;

import java.util.*;

import edu.yu.dbimpl.file.*;
import edu.yu.dbimpl.tx.*;

public class ConcurrencyMgr extends ConcurrencyMgrBase{
    private enum LockType{
        SHARED,
        EXCLUSIVE
    }

    private final TxMgrBase txMgr;
    private final long maxWaitMillis;
    //per tx map of block -> lock type held by this
    private final Map<BlockIdBase, LockType> locksHeld = new HashMap<>();

    public ConcurrencyMgr(TxMgrBase txMgr){
        super(txMgr);
        if(txMgr == null) throw new IllegalArgumentException("txMgr can't be null");

        long wait = txMgr.getMaxWaitTimeInMillis();

        if(wait <= 0) throw new IllegalArgumentException("maxWaitTimeInMillis must be > 0");
        this.txMgr = txMgr;
        this.maxWaitMillis = wait;
    }

    @Override
    public void sLock(BlockIdBase blk){
        if(blk == null) throw new IllegalArgumentException("blk cannot be null");

        LockType existing = locksHeld.get(blk);

        //already have a lock on this block, just return
        if(existing == LockType.EXCLUSIVE || existing == LockType.SHARED){
            return;
        }

        LockTable.acquireShared(blk, this, maxWaitMillis);
        locksHeld.put(blk, LockType.SHARED);
    }

    @Override
    public void xLock(BlockIdBase blk){
        if(blk == null) throw new IllegalArgumentException("blk cannot be null");

        LockType existing = locksHeld.get(blk);

        if(existing == LockType.EXCLUSIVE){
            return;
        }

        if(existing == null){
            this.sLock(blk);
            existing = LockType.SHARED;
        }

        if(existing == LockType.SHARED){
            LockTable.acquireExclusive(blk, this, maxWaitMillis);
            locksHeld.put(blk, LockType.EXCLUSIVE);
        }
    }

    @Override
    public void release(){
        Set<BlockIdBase> blocks = new HashSet<>(locksHeld.keySet());
        for(BlockIdBase blk : blocks){
            LockTable.release(blk, this);
        }
        locksHeld.clear();
    }

    public static void resetAllLockState(){
        LockTable.releaseAllLockState();
    }


}
