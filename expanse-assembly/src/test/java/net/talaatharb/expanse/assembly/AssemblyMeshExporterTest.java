package net.talaatharb.expanse.assembly;

import static org.assertj.core.api.Assertions.*;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.List;
import java.util.UUID;
import net.talaatharb.expanse.assembly.AssemblyBuilder.Scene;
import net.talaatharb.expanse.assembly.AssemblyBuilder.Solid;
import net.talaatharb.expanse.assembly.AssemblyMeshExporter.Mesh;
import org.junit.jupiter.api.Test;

class AssemblyMeshExporterTest {
    private final AssemblyMeshExporter exporter = new AssemblyMeshExporter();
    private static final int N = AssemblyMeshExporter.SEGMENTS;

    private static Solid solid(String label, String shape, double x, double y, double z, double sx, double sy,
                               double sz, double rotation, String color) {
        return new Solid(label, UUID.randomUUID(), label, "body", shape, x, y, z, sx, sy, sz, rotation, color);
    }

    private final Scene scene = new Scene(20, 10, 1.6, 5, List.of(
            solid("Board", "box", 10, 5, -0.8, 20, 10, 1.6, 0, "#1b5e20"),
            solid("C1", "cylinder", 5, 5, 2.5, 4, 4, 5, 0, "#1565c0"),
            solid("R1", "axial", 15, 5, 1.5, 6, 2, 2, 90, "#1b5e20")), List.of());

    /** Divergence theorem: closed, outward-wound meshes have a positive signed volume equal to the solid's. */
    private static double volume(Mesh mesh) {
        double v = 0;
        for (double[][] t : mesh.triangles()) {
            double[] a = t[0], b = t[1], c = t[2];
            v += a[0] * (b[1] * c[2] - b[2] * c[1]) - a[1] * (b[0] * c[2] - b[2] * c[0])
                    + a[2] * (b[0] * c[1] - b[1] * c[0]);
        }
        return v / 6;
    }

    @Test
    void solidsAreClosedOutwardMeshesInBoardMillimetres() {
        var meshes = exporter.meshes(scene);
        assertThat(meshes).extracting(m -> m.triangles().size()).containsExactly(12, 4 * N, 4 * N);
        double polygon = N / 2.0 * Math.sin(2 * Math.PI / N);
        assertThat(volume(meshes.get(0))).isCloseTo(20 * 10 * 1.6, within(1e-6));
        assertThat(volume(meshes.get(1))).isCloseTo(polygon * 4 * 5, within(1e-6));
        assertThat(volume(meshes.get(2))).isCloseTo(polygon * 1 * 6, within(1e-6));

        // the axial body lies along X locally; rotated 90 degrees it runs along board Y around (15, 5)
        var axial = meshes.get(2).triangles().stream().flatMap(java.util.Arrays::stream).toList();
        assertThat(axial.stream().mapToDouble(v -> v[1]).min().orElseThrow()).isCloseTo(2, within(1e-9));
        assertThat(axial.stream().mapToDouble(v -> v[1]).max().orElseThrow()).isCloseTo(8, within(1e-9));
        assertThat(axial.stream().mapToDouble(v -> v[0]).max().orElseThrow()).isCloseTo(16, within(1e-9));
        assertThat(axial.stream().mapToDouble(v -> v[2]).min().orElseThrow()).isCloseTo(0.5, within(1e-9));
    }

    @Test
    void stlIsBinaryWithOneRecordPerTriangle() {
        byte[] stl = exporter.stl(scene, "demo");
        int triangles = 12 + 8 * N;
        assertThat(stl).hasSize(84 + 50 * triangles);
        assertThat(new String(stl, 0, 15, java.nio.charset.StandardCharsets.US_ASCII)).isEqualTo("Expanse Design ");
        var buffer = ByteBuffer.wrap(stl).order(ByteOrder.LITTLE_ENDIAN);
        assertThat(buffer.getInt(80)).isEqualTo(triangles);
        // first board triangle: unit normal and a corner of the board
        float nx = buffer.getFloat(84), ny = buffer.getFloat(88), nz = buffer.getFloat(92);
        assertThat(nx * nx + ny * ny + nz * nz).isCloseTo(1f, within(1e-5f));
        assertThat(buffer.getFloat(96)).isIn(0f, 20f);
    }

    @Test
    void objGroupsSolidsAndSharesMaterialsByColour() {
        String obj = exporter.obj(scene, "demo-3d.mtl");
        var lines = obj.lines().toList();
        assertThat(lines).contains("mtllib demo-3d.mtl", "o Board_body", "o C1_body", "usemtl c_1565c0");
        assertThat(lines).filteredOn(l -> l.startsWith("v ")).hasSize(3 * (12 + 8 * N));
        assertThat(lines).filteredOn(l -> l.startsWith("f ")).hasSize(12 + 8 * N).last()
                .isEqualTo("f " + (3 * (12 + 8 * N) - 2) + " " + (3 * (12 + 8 * N) - 1) + " " + 3 * (12 + 8 * N));

        String mtl = exporter.mtl(scene);
        assertThat(mtl.lines().filter(l -> l.startsWith("newmtl"))).containsExactly("newmtl c_1b5e20",
                "newmtl c_1565c0");
        assertThat(mtl).contains("Kd 0.0824 0.3961 0.7529");
    }
}
