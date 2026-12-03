package cn.satori.mahjong.client;

import cn.satori.mahjong.SatoriMahjong;
import cn.satori.mahjong.TableBlock;
import cn.satori.mahjong.TableSeatEntity;
import cn.satori.mahjong.TableSeating;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Stream;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.inventory.CraftingScreen;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.inventory.CraftingMenu;
import net.minecraft.world.inventory.RecipeBookType;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.display.RecipeDisplayEntry;
import net.minecraft.world.item.crafting.display.SlotDisplayContext;
import net.minecraft.world.phys.BlockHitResult;

/** Recipe book, server-side crafting grid, inventory consumption, placement and seating in survival. */
final class SurvivalTableCapture {
    private static final BlockPos TABLE = new BlockPos(0, -60, 0);
    private static final BlockPos WORKBENCH = new BlockPos(2, -60, 3);
    private static final List<String> WOODS = List.of("oak", "spruce", "birch", "jungle", "acacia", "dark_oak",
            "pale_oak", "mangrove", "cherry", "bamboo", "crimson", "warped");
    private static final int[] ARMS = {1, 3, 5, 7};

    static void run(ClientGameTestContext ctx) {
        SalasasaClientCapture.prepareWindow(ctx);
        var report = new ArrayList<String>();
        try (var world = ctx.worldBuilder().create()) {
            world.getClientWorld().waitForChunksRender();
            var server = world.getServer();
            server.runCommand("gamemode survival @a");
            server.runCommand("fill -4 -61 -4 5 -61 6 minecraft:grass_block");
            server.runCommand("fill -4 -60 -4 5 -56 6 minecraft:air");
            server.runCommand("setblock 2 -60 3 crafting_table");
            server.runCommand("tp @a 0.5 -60 3.6 170 22");
            ctx.waitFor(mc -> mc.player != null && mc.level.getBlockState(WORKBENCH).is(net.minecraft.world.level.block.Blocks.CRAFTING_TABLE));
            ctx.runOnClient(mc -> {
                if (known(mc) != null) throw new AssertionError("New survival player already knows the table recipe");
            });
            for (String ingredient : List.of("bamboo_mosaic_stairs", "crimson_planks")) {
                server.runCommand("give @a minecraft:" + ingredient);
                ctx.waitFor(mc -> known(mc) != null);
                report.add("Survival inventory unlocked the recipe with " + ingredient + " alone");
                server.runCommand("clear @a");
                server.runCommand("advancement revoke @a only salasasa_for_minecraft:recipes/decorations/mahjong_table");
                server.runCommand("recipe take @a satori_mahjong:table");
                ctx.waitFor(mc -> known(mc) == null);
            }
            server.runCommand("give @a minecraft:oak_stairs 4");
            server.runCommand("give @a minecraft:spruce_planks 1");
            ctx.waitFor(mc -> known(mc) != null);
            ctx.runOnClient(mc -> {
                var book = mc.player.getRecipeBook();
                book.setOpen(RecipeBookType.CRAFTING, true);
                book.setFiltering(RecipeBookType.CRAFTING, true);
                interact(mc, WORKBENCH, Direction.UP);
            });
            ctx.waitFor(mc -> mc.screen instanceof CraftingScreen);
            server.runOnServer(s -> {
                var player = s.getPlayerList().getPlayers().getFirst();
                if (player.isCreative() || !(player.containerMenu instanceof CraftingMenu menu))
                    throw new AssertionError("The native workbench was not opened in survival");
                verifyMaterials(menu, s.overworld(), report);
            });
            ctx.runOnClient(mc -> {
                var found = known(mc);
                if (found == null || !mc.player.getRecipeBook().isOpen(RecipeBookType.CRAFTING))
                    throw new AssertionError("Recipe book is missing the table");
                mc.gameMode.handlePlaceRecipe(mc.player.containerMenu.containerId, found.id(), false);
            });
            ctx.waitFor(mc -> mc.player.containerMenu.getSlot(0).getItem().is(SatoriMahjong.table().asItem()));
            ctx.waitTicks(5);
            ctx.takeScreenshot("clip-survival-01-recipe-book");
            ctx.runOnClient(mc -> {
                var menu = mc.player.containerMenu;
                int hotbar = menu.findSlot(mc.player.getInventory(), 0).orElseThrow();
                mc.gameMode.handleInventoryMouseClick(menu.containerId, 0, 0, ClickType.PICKUP, mc.player);
                mc.gameMode.handleInventoryMouseClick(menu.containerId, hotbar, 0, ClickType.PICKUP, mc.player);
            });
            ctx.waitFor(mc -> mc.player.getInventory().getItem(0).is(SatoriMahjong.table().asItem())
                    && mc.player.containerMenu.getSlot(0).getItem().isEmpty());
            // The client predicts both clicks before the integrated server processes their packets.
            for (int tick = 0; tick < 80 && !server.computeOnServer(s -> s.getPlayerList().getPlayers().getFirst()
                    .getInventory().getItem(0).is(SatoriMahjong.table().asItem())); tick++) ctx.waitTicks(1);
            server.runOnServer(s -> {
                var p = s.getPlayerList().getPlayers().getFirst();
                for (int i = 0; i < 10; i++)
                    if (!p.containerMenu.getSlot(i).getItem().isEmpty()) throw new AssertionError("Crafting grid " + i + " retained " + p.containerMenu.getSlot(i).getItem());
                if (p.getInventory().getItem(0).getCount() != 1 || !p.getInventory().getItem(0).is(SatoriMahjong.table().asItem()))
                    throw new AssertionError("Server did not transfer exactly one crafted table");
            });
            ctx.runOnClient(mc -> {
                mc.player.closeContainer();
                mc.player.getInventory().setSelectedSlot(0);
                interact(mc, TABLE.below(), Direction.UP);
            });
            ctx.waitFor(mc -> TableBlock.complete(mc.level, TABLE));
            server.runOnServer(s -> {
                var p = s.getPlayerList().getPlayers().getFirst();
                if (!p.getInventory().getItem(0).isEmpty()) throw new AssertionError("Survival placement did not consume the table");
                for (int i = 0; i < 4; i++)
                    if (!s.overworld().getBlockState(TableSeating.chair(TABLE, i)).is(SatoriMahjong.chair()))
                        throw new AssertionError("Placed table is missing chair " + i);
            });
            server.runCommand("setblock 4 -59 4 minecraft:smooth_stone");
            server.runCommand("tp @a 4.5 -58 4.5 135 24");
            ctx.waitTicks(10);
            ctx.takeScreenshot("clip-survival-02-placed-table");
            server.runCommand("tp @a 0.5 -60 3.6 180 17");
            ctx.waitTicks(5);
            ctx.runOnClient(mc -> interact(mc, TableSeating.chair(TABLE, 0), TableSeating.outward(0)));
            SalasasaClientCapture.waitPage(ctx, SalasasaClient.Page.SEAT);
            ctx.waitFor(mc -> mc.player.getVehicle() instanceof TableSeatEntity seat && seat.direction() == 0);
            ctx.takeScreenshot("clip-survival-03-seated");
            report.add("Recipe book autofill consumed 4 oak stairs and 1 spruce plank; crafted 1 block, placed 9 table parts + 4 chairs, mounted south chair");
            try { Files.write(Path.of("survival-recipe-verified.txt"), report); }
            catch (IOException ex) { throw new UncheckedIOException(ex); }
        }
    }

