package edu.yu.dbimpl.buffer;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;

import edu.yu.dbimpl.file.BlockIdBase;
import edu.yu.dbimpl.file.FileMgrBase;
import edu.yu.dbimpl.log.LogMgrBase;

public class BufferMgr extends BufferMgrBase {
    private final FileMgrBase fileMgr;
    private final LogMgrBase logMgr;
    private final EvictionPolicy policy;
    private final int maxWaitTimeMillis;

    private final Buffer[] pool;
    private final Map<BlockIdBase, Buffer> byBlock = new ConcurrentHashMap<>();

    private final ReentrantLock allocLock = new ReentrantLock();
    private final Condition frameBecameFree = allocLock.newCondition();
    private int next = 0;
    private final AtomicInteger availableCount;

    public BufferMgr(FileMgrBase fileMgr, LogMgrBase logMgr, int nBuffers, int maxWaitTime) {
        this(fileMgr, logMgr, nBuffers, maxWaitTime, EvictionPolicy.NAIVE);
    }

    public BufferMgr(FileMgrBase fileMgr, LogMgrBase logMgr, int nBuffers, int maxWaitTime, EvictionPolicy policy) {
        super(fileMgr, logMgr, nBuffers, maxWaitTime, policy);

        if (fileMgr == null || logMgr == null) {
            throw new IllegalArgumentException("Can't pass null into constructor for BufferMgr");
        }
        if (nBuffers <= 0) throw new IllegalArgumentException("nBuffers must be a positive integer");
        if (maxWaitTime <= 0) throw new IllegalArgumentException("maxWaitTime must be a positive integer");

        this.fileMgr = fileMgr;
        this.logMgr = logMgr;
        this.maxWaitTimeMillis = maxWaitTime;
        this.policy = (policy == null) ? EvictionPolicy.NAIVE : policy;

        this.pool = new Buffer[nBuffers];
        this.availableCount = new AtomicInteger(nBuffers);
        for (int i = 0; i < nBuffers; i++) {
            this.pool[i] = new Buffer(this.fileMgr, this.logMgr);
        }
    }

    @Override
    public int available() {
        return availableCount.get();
    }

    @Override
    public void flushAll(int txnum) {
        if (txnum < 0) throw new IllegalArgumentException("txnum can't be negative");

        for (Buffer b : pool) {
            if (b.modifyingTx() == txnum) {
                b.flush();
            }
        }
    }

    @Override
    public void unpin(BufferBase buffer) {
        if (buffer == null) throw new IllegalArgumentException("buffer cannot be null");

        Buffer b = (Buffer) buffer;
        int newCount = b.unpin();
        boolean becameFree = newCount == 0;

        if (becameFree) {
            availableCount.incrementAndGet();
            allocLock.lock();
            try {
                frameBecameFree.signal(); 
            } finally {
                allocLock.unlock();
            }
        }
    }

    @Override
    public BufferBase pin(BlockIdBase blk) {
        if (blk == null) {
            throw new IllegalArgumentException("blk cannot be null");
        }

        Buffer cached = byBlock.get(blk);
        if (cached != null) {
            int newCount = cached.pin();
            if (newCount == 1) {
                availableCount.decrementAndGet();
            }
            return cached;
        }

        final long deadlineNs =
                System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(this.maxWaitTimeMillis);

        Buffer victim;
        BlockIdBase oldBlock = null;

        allocLock.lock();
        try {
            for (;;) {
                
                Buffer again = byBlock.get(blk);
                if (again != null) {
                    int newCount = again.pin();
                    if (newCount == 1) {
                        availableCount.decrementAndGet();
                    }
                    return again;
                }

                victim = chooseVictimUnlocked();
                if (victim != null) {
                    oldBlock = victim.block();
                    if (oldBlock != null) {
                        byBlock.remove(oldBlock);
                    }
                    
                    int newCount = victim.pin();
                    if (newCount == 1) {
                        availableCount.decrementAndGet();
                    }
                    break;
                }

                long remainingNs = deadlineNs - System.nanoTime();
                if (remainingNs <= 0) {
                    throw new BufferAbortException("Ran out of time for block: " + blk);
                }
                try {
                    frameBecameFree.awaitNanos(remainingNs);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    throw new BufferAbortException("interrupted while waiting for buffer");
                }
            }
        } finally {
            allocLock.unlock();
        }

        
        victim.assignToBlock(blk);
        byBlock.put(blk, victim);
        
        return victim;
    }


    private Buffer chooseVictimUnlocked() {
        if (policy == EvictionPolicy.NAIVE) {
            for (Buffer b : this.pool) {
                if (!b.isPinned()) return b;
            }
            return null;
        }

        for(int i = 0; i < this.pool.length; i++){
            int index = (next + i) % this.pool.length;
            Buffer buff = this.pool[index];
            if(!buff.isPinned()){
                next = (index + 1) % this.pool.length;
                return buff;
            }
        }
        return null;
    }

    @Override
    public EvictionPolicy getEvictionPolicy() {
        return this.policy;
    }
}
