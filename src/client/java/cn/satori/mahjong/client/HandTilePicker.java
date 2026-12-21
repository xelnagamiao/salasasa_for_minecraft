package cn.satori.mahjong.client;

import cn.satori.mahjong.*;
import cn.satori.mahjong.protocol.*;

import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;

import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.joml.Quaternionf;

import java.util.*;

/** Projects the same tile transforms as TableRenderer into GUI coordinates. */
final class HandTilePicker {
    private static volatile Matrix4f lastProjection;

    static void setProjectionMatrix(Matrix4f projection) {
        if (projection != null) lastProjection = new Matrix4f(projection);
    }

    private static Matrix4f currentProjection(Minecraft mc) {
        Matrix4f captured = lastProjection;
        if (captured != null) return captured;
        //? if >=26.1 {
        /*float aspect = (float) mc.getWindow().getWidth() / Math.max(1, mc.getWindow().getHeight());
        return new Matrix4f().perspective((float) Math.toRadians(mc.options.fov().get()), aspect, 0.05f, 128f);
        *///?} else {
        return mc.gameRenderer.getProjectionMatrix((float) mc.options.fov().get());
        //?}
    }

    record Point(double x, double y) {}

    record Region(
            TableScene.Tile tile,
            List<Point> outline,
            List<Point> corners,
            int left,
            int top,
            int right,
            int bottom,
            float nearDepth) {
        boolean contains(double x, double y) {
            for (int i = 0; i < outline.size(); i++)
                if (cross(outline.get(i), outline.get((i + 1) % outline.size()), new Point(x, y))
                        < -.001) return false;
            return outline.size() >= 3;
        }
    }

    static List<Region> project(ClientController client, int width, int height) {
        Minecraft mc = Minecraft.getInstance();
        if (!client.seated() || client.view == null || mc.level == null) return List.of();
        var center = SeatedCamera.center();
        if (!(mc.level.getBlockEntity(center) instanceof TableBlockEntity table)
                || !TableBlock.complete(mc.level, center)
                || !table.gameId().equals(client.view.gameId.toString())) return List.of();
        var rotation =
                TableOrientation.sceneDegrees(client.view.viewerSeat, SeatedCamera.direction());
        var tiles = TableViewTiles.sample(client, center, RenderCompat.camPos(RenderCompat.mainCamera(mc)), client.scene.now());
        return project(center, rotation, tiles, client.view.viewerSeat, width, height);
    }

    static Vec3 projectWorldPoint(Vec3 worldPos) {
        Minecraft mc = Minecraft.getInstance();
        var camera = RenderCompat.mainCamera(mc);
        var eye = RenderCompat.camPos(camera);
        var viewRotation = camera.rotation().conjugate(new Quaternionf());
        Matrix4f projection = currentProjection(mc);
        Vector3f viewPos = new Vector3f(
                (float) (worldPos.x - eye.x),
                (float) (worldPos.y - eye.y),
                (float) (worldPos.z - eye.z)).rotate(viewRotation);
        var clip = new org.joml.Vector4f(viewPos.x, viewPos.y, viewPos.z, 1.0f).mul(projection);
        if (clip.w <= 1e-5f) return new Vec3(0, 0, 2);
        return new Vec3(clip.x / clip.w, clip.y / clip.w, clip.z / clip.w);
    }

    static Point dragDisplacement(BlockPos center, float rotation, TableScene.Tile tile,
                                  int width, int height, double dx, double dy, int slots) {
        var start = screenCenter(center, rotation, tile, width, height);
        double targetX = start.x + dx, targetY = start.y + dy;
        float along = 0, depth = 0;
        // Invert the perspective projection locally on the plane of the lifted tile.
        for (int i = 0; i < 3; i++) {
            var at = screenCenter(center, rotation, HandDragPreview.heldPose(tile, along, depth), width, height);
            var right = screenCenter(center, rotation, HandDragPreview.heldPose(tile, along + .5f, depth), width, height);
            var away = screenCenter(center, rotation, HandDragPreview.heldPose(tile, along, depth + .5f), width, height);
            double ax = right.x - at.x, ay = right.y - at.y;
            double bx = away.x - at.x, by = away.y - at.y;
            double determinant = ax * by - ay * bx;
            if (Math.abs(determinant) < .01) break;
            double errorX = targetX - at.x, errorY = targetY - at.y;
            along = (float) Math.clamp(along + .5 * (by * errorX - bx * errorY) / determinant, -slots, slots);
            depth = (float) Math.clamp(depth + .5 * (ax * errorY - ay * errorX) / determinant, -3.5, 3.5);
        }
        return new Point(along, depth);
    }

    private static Point screenCenter(BlockPos block, float rotation, TableScene.Tile tile, int width, int height) {
        var world = TileGeometry.transform(tile, rotation).transformPosition(new Vector3f());
        var mc = Minecraft.getInstance();
        var camera = RenderCompat.mainCamera(mc);
        var eye = RenderCompat.camPos(camera);
        world.add((float) (block.getX() - eye.x), (float) (block.getY() - eye.y), (float) (block.getZ() - eye.z))
                .rotate(camera.rotation().conjugate(new Quaternionf()));
        var clip = new org.joml.Vector4f(world.x, world.y, world.z, 1).mul(currentProjection(mc));
        if (clip.w <= 1e-5f) return new Point(width * .5, height * .5);
        var ndc = TileLens.of(tile).projectNdc(new Vector3f(clip.x, clip.y, clip.z).div(clip.w), -world.z);
        return new Point((ndc.x + 1) * width * .5, (1 - ndc.y) * height * .5);
    }