    private static RecipeDisplayEntry known(Minecraft mc) {
        var context = SlotDisplayContext.fromLevel(mc.level);
        return mc.player.getRecipeBook().getCollections().stream().flatMap(c -> c.getRecipes().stream())
                .filter(e -> e.resultItems(context).stream().anyMatch(i -> i.is(SatoriMahjong.table().asItem())))
                .findFirst().orElse(null);
    }

    private static void interact(Minecraft mc, BlockPos block, Direction face) {
        var point = block.getCenter().add(.5 * face.getStepX(), .5 * face.getStepY(), .5 * face.getStepZ());
        mc.gameMode.useItemOn(mc.player, InteractionHand.MAIN_HAND, new BlockHitResult(point, face, block, false));
    }

    private static Item item(String path) {
        return BuiltInRegistries.ITEM.getOptional(Identifier.withDefaultNamespace(path)).orElseThrow();
    }

    private static Item[] cross(Item plank, Item stair) {
        var grid = new Item[9];
        Arrays.fill(grid, Items.AIR);
        for (int i : ARMS) grid[i] = stair;
        grid[4] = plank;
        return grid;
    }

    private static void check(CraftingMenu menu, ServerLevel level, Item[] grid, boolean matches) {
        menu.beginPlacingRecipe();
        for (int i = 0; i < grid.length; i++) menu.getSlot(i + 1).set(grid[i].getDefaultInstance());
        menu.finishPlacingRecipe(level, null);
        var result = menu.getResultSlot().getItem();
        if (result.is(SatoriMahjong.table().asItem()) != matches || matches && result.getCount() != 1)
            throw new AssertionError("Unexpected result for " + Arrays.toString(grid) + ": " + result);
    }

