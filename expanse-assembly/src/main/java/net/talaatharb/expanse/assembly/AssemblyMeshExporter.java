package net.talaatharb.expanse.assembly;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import net.talaatharb.expanse.assembly.AssemblyBuilder.Scene;
import net.talaatharb.expanse.assembly.AssemblyBuilder.Solid;

/**
 * Triangulates an assembly {@link Scene} into standard 3D model files: binary STL and Wavefront OBJ with an MTL
 * material library. Units are millimetres, Z up, board top copper at z = 0 (the same frame as the scene).
 */
public final class AssemblyMeshExporter {
    public static final List<String> FORMATS = List.of("stl", "obj", "mtl");
    /** Segments used to approximate cylinders and axial bodies. */
    public static final int SEGMENTS = 24;

    /** One solid as a triangle soup; each triangle is three {x, y, z} vertices wound counter-clockwise outward. */
    public record Mesh(Solid solid, List<double[][]> triangles) {
    }

    public List<Mesh> meshes(Scene scene) {
        return scene.solids().stream().map(AssemblyMeshExporter::mesh).toList();
    }

    static Mesh mesh(Solid solid) {
        List<double[][]> local = switch (solid.shape()) {
            case "cylinder" -> prism(solid.sizeXMm() / 2, solid.sizeZMm(), false);
            case "axial" -> prism(solid.sizeYMm() / 2, solid.sizeXMm(), true);
            default -> box(solid.sizeXMm() / 2, solid.sizeYMm() / 2, solid.sizeZMm() / 2);
        };
        double a = Math.toRadians(solid.rotationDeg());
        double cos = Math.cos(a);
        double sin = Math.sin(a);
        List<double[][]> placed = new ArrayList<>(local.size());
        for (double[][] tri : local) {
            orientOutward(tri);
            double[][] out = new double[3][];
            for (int i = 0; i < 3; i++) {
                double[] v = tri[i];
                out[i] = new double[] {solid.xMm() + v[0] * cos - v[1] * sin, solid.yMm() + v[0] * sin + v[1] * cos,
                        solid.zMm() + v[2]};
            }
            placed.add(out);
        }
        return new Mesh(solid, placed);
    }

    private static List<double[][]> box(double hx, double hy, double hz) {
        double[][] c = new double[8][];
        for (int i = 0; i < 8; i++) {
            c[i] = new double[] {(i & 1) == 0 ? -hx : hx, (i & 2) == 0 ? -hy : hy, (i & 4) == 0 ? -hz : hz};
        }
        int[][] quads = {{0, 1, 3, 2}, {4, 5, 7, 6}, {0, 1, 5, 4}, {2, 3, 7, 6}, {0, 2, 6, 4}, {1, 3, 7, 5}};
        List<double[][]> tris = new ArrayList<>();
        for (int[] q : quads) {
            tris.add(new double[][] {c[q[0]], c[q[1]], c[q[2]]});
            tris.add(new double[][] {c[q[0]], c[q[2]], c[q[3]]});
        }
        return tris;
    }

    /** A closed cylinder centred on the origin, along Z or (when {@code alongX}) along X. */
    private static List<double[][]> prism(double radius, double length, boolean alongX) {
        double h = length / 2;
        List<double[][]> tris = new ArrayList<>();
        for (int i = 0; i < SEGMENTS; i++) {
            double a0 = 2 * Math.PI * i / SEGMENTS;
            double a1 = 2 * Math.PI * (i + 1) / SEGMENTS;
            double[] b0 = axis(radius, a0, -h, alongX);
            double[] b1 = axis(radius, a1, -h, alongX);
            double[] t0 = axis(radius, a0, h, alongX);
            double[] t1 = axis(radius, a1, h, alongX);
            tris.add(new double[][] {b0, b1, t1});
            tris.add(new double[][] {b0, t1, t0});
            tris.add(new double[][] {axis(0, 0, h, alongX), t0, t1});
            tris.add(new double[][] {axis(0, 0, -h, alongX), b1, b0});
        }
        return tris;
    }

    private static double[] axis(double r, double angle, double along, boolean alongX) {
        double u = r * Math.cos(angle);
        double w = r * Math.sin(angle);
        return alongX ? new double[] {along, u, w} : new double[] {u, w, along};
    }