    static List<Region> project(net.minecraft.core.BlockPos center, float rotation,
                                List<TableScene.Tile> tiles, int viewer, int width, int height) {
        Minecraft mc = Minecraft.getInstance();
        var camera = RenderCompat.mainCamera(mc);
        var eye = RenderCompat.camPos(camera);
        var viewRotation = camera.rotation().conjugate(new Quaternionf());
        Matrix4f projection = currentProjection(mc);
        List<Region> regions = new ArrayList<>();
        for (var tile : tiles) {
            if (viewer>=0 && (!tile.key().startsWith("hand-") || tile.seat()!=viewer)) continue;
            if (viewer<0 && (tile.face()<0 || tile.face()==37) && !tile.canPeek()) continue;
            Matrix4f model = TileGeometry.transform(tile, rotation);
            List<Point> points = new ArrayList<>();
            float nearDepth = Float.POSITIVE_INFINITY;
            for (int x : new int[] {-1, 1})
                for (int y : new int[] {-1, 1})
                    for (int z : new int[] {-1, 1}) {
                        Vector3f world =
                                model.transformPosition(
                                        new Vector3f(
                                                x * TileGeometry.WIDTH / 2,
                                                y * TileGeometry.HEIGHT / 2,
                                                z * TileGeometry.THICKNESS / 2));
                        Vector3f viewPos = new Vector3f(
                                (float) (center.getX() + world.x() - eye.x),
                                (float) (center.getY() + world.y() - eye.y),
                                (float) (center.getZ() + world.z() - eye.z)).rotate(viewRotation);
                        float depth = -viewPos.z;
                        nearDepth = Math.min(nearDepth, depth);
                        var clip = new org.joml.Vector4f(viewPos.x, viewPos.y, viewPos.z, 1.0f).mul(projection);
                        if (clip.w <= 1e-5f) continue;
                        Vec3 projected = new Vec3(clip.x / clip.w, clip.y / clip.w, clip.z / clip.w);
                        var optical = TileLens.of(tile).projectNdc(new Vector3f(
                                (float)projected.x, (float)projected.y, (float)projected.z), depth);
                        projected = new Vec3(optical.x, optical.y, optical.z);
                        if (projected.z < -1
                                || projected.z >= 1
                                || !Double.isFinite(projected.x + projected.y)) continue;
                        points.add(
                                new Point(
                                        (projected.x + 1) * width / 2,
                                        (1 - projected.y) * height / 2));
                    }
            if (points.size() != 8) continue;
            List<Point> hull = hull(points);
            int left =
                    Math.max(
                            0,
                            (int)
                                    Math.floor(
                                            points.stream()
                                                    .mapToDouble(Point::x)
                                                    .min()
                                                    .orElseThrow()));
            int top =
                    Math.max(
                            0,
                            (int)
                                    Math.floor(
                                            points.stream()
                                                    .mapToDouble(Point::y)
                                                    .min()
                                                    .orElseThrow()));
            int right =
                    Math.min(
                            width,
                            (int)
                                    Math.ceil(
                                            points.stream()
                                                    .mapToDouble(Point::x)
                                                    .max()
                                                    .orElseThrow()));
            int bottom =
                    Math.min(
                            height,
                            (int)
                                    Math.ceil(
                                            points.stream()
                                                    .mapToDouble(Point::y)
                                                    .max()
                                                    .orElseThrow()));
            if (right > left && bottom > top)
                regions.add(new Region(tile, hull, List.copyOf(points), left, top, right, bottom, nearDepth));
        }
        // At silhouettes two projected tiles can overlap. Pick the body closest to the camera.
        if (viewer < 0) regions.sort(Comparator.comparingDouble(Region::nearDepth));
        return List.copyOf(regions);
    }

    private static double cross(Point a, Point b, Point c) {
        return (b.x - a.x) * (c.y - a.y) - (b.y - a.y) * (c.x - a.x);
    }

    private static List<Point> hull(List<Point> points) {
        List<Point> sorted =
                points.stream()
                        .distinct()
                        .sorted(Comparator.comparingDouble(Point::x).thenComparingDouble(Point::y))
                        .toList();
        List<Point> result = new ArrayList<>();
        for (Point point : sorted) {
            while (result.size() >= 2
                    && cross(result.get(result.size() - 2), cn.satori.mahjong.Java17Compat.last(result), point) <= 0)
                cn.satori.mahjong.Java17Compat.removeLast(result);
            result.add(point);
        }
        int lower = result.size();
        for (int i = sorted.size() - 2; i >= 0; i--) {
            Point point = sorted.get(i);
            while (result.size() > lower
                    && cross(result.get(result.size() - 2), cn.satori.mahjong.Java17Compat.last(result), point) <= 0)
                cn.satori.mahjong.Java17Compat.removeLast(result);
            result.add(point);
        }
        cn.satori.mahjong.Java17Compat.removeLast(result);
        return List.copyOf(result);
    }
}