    private static void verifyMaterials(CraftingMenu menu, ServerLevel level, List<String> report) {
        var allowed = Stream.concat(WOODS.stream().map(w -> item(w + "_stairs")), Stream.of(Items.BAMBOO_MOSAIC_STAIRS)).toList();
        for (String wood : WOODS)
            for (Item stair : allowed) check(menu, level, cross(item(wood + "_planks"), stair), true);
        report.add(WOODS.size() * allowed.size() + " plank/stair pairs across 12 woods and bamboo mosaic passed");
        var mixed = cross(Items.WARPED_PLANKS, Items.OAK_STAIRS);
        for (int i = 0; i < 4; i++) mixed[ARMS[i]] = List.of(Items.CHERRY_STAIRS, Items.CRIMSON_STAIRS,
                Items.PALE_OAK_STAIRS, Items.BAMBOO_MOSAIC_STAIRS).get(i);
        check(menu, level, mixed, true);
        var rejected = BuiltInRegistries.ITEM.stream().filter(i -> BuiltInRegistries.ITEM.getKey(i).getPath().endsWith("_stairs")
                && !allowed.contains(i)).toList();
        for (int arm : ARMS) {
            for (Item bad : rejected) {
                var grid = mixed.clone(); grid[arm] = bad;
                check(menu, level, grid, false);
            }
            var missing = mixed.clone(); missing[arm] = Items.AIR;
            check(menu, level, missing, false);
            var swapped = mixed.clone(); swapped[arm] = mixed[4]; swapped[4] = mixed[arm];
            check(menu, level, swapped, false);
        }
        for (int corner : List.of(0, 2, 6, 8)) {
            var extra = mixed.clone(); extra[corner] = Items.OAK_STAIRS;
            check(menu, level, extra, false);
            var misplaced = mixed.clone(); misplaced[corner] = misplaced[1]; misplaced[1] = Items.AIR;
            check(menu, level, misplaced, false);
        }
        for (Item center : List.of(Items.AIR, Items.OAK_LOG, Items.BAMBOO_MOSAIC, Items.STONE, Items.OAK_SLAB))
            check(menu, level, cross(center, Items.OAK_STAIRS), false);
        var carpet = new Item[9]; Arrays.fill(carpet, Items.WHITE_CARPET); carpet[4] = Items.OAK_LOG;
        check(menu, level, carpet, false);
        report.add("Four different stair woods accepted; " + rejected.size() + " non-wood stairs rejected on each of 4 arms. Missing arms, swapped centers, extra and misplaced corners, invalid centers, legacy carpet/log rejected");
        Arrays.fill(carpet, Items.AIR);
        check(menu, level, carpet, false);
        menu.broadcastChanges();
    }
}
