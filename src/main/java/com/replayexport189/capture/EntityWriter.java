package com.replayexport189.capture;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import com.replayexport189.capture.EntityCapture.Piece;
import com.replayexport189.capture.EntityCapture.Track;
import com.replayexport189.format.CapturedEntity;
import com.replayexport189.format.ObjMesh;
import com.replayexport189.format.ReplayArchive;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.ModelBox;
import net.minecraft.client.model.PositionTextureVertex;
import net.minecraft.client.model.TexturedQuad;
import net.minecraft.client.renderer.entity.layers.LayerCape;
import net.minecraft.client.renderer.texture.ITextureObject;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.fml.relauncher.ReflectionHelper;

import java.io.IOException;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/** Turns captured entities into rigs: one bone per part, parented so that worn and held things follow the body. */
public final class EntityWriter {
    private static final String MTL = "entities.mtl";
    private static final String BONE = "root";
    private static final float PIXEL = 0.0625F;
    /** Lifts a second layer drawn on the same surface, such as leather trim, off the first one. */
    private static final float STACK = 0.002F, LIFT = 0.001F;
    private static final Field QUADS = ReflectionHelper.findField(ModelBox.class, "quadList", "field_78254_i");
    /** Readable names, and which part an outer layer sits on. */
    private static final String[][] BIPED = {
            {"bipedHead", "head"}, {"bipedHeadwear", "hat", "head"}, {"bipedBody", "body"}, {"bipedBodyWear", "jacket", "body"},
            {"bipedRightArm", "right_arm"}, {"bipedRightArmwear", "right_sleeve", "right_arm"},
            {"bipedLeftArm", "left_arm"}, {"bipedLeftArmwear", "left_sleeve", "left_arm"},
            {"bipedRightLeg", "right_leg"}, {"bipedRightLegwear", "right_pants", "right_leg"},
            {"bipedLeftLeg", "left_leg"}, {"bipedLeftLegwear", "left_pants", "left_leg"}, {"bipedCape", "cape"}};

    private final Minecraft mc = Minecraft.getMinecraft();
    private final EntityCapture capture;
    private final int steps;
    private final WorldTextures atlas;
    private final Map<String, ReplayArchive.Material> materials = new TreeMap<String, ReplayArchive.Material>();
    private final Map<String, String> textureNames = new HashMap<String, String>();
    private final Map<String, int[][]> pixels = new HashMap<String, int[][]>();
    private final Set<String> files = new HashSet<String>();
    private final JsonObject info = new JsonObject();
    /** Exported entities by type. */
    public final Map<String, Integer> counts = new TreeMap<String, Integer>();
    public int parts;
    /** Names in the file by the key used while capturing, for players their id. */
    private final Map<Object, List<String>> written = new HashMap<Object, List<String>>();
    /** For the first-person view: how strong shadows are there, and what the game turns to the viewer. */
    private final JsonObject eyesShadows = new JsonObject(), turning = new JsonObject();

    public EntityWriter(EntityCapture capture, WorldRecorder world) {
        this.capture = capture;
        this.steps = capture.steps;
        this.atlas = world.textures;
    }

