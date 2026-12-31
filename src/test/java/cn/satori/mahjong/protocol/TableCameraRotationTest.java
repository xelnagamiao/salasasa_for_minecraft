package cn.satori.mahjong.protocol;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.joml.Vector4f;
import org.junit.jupiter.api.Test;

final class TableCameraRotationTest {
    private static final float DEG_TO_RAD = (float) (Math.PI / 180.0);

    private static Quaternionf legacy1201CameraRotation(float yRot, float xRot) {
        return new Quaternionf().rotationYXZ(-yRot * DEG_TO_RAD, xRot * DEG_TO_RAD, 0.0f);
    }

    private static Quaternionf modern121CameraRotation(float yRot, float xRot) {
        return new Quaternionf().rotationYXZ((float) Math.PI - yRot * DEG_TO_RAD, -xRot * DEG_TO_RAD, 0.0f);
    }

    private static Matrix4f legacy1201GameRendererViewMatrix(float yRot, float xRot) {
        return new Matrix4f()
                .rotateX(xRot * DEG_TO_RAD)
                .rotateY((yRot + 180.0f) * DEG_TO_RAD);
    }

    @Test
    void normalized1201RotationMatches121CameraAnd1201GameRendererViewMatrix() {
        float[][] samples = {
            {0f, 0f}, {0f, 45f}, {90f, 42f}, {180f, 46f}, {-90f, 38f}, {37.5f, 41.2f}, {-142.8f, -15.4f}
        };
        for (float[] s : samples) {
            float yRot = s[0];
            float xRot = s[1];
            Quaternionf normalized = TableCameraRotation.fromLegacy1201(legacy1201CameraRotation(yRot, xRot));
            Quaternionf modern = modern121CameraRotation(yRot, xRot);

            // Billboard rotation matrix must match 1.21+ Camera.rotation() identically
            Matrix4f billboardNorm = new Matrix4f().rotate(normalized);
            Matrix4f billboardModern = new Matrix4f().rotate(modern);
            for (int r = 0; r < 4; r++) {
                for (int c = 0; c < 4; c++) {
                    assertEquals(billboardModern.get(c, r), billboardNorm.get(c, r), 1e-5f);
                }
            }

            // Conjugated view rotation must match 1.20.1 GameRenderer.renderLevel's Rx(xRot) * Ry(yRot + 180)
            Matrix4f viewNorm = new Matrix4f().rotate(new Quaternionf(normalized).conjugate());
            Matrix4f view1201 = legacy1201GameRendererViewMatrix(yRot, xRot);
            for (int r = 0; r < 4; r++) {
                for (int c = 0; c < 4; c++) {
                    assertEquals(view1201.get(c, r), viewNorm.get(c, r), 1e-5f);
                }
            }
        }
    }

    @Test
    void seatedCameraProjectsAllFourSeatsTilesInFrontOfCameraOn1201() {
        Matrix4f proj = new Matrix4f().perspective((float) Math.toRadians(TableCameraFraming.FOV), 16f / 9f, 0.05f, 128f);
        for (int direction = 0; direction < 4; direction++) {
            var pose = TableCameraFraming.fit(TableCameraFraming.DEFAULT, direction, 16.0 / 9.0);
            Quaternionf raw1201 = legacy1201CameraRotation((float) pose.yaw(), (float) pose.pitch());

            // Table center tabletop point (0, 1.02, 0) relative to eye
            Vector3f relCenter = new Vector3f(
                    (float) -pose.eye().x(),
                    (float) (1.02 - pose.eye().y()),
                    (float) -pose.eye().z());

            // Raw 1.20.1 conjugate placed table behind camera (positive view Z, negative clip W)
            Vector3f brokenView = new Vector3f(relCenter).rotate(new Quaternionf(raw1201).conjugate());
            assertTrue(brokenView.z > 0.5f, "Raw 1.20.1 conjugate flips table behind camera");

            // Normalized conjugate places table cleanly in front of camera (-Z in OpenGL view space, NDC inside [-1, 1])
            Quaternionf fixedViewRot = TableCameraRotation.fromLegacy1201(raw1201).conjugate();
            Vector3f fixedView = new Vector3f(relCenter).rotate(fixedViewRot);
            assertTrue(fixedView.z < -1.0f, "Fixed view rotation places table in front of camera (-Z)");

            Vector4f clip = new Vector4f(fixedView, 1.0f).mul(proj);
            assertTrue(clip.w > 1.0f);
            float ndcX = clip.x / clip.w;
            float ndcY = clip.y / clip.w;
            float ndcZ = clip.z / clip.w;
            assertTrue(Math.abs(ndcX) < 0.25f, "Table center horizontally centered");
            assertTrue(Math.abs(ndcY) < 0.35f, "Table center vertically centered");
            assertTrue(ndcZ > -1.0f && ndcZ < 1.0f, "Table center inside depth clip range");
        }
    }
}
