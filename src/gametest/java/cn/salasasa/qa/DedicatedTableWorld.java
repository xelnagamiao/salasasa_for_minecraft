package cn.salasasa.qa;

import cn.satori.mahjong.SatoriMahjong;
import cn.satori.mahjong.TableAssembly;
import cn.satori.mahjong.TableBlock;
import cn.satori.mahjong.TableSeatEntity;
import cn.satori.mahjong.TableSeating;
import com.mojang.authlib.GameProfile;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import net.fabricmc.api.ModInitializer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.server.level.ClientInformation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.CraftingRecipe;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.level.block.Blocks;

/** Runs against the dedicated test world's live registry, level and entity list. */
public final class DedicatedTableWorld implements ModInitializer {
    @Override
    public void onInitialize() {
        Registry.register(BuiltInRegistries.TEST_FUNCTION, "salasasa_dedicated_qa:survival_recipe", DedicatedTableWorld::survivalRecipe);
        Registry.register(BuiltInRegistries.TEST_FUNCTION, "salasasa_dedicated_qa:four_physical_seats", DedicatedTableWorld::fourPhysicalSeats);
    }

    private static void survivalRecipe(GameTestHelper test) {
        var level = test.getLevel();
        var grid = new ArrayList<>(List.of(
                ItemStack.EMPTY, new ItemStack(Items.OAK_STAIRS), ItemStack.EMPTY,
                new ItemStack(Items.CRIMSON_STAIRS), new ItemStack(Items.BAMBOO_PLANKS), new ItemStack(Items.BIRCH_STAIRS),
                ItemStack.EMPTY, new ItemStack(Items.PALE_OAK_STAIRS), ItemStack.EMPTY));
        var input = CraftingInput.of(3, 3, grid);
        var recipes = level.getServer().getRecipeManager();
        var found = recipes.getRecipeFor(RecipeType.CRAFTING, input, level).orElseThrow();
        test.assertTrue(found.value().assemble(input, level.registryAccess()).is(SatoriMahjong.table().asItem()),
                "Mixed wooden stairs and a plank must craft the registered table");
        exerciseRecipeMaterials(test, found.value(), grid);
        grid.set(1, new ItemStack(Items.STONE_STAIRS));
        var invalid = CraftingInput.of(3, 3, grid);
        test.assertTrue(recipes.getRecipeFor(RecipeType.CRAFTING, invalid, level).isEmpty(), "Stone stair accepted");
        System.out.println("SALASASA_DEDICATED_RECIPE_PASS");
        test.succeed();
    }

    private static void exerciseRecipeMaterials(GameTestHelper test, CraftingRecipe recipe, List<ItemStack> example) {
        var level = test.getLevel();
        var items = BuiltInRegistries.ITEM.stream().map(Item::getDefaultInstance).toList();
        var stairs = items.stream().filter(DedicatedTableWorld::woodenStair).toList();
        var planks = items.stream().filter(s -> s.is(ItemTags.PLANKS)).toList();
        var grid = new ArrayList<>(example);
        int[] arms = {1, 3, 5, 7};
        int armLayouts = stairs.size() * stairs.size() * stairs.size() * stairs.size();
        test.assertTrue(armLayouts > 0 && !planks.isEmpty(), "Missing wooden crafting materials");
        for (int layout = 0; layout < armLayouts; layout++) {
            int indices = layout;
            for (int arm : arms) {
                grid.set(arm, stairs.get(indices % stairs.size()));
                indices /= stairs.size();
            }
            for (var center : planks) {
                grid.set(4, center);
                var input = CraftingInput.of(3, 3, grid);
                if (!recipe.matches(input, level) || !recipe.assemble(input, level.registryAccess()).is(SatoriMahjong.table().asItem()))
                    test.assertTrue(false, "Wooden cross did not craft the registered table: " + grid);
            }
        }
        // Replace each individual slot of a valid example with every registered item, including air.
        grid = new ArrayList<>(example);
        for (int slot = 0; slot < 9; slot++) {
            for (var replacement : items) {
                grid.set(slot, replacement);
                boolean expected = switch (slot) {
                    case 0, 2, 6, 8 -> replacement.isEmpty();
                    case 4 -> replacement.is(ItemTags.PLANKS);
                    default -> woodenStair(replacement);
                };
                if (recipe.matches(CraftingInput.of(3, 3, grid), level) != expected)
                    test.assertTrue(false, "Wrong result for slot " + slot + " with " + replacement);
            }
            grid.set(slot, example.get(slot));
        }
        System.out.println("SALASASA_RECIPE_MATERIALS stairs=" + stairs.size() + " planks=" + planks.size()
                + " valid=" + armLayouts * planks.size() + " substitutions=" + items.size() * 9);
    }

