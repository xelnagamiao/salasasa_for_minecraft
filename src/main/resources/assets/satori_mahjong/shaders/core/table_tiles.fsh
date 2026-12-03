#version 330
#moj_import <satori_mahjong:tile_resin.glsl>
uniform sampler2D Sampler0;
uniform sampler2D Sampler1;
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

void main() {
    // Integrate a small pixel footprint so fine SVG strokes stay steady at oblique angles.
    vec2 dx = dFdx(texCoord) * 0.25;
    vec2 dy = dFdy(texCoord) * 0.25;
    vec4 sampleColor = (texture(Sampler0, texCoord - dx - dy)
                     + texture(Sampler0, texCoord + dx - dy)
                     + texture(Sampler0, texCoord - dx + dy)
                     + texture(Sampler0, texCoord + dx + dy)) * 0.25;
    vec4 color = sampleColor * vertexColor;
    if (color.a < 0.1) discard;
    vec4 surface = texture(Sampler1,texCoord);
    vec3 normal = normalize(viewNormal);
    vec2 visibility = vec2(satoriCornerVisibility(ambientVisibility,vec2(texCoord.x,1.0-texCoord.y)),
                          satoriCornerVisibility(directVisibility,vec2(texCoord.x,1.0-texCoord.y)));
    vec3 lit = satoriTileResin(satoriSrgbToLinear(color.rgb), normal, -viewPosition, tileLightVector, studioUp, printedSurface, surface, visibility);
    vec3 rgb = satoriLinearToSrgb(lit);
    if ((tileHint & 1) != 0) rgb = mix(rgb, vec3(dot(rgb, vec3(.2126,.7152,.0722))), .8) * .68;
    if ((tileHint & 2) != 0) rgb = mix(rgb, vec3(1.0,.76,.30), .25);
    if ((tileHint & 8) != 0) rgb = mix(rgb, vec3(.25,.77,1.0), .18);
    if ((tileHint & 4) != 0) rgb = mix(rgb, vec3(.25,.77,1.0), .48);
    fragColor = vec4(rgb,color.a);
}