    public void write(ReplayArchive archive) throws IOException, IllegalAccessException {
        JsonObject entities = new JsonObject(), shadows = new JsonObject();
        for (Map.Entry<Object, Track> track : capture.tracks.entrySet()) {
            Track t = track.getValue();
            // What was only there between two samples cannot be shown in the format's time grid
            for (java.util.Iterator<Piece> i = t.pieces.iterator(); i.hasNext(); )
                if (!i.next().matrices.anyWhole(steps)) i.remove();
            if (t.light.isEmpty() || t.pieces.isEmpty()) continue;
            String name = entity(archive, t);
            JsonObject o = new JsonObject();
            JsonArray light = new JsonArray();
            int last = -1;
            for (Map.Entry<Integer, Integer> e : t.light.entrySet()) {
                if (e.getValue() == last) continue;
                last = e.getValue();
                light.add(row(e.getKey(), (last >> 16 & 255) / 255.0, (last >> 8 & 255) / 255.0, (last & 255) / 255.0));
            }
            o.add("light", light);
            JsonArray overlay = new JsonArray();
            float[] previous = {0, 0, 0, 0};
            for (int tick : t.light.keySet()) {
                float[] c = t.overlay.get(tick);
                if (c == null) c = new float[4];
                if (!Arrays.equals(c, previous)) overlay.add(row(tick, c[0], c[1], c[2], c[3]));
                previous = c;
            }
            if (overlay.size() > 0) o.add("overlay", overlay);
            entities.add(name, o);
            List<String> names = new ArrayList<String>();
            names.add(name);
            if (t.shadows.anyWhole(steps) || t.eyesShadows.anyWhole(steps)) names.add(shadow(archive, t, name, shadows));
            written.put(track.getKey(), names);
            Integer n = counts.get(t.type);
            counts.put(t.type, n == null ? 1 : n + 1);
        }
        if (materials.isEmpty()) return;
        info.add("entities", entities);
        info.add("shadows", shadows);
        JsonObject flags = new JsonObject();
        for (Map.Entry<String, Integer> m : surfaceFlags.entrySet()) flags.addProperty(m.getKey(), m.getValue());
        info.add("materials", flags);
        archive.putJson("entity_info.json", info);
        archive.putMaterials(MTL, materials.values());
    }

    /** @return the entities in the file that show this player: the body and its shadow */
    public List<String> names(java.util.UUID player) {
        List<String> names = written.get(player);
        return names == null ? new ArrayList<String>() : names;
    }

    private static JsonArray row(int tick, double... v) {
        JsonArray a = new JsonArray();
        a.add(new JsonPrimitive(tick));
        for (double d : v) a.add(new JsonPrimitive(Math.round(d * 1e4) / 1e4));
        return a;
    }

    // ---- rig ----