    /** Every primitive is convex and centred on the origin, so outward means facing away from it. */
    private static void orientOutward(double[][] tri) {
        double[] n = normal(tri);
        double cx = (tri[0][0] + tri[1][0] + tri[2][0]);
        double cy = (tri[0][1] + tri[1][1] + tri[2][1]);
        double cz = (tri[0][2] + tri[1][2] + tri[2][2]);
        if (n[0] * cx + n[1] * cy + n[2] * cz < 0) {
            double[] swap = tri[1];
            tri[1] = tri[2];
            tri[2] = swap;
        }
    }

    static double[] normal(double[][] tri) {
        double ux = tri[1][0] - tri[0][0], uy = tri[1][1] - tri[0][1], uz = tri[1][2] - tri[0][2];
        double vx = tri[2][0] - tri[0][0], vy = tri[2][1] - tri[0][1], vz = tri[2][2] - tri[0][2];
        double nx = uy * vz - uz * vy, ny = uz * vx - ux * vz, nz = ux * vy - uy * vx;
        double len = Math.sqrt(nx * nx + ny * ny + nz * nz);
        return len == 0 ? new double[] {0, 0, 0} : new double[] {nx / len, ny / len, nz / len};
    }

    /** Binary STL (little-endian, 50 bytes per triangle after an 84-byte header). */
    public byte[] stl(Scene scene, String name) {
        List<double[][]> all = meshes(scene).stream().flatMap(m -> m.triangles().stream()).toList();
        ByteBuffer buffer = ByteBuffer.allocate(84 + 50 * all.size()).order(ByteOrder.LITTLE_ENDIAN);
        byte[] header = ("Expanse Design " + name + " (mm, Z up)").getBytes(StandardCharsets.US_ASCII);
        buffer.put(header, 0, Math.min(80, header.length));
        buffer.position(80);
        buffer.putInt(all.size());
        for (double[][] tri : all) {
            for (double n : normal(tri)) {
                buffer.putFloat((float) n);
            }
            for (double[] v : tri) {
                for (double c : v) {
                    buffer.putFloat((float) c);
                }
            }
            buffer.putShort((short) 0);
        }
        return buffer.array();
    }

    /** Wavefront OBJ with one object per solid, referencing materials in {@code mtlFileName}. */
    public String obj(Scene scene, String mtlFileName) {
        var out = new StringBuilder("# Expanse Design assembly (millimetres, Z up)\n");
        out.append("mtllib ").append(mtlFileName).append('\n');
        int base = 1;
        for (Mesh mesh : meshes(scene)) {
            Solid solid = mesh.solid();
            out.append("o ").append(objectName(solid)).append('\n');
            out.append("usemtl ").append(material(solid.color())).append('\n');
            for (double[][] tri : mesh.triangles()) {
                for (double[] v : tri) {
                    out.append(String.format(Locale.ROOT, "v %.4f %.4f %.4f%n", v[0], v[1], v[2]));
                }
            }
            for (int i = 0; i < mesh.triangles().size(); i++) {
                int v = base + i * 3;
                out.append("f ").append(v).append(' ').append(v + 1).append(' ').append(v + 2).append('\n');
            }
            base += mesh.triangles().size() * 3;
        }
        return out.toString();
    }

    /** Material library with one diffuse material per distinct solid colour. */
    public String mtl(Scene scene) {
        Map<String, String> materials = new LinkedHashMap<>();
        for (Solid solid : scene.solids()) {
            materials.putIfAbsent(material(solid.color()), solid.color());
        }
        var out = new StringBuilder("# Expanse Design assembly materials\n");
        materials.forEach((name, color) -> {
            double[] rgb = rgb(color);
            out.append("newmtl ").append(name).append('\n')
                    .append(String.format(Locale.ROOT, "Kd %.4f %.4f %.4f%n", rgb[0], rgb[1], rgb[2]))
                    .append("Ka 0 0 0\nKs 0.2 0.2 0.2\nNs 32\nd 1\nillum 2\n\n");
        });
        return out.toString();
    }

    static String material(String color) {
        String hex = color == null ? "808080" : color.replace("#", "").toLowerCase(Locale.ROOT);
        return "c_" + (hex.matches("[0-9a-f]{6}") ? hex : "808080");
    }

    private static double[] rgb(String color) {
        String hex = material(color).substring(2);
        return new double[] {Integer.parseInt(hex.substring(0, 2), 16) / 255.0,
                Integer.parseInt(hex.substring(2, 4), 16) / 255.0, Integer.parseInt(hex.substring(4, 6), 16) / 255.0};
    }

    private static String objectName(Solid solid) {
        String label = solid.label() == null || solid.label().isBlank() ? solid.role() : solid.label();
        return (label + "_" + solid.role()).replaceAll("[^A-Za-z0-9_.-]", "_");
    }
}
