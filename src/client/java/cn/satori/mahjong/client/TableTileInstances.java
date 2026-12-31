//? if <1.21.9 {
package cn.satori.mahjong.client;

import cn.satori.mahjong.SatoriMahjong;
import cn.satori.mahjong.protocol.*;

import com.mojang.blaze3d.systems.RenderSystem;

import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.AbstractTexture;
import net.minecraft.resources.ResourceLocation;

import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.lwjgl.opengl.*;
import org.lwjgl.system.MemoryUtil;

import java.nio.ByteBuffer;
import java.nio.FloatBuffer;
import java.util.*;
import java.util.stream.IntStream;

/**
 * True OpenGL 3.3 GPU-instanced rounded tile renderer for MC 1.21.1.
 * Uploads the 6 static IndexedTileMesh VAOs once and renders all tiles in instanced batches
 * with the exact satoriTileResin studio shader, optical hand lens, TileOcclusion AO, and tileHint highlights.
 */
final class TableTileInstances implements AutoCloseable {
    private static final int CAPACITY = 128;

    private static final String VERTEX_SRC = """
            #version 330 core
            layout(location = 0) in vec3 Position;
            layout(location = 1) in vec2 UV0;
            layout(location = 2) in vec3 Normal;
            layout(location = 3) in float PrintedRole;

            uniform mat4 ModelViewMat;
            uniform mat4 ProjMat;
            uniform vec4 ColorModulator;

            layout(std140) uniform TileInstances {
                mat4 TileModelView[128];
                mat4 TileNormal[128];
            };
            layout(std140) uniform TileVisibility {
                vec4 TileAmbient[128];
                vec4 TileDirect[128];
                vec4 TileHint[128];
            };

            out vec4 vertexColor;
            out vec2 texCoord;
            out vec3 viewNormal;
            out vec3 viewPosition;
            out float printedSurface;
            out vec3 tileLightVector;
            out vec4 ambientVisibility;
            out vec4 directVisibility;
            out vec3 studioUp;
            flat out int tileHint;

            vec4 satoriLensProject(mat4 projection, vec4 position, vec2 lens) {
                vec4 physical = projection * position;
                if (lens.x == 1.0 && lens.y == 0.0) return physical;
                position.z -= lens.y;
                vec4 optical = projection * position;
                optical.xy *= lens.x;
                optical.z = physical.z * optical.w / physical.w;
                return optical;
            }

            vec3 satoriDecodeDirection(vec2 encoded) {
                vec3 n = vec3(encoded, 1.0 - abs(encoded.x) - abs(encoded.y));
                float t = max(-n.z, 0.0);
                n.xy += mix(vec2(t), vec2(-t), greaterThanEqual(n.xy, vec2(0.0)));
                return normalize(n);
            }

            void main() {
                mat4 modelView = ModelViewMat * TileModelView[gl_InstanceID];
                vec4 position = modelView * vec4(Position, 1.0);
                vec2 lens = vec2(TileNormal[gl_InstanceID][0][3], TileNormal[gl_InstanceID][1][3]);
                gl_Position = satoriLensProject(ProjMat, position, lens);
                vec3 lamp = (ModelViewMat * vec4(TileNormal[gl_InstanceID][3].xyz, 1.0)).xyz;
                tileLightVector = lamp - position.xyz;
                position.z -= lens.y;
                viewPosition = position.xyz;
                viewNormal = mat3(ModelViewMat) * mat3(TileNormal[gl_InstanceID]) * Normal;
                vertexColor = ColorModulator;
                printedSurface = PrintedRole * abs(Normal.z);
                texCoord = UV0;
                ambientVisibility = TileAmbient[gl_InstanceID];
                directVisibility = TileDirect[gl_InstanceID];
                tileHint = int(TileHint[gl_InstanceID].x);
                studioUp = mat3(ModelViewMat) * satoriDecodeDirection(
                        vec2(TileNormal[gl_InstanceID][2][3], TileNormal[gl_InstanceID][3][3]));
            }
            """;