    private String entity(ReplayArchive archive, Track t) throws IOException, IllegalAccessException {
        CapturedEntity e = new CapturedEntity();
        int first = t.light.firstKey() * steps, last = t.light.lastKey() * steps + steps - 1; // shown until the next sample
        // The add-on only hides a part correctly while it is missing if the entity itself has no gaps, so the
        // root keeps its last pose while the entity is away. Every visible part has its own gaps.
        double[] position = null, root = null;
        Samples roots = new Samples(12);
        double[] fallback = t.roots.size() == 0 ? Affine.IDENTITY : null;
        for (int tick = first; tick <= last; tick++) {
            double[] at = t.positions.get(tick);
            if (at != null) position = at;
            double[] r = t.roots.get(tick);
            if (r != null) root = Affine.det(r) < 0 ? Affine.IDENTITY : r;
            else if (root == null) root = fallback != null ? fallback : firstRoot(t);
            roots.put(tick, root);
            e.step(CapturedEntity.ROOT, tick, steps, position);
            e.step(BONE, tick, steps, Affine.decompose(root));
        }
        Map<Piece, String> names = new LinkedHashMap<Piece, String>();
        Map<Piece, Piece> parents = new HashMap<Piece, Piece>();
        for (int i = 0; i < t.pieces.size(); i++) if (t.pieces.get(i).first.part != null) attach(t, i, parents);
        for (int i = 0; i < t.pieces.size(); i++) if (t.pieces.get(i).first.part == null) attach(t, i, parents);
        Set<String> used = new HashSet<String>(Arrays.asList(BONE, CapturedEntity.ROOT));
        for (Piece p : t.pieces) if (p.first.part != null) names.put(p, unique(used, partName(t, p)));
        for (Piece p : t.pieces) {
            if (p.first.part != null) continue;
            String n = p.name != null ? p.name : p.first.surface.texture.equals(Draw.ATLAS)
                    ? atlas.spriteName(p.first.geometry.uv) : p.first.surface.texture.equals(Draw.PLAIN) ? "line" : "shape";
            names.put(p, unique(used, parents.get(p) == null ? n : names.get(parents.get(p)) + "_" + n));
        }
        JsonObject turns = new JsonObject();
        for (Piece p : t.pieces) if (p.first.turning > 0) turns.addProperty(names.get(p), p.first.turning);
        ObjMesh mesh = new ObjMesh(MTL, t.name);
        for (Piece p : t.pieces) {
            String name = names.get(p);
            Piece parent = parents.get(p);
            e.setParent(name, parent == null ? BONE : names.get(parent));
            double[] centre = p.first.part != null ? new double[3] : centre(p.first.geometry.xyz);
            double[] pivot = pivot(p, centre);
            boolean scaled = false;
            double[][] local = new double[p.matrices.size()][];
            for (int i = 0; i < local.length; i++) {
                int step = p.matrices.step(i);
                if (step < first || step > last) continue;
                double[] m = p.matrices.value(i);
                double[] up = Affine.inverse(parent == null ? roots.get(step) : pivoted(parent, step));
                double[] rel = up == null ? m : Affine.mul(up, m);
                rel = Affine.mul(rel, pivot);
                double[] trs = Affine.decompose(rel);
                if (Affine.maxDifference(Affine.compose(trs), rel) > 5e-3)
                    capture.warnings.add(t.type + ": " + name + " is skewed by the game; exported without the skew");
                for (int k = 7; k < 10; k++) scaled |= Math.abs(trs[k] - 1) > 1e-4;
                local[i] = trs;
            }
            for (int i = 0; i < local.length; i++)
                if (local[i] != null) e.step(name, p.matrices.step(i), steps, scaled ? local[i] : Arrays.copyOf(local[i], 7));
            mesh.group(name);
            for (float[][] q : quads(p, centre)) face(archive, t, mesh, p, q);
            parts++;
        }
        e.finishSteps(steps);
        e.setMesh(mesh);
        String written = archive.putEntity(t.name, e);
        if (!turns.entrySet().isEmpty()) turning.add(written, turns);
        return written;
    }

    /** Adds to first_person.json what looks different from there than from the camera of the path. */
    public void firstPerson(JsonObject o) {
        if (!eyesShadows.entrySet().isEmpty()) o.add("shadows", eyesShadows);
        if (turning.entrySet().isEmpty()) return;
        o.add("turning", turning);
        JsonArray views = new JsonArray();
        for (int i = 0; i < capture.views.size(); i++) views.add(row(capture.views.step(i), capture.views.value(i)));
        o.add("views", views);
    }

    private static double[] firstRoot(Track t) {
        double[] r = null;
        if (t.roots.size() > 0) r = t.roots.value(0);
        return r == null || Affine.det(r) < 0 ? Affine.IDENTITY : r;
    }

    private double[] pivoted(Piece p, int tick) {
        double[] m = p.matrices.get(tick);
        if (p.first.part != null) return m;
        double[] c = centre(p.first.geometry.xyz);
        return Affine.mul(m, pivot(p, c));
    }

    /** The mesh of a mirrored piece is itself mirrored in x, and so is its centre. */
    private static double[] pivot(Piece p, double[] centre) {
        return Affine.translation(p.mirrored ? -centre[0] : centre[0], centre[1], centre[2]);
    }

    private static String unique(Set<String> used, String name) {
        String base = name.length() > 54 ? name.substring(0, 54) : name, n = base;
        for (int i = 2; !used.add(n); i++) n = base + "_" + i;
        return n;
    }

    private String role(Piece p) {
        return capture.recorder.hooks.name(p.first.part);
    }

