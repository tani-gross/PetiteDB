package edu.yu.dbimpl.file;

public class BlockId extends BlockIdBase{

    private String filename;
    private int blknum;

    public BlockId(String filename, int blknum){
        super(filename, blknum);

        if(filename == null || filename.trim().length() <= 0 || blknum < 0){
            throw new IllegalArgumentException("incorrect argument to BlockId constructor");
        }

        this.filename = filename;
        this.blknum = blknum;

    }

    @Override
    public String fileName(){
        return this.filename;
    }

    @Override 
    public int number(){
        return this.blknum;
    }

    @Override
    public boolean equals(Object other){
        if(this == other) return true;
        if(other == null) return false;

        if(other.getClass() != this.getClass()) return false;

        BlockId block = (BlockId)other;

        return this.blknum == block.blknum && this.filename.equals(block.filename);
    }

    @Override
    public int hashCode(){
        int hash = 3;
        hash = 53 * hash + this.blknum;
        hash = 53 * hash + this.filename.hashCode();
        return hash;
    }

    @Override
    public String toString(){
        return "Name: " + this.filename + " | BlockId: " + this.blknum;
    }
}