    private static final String FRAGMENT_SRC = """
            #version 330 core
            uniform sampler2D Sampler0;
            uniform sampler2D Sampler1;
            uniform float DoraElapsed;

            in vec4 vertexColor;
            in vec2 texCoord;
            in vec3 viewNormal;
            in vec3 viewPosition;
            in float printedSurface;
            in vec3 tileLightVector;
            in vec4 ambientVisibility;
            in vec4 directVisibility;
            in vec3 studioUp;
            flat in int tileHint;

            out vec4 fragColor;

            vec3 satoriSrgbToLinear(vec3 c) {
                return mix(pow((c + 0.055) / 1.055, vec3(2.4)), c / 12.92, lessThanEqual(c, vec3(0.04045)));
            }
            vec3 satoriLinearToSrgb(vec3 c) {
                return mix(1.055 * pow(max(c, vec3(0.0)), vec3(1.0 / 2.4)) - 0.055,
                           c * 12.92, lessThanEqual(c, vec3(0.0031308)));
            }
            float satoriCornerVisibility(vec4 corners, vec2 uv) {
                return mix(mix(corners.x, corners.y, uv.x), mix(corners.z, corners.w, uv.x), uv.y);
            }
            // Salasasa Unity's DoraSheenCommon profile and 88% face bounds.
            float doraStripe(vec2 uv) {
                vec2 face = 0.5 + (vec2(uv.x, 1.0 - uv.y) - 0.5) / 0.88;
                if (any(lessThan(face, vec2(0.0))) || any(greaterThan(face, vec2(1.0)))) return 0.0;
                float center = 1.35 - DoraElapsed * 4.18;
                float distance = abs(face.y - 1.299 * face.x - center) / 0.181;
                return 1.635 * exp2(-1.442695 * pow(min(distance, 10.0), 2.9));
            }
            vec3 satoriStudioEnvironment(vec3 reflected, vec3 ceiling, float roughness) {
                float sourceVariance = 0.060;
                float variance = sourceVariance + roughness * roughness * 0.30;
                float lamp = 3.2 * sourceVariance / variance * exp((dot(reflected, ceiling) - 1.0) / variance);
                float room = 0.018 + 0.065 * max(dot(reflected, ceiling), 0.0);
                return vec3(room) + vec3(1.0, 0.985, 0.955) * lamp;
            }
            vec3 satoriIndirectVisibility(float visibility, vec3 albedo) {
                vec3 reflected = albedo * (2.0404 * visibility * visibility - 4.7951 * visibility + 2.7552)
                               + vec3(-0.3324 * visibility * visibility + 0.6417 * visibility + 0.6903);
                return clamp(reflected * visibility, vec3(visibility), vec3(1.0));
            }
            vec3 satoriTileResin(vec3 albedo, vec3 surfaceNormal, vec3 viewDirection,
                                 vec3 lightVector, vec3 upDir, float printedNormal, vec4 surface, vec2 visibility) {
                vec3 n = normalize(surfaceNormal), v = normalize(viewDirection), key = normalize(lightVector);
                float face = smoothstep(0.65, 0.98, printedNormal);
                float facing = max(dot(n, key), 0.0);
                float bounce = mix(0.610, 0.820, face);
                float lit = mix(0.740, 0.900, face);
                vec3 incident = bounce * satoriIndirectVisibility(visibility.x, albedo)
                              + vec3((lit - bounce) * smoothstep(0.0, 0.85, facing) * visibility.y);
                float nv = max(dot(n, v), 0.001);
                float coating = surface.g;
                float f0 = 0.04 * coating;
                vec3 fresnel = coating * (vec3(0.04) + vec3(0.96) * pow(1.0 - nv, 5.0));
                float roughness = clamp(surface.r, 0.12, 0.75);
                vec3 environment = satoriStudioEnvironment(reflect(-v, n), normalize(upDir), roughness);
                vec3 color = albedo * incident * (1.0 - f0)
                           + environment * fresnel * mix(visibility.x, visibility.y, 0.75);
                float peak = max(max(color.r, color.g), color.b);
                float mapped = 0.85 + 0.15 * (1.0 - exp(-max(peak - 0.85, 0.0) / 0.15));
                return color * (peak > 0.85 ? mapped / peak : 1.0);
            }

            void main() {
                vec2 dx = dFdx(texCoord) * 0.25;
                vec2 dy = dFdy(texCoord) * 0.25;
                vec4 sampleColor = (texture(Sampler0, texCoord - dx - dy)
                                 + texture(Sampler0, texCoord + dx - dy)
                                 + texture(Sampler0, texCoord - dx + dy)
                                 + texture(Sampler0, texCoord + dx + dy)) * 0.25;
                vec4 color = sampleColor * vertexColor;
                if (color.a < 0.1) discard;
                vec4 surface = texture(Sampler1, texCoord);
                vec3 normal = normalize(viewNormal);
                vec2 visibility = vec2(
                        satoriCornerVisibility(ambientVisibility, vec2(texCoord.x, 1.0 - texCoord.y)),
                        satoriCornerVisibility(directVisibility, vec2(texCoord.x, 1.0 - texCoord.y)));
                vec3 lit = satoriTileResin(
                        satoriSrgbToLinear(color.rgb), normal, -viewPosition, tileLightVector,
                        studioUp, printedSurface, surface, visibility);
                vec3 rgb = satoriLinearToSrgb(lit);
                if ((tileHint & 1) != 0) rgb = mix(rgb, vec3(dot(rgb, vec3(0.2126, 0.7152, 0.0722))), 0.8) * 0.68;
                if ((tileHint & 2) != 0 && printedSurface > 0.98)
                    rgb = min(rgb + vec3(doraStripe(texCoord)), vec3(1.0));
                if ((tileHint & 8) != 0) rgb = mix(rgb, vec3(0.25, 0.77, 1.0), 0.18);
                if ((tileHint & 4) != 0) rgb = mix(rgb, vec3(0.25, 0.77, 1.0), 0.48);
                if ((tileHint & 16) != 0) rgb = mix(rgb, vec3(1.0, 0.18, 0.18), 0.55);
                if ((tileHint & 32) != 0) rgb = rgb * 0.46;
                if ((tileHint & 64) != 0) rgb = mix(rgb, vec3(0.16, 0.52, 1.0), 0.58);
                fragColor = vec4(rgb, color.a);
            }
            """;