    private String partName(Track t, Piece p) {
        String role = role(p), name = role;
        for (String[] b : BIPED) if (b[0].equals(role)) name = b[1];
        if (name.equals(role)) name = role.replaceAll("([a-z0-9])([A-Z])", "$1_$2").toLowerCase(java.util.Locale.ROOT);
        Piece main = main(t, role);
        if (p.first.layer == null && (main == p || main != null && main.first.surface.equals(p.first.surface))) return name;
        if (name.equals("cape")) return name;
        return name + "_" + p.first.surface.texture.replaceAll("^.*/", "").replaceAll("\\.png$", "").replaceAll("[^A-Za-z0-9_-]", "_");
    }

    /** The main model's part with this field name. */
    private Piece main(Track t, String role) {
        for (Piece p : t.pieces) if (p.first.part != null && p.first.layer == null && role(p).equals(role)) return p;
        return null;
    }

    /** One of the main model's parts with this field name that can carry the piece. */
    private Piece main(Track t, String role, Piece p, boolean always) {
        for (Piece o : t.pieces)
            if (o.first.part != null && o.first.layer == null && role(o).equals(role) && carries(o, p, always)) return o;
        return null;
    }

    private static boolean covers(Piece parent, Piece child) {
        return parent != null && parent != child && parent.matrices.covers(child.matrices);
    }

    /**
     * Finds the parent of a piece. A bone can only hang on one that is there all the time, but over a long recording a
     * skin arrives late or a player turns invisible while the block on the head stays. The time without the parent
     * then becomes a piece of its own, which looks for its parent next.
     */
    private void attach(Track t, int index, Map<Piece, Piece> parents) {
        Piece p = t.pieces.get(index);
        Piece parent = p.first.part != null ? partParent(t, p, true) : carrier(t, p, true);
        if (parent == null) parent = p.first.part != null ? partParent(t, p, false) : carrier(t, p, false);
        parents.put(p, parent);
        if (parent == null || covers(parent, p)) return;
        Piece rest = new Piece();
        rest.first = p.first;
        rest.mirrored = p.mirrored;
        rest.name = p.name;
        rest.matrices = p.matrices.split(parent.matrices, false);
        p.matrices = p.matrices.split(parent.matrices, true);
        if (rest.matrices.anyWhole(steps)) t.pieces.add(index + 1, rest);
    }

    /** @param always whether the parent has to be there whenever the child is */
    private boolean carries(Piece parent, Piece child, boolean always) {
        return always ? covers(parent, child) : parent != null && parent != child
                && parent.matrices.split(child.matrices, true).anyWhole(steps);
    }

    /** Parents: the part it belongs to in the model; hat to head and so on; armour to the body part it covers. */
    private Piece partParent(Track t, Piece p, boolean always) {
        if (p.first.parent != null) {
            for (Piece o : t.pieces)
                if (o.first.part == p.first.parent && o.first.layer == p.first.layer && carries(o, p, always)) return o;
        }
        String role = role(p);
        if (p.first.layer != null) {
            Piece main = main(t, role, p, always);
            if (main != null && !role.equals("part")) return main;
        }
        for (String[] b : BIPED) {
            if (!b[0].equals(role) || b.length < 3) continue;
            for (String[] inner : BIPED) {
                if (!inner[1].equals(b[2])) continue;
                Piece main = main(t, inner[0], p, always);
                if (main != null) return main;
            }
        }
        return null;
    }

    /** The body part an item is fixed to: the nearest one it never moves against. */
    private Piece carrier(Track t, Piece p, boolean always) {
        Piece best = carrier(t, p, 2e-3, always);
        // Slim arms hold things one pixel off, measured along the body, so the item slides a little against the arm
        return best != null || p.first.layer == null ? best : carrier(t, p, 0.3, always);
    }

