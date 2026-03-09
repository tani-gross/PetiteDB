package edu.yu.dbimpl.buffer;

import edu.yu.dbimpl.log.*;

import edu.yu.dbimpl.file.*;
import java.util.concurrent.atomic.AtomicInteger;

public class Buffer extends BufferBase{

    private final FileMgrBase fileMgr;
    private final LogMgrBase logMgr;

    private final PageBase page;
    private BlockIdBase block;
    private boolean modified;
    private int modifyingTx = -1;
    private int lastLsn = -1;
    private final AtomicInteger pinCount = new AtomicInteger(0);

    public Buffer(FileMgrBase fileMgr, LogMgrBase logMgr){
        super(fileMgr, logMgr);
        if(fileMgr == null || logMgr == null){
            throw new IllegalArgumentException("Paramater to Buffer Constructor cannot be null");
        }
        this.fileMgr = fileMgr;
        this.logMgr = logMgr;

        this.page = new Page(this.fileMgr.blockSize());
    }

    @Override
    public PageBase contents(){
        return this.page;
    }

    @Override
    public BlockIdBase block(){
        return this.block;
    }

    @Override
    public void setModified(int txnum, int lsn){
        if(txnum < 0) throw new IllegalArgumentException("txnum can't be negative");

        this.modifyingTx = txnum;
        this.lastLsn = lsn;
        this.modified = true;
    }

    @Override
    public boolean isPinned(){
        return pinCount.get() > 0;
    }

    public void flush(){
        BlockIdBase blk = this.block;
        if(this.modified && blk != null){
            this.logMgr.flush(lastLsn);
            this.fileMgr.write(blk, this.page);
            this.modified = false;
            this.modifyingTx = -1;
            this.lastLsn = -1;
        }
    }

    public int modifyingTx(){
        return this.modifyingTx;
    }

    public int lastLsn(){
        return this.lastLsn;
    }
    
    /**
     * Returns the updated pin count after decrementing.
     */
    public int unpin(){
        int newCount = pinCount.decrementAndGet();
        if(newCount < 0){
            pinCount.incrementAndGet();
            throw new IllegalArgumentException("Cant unpin this buffer");
        }
        return newCount;
    }

    /**
     * Returns the updated pin count after incrementing.
     */
    public int pin(){
        return pinCount.incrementAndGet();
    }

    public void assignToBlock(BlockIdBase blk){
        if(blk == null) return;
        this.flush();
        this.fileMgr.read(blk, page);
        this.block = blk;
        this.modified = false;
        this.modifyingTx = -1;
        this.lastLsn = -1;
    }

    @Override
    public boolean equals(Object other){
        if(this == other) return true;
        if(other == null) return false;

        if(other.getClass() != this.getClass()) return false;

        Buffer buffer = (Buffer)other;

        return this.page == buffer.page && this.block.equals(buffer.block);
    }

    @Override
    public int hashCode(){
        int hash = 3;
        hash = 53 * hash + this.page.hashCode();
        hash = 53 * hash + this.block.hashCode();
        return hash;
    }
}
