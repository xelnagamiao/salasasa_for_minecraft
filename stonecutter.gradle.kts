plugins {
    id("dev.kikugie.stonecutter")
    id("net.fabricmc.fabric-loom-remap") version "1.20.2" apply false
    id("net.fabricmc.fabric-loom") version "1.20.2" apply false
    id("net.neoforged.moddev") version "2.0.150" apply false
    id("net.neoforged.moddev.legacyforge") version "2.0.150" apply false
}

stonecutter active "1.21.1-fabric"

stonecutter parameters {
    val loader = current.project.substringAfterLast('-')
    constants.match(loader, "fabric", "neoforge", "forge")

    replacements.string(eval(current.version, ">=1.21.11")) {
        replace("net.minecraft.resources.ResourceLocation", "net.minecraft.resources.Identifier")
        replace("ResourceLocation.fromNamespaceAndPath(", "Identifier.fromNamespaceAndPath(")
        replace("ResourceLocation.withDefaultNamespace(", "Identifier.withDefaultNamespace(")
        replace("ResourceLocation.parse(", "Identifier.parse(")
        replace("ResourceLocation", "Identifier")
        replace("net.minecraft.Util", "net.minecraft.util.Util")
    }

    replacements.string(eval(current.version, "<1.21")) {
        replace("ResourceLocation.fromNamespaceAndPath(", "new ResourceLocation(")
        replace("ResourceLocation.withDefaultNamespace(", "new ResourceLocation(\"minecraft\", ")
        replace("ResourceLocation.parse(", "new ResourceLocation(")
        replace("Math.clamp(", "cn.satori.mahjong.Java17Compat.clamp(")
        replace("Math.ceilDiv(", "cn.satori.mahjong.Java17Compat.ceilDiv(")
        replace("getRight()", "(getX() + getWidth())")
        replace("getBottom()", "(getY() + getHeight())")
    }

    replacements.string(eval(current.version, ">=26.1")) {
        replace("net.minecraft.client.gui.GuiGraphics", "net.minecraft.client.gui.GuiGraphicsExtractor")
        replace("(GuiGraphics ", "(GuiGraphicsExtractor ")
        replace(", GuiGraphics ", ", GuiGraphicsExtractor ")
        replace("GuiGraphics graphics", "GuiGraphicsExtractor graphics")
        replace("GuiGraphics g", "GuiGraphicsExtractor g")
        replace(" g.drawString(", " g.text(")
        replace(" graphics.drawString(", " graphics.text(")
        replace(".drawCenteredString(", ".centeredText(")
        replace(".renderOutline(", ".outline(")
        replace("net.minecraft.client.renderer.state.CameraRenderState", "net.minecraft.client.renderer.state.level.CameraRenderState")
    }

    replacements.string(eval(current.version, ">=26.3")) {
        replace(".mulPose(Axis.", ".rotate(Axis.")
        replace(".mulPose(com.mojang.math.Axis.", ".rotate(com.mojang.math.Axis.")
    }

    replacements.string(eval(current.version, ">=26.4")) {
        replace("net.minecraft.core.HolderLookup", "net.minecraft.core.HolderGetter")
        replace("HolderLookup.Provider", "HolderGetter.Provider")
    }
}

tasks.register<Sync>("collectJars") {
    group = "build"
    description = "Build all Stonecutter targets and collect release JARs into build/release."
    val modVersion = providers.gradleProperty("mod_version").get()
    into(layout.buildDirectory.dir("release"))
    subprojects.forEach { sub ->
        dependsOn("${sub.path}:build")
        from(sub.layout.buildDirectory.dir("libs")) {
            include("salasasa_for_minecraft-${modVersion}+mc*.jar")
            exclude("*-sources.jar", "*-dev.jar")
        }
    }
}