    private Piece carrier(Track t, Piece p, double tolerance, boolean always) {
        Piece best = null;
        double distance = Double.MAX_VALUE;
        double[] c = centre(p.first.geometry.xyz);
        for (Piece o : t.pieces) {
            if (o.first.part == null || o.first.layer != null || !carries(o, p, always)) continue;
            Samples both = always ? p.matrices : p.matrices.split(o.matrices, true);
            double[] rel = null;
            boolean fixed = true;
            for (int i = 0; i < both.size(); i += Math.max(1, both.size() / 200)) {
                double[] up = Affine.inverse(o.matrices.get(both.step(i)));
                if (up == null) {
                    fixed = false;
                    break;
                }
                double[] r = Affine.mul(up, both.value(i));
                if (rel == null) rel = r;
                else if (Affine.maxDifference(rel, r) > tolerance) {
                    fixed = false;
                    break;
                }
            }
            if (!fixed || rel == null || o.first.part.cubeList.isEmpty()) continue;
            ModelBox box = o.first.part.cubeList.get(0);
            double[] at = Affine.apply(rel, p.mirrored ? -c[0] : c[0], c[1], c[2]);
            double d = Math.pow(at[0] - (box.posX1 + box.posX2) / 2 * PIXEL, 2) + Math.pow(at[1] - (box.posY1 + box.posY2) / 2 * PIXEL, 2)
                    + Math.pow(at[2] - (box.posZ1 + box.posZ2) / 2 * PIXEL, 2);
            if (d < distance - 1e-6) {
                distance = d;
                best = o;
            }
        }
        return best;
    }

    // ---- meshes ----

    static double[] centre(float[] xyz) {
        double[] c = new double[3];
        for (int k = 0; k < 3; k++) {
            float min = Float.MAX_VALUE, max = -Float.MAX_VALUE;
            for (int i = k; i < xyz.length; i += 3) {
                min = Math.min(min, xyz[i]);
                max = Math.max(max, xyz[i]);
            }
            c[k] = (min + max) / 2.0;
        }
        return c;
    }

    /** @return per quad: 12 positions, 8 texture coordinates, 4 colours */
    static List<float[][]> quads(Piece p, double[] centre) throws IllegalAccessException {
        List<float[][]> out = new ArrayList<float[][]>();
        if (p.first.part == null) {
            Draw.Geometry g = p.first.geometry;
            for (int q = 0; q < g.rgb.length / 4; q++) {
                float[] xyz = Arrays.copyOfRange(g.xyz, q * 12, q * 12 + 12), c = new float[4];
                for (int i = 0; i < 12; i++) xyz[i] -= centre[i % 3];
                for (int i = 0; i < 4; i++) c[i] = multiply(g.rgb[q * 4 + i], p.first.rgb);
                out.add(new float[][]{xyz, Arrays.copyOfRange(g.uv, q * 8, q * 8 + 8), c});
            }
            separate(out);
        } else {
            for (ModelBox box : p.first.part.cubeList) box(out, box, p);
        }
        if (p.mirrored) {
            for (float[][] q : out) { // mirrored matrices become mirrored meshes, with the outside still outside
                float[] a = q[0].clone(), uv = q[1].clone(), c = q[2].clone();
                for (int i = 0; i < 4; i++) {
                    int o = 3 - i;
                    q[0][i * 3] = -a[o * 3];
                    q[0][i * 3 + 1] = a[o * 3 + 1];
                    q[0][i * 3 + 2] = a[o * 3 + 2];
                    q[1][i * 2] = uv[o * 2];
                    q[1][i * 2 + 1] = uv[o * 2 + 1];
                    q[2][i] = c[o];
                }
            }
        }
        return out;
    }