    private record Key(int side, ResourceLocation texture, ResourceLocation surface) {}

    private static final Key[] SIDES = {
        side(0, "px"),
        side(1, "nx"),
        side(2, "py"),
        side(3, "ny"),
        side(4, "blank"),
        side(5, "back")
    };
    private static final Key[] FACES = new Key[46], VOID_FACES = new Key[27];
    private static final Key[] HONGQUE = new Key[150];

    static {
        for (int i = 0; i < FACES.length; i++)
            FACES[i] = key(4, "textures/tiles/" + i + ".png");
        for (int i = 0; i < VOID_FACES.length; i++)
            VOID_FACES[i] = key(4, "textures/tiles/void/" + i + ".png");
        for (int i = 0; i < HONGQUE.length; i++) {
            String texture = cn.salasasa.platform.HongqueTiles.texture(1000 + i);
            if (texture != null) HONGQUE[i] = new Key(4, SatoriMahjong.id(texture), SIDES[4].surface());
        }
    }

    private static Key side(int side, String name) {
        return key(side, "textures/block/furniture/web_tile_" + name + ".png");
    }

    private static Key key(int side, String path) {
        return new Key(side, SatoriMahjong.id(path), SatoriMahjong.id(path.replace(".png", "_surface.png")));
    }

    private record Mesh(int vao, int vbo, int ebo, int count) implements AutoCloseable {
        @Override
        public void close() {
            GL30.glDeleteVertexArrays(vao);
            GL15.glDeleteBuffers(vbo);
            GL15.glDeleteBuffers(ebo);
        }
    }

    private record TilePose(Matrix4f model, Matrix4f normal, TileOcclusion.Visibility visibility, int style) {}

    private final int program;
    private final int uModelView;
    private final int uProj;
    private final int uColorMod;
    private final int uDoraElapsed;
    private final int uboInstances;
    private final int uboVisibility;
    private final List<Mesh> meshes;
    private final Map<Key, ArrayList<TilePose>> groups = new LinkedHashMap<>();
    private final ByteBuffer instancesBuf = MemoryUtil.memAlloc(CAPACITY * 128);
    private final ByteBuffer visibilityBuf = MemoryUtil.memAlloc(CAPACITY * 48);
    private final FloatBuffer matBuf = MemoryUtil.memAllocFloat(16);

