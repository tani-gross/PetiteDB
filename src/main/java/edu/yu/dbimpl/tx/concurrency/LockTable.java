package edu.yu.dbimpl.tx.concurrency;

import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.locks.*;

import edu.yu.dbimpl.file.BlockIdBase;

public class LockTable {

    /* Per-block lock state */
    private static final class LockState{
        final ReentrantLock lock = new ReentrantLock();
        final Condition condition = lock.newCondition();

        ConcurrencyMgrBase xOwner;

        final Set<ConcurrencyMgrBase> sOwners = new HashSet<>();
        int waitingExclusiveCount = 0;

        boolean hasExclusiveLock(){
            return xOwner != null;
        }

        boolean holdsExclusive(ConcurrencyMgrBase owner){
            return xOwner == owner;
        }

        boolean holdsShared(ConcurrencyMgrBase owner){
            return sOwners.contains(owner);
        }

        boolean isFree(){
            return xOwner == null && sOwners.isEmpty();
        }

        boolean canGrantShared(ConcurrencyMgrBase requester){
            if(hasExclusiveLock() && !holdsExclusive(requester)){
                return false;
            }
            // Once an exclusive request is queued, block new shared lockers so
            // writers don't starve under heavy contention.
            if(hasExclusiveWaiters() && !holdsShared(requester) && !holdsExclusive(requester)){
                return false;
            }
            return true;
        }

        boolean canGrantExclusive(ConcurrencyMgrBase requester){
            if(holdsExclusive(requester)){
                return true;
            }

            if(hasExclusiveLock() && !holdsExclusive(requester)){
                return false;
            }

            if(sOwners.isEmpty()) return true;

            return sOwners.size() == 1 && sOwners.contains(requester);
        }

        void grantShared(ConcurrencyMgrBase owner){
            sOwners.add(owner);
        }

        void grantExclusive(ConcurrencyMgrBase owner){
            sOwners.remove(owner);
            xOwner = owner;
        }

        void release(ConcurrencyMgrBase owner){
            if(holdsExclusive(owner)){
                xOwner = null;
            }

            sOwners.remove(owner);
        }

        boolean hasExclusiveWaiters() {
            return waitingExclusiveCount > 0;
        }

        void incrementExclusiveWaiters() {
            waitingExclusiveCount++;
        }

        void decrementExclusiveWaiters() {
            waitingExclusiveCount--;
        }
    }

    /* Global table: one lockstate per lock currently locked */
    private static final ConcurrentHashMap<BlockIdBase, LockState> table = new ConcurrentHashMap<>();

    private LockTable(){}

    static void acquireShared(BlockIdBase blk, ConcurrencyMgrBase owner, long maxWaitMillis){
        if(blk == null || owner == null) throw new IllegalArgumentException("blk and owner must be non-null");

        if(maxWaitMillis <= 0) throw new IllegalArgumentException("maxWaitMillis must be > 0");

        final long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(maxWaitMillis);

        final LockState state = table.computeIfAbsent(blk, k -> new LockState());
        state.lock.lock();

        try {
            if(state.holdsShared(owner) || state.holdsExclusive(owner)) return;

            while(!state.canGrantShared(owner)){
                long remaining = deadline - System.nanoTime();
                if(remaining <= 0L) throw new LockAbortException("Timeout acquiring SLock on " + blk + " after " + maxWaitMillis + " ms");

                try {
                    remaining = state.condition.awaitNanos(remaining);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new LockAbortException("Interrupted while waiting for SLock on blk " + blk, e);
                }
            }

            state.grantShared(owner);
        } finally{
            state.lock.unlock();
        }
    }

    static void acquireExclusive(BlockIdBase blk, ConcurrencyMgrBase owner, long maxWaitMillis){
        if(blk == null || owner == null) throw new IllegalArgumentException("blk and owner must be non-null");

        if(maxWaitMillis <= 0) throw new IllegalArgumentException("maxWaitMillis must be > 0");

        final long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(maxWaitMillis);

        final LockState state = table.computeIfAbsent(blk, k -> new LockState());
        state.lock.lock();

        boolean registeredWaiter = false;
        try {
            if(state.holdsExclusive(owner)) return;

            while(!state.canGrantExclusive(owner)){
                if(!registeredWaiter){
                    state.incrementExclusiveWaiters();
                    registeredWaiter = true;
                }
                long remaining = deadline - System.nanoTime();
                if(remaining <= 0L) throw new LockAbortException("Timeout acquiring XLock on " + blk + " after " + maxWaitMillis + " ms");

                try {
                    remaining = state.condition.awaitNanos(remaining);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new LockAbortException("Interrupted while waiting for XLock on blk " + blk, e);
                }
            }

            if(registeredWaiter){
                state.decrementExclusiveWaiters();
                registeredWaiter = false;
            }

            state.grantExclusive(owner);
        } finally{
            if(registeredWaiter){
                state.decrementExclusiveWaiters();
            }
            state.lock.unlock();
        }
    }

    static void release(BlockIdBase blk, ConcurrencyMgrBase owner){
        if(blk == null || owner == null) return;

        final LockState state = table.get(blk);
        if(state == null) return;

        state.lock.lock();
        try {
            state.release(owner);
            if(state.isFree()){
                table.remove(blk);
            }

            state.condition.signalAll();
        } finally {
            state.lock.unlock();
        }
    }

    public static void releaseAllLockState(){
        table.clear();
    }

}