    private static boolean woodenStair(ItemStack stack) {
        // Vanilla's wooden_stairs tag omits bamboo mosaic stairs, which also work in the table recipe.
        return stack.is(ItemTags.WOODEN_STAIRS) || stack.is(Items.BAMBOO_MOSAIC_STAIRS);
    }

    private static void fourPhysicalSeats(GameTestHelper test) {
        var level = test.getLevel();
        var center = test.absolutePos(new BlockPos(3, 2, 3));
        for (var floor : BlockPos.betweenClosed(center.offset(-3, -1, -3), center.offset(3, -1, 3)))
            level.setBlockAndUpdate(floor, Blocks.BIRCH_PLANKS.defaultBlockState());
        level.setBlockAndUpdate(center, SatoriMahjong.table().defaultBlockState());
        TableAssembly.assemble(level, center);
        test.assertTrue(TableBlock.complete(level, center), "Incomplete three-by-three table");
        var players = new ArrayList<ServerPlayer>();
        var seats = new HashSet<UUID>();
        for (int i = 0; i < 4; i++) {
            var player = actor(level, i);
            var chair = TableSeating.chair(center, i);
            player.teleportTo(chair.getX() + .5, chair.getY(), chair.getZ() + .5);
            test.assertTrue(TableSeating.sit(player, center, i), "Seat " + i + " refused");
            var vehicle = player.getVehicle();
            test.assertTrue(vehicle instanceof TableSeatEntity seat && seat.direction() == i && seat.center().equals(center),
                    "Incorrect physical vehicle for " + i);
            test.assertTrue(seats.add(vehicle.getUUID()), "Two riders shared a vehicle");
            test.assertTrue(TableSeating.sit(player, center, i) && vehicle == player.getVehicle(), "Reopening created another seat");
            players.add(player);
        }
        test.assertTrue(players.stream().allMatch(p -> level.getEntity(p.getUUID()) == p && p.isPassenger()), "Riders missing from live world");
        var extra = actor(level, 4);
        extra.teleportTo(center.getX() + 10.5, center.getY(), center.getZ() + .5);
        test.assertTrue(!TableSeating.sit(extra, center, 1), "Distant player sat down");
        extra.teleportTo(center.getX() + 1.5, center.getY(), center.getZ() + .5);
        test.assertTrue(!TableSeating.sit(extra, center, -1) && !TableSeating.sit(extra, center, 4), "Invalid seat accepted");
        test.assertTrue(!TableSeating.sit(extra, center, 1), "Double booking");
        players.get(1).stopRiding();
        test.assertTrue(TableSeating.sit(extra, center, 1), "Vacated chair could not be reused");
        test.assertTrue(players.get(0).isPassenger() && players.get(2).isPassenger() && players.get(3).isPassenger(),
                "Unaffected riders were displaced");
        System.out.println("SALASASA_DEDICATED_FOUR_SEATS_PASS");
        test.succeed();
    }

    private static ServerPlayer actor(ServerLevel level, int seat) {
        var profile = new GameProfile(UUID.randomUUID(), "WorldSeat" + seat);
        var player = new ServerPlayer(level.getServer(), level, profile, ClientInformation.createDefault());
        player.connection = new ServerGamePacketListenerImpl(level.getServer(), new Connection(PacketFlow.SERVERBOUND),
                player, CommonListenerCookie.createInitial(profile, false));
        level.addNewPlayer(player);
        return player;
    }
}
