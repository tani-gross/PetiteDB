package edu.yu.dbimpl.log;

import java.util.Arrays;
import java.util.Iterator;
import java.util.NoSuchElementException;

import edu.yu.dbimpl.config.DBConfiguration;
import edu.yu.dbimpl.file.*;

public class LogMgr extends LogMgrBase{

    private final FileMgrBase fm;
    private final String logfile;
    private final int pageSize;

    private final Page tailPage;
    private BlockIdBase tailBlock;

    private int nextLSN; //next LSN for the log block
    private int durableLSN; //last LSN that was on disk
    private boolean dirtyPage;

    public LogMgr(FileMgrBase fm, String logfile){
        super(fm, logfile);

        if(fm == null || logfile == null || logfile.isEmpty()){
            throw new IllegalArgumentException("Invalid argument to Log Manager");
        }

        this.fm = fm;
        this.logfile = logfile;
        this.pageSize = this.fm.blockSize();

        this.tailPage = new Page(this.pageSize);
        this.dirtyPage = false;

        if(DBConfiguration.INSTANCE.isDBStartup()){
            //create first empty log block and reset the LSN values
            this.tailBlock = this.fm.append(logfile); //creates the empty block
            this.tailPage.setInt(0, 0); //adds the integer at beginning for my "used" implementaiton
            this.fm.write(this.tailBlock, this.tailPage); //writes the page to the block
            this.nextLSN = 0;
            this.durableLSN = -1;
        }else{
            int nBlocks = this.fm.length(this.logfile); //how many blocks already exist in the logfile (must be > 0)
            this.tailBlock = new BlockId(this.logfile, nBlocks - 1); //sets the tail block to the last of the log file
            this.fm.read(this.tailBlock, this.tailPage); //reads it into main memory
            int used = this.tailPage.getInt(0); //my implementation: how many bytes of the page are used
            if(used < 0 || used > this.pageSize - Integer.BYTES){
                this.tailPage.setInt(0, 0); //reset if something bad happened
            }

            int persisted = countAllPersistedRecords();
            this.nextLSN = persisted;
            this.durableLSN = persisted - 1;
        }
    }

    @Override
    public synchronized void flush(int lsn){
        if(lsn >= this.nextLSN){
            System.out.println("lsn: " + lsn);
            System.out.println("next: " + (this.nextLSN));
            throw new IllegalArgumentException("Flush can't work because the LSN is too high");
        }
        if(lsn <= durableLSN) return; //already flushed up to this LSN to disk
        if(!dirtyPage) return; //if no updates on the page in memory

        this.fm.write(tailBlock, tailPage);
        this.durableLSN = this.nextLSN - 1;
        this.dirtyPage = false;
    }

    @Override
    public synchronized int append(byte[] logrec){
        if(logrec == null) throw new IllegalArgumentException("Log record cannot be null");

        int needed = Integer.BYTES + logrec.length;
        if(needed > this.pageSize - Integer.BYTES){
            throw new IllegalArgumentException("Log record can't fit into a single page");
        }

        int used = this.tailPage.getInt(0);

        if(Integer.BYTES + used + needed > this.pageSize){ //if it can't fit
            if(this.dirtyPage){
                this.fm.write(tailBlock, tailPage);
                this.durableLSN = this.nextLSN - 1;
                this.dirtyPage = false;
            }
            this.tailBlock = this.fm.append(logfile);
            this.tailPage.setInt(0, 0);
            used = 0;
        }

        int pos = Integer.BYTES + used;
        //this.tailPage.setInt(pos, logrec.length);
        this.tailPage.setBytes(pos, logrec);
        this.tailPage.setInt(0, used + needed);
        this.dirtyPage = true;

        return this.nextLSN++;

    }

    @Override
    public Iterator<byte[]> iterator(){
        if(this.nextLSN > 0){
            this.flush(this.nextLSN - 1);
        }
        return new LogIterator();
    }

    private final class LogIterator implements Iterator<byte[]> {
    private int curBlockNum;
    private final PageBase curPage;
    private int[] starts;
    private int idx;

    LogIterator() {
      int nBlocks = fm.length(logfile);
      if (nBlocks <= 0) {
        curBlockNum = -1;
        curPage = null;
        starts = new int[0];
        idx = -1;
        return;
      }
      curBlockNum = nBlocks - 1;
      curPage = new Page(pageSize);
      loadBlock(curBlockNum);
      moveToLast();
      while (idx < 0 && curBlockNum >= 0) {
        curBlockNum--;
        if (curBlockNum >= 0) {
          loadBlock(curBlockNum);
          moveToLast();
        }
      }
    }

    @Override
    public boolean hasNext() {
      return curBlockNum >= 0 && idx >= 0;
    }

    @Override
    public byte[] next() {
    if (!hasNext()) throw new NoSuchElementException();

    int start = starts[idx];
    // length is still useful for block scanning, but not needed for return
    int len   = curPage.getInt(start);
    byte[] rec = curPage.getBytes(start);  // payload-only

    idx--;
    if (idx < 0) {
        curBlockNum--;
        if (curBlockNum >= 0) {
        loadBlock(curBlockNum);
        moveToLast();
        while (idx < 0 && curBlockNum >= 0) {
            curBlockNum--;
            if (curBlockNum >= 0) {
            loadBlock(curBlockNum);
            moveToLast();
            }
        }
        }
    }
    return rec;
    }
    
    private void loadBlock(int blkNum) {
        BlockIdBase blk = new BlockId(logfile, blkNum);
        fm.read(blk, curPage);
      
        int used = Math.max(0, curPage.getInt(0));
        if (used == 0) {
          starts = new int[0];
          return;
        }
      
        int pos = Integer.BYTES;              // start of record area
        int end = Integer.BYTES + used;
      
        // We’ll store header starts in `starts` and keep a parallel `lens` array
        int[] tmpStarts = new int[Math.max(8, used / 8)];
        int[] tmpLens   = new int[tmpStarts.length];
        int count = 0;
      
        while (pos + Integer.BYTES <= end) {
          int len  = curPage.getInt(pos);
          int next = pos + Integer.BYTES + len;
          if (next > end) break;             // partial tail → stop
      
          if (count == tmpStarts.length) {
            int newCap = tmpStarts.length * 2;
            tmpStarts = java.util.Arrays.copyOf(tmpStarts, newCap);
            tmpLens   = java.util.Arrays.copyOf(tmpLens,   newCap);
          }
          tmpStarts[count] = pos;             // header starts at `pos`
          tmpLens[count]   = len;             // payload length
          count++;
      
          pos = next;                         // advance to next record header
        }
      
        starts = java.util.Arrays.copyOf(tmpStarts, count);
        // stash lens inside starts’ spare space? cleaner to keep a field; if you don’t
        // want a new field, you can recompute len in next() with getInt(starts[idx]).
        // To keep it simple, we’ll recompute in next().
      }

    private void moveToLast() {
      idx = starts.length - 1;
    }
  }

    private int countAllPersistedRecords(){
        int total = 0;
        int nBlocks = this.fm.length(this.logfile);
        Page scan = new Page(this.pageSize);

        for(int b = 0; b < nBlocks; b++){
            BlockIdBase blk = new BlockId(this.logfile, b);
            this.fm.read(blk, scan);
            int used = scan.getInt(0);
            if(used <= 0) continue; //no records in this block
            int pos = Integer.BYTES;
            int end = Integer.BYTES + used;

            while(pos + Integer.BYTES <= end){
                int len = scan.getInt(pos);
                int next = pos + Integer.BYTES + len;

                if(next > end) break;

                total++;
                pos = next;
            }
        }

        return total;
    }
}
