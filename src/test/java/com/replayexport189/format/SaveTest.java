package com.replayexport189.format;

import org.junit.Assume;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.file.Files;
import java.util.Collections;

import static org.junit.Assert.*;

/** A failed, cancelled or blocked export must never damage a file that is already there. */
public class SaveTest {
    @Rule
    public final TemporaryFolder dir = new TemporaryFolder();
    private File target;
    private ReplayArchive archive;

    @Before
    public void setUp() throws Exception {
        target = new File(dir.getRoot(), "x.replay");
        Files.write(target.toPath(), "old".getBytes("UTF-8"));
        archive = new ReplayArchive(new int[3], Collections.<String, String>emptyMap());
    }

    private void onlyOldFileLeft() throws Exception {
        assertArrayEquals(new String[]{"x.replay"}, dir.getRoot().list());
        assertEquals("old", new String(Files.readAllBytes(target.toPath()), "UTF-8"));
    }

    @Test
    public void replacesAFinishedFile() throws Exception {
        assertEquals(target.getAbsoluteFile(), archive.save(target));
        ReplayValidator.validate(target);
        assertEquals(1, dir.getRoot().list().length);
    }

    @Test
    public void cancellingKeepsTheOldFile() throws Exception {
        for (final String at : new String[]{"Saving the file", "Checking the file"}) {
            archive.progress = new ReplayArchive.Progress() {
                @Override
                public void at(String stage, double fraction) {
                    if (stage.equals(at) && fraction != 0) throw new IllegalStateException("cancelled");
                }
            };
            try {
                archive.save(target);
                fail();
            } catch (IllegalStateException e) {
                onlyOldFileLeft();
            }
        }
    }

    @Test
    public void anInvalidResultKeepsTheOldFile() throws Exception {
        archive.putFile("broken", new byte[0]);
        archive.putWorldMesh("empty", new ObjMesh("missing.mtl", "empty"), new int[3]);
        try {
            archive.save(target);
            fail();
        } catch (IOException e) {
            onlyOldFileLeft();
        }
    }

    @Test
    public void aLockedFileGetsANeighbour() throws Exception {
        Assume.assumeTrue(File.separatorChar == '\\');
        RandomAccessFile lock = new RandomAccessFile(target, "r");
        try {
            assertEquals("x (2).replay", archive.save(target).getName());
        } finally {
            lock.close();
        }
        assertEquals("old", new String(Files.readAllBytes(target.toPath()), "UTF-8"));
        ReplayValidator.validate(new File(dir.getRoot(), "x (2).replay"));
        assertEquals(2, dir.getRoot().list().length);
    }

    @Test
    public void prepareFindsProblemsEarly() throws Exception {
        ReplayArchive.prepare(new File(dir.getRoot(), "new/deep/y.replay"), 1);
        try {
            ReplayArchive.prepare(new File(target, "y.replay"), 1); // the "folder" is a file
            fail();
        } catch (IOException e) {
            assertTrue(e.getMessage(), e.getMessage().startsWith("Cannot create the folder"));
        }
        try {
            ReplayArchive.prepare(target, Long.MAX_VALUE);
            fail();
        } catch (IOException e) {
            assertTrue(e.getMessage(), e.getMessage().startsWith("Only "));
        }
    }

    @Test
    public void prepareRemovesOnlyOldLeftovers() throws Exception {
        File old = dir.newFile("a.replay.part"), fresh = dir.newFile("b.replay.part"), other = dir.newFile("c.part");
        assertTrue(old.setLastModified(System.currentTimeMillis() - 7200000) && other.setLastModified(System.currentTimeMillis() - 7200000));
        ReplayArchive.prepare(target, 1);
        assertFalse(old.exists());
        assertTrue(fresh.exists() && other.exists() && target.exists());
    }
}
