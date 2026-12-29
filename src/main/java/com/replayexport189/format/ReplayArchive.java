package com.replayexport189.format;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.Charset;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.zip.Deflater;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/** In-memory .replay file, format 2.2 (doc/ReplayFormat.md in Igrium/mc-world-export). */
public final class ReplayArchive {
    public static final String VERSION = "2.2";
    private static final int COMPRESS_ABOVE = 1 << 16;
    static final Charset UTF8 = Charset.forName("UTF-8");

    /** Told about the work as it goes on; may throw to stop it. */
    public interface Progress {
        /** @param fraction how much of the stage is done, or below 0 if unknown */
        void at(String stage, double fraction);
    }

    private static final String PART = ".replay.part";
    public Progress progress;
    private final Map<String, byte[]> files = new TreeMap<String, byte[]>();
    private final JsonObject meta = new JsonObject();
    private final JsonObject world = new JsonObject();
    private final JsonObject extras = new JsonObject();
    private final JsonObject entities = new JsonObject();

    /**
     * Poses captured between two samples, for the helper script; the add-on ignores the file. Big endian: number of
     * entities, then per entity its name and number of parts, then per part its name, the number of poses n, the number of
     * channels c, n times (in capture steps, see betweenSteps in camera_info.json) and c x n values as in .anim files.
     */
    private final ByteArrayOutputStream betweenBytes = new ByteArrayOutputStream();
    private final DataOutputStream betweenOut = new DataOutputStream(betweenBytes);
    private int betweenCount;
    public int betweenPoses;

    public ReplayArchive(int[] origin, Map<String, String> modlist) {
        meta.addProperty("version", VERSION);
        meta.add("origin", vec(origin));
        JsonObject mods = new JsonObject();
        for (Map.Entry<String, String> e : new TreeMap<String, String>(modlist).entrySet())
            mods.addProperty(e.getKey(), e.getValue());
        meta.add("modlist", mods);
    }

    /** Large meshes are kept compressed in memory until the file is saved. */
    private static byte[] gzip(byte[] data) {
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream(data.length / 6);
            GZIPOutputStream gz = new GZIPOutputStream(out, 1 << 16) {
                {
                    def.setLevel(Deflater.BEST_SPEED);
                }
            };
            gz.write(data);
            gz.close();
            return out.toByteArray();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void writeTo(OutputStream out, byte[] stored) throws IOException {
        boolean packed = stored.length > 2 && stored[0] == 0x1F && stored[1] == (byte) 0x8B;
        if (!packed) {
            out.write(stored);
            return;
        }
        InputStream in = new GZIPInputStream(new ByteArrayInputStream(stored), 1 << 16);
        byte[] buf = new byte[1 << 16];
        for (int n; (n = in.read(buf)) > 0; ) out.write(buf, 0, n);
    }

    private static JsonArray vec(int[] v) {
        JsonArray a = new JsonArray();
        for (int i : v) a.add(new JsonPrimitive(i));
        return a;
    }

    private void report(String stage, double fraction) {
        if (progress != null) progress.at(stage, fraction);
    }

    public void putFile(String name, byte[] data) {
        report("Building the scene", -1);
        if (files.put(name, data.length < COMPRESS_ABOVE ? data : gzip(data)) != null) throw new IllegalStateException("Duplicate file " + name);
    }

    /** For large files that should never be in memory uncompressed. The file counts once the stream is closed. */
    public OutputStream open(final String name) throws IOException {
        report("Building the scene", -1);
        if (files.containsKey(name)) throw new IllegalStateException("Duplicate file " + name);
        final ByteArrayOutputStream packed = new ByteArrayOutputStream();
        return new GZIPOutputStream(packed, 1 << 16) {
            {
                def.setLevel(Deflater.BEST_SPEED);
            }

            @Override
            public void close() throws IOException {
                super.close();
                files.put(name, packed.toByteArray());
            }
        };
    }

    /** Lists an optional section and its own version in extras.json. Readers that do not know the file ignore it. */
    public void putExtra(String section, int version) {
        extras.addProperty(section, version);
    }

    public void putJson(String name, JsonElement json) {
        putFile(name, json.toString().getBytes(UTF8));
    }

    public void putWorldMesh(String name, ObjMesh mesh, int[] offset) {
        putWorldMesh(name, mesh, offset, null, null);
    }

    /**
     * @param offset mesh origin in replay space
     * @param start  first tick the mesh is visible, or null for the beginning
     * @param end    last tick it is visible, or null for the end
     */
    public void putWorldMesh(String name, ObjMesh mesh, int[] offset, Integer start, Integer end) {
        JsonObject m = new JsonObject();
        m.add("offset", vec(offset));
        if (start != null) m.addProperty("startTick", start);
        if (end != null) m.addProperty("endTick", end);
        world.add(name, m);
        putFile(name + ".obj", mesh.toString().getBytes(UTF8));
    }

    /** @return the unique, file-safe name the entity was stored under */
    public String putEntity(String name, CapturedEntity e) throws IOException {
        String unique = uniqueName(name);
        JsonObject parents = new JsonObject();
        for (Map.Entry<String, String> p : e.parents.entrySet()) parents.addProperty(p.getKey(), p.getValue());
        entities.add(unique, parents);
        putFile(unique + ".anim", e.animBytes());
        if (!e.between.isEmpty()) {
            betweenCount++;
            betweenOut.writeUTF(unique);
            betweenOut.writeInt(e.between.size());
            for (Map.Entry<String, List<float[]>> p : e.between.entrySet()) {
                List<float[]> rows = p.getValue();
                int width = rows.get(0).length;
                for (float[] r : rows) width = Math.min(width, r.length);
                betweenOut.writeUTF(p.getKey());
                betweenOut.writeInt(rows.size());
                betweenOut.writeInt(width - 1);
                for (float[] r : rows) betweenOut.writeInt((int) r[0]);
                for (int c = 1; c < width; c++) for (float[] r : rows) betweenOut.writeFloat(r[c]);
                betweenPoses += rows.size();
            }
        }
        if (e.mesh != null) putFile(unique + ".obj", e.mesh.toString().getBytes(UTF8));
        return unique;
    }

    String uniqueName(String name) {
        String base = name.replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]", "_");
        String n = base;
        for (int i = 1; entities.has(n) || files.containsKey(n + ".obj"); i++) n = base + "_" + i;
        return n;
    }

