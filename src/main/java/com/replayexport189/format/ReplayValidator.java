package com.replayexport189.format;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Re-reads a finished .replay independently of the writer. The Blender add-on only prints broken entities to its
 * console, so problems must be caught here.
 */
public final class ReplayValidator {
    private final ZipFile zip;

    private ReplayValidator(ZipFile zip) {
        this.zip = zip;
    }

    public static void validate(File file) throws IOException {
        ZipFile zip = new ZipFile(file);
        try {
            new ReplayValidator(zip).run();
        } catch (RuntimeException e) {
            throw new IOException("Invalid replay file: " + e.getMessage(), e);
        } finally {
            zip.close();
        }
    }

    private void run() throws IOException {
        check(ReplayArchive.VERSION.equals(json("meta.json").get("version").getAsString()), "wrong version");
        for (Map.Entry<String, com.google.gson.JsonElement> e : json("world.json").entrySet()) {
            check(e.getValue().getAsJsonObject().get("offset").getAsJsonArray().size() == 3, "offset of " + e.getKey());
            JsonObject m = e.getValue().getAsJsonObject();
            int start = m.has("startTick") ? m.get("startTick").getAsInt() : 0;
            check(start >= 0 && (!m.has("endTick") || m.get("endTick").getAsInt() >= start), "time range of " + e.getKey());
            obj(e.getKey());
        }
        for (Map.Entry<String, com.google.gson.JsonElement> e : json("entities.json").entrySet()) {
            Set<String> parts = anim(e.getKey());
            for (Map.Entry<String, com.google.gson.JsonElement> p : e.getValue().getAsJsonObject().entrySet()) {
                check(parts.contains(p.getKey()) && parts.contains(p.getValue().getAsString()),
                        e.getKey() + ": parent link of " + p.getKey() + " names a part without curves");
            }
            if (zip.getEntry(e.getKey() + ".obj") != null) {
                for (String g : obj(e.getKey())) check(parts.contains(g), e.getKey() + ": mesh part " + g + " has no curve");
            }
        }
        if (zip.getEntry("extras.json") != null && json("extras.json").has("firstPerson")) {
            Set<String> names = new HashSet<String>();
            for (Map.Entry<String, com.google.gson.JsonElement> e : json("entities.json").entrySet()) names.add(e.getKey());
            firstPerson(names);
        }
        if (zip.getEntry("extras.json") != null && json("extras.json").has("hand")) {
            check(json("extras.json").has("firstPerson"), "first-person hand without a camera");
            Set<String> files = files();
            JsonObject hand = json(HandFile.JSON);
            String problem = HandFile.problem(hand, bytes(HandFile.DATA), files);
            check(problem == null, "first-person hand: " + problem);
            check(hand.get("poses").getAsInt() == json(FirstPersonFile.JSON).get("poses").getAsInt(), "first-person hand and camera differ in length");
        }
        if (zip.getEntry("extras.json") != null && json("extras.json").has("particles")) {
            ZipEntry data = zip.getEntry(ParticleFile.DATA);
            check(data != null, "missing file " + ParticleFile.DATA);
            InputStream in = zip.getInputStream(data);
            try {
                String problem = ParticleFile.problem(json(ParticleFile.JSON), in, files());
                check(problem == null, "particles: " + problem);
            } finally {
                in.close();
            }
        }
    }

    private Set<String> files() {
        Set<String> files = new HashSet<String>();
        for (java.util.Enumeration<? extends ZipEntry> e = zip.entries(); e.hasMoreElements(); ) files.add(e.nextElement().getName());
        return files;
    }