    TableTileInstances() {
        program = compileProgram();
        uModelView = GL20.glGetUniformLocation(program, "ModelViewMat");
        uProj = GL20.glGetUniformLocation(program, "ProjMat");
        uColorMod = GL20.glGetUniformLocation(program, "ColorModulator");
        uDoraElapsed = GL20.glGetUniformLocation(program, "DoraElapsed");
        int uSampler0 = GL20.glGetUniformLocation(program, "Sampler0");
        int uSampler1 = GL20.glGetUniformLocation(program, "Sampler1");
        int blkInstances = GL31.glGetUniformBlockIndex(program, "TileInstances");
        int blkVisibility = GL31.glGetUniformBlockIndex(program, "TileVisibility");
        GL31.glUniformBlockBinding(program, blkInstances, 0);
        GL31.glUniformBlockBinding(program, blkVisibility, 1);

        int prevProg = GL11.glGetInteger(GL20.GL_CURRENT_PROGRAM);
        GL20.glUseProgram(program);
        GL20.glUniform1i(uSampler0, 0);
        GL20.glUniform1i(uSampler1, 1);
        GL20.glUseProgram(prevProg);

        uboInstances = GL15.glGenBuffers();
        GL15.glBindBuffer(GL31.GL_UNIFORM_BUFFER, uboInstances);
        GL15.glBufferData(GL31.GL_UNIFORM_BUFFER, CAPACITY * 128L, GL15.GL_STREAM_DRAW);

        uboVisibility = GL15.glGenBuffers();
        GL15.glBindBuffer(GL31.GL_UNIFORM_BUFFER, uboVisibility);
        GL15.glBufferData(GL31.GL_UNIFORM_BUFFER, CAPACITY * 48L, GL15.GL_STREAM_DRAW);
        GL15.glBindBuffer(GL31.GL_UNIFORM_BUFFER, 0);

        meshes = IntStream.range(0, 6)
                .mapToObj(side -> upload(IndexedTileMesh.faces().get(side), side == 4))
                .toList();
    }

    private static int compileProgram() {
        int vs = compileShader(GL20.GL_VERTEX_SHADER, VERTEX_SRC);
        int fs = compileShader(GL20.GL_FRAGMENT_SHADER, FRAGMENT_SRC);
        int prog = GL20.glCreateProgram();
        GL20.glAttachShader(prog, vs);
        GL20.glAttachShader(prog, fs);
        GL20.glLinkProgram(prog);
        if (GL20.glGetProgrami(prog, GL20.GL_LINK_STATUS) == GL11.GL_FALSE) {
            String log = GL20.glGetProgramInfoLog(prog);
            GL20.glDeleteShader(vs);
            GL20.glDeleteShader(fs);
            GL20.glDeleteProgram(prog);
            throw new IllegalStateException("TableTileInstances shader link failed: " + log);
        }
        GL20.glDeleteShader(vs);
        GL20.glDeleteShader(fs);
        return prog;
    }

    private static int compileShader(int type, String src) {
        int id = GL20.glCreateShader(type);
        GL20.glShaderSource(id, src);
        GL20.glCompileShader(id);
        if (GL20.glGetShaderi(id, GL20.GL_COMPILE_STATUS) == GL11.GL_FALSE) {
            String log = GL20.glGetShaderInfoLog(id);
            GL20.glDeleteShader(id);
            throw new IllegalStateException("TableTileInstances shader compile failed: " + log);
        }
        return id;
    }

    private static Mesh upload(IndexedTileMesh.Face face, boolean printedFace) {
        int prevVao = GL11.glGetInteger(GL30.GL_VERTEX_ARRAY_BINDING);
        int vao = GL30.glGenVertexArrays();
        int vbo = GL15.glGenBuffers();
        int ebo = GL15.glGenBuffers();
        GL30.glBindVertexArray(vao);

        int stride = 9 * Float.BYTES; // pos(3) + uv(2) + normal(3) + printed(1)
        FloatBuffer vbuf = MemoryUtil.memAllocFloat(face.vertices().size() * 9);
        try {
            float role = printedFace ? 1.0f : 0.0f;
            for (var v : face.vertices()) {
                vbuf.put(v.x()).put(v.y()).put(v.z())
                        .put(v.u()).put(v.v())
                        .put(v.nx()).put(v.ny()).put(v.nz())
                        .put(role);
            }
            vbuf.flip();
            GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, vbo);
            GL15.glBufferData(GL15.GL_ARRAY_BUFFER, vbuf, GL15.GL_STATIC_DRAW);
        } finally {
            MemoryUtil.memFree(vbuf);
        }