    /** One material per entry; flags may be null. Writes the .mtl and, if needed, the .mtl.json. */
    public void putMaterials(String lib, Collection<Material> materials) {
        StringBuilder mtl = new StringBuilder();
        JsonObject flags = new JsonObject();
        for (Material m : materials) {
            mtl.append("newmtl ").append(m.name).append("\nmap_Kd ").append(m.texture).append('\n');
            if (m.alpha) mtl.append("map_d ").append(m.texture).append('\n');
            if (m.flags != null) flags.add(m.name, m.flags);
        }
        putFile(lib, mtl.toString().getBytes(UTF8));
        if (!flags.entrySet().isEmpty()) putJson(lib + ".json", flags);
    }

    public static final class Material {
        final String name;
        final String texture;
        final boolean alpha;
        final JsonObject flags;

        public Material(String name, String texture, boolean alpha, JsonObject flags) {
            this.name = name;
            this.texture = texture;
            this.alpha = alpha;
            this.flags = flags;
        }
    }

    public static String megabytes(long bytes) {
        return String.format(java.util.Locale.ROOT, "%.1f MB", bytes / 1e6);
    }

    /** Finds out before the long capture whether the file can be written. Also removes what a crashed export left behind. */
    public static void prepare(File target, long expected) throws IOException {
        File dir = target.getAbsoluteFile().getParentFile();
        if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("Cannot create the folder " + dir);
        File[] old = dir.listFiles();
        if (old != null) for (File f : old) {
            boolean stale = System.currentTimeMillis() - f.lastModified() > 3600000L;
            if (f.getName().endsWith(PART) && f.isFile() && stale && !f.delete()) continue;
        }
        File test = new File(dir, target.getName() + ".part");
        try {
            new FileOutputStream(test).close();
        } catch (IOException e) {
            throw new IOException("Cannot write to the folder " + dir + " (" + e.getMessage() + ")", e);
        } finally {
            Files.deleteIfExists(test.toPath());
        }
        long need = Math.max(100000000L, expected), free = dir.getUsableSpace();
        if (free > 0 && free < need) throw new IOException("Only " + megabytes(free) + " free on the drive of " + dir + ". This export may need " + megabytes(need) + ".");
    }

    private static File unused(File target) {
        String name = target.getName().replaceFirst("\\.replay$", "");
        for (int i = 2; ; i++) {
            File f = new File(target.getParentFile(), name + " (" + i + ").replay");
            if (!f.exists()) return f;
        }
    }

    /**
     * Writes to a .part file, validates it, then moves it into place, so a broken export never replaces a good file.
     * Same input gives identical bytes.
     *
     * @return the file written: another name if the target is locked by another program
     */
    public File save(File target) throws IOException {
        if (betweenCount > 0) {
            ByteArrayOutputStream all = new ByteArrayOutputStream();
            new DataOutputStream(all).writeInt(betweenCount);
            betweenBytes.writeTo(all);
            putFile("between_samples.bin", all.toByteArray());
        }
        if (!extras.entrySet().isEmpty()) putJson("extras.json", extras);
        Map<String, byte[]> all = new TreeMap<String, byte[]>(files);
        all.put("meta.json", meta.toString().getBytes(UTF8));
        all.put("world.json", world.toString().getBytes(UTF8));
        all.put("entities.json", entities.toString().getBytes(UTF8));
        target = target.getAbsoluteFile();
        File dir = target.getParentFile();
        if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("Cannot create the folder " + dir);
        File tmp = new File(dir, target.getName() + ".part");
        try {
            ZipOutputStream zip = new ZipOutputStream(new FileOutputStream(tmp));
            try {
                int done = 0;
                for (Map.Entry<String, byte[]> e : all.entrySet()) {
                    report("Saving the file", done++ / (double) all.size());
                    ZipEntry entry = new ZipEntry(e.getKey());
                    entry.setTime(315532800000L);
                    zip.putNextEntry(entry);
                    writeTo(zip, e.getValue());
                    zip.closeEntry();
                }
            } finally {
                zip.close();
            }
            report("Checking the file", -1);
            ReplayValidator.validate(tmp);
            try {
                Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING);
                return target;
            } catch (IOException e) {
                if (!target.exists()) throw e;
                File other = unused(target);
                Files.move(tmp.toPath(), other.toPath());
                return other;
            }
        } finally {
            Files.deleteIfExists(tmp.toPath());
        }
    }
}