    private void firstPerson(Set<String> entities) throws IOException {
        JsonObject o = json(FirstPersonFile.JSON);
        check(o.has("player") && o.get("samplesPerSecond").getAsInt() > 0 && o.get("betweenSteps").getAsInt() > 0, "first-person camera without player or rate");
        for (com.google.gson.JsonElement e : o.getAsJsonArray("hide")) check(entities.contains(e.getAsString()), "first-person camera hides unknown " + e);
        String odd = FirstPersonFile.seenProblem(o, entities);
        check(odd == null, "first-person camera: " + odd);
        String problem = FirstPersonFile.problem(bytes(FirstPersonFile.DATA), o.get("poses").getAsInt());
        check(problem == null, "first-person camera: " + problem);
    }

    private Set<String> anim(String entity) throws IOException {
        byte[] data = bytes(entity + ".anim");
        DataInputStream in = new DataInputStream(new ByteArrayInputStream(data));
        Map<String, Integer> ends = new HashMap<String, Integer>();
        int n = in.readInt();
        for (int i = 0; i < n; i++) {
            String part = in.readUTF();
            int format = in.readByte();
            int start = in.readInt();
            int length = in.readInt();
            check(format >= 0 && format < AnimCurve.CHANNELS.length, entity + ": curve format " + format);
            check(start >= 0 && length > 0, entity + ": curve range of " + part);
            Integer end = ends.put(part, start + length);
            check(end == null || end <= start, entity + ": overlapping curves for " + part);
            for (int k = 0; k < AnimCurve.CHANNELS[format] * length; k++) {
                float v = in.readFloat();
                check(!Float.isNaN(v) && !Float.isInfinite(v), entity + ": non-finite value in " + part);
            }
        }
        check(in.available() == 0, entity + ": trailing data");
        check(ends.containsKey(CapturedEntity.ROOT), entity + ": no root curve");
        return ends.keySet();
    }

    /** Checks indices and materials, returns the group names. */
    private Set<String> obj(String name) throws IOException {
        Set<String> groups = new HashSet<String>();
        Set<String> materials = new HashSet<String>();
        int v = 0, vt = 0, faces = 0;
        ZipEntry entry = zip.getEntry(name + ".obj");
        check(entry != null, "missing file " + name + ".obj");
        BufferedReader in = new BufferedReader(new InputStreamReader(zip.getInputStream(entry), ReplayArchive.UTF8), 1 << 16);
        for (String line; (line = in.readLine()) != null; ) {
            String[] t = line.split(" ");
            if (t[0].equals("mtllib")) materials.addAll(materials(line.substring(7)));
            else if (t[0].equals("v")) v++;
            else if (t[0].equals("vt")) vt++;
            else if (t[0].equals("g")) groups.add(line.substring(2));
            else if (t[0].equals("usemtl")) check(materials.contains(line.substring(7)), name + ": undefined " + line);
            else if (t[0].equals("f")) {
                faces++;
                for (int i = 1; i < t.length; i++) {
                    String[] ix = t[i].split("/");
                    int a = Integer.parseInt(ix[0]), b = Integer.parseInt(ix[1]);
                    check(a > 0 && a <= v && b > 0 && b <= vt, name + ": face index out of range");
                }
            }
        }
        check(faces > 0, name + ": empty mesh");
        return groups;
    }

    private Set<String> materials(String lib) throws IOException {
        Set<String> names = new HashSet<String>();
        for (String line : text(lib).split("\n")) {
            if (line.startsWith("newmtl ")) names.add(line.substring(7));
            else if (line.startsWith("map_")) bytes(line.substring(line.indexOf(' ') + 1));
        }
        return names;
    }

    private JsonObject json(String name) throws IOException {
        return new JsonParser().parse(text(name)).getAsJsonObject();
    }

    private String text(String name) throws IOException {
        return new String(bytes(name), ReplayArchive.UTF8);
    }

    private byte[] bytes(String name) throws IOException {
        ZipEntry e = zip.getEntry(name);
        check(e != null, "missing file " + name);
        byte[] data = new byte[(int) e.getSize()];
        InputStream in = zip.getInputStream(e);
        try {
            new DataInputStream(in).readFully(data);
        } finally {
            in.close();
        }
        return data;
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new IllegalStateException(message);
    }
}
