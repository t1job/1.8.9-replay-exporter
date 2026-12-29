package com.replayexport189.replaymod;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.Properties;

/** The choices of the export dialog, remembered in config/replayexport189.properties. */
public final class ExportSettings {
    public static final int MAX_RADIUS = 32;

    /** Chunks to export around the camera path. */
    public int radius = 2;
    /** Bake Minecraft's light into the world. */
    public boolean shaded = true;
    /** 60 poses per second instead of 20. */
    public boolean smooth = true;
    /** Id of the player whose first-person camera is exported too, or empty. */
    public String firstPerson = "";
    /** With a first-person camera: also that player's own arms, and what they hold. */
    public boolean arms = true, items = true;
    /** With a first-person camera: also the world around that player. */
    public boolean around = true;
    /** Particles up to this many blocks from the camera: 0 for none, 16 as in the game, or 64. */
    public int particles;
    /** Where exports go; relative paths start in the game folder. */
    public String folder = "replay_exports";

    /** Never fails: a missing or damaged file, or a value that makes no sense, leaves the default. */
    public static ExportSettings load(File file) {
        ExportSettings s = new ExportSettings();
        Properties p = new Properties();
        try {
            InputStream in = new FileInputStream(file);
            try {
                p.load(in);
            } finally {
                in.close();
            }
        } catch (IOException e) {
            return s;
        } catch (IllegalArgumentException e) { // broken \\u escape, for example from a folder typed with single backslashes
            return s;
        }
        Integer r = radius(p.getProperty("radius", ""));
        if (r != null) s.radius = r;
        s.shaded = !"none".equals(p.getProperty("shading", "").trim());
        s.smooth = !"20".equals(p.getProperty("poses", "").trim());
        if (p.getProperty("firstPerson", "").trim().matches("[0-9a-fA-F]{8}(-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}")) s.firstPerson = p.getProperty("firstPerson").trim();
        s.arms = !"no".equals(p.getProperty("firstPersonArms", "").trim());
        s.items = !"no".equals(p.getProperty("firstPersonItems", "").trim());
        s.around = !"no".equals(p.getProperty("firstPersonWorld", "").trim());
        String particles = p.getProperty("particles", "").trim();
        s.particles = particles.equals("near") ? 16 : particles.equals("wide") ? 64 : 0;
        if (!p.getProperty("folder", "").trim().isEmpty()) s.folder = p.getProperty("folder").trim();
        return s;
    }

    public void save(File file) throws IOException {
        Properties p = new Properties();
        p.setProperty("radius", "" + radius);
        p.setProperty("shading", shaded ? "minecraft" : "none");
        p.setProperty("poses", smooth ? "60" : "20");
        p.setProperty("firstPerson", firstPerson);
        p.setProperty("firstPersonArms", arms ? "yes" : "no");
        p.setProperty("firstPersonItems", items ? "yes" : "no");
        p.setProperty("firstPersonWorld", around ? "yes" : "no");
        p.setProperty("particles", particles == 0 ? "none" : particles == 16 ? "near" : "wide");
        p.setProperty("folder", folder.replace('\\', '/'));
        File dir = file.getAbsoluteFile().getParentFile();
        if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("Cannot create " + dir);
        OutputStream out = new FileOutputStream(file);
        try {
            p.store(out, "Replay Export 1.8.9. radius 0-" + MAX_RADIUS + ", shading minecraft or none, poses 60 or 20, firstPerson a player id or empty, firstPersonArms, firstPersonItems and firstPersonWorld yes or no, particles none, near or wide, folder with / between names");
        } finally {
            out.close();
        }
    }

    /** @return the number, or null if it is not one between 0 and the maximum */
    public static Integer radius(String text) {
        try {
            int r = Integer.parseInt(text.trim());
            return r < 0 || r > MAX_RADIUS ? null : r;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** The typed name without a trailing ".replay". */
    public static String cleanName(String typed) {
        String n = typed.trim();
        return n.toLowerCase(java.util.Locale.ROOT).endsWith(".replay") ? n.substring(0, n.length() - 7).trim() : n;
    }

    /** @return why a file cannot have this name, or null if it can */
    public static String nameProblem(String name) {
        if (name.isEmpty()) return "Type a file name";
        if (name.length() > 100) return "The file name is too long";
        if (!name.matches("[^\\\\/:*?\"<>|\\p{Cntrl}]+")) return "A file name cannot contain \\ / : * ? \" < > |";
        if (name.endsWith(".")) return "A file name cannot end with a dot";
        if (name.matches("(?i)(con|prn|aux|nul|com[0-9]|lpt[0-9])(\\..*)?")) return "Windows does not allow the name " + name;
        return null;
    }
}
