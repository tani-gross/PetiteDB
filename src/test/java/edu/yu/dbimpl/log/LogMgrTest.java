package edu.yu.dbimpl.log;

import edu.yu.dbimpl.config.DBConfiguration;
import edu.yu.dbimpl.file.FileMgr;
import edu.yu.dbimpl.file.FileMgrBase;
import org.junit.jupiter.api.*;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Iterator;
import java.util.Properties;


import static org.junit.jupiter.api.Assertions.*;

public class LogMgrTest {
    private File testDirectory;
    private final int blockSize = 400;
    private final String logFileName = "testlog";

    @BeforeEach
    public void setUp() {
        try {
            Path tempPath = Files.createTempDirectory("logTestDir");
            testDirectory = tempPath.toFile();
        } catch (IOException e) {
            throw new RuntimeException("Could not create temp directory for testing", e);
        }
    }

    @AfterEach
    public void tearDown() {
        System.gc();
        if (testDirectory != null && testDirectory.exists()) {
            try {
                Files.walk(testDirectory.toPath())
                        .sorted(java.util.Comparator.reverseOrder())
                        .map(Path::toFile)
                        .forEach(File::delete);
            } catch (IOException e) {
            }
        }
    }

    private void setDbStartup(boolean isNew) {
        Properties dbProperties = new Properties();
        dbProperties.setProperty(DBConfiguration.DB_STARTUP, String.valueOf(isNew));
        DBConfiguration.INSTANCE.get().setConfiguration(dbProperties);
    }

    @Test
    public void testAppendAndLSN() {
        setDbStartup(true);
        FileMgrBase fm = new FileMgr(testDirectory, blockSize);
        LogMgr logMgr = new LogMgr(fm, logFileName);
        byte[] rec1 = "first".getBytes();
        byte[] rec2 = "second".getBytes();
        int lsn1 = logMgr.append(rec1);
        int lsn2 = logMgr.append(rec2);
        assertEquals(0, lsn1);
        assertEquals(1, lsn2);
    }

    @Test
    public void testFlushAndPersistence() {
        setDbStartup(true);
        FileMgrBase fm = new FileMgr(testDirectory, blockSize);
        LogMgr logMgr = new LogMgr(fm, logFileName);
        byte[] rec = "persist".getBytes();
        int lsn = logMgr.append(rec);
        logMgr.flush(lsn);
        // Simulate restart
        setDbStartup(false);
        FileMgrBase fm2 = new FileMgr(testDirectory, blockSize);
        LogMgr logMgr2 = new LogMgr(fm2, logFileName);
        Iterator<byte[]> it = logMgr2.iterator();
        assertTrue(it.hasNext());
        assertArrayEquals(rec, it.next());
    }

    @Test
    public void testIteratorReverseOrder() {
        setDbStartup(true);
        FileMgrBase fm = new FileMgr(testDirectory, blockSize);
        LogMgr logMgr = new LogMgr(fm, logFileName);
        byte[] rec1 = "one".getBytes();
        byte[] rec2 = "two".getBytes();
        byte[] rec3 = "three".getBytes();
        logMgr.append(rec1);
        logMgr.append(rec2);
        logMgr.append(rec3);
        Iterator<byte[]> it = logMgr.iterator();
        assertTrue(it.hasNext());
        assertArrayEquals(rec3, it.next());
        assertTrue(it.hasNext());
        assertArrayEquals(rec2, it.next());
        assertTrue(it.hasNext());
        assertArrayEquals(rec1, it.next());
        assertFalse(it.hasNext());
    }

    @Test
    public void testBlockBoundary() {
        setDbStartup(true);
        FileMgrBase fm = new FileMgr(testDirectory, blockSize);
        LogMgr logMgr = new LogMgr(fm, logFileName);
        // Fill block almost completely
        int recSize = blockSize - Integer.BYTES * 2;
        byte[] bigRec = new byte[recSize];
        for (int i = 0; i < recSize; i++) bigRec[i] = (byte) (i % 128);
        logMgr.append(bigRec);
        // Next record should trigger new block
        byte[] smallRec = "small".getBytes();
        int lsn = logMgr.append(smallRec);
        logMgr.flush(lsn);
        Iterator<byte[]> it = logMgr.iterator();
        assertTrue(it.hasNext());
        assertArrayEquals(smallRec, it.next());
        assertTrue(it.hasNext());
        assertArrayEquals(bigRec, it.next());
    }

    /*@Test
    public void testOversizedRecordThrows() {
        setDbStartup(true);
        FileMgrBase fm = new FileMgr(testDirectory, blockSize);
        LogMgr logMgr = new LogMgr(fm, logFileName);
        byte[] tooBig = new byte[blockSize + 1];
        logMgr.append(tooBig);
    }*/

    @Test
    public void testPersistenceAcrossRestart() {
        setDbStartup(true);
        FileMgrBase fm = new FileMgr(testDirectory, blockSize);
        LogMgr logMgr = new LogMgr(fm, logFileName);
        byte[] rec = "restart".getBytes();
        int lsn = logMgr.append(rec);
        logMgr.flush(lsn);
        // Simulate restart
        setDbStartup(false);
        FileMgrBase fm2 = new FileMgr(testDirectory, blockSize);
        LogMgr logMgr2 = new LogMgr(fm2, logFileName);
        Iterator<byte[]> it = logMgr2.iterator();
        assertTrue(it.hasNext());
        assertArrayEquals(rec, it.next());
        assertFalse(it.hasNext());
        // LSN should continue from previous
        int newLsn = logMgr2.append("newrec".getBytes());
        assertEquals(lsn + 1, newLsn);
    }
}