    private static void box(List<float[][]> out, ModelBox box, Piece p) throws IllegalAccessException {
        TexturedQuad[] quads = (TexturedQuad[]) QUADS.get(box);
        List<float[][]> faces = new ArrayList<float[][]>();
        double[] min = {1e9, 1e9, 1e9}, max = {-1e9, -1e9, -1e9};
        for (TexturedQuad q : quads) {
            float[] xyz = new float[12], uv = new float[8], c = new float[4];
            for (int i = 0; i < 4; i++) {
                PositionTextureVertex v = q.vertexPositions[i];
                double[] at = {v.vector3D.xCoord * PIXEL, v.vector3D.yCoord * PIXEL, v.vector3D.zCoord * PIXEL};
                for (int k = 0; k < 3; k++) {
                    xyz[i * 3 + k] = (float) at[k];
                    min[k] = Math.min(min[k], at[k]);
                    max[k] = Math.max(max[k], at[k]);
                }
                uv[i * 2] = v.texturePositionX;
                uv[i * 2 + 1] = v.texturePositionY;
                c[i] = p.first.rgb;
            }
            faces.add(new float[][]{xyz, uv, c});
        }
        for (int f = 0; f < faces.size(); f++) {
            float[] xyz = faces.get(f)[0];
            if (area(xyz) < 1e-9) continue;
            // Flat boxes have two sides in the same place; the game shows the one drawn last
            boolean covered = false;
            for (int g = f + 1; g < faces.size(); g++) covered |= samePlace(xyz, faces.get(g)[0]);
            if (!covered) out.add(faces.get(f));
        }
        if (p.first.stacked == 0) return;
        for (float[][] f : faces)
            for (int i = 0; i < 12; i++)
                f[0][i] += STACK * p.first.stacked * Math.signum(f[0][i] - (float) ((min[i % 3] + max[i % 3]) / 2));
    }

    /** Lifts quads drawn over an earlier one in the same plane (grass sides, potions): Blender would show neither. */
    static void separate(List<float[][]> quads) {
        List<double[]> planes = new ArrayList<double[]>(); // normal, distance, then min and max corner
        for (float[][] q : quads) {
            double[] n = normal(q[0]), plane = new double[10];
            double length = Math.sqrt(n[0] * n[0] + n[1] * n[1] + n[2] * n[2]);
            for (int k = 0; k < 3; k++) {
                plane[k] = length < 1e-12 ? 0 : n[k] / length;
                plane[3] += plane[k] * q[0][k];
                plane[4 + k] = Math.min(Math.min(q[0][k], q[0][3 + k]), Math.min(q[0][6 + k], q[0][9 + k]));
                plane[7 + k] = Math.max(Math.max(q[0][k], q[0][3 + k]), Math.max(q[0][6 + k], q[0][9 + k]));
            }
            int below = 0;
            for (double[] o : planes) if (length >= 1e-12 && overlap(o, plane)) below++;
            planes.add(plane);
            for (int i = 0; i < 12 && below > 0; i++) q[0][i] += LIFT * below * plane[i % 3];
        }
    }

    private static boolean overlap(double[] a, double[] b) {
        if (a[0] * b[0] + a[1] * b[1] + a[2] * b[2] < 0.9999 || Math.abs(a[3] - b[3]) > 1e-4) return false;
        for (int k = 0; k < 3; k++) {
            double smaller = Math.min(a[7 + k] - a[4 + k], b[7 + k] - b[4 + k]);
            // Neighbouring strips of an item touch or overlap by a hair; only real overlaps count
            if (smaller > 1e-4 && Math.min(a[7 + k], b[7 + k]) - Math.max(a[4 + k], b[4 + k]) < smaller * 0.2) return false;
        }
        return true;
    }

    static double[] normal(float[] p) {
        double[] a = new double[3], b = new double[3];
        for (int k = 0; k < 3; k++) {
            a[k] = p[6 + k] - p[k];
            b[k] = p[9 + k] - p[3 + k];
        }
        return new double[]{a[1] * b[2] - a[2] * b[1], a[2] * b[0] - a[0] * b[2], a[0] * b[1] - a[1] * b[0]};
    }

    private static double area(float[] p) {
        double[] n = normal(p);
        return Math.abs(n[0]) + Math.abs(n[1]) + Math.abs(n[2]);
    }

