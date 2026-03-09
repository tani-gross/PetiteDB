package edu.yu.dbimpl.file;

import edu.yu.dbimpl.config.DBConfiguration;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.util.concurrent.ConcurrentHashMap;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

public class FileMgr extends FileMgrBase{
    private final File dbDirectory;
    private final int blocksize;
    private final ConcurrentHashMap<BlockIdBase, Object> map;
    private final ConcurrentHashMap<String, Object> fileLocks = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, FileChannel> channelCache = new ConcurrentHashMap<>();
    private final byte[] zeroPage;
    //private final static Logger logger = LogManager.getLogger(FileMgr.class);

    public FileMgr(File dbDirectory, int blocksize){
        super(dbDirectory, blocksize);
        
        if(dbDirectory == null || blocksize <= 0){
            throw new IllegalArgumentException("Bad constructor to File Manager");
        }
        this.dbDirectory = dbDirectory;
        this.blocksize = blocksize;
                
        if(DBConfiguration.INSTANCE.isDBStartup()){
            try{
                if(dbDirectory.exists()){
                    for(File file : dbDirectory.listFiles()){
                        if(file.isFile()) file.delete();
                    }
                }
            } catch (Exception e) {
                throw new IllegalStateException("couldn't create DB", e);
            }
        }
        
        if(!dbDirectory.exists()){
            dbDirectory.mkdirs();
        }

        this.map = new ConcurrentHashMap<>();
        this.zeroPage = new byte[this.blocksize];
    }

    @Override
    public void read(BlockIdBase blk, PageBase p){
        if(blk == null || p == null){
            throw new IllegalArgumentException("Parameters to read can't be null");
        }

        Object blockLock = map.computeIfAbsent(blk, b -> new Object());

        synchronized (blockLock) {
            try {
                FileChannel channel = channelFor(blk.fileName());
                Page page = (Page) p;
                ByteBuffer buffer = page.buffer;
                buffer.clear();

                long position = (long) blk.number() * blocksize;
                long offset = position;
                while (buffer.hasRemaining()) {
                    int read = channel.read(buffer, offset);
                    if (read <= 0) {
                        break;
                    }
                    offset += read;
                }
                while (buffer.hasRemaining()) {
                    buffer.put((byte) 0);
                }
                buffer.flip();
            } catch(IOException e){
                throw new RuntimeException("Couldn't read block " + blk.number(), e);
            }
        }

    }

    @Override
    public void write(BlockIdBase blk, PageBase p){
        Object blockLock = map.computeIfAbsent(blk, b -> new Object());

        synchronized(blockLock){
            if(blk == null || p == null){
                throw new IllegalArgumentException("Parameters to read can't be null");
            }
            
            long position = ((long)blk.number()) * this.blocksize;

            try{
                FileChannel channel = channelFor(blk.fileName());
                Page page = (Page)p;
                ByteBuffer buffer = page.buffer;
                buffer.rewind();
                long offset = position;
                while(buffer.hasRemaining()){
                    int written = channel.write(buffer, offset);
                    if (written <= 0) {
                        throw new IOException("No progress writing block " + blk.number());
                    }
                    offset += written;
                }

            }catch(IOException e){
                throw new RuntimeException("Couldn't write block " + blk.number(), e);
            }
        }
    }

    @Override
    public BlockIdBase append(String filename){
        if(filename == null || filename.isEmpty()){
            throw new IllegalArgumentException("Invalid file name for append function");
        }

        Object fileLock = fileLocks.computeIfAbsent(filename, k -> new Object());
        synchronized(fileLock){
            File file = new File(dbDirectory, filename);

            int newNum = length(filename);
            long start = (long) newNum * blocksize;

            try {
                FileChannel channel = channelFor(filename);
                ByteBuffer zeros = ByteBuffer.wrap(zeroPage);
                zeros.clear();
                long offset = start;
                while (zeros.hasRemaining()) {
                    int written = channel.write(zeros, offset);
                    if (written <= 0) {
                        throw new IOException("No progress appending block for " + filename);
                    }
                    offset += written;
                }
                return new BlockId(filename, newNum);
            } 
            catch (IOException e) 
            {
                throw new RuntimeException("Couldn't append block to file", e);
            }
        }
    }

    @Override
    public int length(String filename) {
        Object fileLock = fileLocks.computeIfAbsent(filename, k -> new Object());
        synchronized (fileLock) {
            File file = new File(this.dbDirectory, filename);
            return file.exists() ? (int) (file.length() / this.blocksize) : 0;
        }
    }

    @Override
    public int blockSize(){
        return this.blocksize;
    }

    private FileChannel channelFor(String filename) throws IOException {
        try {
            return channelCache.computeIfAbsent(filename, this::openChannelUnchecked);
        } catch (RuntimeException e) {
            if (e.getCause() instanceof IOException) {
                throw (IOException) e.getCause();
            }
            throw e;
        }
    }

    private FileChannel openChannelUnchecked(String filename) {
        try {
            File file = new File(this.dbDirectory, filename);
            if (!file.exists()) {
                file.getParentFile().mkdirs();
                file.createNewFile();
            }
            RandomAccessFile raf = new RandomAccessFile(file, "rws");
            return raf.getChannel();
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    }
}
