package edu.yu.dbimpl.file;

import java.nio.ByteBuffer;
import java.util.Objects;
import java.util.concurrent.locks.ReentrantReadWriteLock;

public class Page extends PageBase{
    
    ByteBuffer buffer;
    private final ReentrantReadWriteLock lock = new ReentrantReadWriteLock();

    public Page(int pageSize){
        super(pageSize);
        this.buffer = ByteBuffer.allocateDirect(pageSize);
    }

    public Page(byte[] b){
        super(b);
        this.buffer = ByteBuffer.wrap(b);
    }
    
    @Override
    public int getInt(int offset){
        lock.readLock().lock();
        try {
            checkInputValues(offset, Integer.BYTES, "getInt");
            return this.buffer.getInt(offset);
        } finally {
            lock.readLock().unlock();
        }
        
    }

    @Override
    public void setInt(int offset, int n){
        lock.writeLock().lock();
        try {
            checkInputValues(offset, Integer.BYTES, "setInt");
            this.buffer.putInt(offset, n);
        } finally {
            lock.writeLock().unlock();
        }
        
    }

    @Override
    public double getDouble(int offset){
        lock.readLock().lock();
        try {
            checkInputValues(offset, Double.BYTES, "getDouble");
            return this.buffer.getDouble(offset);
        } finally {
            lock.readLock().unlock();
        }
        
    }

    @Override
    public void setDouble(int offset, double d){
        lock.writeLock().lock();
        try {
            checkInputValues(offset, Double.BYTES, "setDouble");
            this.buffer.putDouble(offset, d);
        } finally {
            lock.writeLock().unlock();
        }
        
    }

    @Override
    public boolean getBoolean(int offset){
        lock.readLock().lock();
        try {
            checkInputValues(offset, 1, "getBoolean");
        return this.buffer.get(offset) == 1;
        } finally {
            lock.readLock().unlock();
        }
        
    }

    @Override
    public void setBoolean(int offset, boolean d){
        lock.writeLock().lock();
        try {
            checkInputValues(offset, 1, "setBoolean");
            int val = d ? 1 : 0;
            this.buffer.put(offset, (byte)val);
        } finally {
            lock.writeLock().unlock();
        }
    }

    @Override 
    public byte[] getBytes(int offset){
        lock.readLock().lock();
        try {
            checkInputValues(offset, Integer.BYTES, "getBytes");
            int length = buffer.getInt(offset);
            checkInputValues(offset, length + Integer.BYTES, "getBytes 2");
            byte[] bytes = new byte[length];
            buffer.position(offset + Integer.BYTES);
            buffer.get(bytes);
            return bytes;
        } finally {
            lock.readLock().unlock();
        }
        
    }

    @Override
    public void setBytes(int offset, byte[] b){
        lock.writeLock().lock();
        try {
            checkInputValues(offset, Integer.BYTES + b.length, "setBytes");
            buffer.putInt(offset, b.length);
            buffer.position(offset + Integer.BYTES);
            buffer.put(b);
        } finally {
            lock.writeLock().unlock();
        }
    }

    @Override
    public String getString(int offset){
        return new String(getBytes(offset),CHARSET);
    }

    @Override
    public void setString(int offset, String s){
        setBytes(offset, s.getBytes(CHARSET));
    }

    @Override
    public boolean equals(Object other){
        if(other == null) return false;

        if(other.getClass() != this.getClass()) return false;

        Page page = (Page)other;

        return Objects.equals(this.buffer,  page.buffer);
    }

    @Override
    public int hashCode(){
        return Objects.hashCode(this.buffer);
    }

    @Override
    public String toString(){
        return "Page | Buffer: " + this. buffer;
    }

    private void checkInputValues(int offset, int val, String functionName){
        if(offset < 0 || offset + val > buffer.limit()){
            throw new IllegalArgumentException("offset is out of bounds for function: " + functionName);
        }
    }
}