    private static boolean samePlace(float[] a, float[] b) {
        for (int i = 0; i < 4; i++) {
            boolean found = false;
            for (int j = 0; j < 4; j++) {
                found |= Math.abs(a[i * 3] - b[j * 3]) < 1e-5 && Math.abs(a[i * 3 + 1] - b[j * 3 + 1]) < 1e-5
                        && Math.abs(a[i * 3 + 2] - b[j * 3 + 2]) < 1e-5;
            }
            if (!found) return false;
        }
        return true;
    }

    /** Colours are at most 24 bits, which a float holds exactly. */
    private static float multiply(int a, int b) {
        int out = 0;
        for (int s = 0; s < 24; s += 8) out |= Math.round((a >> s & 255) * (b >> s & 255) / 255F) << s;
        return out;
    }

    private void face(ReplayArchive archive, Track t, ObjMesh mesh, Piece p, float[][] q) throws IOException {
        int[] rgb = new int[4];
        for (int i = 0; i < 4; i++) rgb[i] = (int) q[2][i];
        int tint = tint(rgb);
        String material = p.first.surface.texture.equals(Draw.ATLAS)
                ? atlas.entity(q[1], tint, p.first.surface.suffix(), flags(p.first.surface), materials)
                : texture(archive, t, p, tint);
        surfaceFlags.put(material, p.first.surface.flags);
        mesh.face(material, q[0], 0, 0, 0, q[1], null);
    }

    // ---- materials ----

    /** The add-on ignores vertex colours on entities, so a tint is painted into a copy of the texture, in 32 steps. */
    private static int tint(int[] rgb) {
        int out = 0;
        for (int s = 0; s < 24; s += 8) {
            int sum = 0;
            for (int c : rgb) sum += c >> s & 255;
            out |= Math.min(255, Math.round(sum / 4F / 255 * 31) * 255 / 31) << s;
        }
        return out;
    }

    static String tintName(int tint) {
        return tint == 0xFFFFFF ? "" : String.format("_%06x", tint);
    }

    static void paint(int[] argb, int tint) {
        if (tint == 0xFFFFFF) return;
        for (int i = 0; i < argb.length; i++) argb[i] = argb[i] & 0xFF000000 | (int) multiply(argb[i] & 0xFFFFFF, tint);
    }

    private final Map<String, Integer> surfaceFlags = new TreeMap<String, Integer>();

    private static JsonObject flags(Draw.Surface s) {
        JsonObject f = new JsonObject();
        f.addProperty("renderMode", s.has(Draw.Surface.BLEND) ? "blended" : "dithered");
        if (s.has(Draw.Surface.GLINT)) f.addProperty("glint", true);
        return f;
    }

    private String texture(ReplayArchive archive, Track t, Piece p, int tint) throws IOException {
        Draw.Surface s = p.first.surface;
        String base = textureNames.get(s.texture);
        if (base == null) {
            boolean skin = s.texture.startsWith("minecraft:skins/");
            base = skin ? (p.first.layer instanceof LayerCape ? "cape_" : "skin_") + t.name
                    : s.texture.replaceAll("^minecraft:", "").replaceAll("^textures/", "").replaceAll("\\.png$", "");
            base = base.replaceAll("[^A-Za-z0-9_-]", "_");
            if (base.length() > 44) base = base.substring(0, 32) + Integer.toHexString(base.hashCode());
            String wanted = base;
            for (int i = 2; textureNames.containsValue(base); i++) base = wanted + i;
            textureNames.put(s.texture, base);
        }
        String material = "ent_" + base + tintName(tint) + s.suffix();
        if (materials.containsKey(material)) return material;
        int[][] image = pixels(s.texture);
        boolean blend = s.has(Draw.Surface.BLEND), alpha = false;
        int[] argb = image[0].clone();
        for (int i = 0; i < argb.length; i++) {
            // Without blending the game draws a pixel fully or not at all
            if (!blend) argb[i] = argb[i] >>> 24 > 25 ? argb[i] | 0xFF000000 : argb[i] & 0xFFFFFF;
            alpha |= argb[i] >>> 24 != 255;
        }
        paint(argb, tint);
        String file = "entities/" + base + tintName(tint) + (blend ? "_blend" : "") + ".png";
        if (files.add(file)) archive.putFile(file, GlState.png(argb, image[1][0], image[1][1]));
        materials.put(material, new ReplayArchive.Material(material, file, alpha, flags(s)));
        return material;
    }

