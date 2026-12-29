package com.replayexport189.replaymod;

import com.replayexport189.ReplayExportMod;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.FileInputStream;
import java.nio.file.Files;
import java.util.Properties;

import static org.junit.Assert.*;

public class ExportSettingsTest {
    @Rule
    public final TemporaryFolder dir = new TemporaryFolder();

    @Test
    public void rememberedAcrossRuns() throws Exception {
        File f = new File(dir.getRoot(), "config/x.properties");
        ExportSettings s = new ExportSettings();
        s.radius = 5;
        s.shaded = s.smooth = false;
        s.folder = "D:\\Films\\new exports";
        s.save(f);
        s = ExportSettings.load(f);
        assertEquals(5, s.radius);
        assertFalse(s.shaded || s.smooth);
        assertEquals("D:/Films/new exports", s.folder);
    }

    @Test
    public void firstPersonPlayer() throws Exception {
        File f = dir.newFile();
        assertEquals("off without a choice", "", ExportSettings.load(f).firstPerson);
        ExportSettings s = new ExportSettings();
        s.firstPerson = "069a79f4-44e9-4726-a5be-fca90e38aaf5";
        s.save(f);
        assertEquals("069a79f4-44e9-4726-a5be-fca90e38aaf5", ExportSettings.load(f).firstPerson);
        Files.write(f.toPath(), "firstPerson=somebody".getBytes("UTF-8"));
        assertEquals("", ExportSettings.load(f).firstPerson);
        assertTrue("arms and items come with the view", ExportSettings.load(f).arms && ExportSettings.load(f).items);
        s.arms = false;
        s.save(f);
        assertTrue(!ExportSettings.load(f).arms && ExportSettings.load(f).items);
        s.arms = true;
        s.items = false;
        s.save(f);
        assertTrue(ExportSettings.load(f).arms && !ExportSettings.load(f).items);
        assertTrue("so does the world around the player", ExportSettings.load(f).around);
        s.around = false;
        s.save(f);
        assertFalse(ExportSettings.load(f).around);
        assertEquals("view", ExportScreen.added(false, false, false));
        assertEquals("view and items", ExportScreen.added(false, true, false));
        assertEquals("view, arms, items and world", ExportScreen.added(true, true, true));
    }

    @Test
    public void particles() throws Exception {
        File f = dir.newFile();
        assertEquals("off without a choice", 0, ExportSettings.load(f).particles);
        for (int blocks : new int[]{16, 64, 0}) {
            ExportSettings s = new ExportSettings();
            s.particles = blocks;
            s.save(f);
            assertEquals(blocks, ExportSettings.load(f).particles);
        }
        Files.write(f.toPath(), "particles=1000".getBytes("UTF-8"));
        assertEquals(0, ExportSettings.load(f).particles);
    }

    @Test
    public void badFilesLeaveTheDefaults() throws Exception {
        File f = dir.newFile();
        for (String text : new String[]{"", "radius=-4\nposes=many\nshading=\nfolder=", "folder=D:\\users\\new", "\u0000\u0001garbage=="}) {
            Files.write(f.toPath(), text.getBytes("UTF-8"));
            ExportSettings s = ExportSettings.load(f);
            assertEquals(2, s.radius);
            assertTrue(s.shaded && s.smooth);
            assertEquals("replay_exports", s.folder);
        }
        assertEquals(2, ExportSettings.load(new File(dir.getRoot(), "missing")).radius);
    }

    @Test
    public void fileNames() {
        for (String ok : new String[]{"golden", "2026-12-28_10-00-00", "a b.c", "Привет", "console", "com10"}) assertNull(ok, ExportSettings.nameProblem(ok));
        for (String bad : new String[]{"", "a/b", "a\\b", "..", "x.", "a:b", "CON", "nul.txt", "Lpt1", "a\tb", new String(new char[101]).replace('\0', 'x')})
            assertNotNull(bad, ExportSettings.nameProblem(bad));
        assertEquals("golden", ExportSettings.cleanName(" golden.REPLAY "));
        assertNull(ExportSettings.radius("33"));
        assertNull(ExportSettings.radius(""));
        assertEquals((Integer) 32, ExportSettings.radius(" 32 "));
    }

    @Test
    public void sameVersionEverywhere() throws Exception {
        Properties p = new Properties();
        FileInputStream in = new FileInputStream("gradle.properties");
        p.load(in);
        in.close();
        assertEquals(p.getProperty("mod_version"), ReplayExportMod.VERSION);
    }
}