        ByteBuffer ibuf = MemoryUtil.memAlloc(face.indices().size() * Short.BYTES);
        try {
            for (int idx : face.indices()) ibuf.putShort((short) idx);
            ibuf.flip();
            GL15.glBindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, ebo);
            GL15.glBufferData(GL15.GL_ELEMENT_ARRAY_BUFFER, ibuf, GL15.GL_STATIC_DRAW);
        } finally {
            MemoryUtil.memFree(ibuf);
        }

        GL20.glEnableVertexAttribArray(0);
        GL20.glVertexAttribPointer(0, 3, GL11.GL_FLOAT, false, stride, 0L);
        GL20.glEnableVertexAttribArray(1);
        GL20.glVertexAttribPointer(1, 2, GL11.GL_FLOAT, false, stride, 3L * Float.BYTES);
        GL20.glEnableVertexAttribArray(2);
        GL20.glVertexAttribPointer(2, 3, GL11.GL_FLOAT, false, stride, 5L * Float.BYTES);
        GL20.glEnableVertexAttribArray(3);
        GL20.glVertexAttribPointer(3, 1, GL11.GL_FLOAT, false, stride, 8L * Float.BYTES);

        GL30.glBindVertexArray(prevVao);
        GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, 0);
        return new Mesh(vao, vbo, ebo, face.indices().size());
    }

    void beginFrame() {
        groups.values().forEach(List::clear);
    }

    void add(
            TableScene.Tile tile,
            Matrix4f matrix,
            Vector3f lamp,
            Vector3f up,
            boolean voidTile,
            TileOcclusion visibility,
            int style) {
        var face =
                tile.face() >= 0
                                && tile.face() < FACES.length
                                && !(tile.face() == 37 && tile.key().startsWith("meld-"))
                        ? (voidTile && tile.face() < VOID_FACES.length
                                ? VOID_FACES[tile.face()]
                                : FACES[tile.face()])
                        : SIDES[4];
        int hongque = tile.face() - 1000;
        if (hongque >= 0 && hongque < HONGQUE.length && HONGQUE[hongque] != null) face = HONGQUE[hongque];
        var lens = TileLens.of(tile);
        var normal = TileLighting.instanceNormal(matrix, lens, lamp, up);
        for (int side = 0; side < 6; side++) {
            groups.computeIfAbsent(side == 4 ? face : SIDES[side], k -> new ArrayList<>())
                    .add(new TilePose(matrix, normal, visibility.faceValues(tile.key(), side), style));
        }
    }

    void draw() {
        boolean any = false;
        for (var list : groups.values()) {
            if (!list.isEmpty()) {
                any = true;
                break;
            }
        }
        if (!any) return;

        var mc = Minecraft.getInstance();
        var texMgr = mc.getTextureManager();
        // Pre-resolve textures before touching raw GL state
        Map<Key, int[]> resolved = new LinkedHashMap<>();
        for (var entry : groups.entrySet()) {
            if (entry.getValue().isEmpty()) continue;
            Key k = entry.getKey();
            AbstractTexture t0 = texMgr.getTexture(k.texture());
            AbstractTexture t1 = texMgr.getTexture(k.surface());
            resolved.put(k, new int[] {t0.getId(), t1.getId()});
        }

        int prevProg = GL11.glGetInteger(GL20.GL_CURRENT_PROGRAM);
        int prevVao = GL11.glGetInteger(GL30.GL_VERTEX_ARRAY_BINDING);
        int prevActiveTex = com.mojang.blaze3d.platform.GlStateManager._getActiveTexture();
        com.mojang.blaze3d.platform.GlStateManager._activeTexture(GL13.GL_TEXTURE0);
        int prevTex0 = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
        int prevSampler0 = GL11.glGetInteger(GL33.GL_SAMPLER_BINDING);
        com.mojang.blaze3d.platform.GlStateManager._activeTexture(GL13.GL_TEXTURE1);
        int prevTex1 = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
        int prevSampler1 = GL11.glGetInteger(GL33.GL_SAMPLER_BINDING);

        GL33.glBindSampler(0, 0);
        GL33.glBindSampler(1, 0);
        RenderSystem.enableDepthTest();
        RenderSystem.depthFunc(GL11.GL_LEQUAL);
        RenderSystem.depthMask(true);
        RenderSystem.colorMask(true, true, true, true);
        RenderSystem.disableBlend();
        RenderSystem.enableCull();
        RenderSystem.disableScissor();
        RenderSystem.disablePolygonOffset();

        com.mojang.blaze3d.platform.GlStateManager._glUseProgram(program);
        RenderSystem.getModelViewMatrix().get(matBuf);
        GL20.glUniformMatrix4fv(uModelView, false, matBuf);
        RenderSystem.getProjectionMatrix().get(matBuf);
        GL20.glUniformMatrix4fv(uProj, false, matBuf);
        GL20.glUniform4f(uColorMod, 1.0f, 1.0f, 1.0f, 1.0f);
        GL20.glUniform1f(uDoraElapsed, Math.floorMod(System.nanoTime(), 2_060_000_000L) / 1_000_000_000f);

        GL30.glBindBufferBase(GL31.GL_UNIFORM_BUFFER, 0, uboInstances);
        GL30.glBindBufferBase(GL31.GL_UNIFORM_BUFFER, 1, uboVisibility);

        int boundSide = -1;
        for (var entry : groups.entrySet()) {
            var poses = entry.getValue();
            if (poses.isEmpty()) continue;
            Key k = entry.getKey();
            int[] ids = resolved.get(k);
            com.mojang.blaze3d.platform.GlStateManager._activeTexture(GL13.GL_TEXTURE0);
            com.mojang.blaze3d.platform.GlStateManager._bindTexture(ids[0]);
            // Restore 1.21.11 smooth rounded bevel filtering: CLAMP_TO_EDGE prevents UV wrap seam on corners,
            // LINEAR eliminates jagged nearest-neighbor bevel pixels.
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL12.GL_CLAMP_TO_EDGE);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL12.GL_CLAMP_TO_EDGE);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_LINEAR);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_LINEAR);
            com.mojang.blaze3d.platform.GlStateManager._activeTexture(GL13.GL_TEXTURE1);
            com.mojang.blaze3d.platform.GlStateManager._bindTexture(ids[1]);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL12.GL_CLAMP_TO_EDGE);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL12.GL_CLAMP_TO_EDGE);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_LINEAR);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_LINEAR);

            if (boundSide != k.side()) {
                boundSide = k.side();
                com.mojang.blaze3d.platform.GlStateManager._glBindVertexArray(meshes.get(boundSide).vao());
            }
            int indexCount = meshes.get(boundSide).count();

            for (int first = 0; first < poses.size(); first += CAPACITY) {
                int count = Math.min(CAPACITY, poses.size() - first);
                instancesBuf.clear();
                visibilityBuf.clear();
                for (int i = 0; i < count; i++) {
                    var pose = poses.get(first + i);
                    pose.model.get(i * 64, instancesBuf);
                    pose.normal.get(CAPACITY * 64 + i * 64, instancesBuf);
                    var v = pose.visibility;
                    for (int c = 0; c < 4; c++) {
                        visibilityBuf.putFloat(i * 16 + c * 4, v.ambient()[c]);
                        visibilityBuf.putFloat(CAPACITY * 16 + i * 16 + c * 4, v.direct()[c]);
                    }
                    visibilityBuf.putFloat(CAPACITY * 32 + i * 16, pose.style);
                }
                instancesBuf.limit(CAPACITY * 128);
                visibilityBuf.limit(CAPACITY * 48);

                GL15.glBindBuffer(GL31.GL_UNIFORM_BUFFER, uboInstances);
                GL15.glBufferSubData(GL31.GL_UNIFORM_BUFFER, 0L, instancesBuf);
                GL15.glBindBuffer(GL31.GL_UNIFORM_BUFFER, uboVisibility);
                GL15.glBufferSubData(GL31.GL_UNIFORM_BUFFER, 0L, visibilityBuf);

                GL31.glDrawElementsInstanced(
                        GL11.GL_TRIANGLES, indexCount, GL11.GL_UNSIGNED_SHORT, 0L, count);
            }
        }

        GL15.glBindBuffer(GL31.GL_UNIFORM_BUFFER, 0);
        GL33.glBindSampler(0, prevSampler0);
        GL33.glBindSampler(1, prevSampler1);
        com.mojang.blaze3d.platform.GlStateManager._glBindVertexArray(prevVao);
        com.mojang.blaze3d.platform.GlStateManager._glUseProgram(prevProg);
        com.mojang.blaze3d.platform.GlStateManager._activeTexture(GL13.GL_TEXTURE1);
        com.mojang.blaze3d.platform.GlStateManager._bindTexture(prevTex1);
        com.mojang.blaze3d.platform.GlStateManager._activeTexture(GL13.GL_TEXTURE0);
        com.mojang.blaze3d.platform.GlStateManager._bindTexture(prevTex0);
        com.mojang.blaze3d.platform.GlStateManager._activeTexture(prevActiveTex);
    }

    @Override
    public void close() {
        for (var m : meshes) m.close();
        GL15.glDeleteBuffers(uboInstances);
        GL15.glDeleteBuffers(uboVisibility);
        GL20.glDeleteProgram(program);
        MemoryUtil.memFree(instancesBuf);
        MemoryUtil.memFree(visibilityBuf);
        MemoryUtil.memFree(matBuf);
    }
}
//?}