    private int[][] pixels(String texture) {
        int[][] image = pixels.get(texture);
        if (image != null) return image;
        ResourceLocation location = capture.recorder.location(texture);
        ITextureObject loaded = location == null ? null : mc.getTextureManager().getTexture(location);
        if (loaded == null) {
            if (!texture.equals(Draw.PLAIN)) capture.warnings.add("Texture " + texture + " was gone at the end of the export; exported white");
            image = new int[][]{{-1}, {1, 1}};
        } else {
            mc.getTextureManager().bindTexture(location);
            int[] size = new int[2];
            image = new int[][]{GlState.boundTexture(size), size};
        }
        pixels.put(texture, image);
        return image;
    }

    // ---- shadows ----

    /**
     * Minecraft's round shadow as its own object under the entity. Half strength is its usual darkness. The game mixes
     * display values, Blender mixes light, hence the power.
     */
    private String shadow(ReplayArchive archive, Track t, String owner, JsonObject shadows) throws IOException {
        String material = "ent_shadow", file = "entities/shadow.png";
        if (files.add(file)) {
            int[][] image = pixels("minecraft:textures/misc/shadow.png");
            int[] argb = image[0].clone();
            for (int i = 0; i < argb.length; i++) argb[i] = (int) Math.round(255 * (1 - Math.pow(1 - (argb[i] >>> 24) / 510.0, 2.2))) << 24 | argb[i] & 0xFFFFFF;
            archive.putFile(file, GlState.png(argb, image[1][0], image[1][1]));
            JsonObject f = new JsonObject();
            f.addProperty("renderMode", "blended");
            materials.put(material, new ReplayArchive.Material(material, file, true, f));
        }
        CapturedEntity e = new CapturedEntity();
        JsonArray strength = new JsonArray(), eyesStrength = new JsonArray();
        double size = (t.shadows.size() > 0 ? t.shadows : t.eyesShadows).value(0)[0], last = -1, eyesLast = -1;
        for (int i = 0; i < t.positions.size(); i++) {
            int step = t.positions.step(i);
            double[] at = t.positions.value(i), v = t.shadows.get(step), w = t.eyesShadows.get(step);
            if (v == null && w == null) continue;
            e.step(CapturedEntity.ROOT, step, steps, at[0], at[1] + (v != null ? v : w)[1], at[2]);
            if (step % steps != 0) continue;
            double here = v == null ? 0 : v[2], there = w == null ? 0 : w[2];
            if (Math.abs(here - last) > 0.002) strength.add(row(step / steps, here * 2));
            last = here;
            if (Math.abs(there - eyesLast) > 0.002) eyesStrength.add(row(step / steps, there * 2));
            eyesLast = there;
        }
        e.finishSteps(steps);
        float r = (float) size;
        ObjMesh mesh = new ObjMesh(MTL, owner + "_shadow");
        mesh.group(CapturedEntity.ROOT);
        mesh.quad(material, new float[]{-r, 0, -r, -r, 0, r, r, 0, r, r, 0, -r}, new float[]{1, 1, 1, 0, 0, 0, 0, 1}, -1);
        e.setMesh(mesh);
        String name = archive.putEntity(owner + "_shadow", e);
        shadows.add(name, strength);
        if (capture.eyes != null) eyesShadows.add(name, eyesStrength);
        return name;
    }
}
