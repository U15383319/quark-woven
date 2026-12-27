package org.violetmoon.quark.gametest;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

import org.violetmoon.zetaimplfabric.event.play.FabricZEntityEvents;

import net.fabricmc.fabric.api.gametest.v1.FabricGameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.EnchantmentTableBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;

/**
 * Checks the vanilla call sites of Zeta's block extensions (Forge IForgeBlock hooks) in a real level.
 */
public class QuarkHookTests implements FabricGameTest {

	// getEnchantPowerBonus: Quark bookshelves aren't in minecraft:enchantment_power_provider
	@GameTest(template = EMPTY_STRUCTURE)
	public void bookshelfPowersEnchantingTable(GameTestHelper helper) {
		BlockPos table = new BlockPos(3, 1, 3);
		helper.setBlock(table, Blocks.ENCHANTING_TABLE);
		helper.setBlock(table.offset(-2, 0, 0), quark("spruce_bookshelf"));
		helper.assertTrue(EnchantmentTableBlock.isValidBookShelf(helper.getLevel(), helper.absolutePos(table), new BlockPos(-2, 0, 0)), "spruce bookshelf gives no enchanting power");
		helper.succeed();
	}

	// canSustainPlant: saplings grow on hedges
	@GameTest(template = EMPTY_STRUCTURE)
	public void saplingSurvivesOnHedge(GameTestHelper helper) {
		BlockPos soil = new BlockPos(3, 1, 3);
		helper.setBlock(soil, quark("oak_hedge"));
		BlockState sapling = Blocks.OAK_SAPLING.defaultBlockState();
		helper.assertTrue(sapling.canSurvive(helper.getLevel(), helper.absolutePos(soil.above())), "sapling can't stay on a hedge");

		helper.setBlock(soil, Blocks.STONE);
		helper.assertFalse(sapling.canSurvive(helper.getLevel(), helper.absolutePos(soil.above())), "sapling can stay on stone");
		helper.succeed();
	}

	// isLadder: rope is climbable
	@GameTest(template = EMPTY_STRUCTURE)
	public void ropeIsLadder(GameTestHelper helper) {
		BlockPos pos = new BlockPos(3, 2, 3);
		helper.setBlock(pos.above(), Blocks.STONE);
		helper.setBlock(pos, quark("rope"));
		Zombie zombie = helper.spawn(EntityType.ZOMBIE, pos);
		helper.assertTrue(zombie.onClimbable(), "zombie in rope isn't climbing");
		helper.succeed();
	}

	// ServerLevelMixin + FabricZEntityEvents: death-drop capture intercepts ItemEntity flushed directly to ServerLevel#addFreshEntity
	@GameTest(template = EMPTY_STRUCTURE)
	public void deathDropCaptureInterceptsFlushedServerLevelDrops(GameTestHelper helper) {
		ServerLevel level = helper.getLevel();
		BlockPos pos = helper.absolutePos(new BlockPos(2, 2, 2));
		ItemEntity flushedDrop = new ItemEntity(level, pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5, new ItemStack(Items.DIAMOND));
		List<ItemEntity> captured = new ArrayList<>();

		Collection<ItemEntity> popped;
		FabricZEntityEvents.pushDeathDropCapture(level, captured);
		try {
			helper.assertTrue(level.addFreshEntity(flushedDrop), "addFreshEntity should return true while capturing");
			helper.assertTrue(level.addFreshEntity(flushedDrop), "duplicate addFreshEntity should return true while capturing");
		} finally {
			popped = FabricZEntityEvents.popDeathDropCapture();
		}

		helper.assertTrue(popped == captured, "popDeathDropCapture should return the captured drop list");
		helper.assertTrue(captured.size() == 1 && captured.get(0) == flushedDrop, "expected flushed drop captured exactly once, got " + captured.size());
		helper.assertTrue(level.getEntity(flushedDrop.getUUID()) == null, "captured drop must not have entered ServerLevel yet");

		helper.assertTrue(level.addFreshEntity(flushedDrop), "addFreshEntity after pop should succeed");
		helper.assertTrue(level.getEntity(flushedDrop.getUUID()) == flushedDrop, "drop should exist in ServerLevel after pop");
		flushedDrop.discard();
		helper.succeed();
	}

	// Regression: Porting Lib / Zeta death-drop conflict — mob death drops must spawn via DEATH_DROPS without sharing Entity#captureDrops,
	// while standalone Entity#zeta$captureDrops (used by MonsterBoxModule) still captures spawnAtLocation calls.
	@GameTest(template = EMPTY_STRUCTURE)
	public void mobDeathDropsSpawnAndStandaloneCaptureWorks(GameTestHelper helper) {
		ServerLevel level = helper.getLevel();
		BlockPos pos = helper.absolutePos(new BlockPos(2, 2, 2));
		AABB box = new AABB(pos).inflate(3.0);

		Zombie zombie = EntityType.ZOMBIE.create(level);
		zombie.setPos(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5);
		zombie.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.DIAMOND));
		// Mob.GUARANTEED_DROP_CHANCE is 2.0F (> 1.0F drops even when not recently hit by a player)
		zombie.setDropChance(EquipmentSlot.MAINHAND, 2.0F);
		level.addFreshEntity(zombie);

		// Standalone zeta$captureDrops still works without spawning into ServerLevel
		Collection<ItemEntity> manual = new ArrayList<>();
		zombie.zeta$captureDrops(manual);
		zombie.spawnAtLocation(new ItemStack(Items.GOLD_INGOT));
		Collection<ItemEntity> returned = zombie.zeta$captureDrops(null);
		helper.assertTrue(returned == manual && manual.size() == 1, "standalone zeta$captureDrops should capture 1 item, got " + manual.size());
		helper.assertTrue(level.getEntitiesOfClass(ItemEntity.class, box).isEmpty(), "standalone captured drop must not enter ServerLevel");

		// Actual mob death must drop its guaranteed diamond into ServerLevel (and keep zeta$captureDrops null)
		zombie.die(level.damageSources().generic());
		helper.assertTrue(zombie.zeta$captureDrops() == null, "dropAllDeathLoot must not leave zeta$captureDrops populated");
		List<ItemEntity> drops = level.getEntitiesOfClass(ItemEntity.class, box);
		boolean droppedDiamond = drops.stream().anyMatch(e -> e.getItem().is(Items.DIAMOND));
		drops.forEach(Entity::discard);
		zombie.discard();
		helper.assertTrue(droppedDiamond, "killed mob should have dropped its guaranteed diamond into ServerLevel");
		helper.succeed();
	}

	// Regression: Zeta injected methods on vanilla classes must be prefixed so they never collide with Porting Lib or other mods
	@GameTest(template = EMPTY_STRUCTURE)
	public void injectedExtensionMethodsAvoidPortingLibCollisions(GameTestHelper helper) {
		assertNoMethod(helper, Entity.class, "captureDrops");
		assertNoMethod(helper, Entity.class, "getPersistentData");
		assertNoMethod(helper, Entity.class, "serializeNBT");
		assertNoMethod(helper, Entity.class, "deserializeNBT");
		assertNoMethod(helper, BlockEntity.class, "getPersistentData");
		assertNoMethod(helper, BlockEntity.class, "serializeNBT");
		assertNoMethod(helper, ItemStack.class, "serializeNBT");
		assertNoMethod(helper, BlockBehaviour.BlockStateBase.class, "isStickyBlock");
		assertNoMethod(helper, BlockBehaviour.BlockStateBase.class, "canStickTo");
		assertNoMethod(helper, BlockBehaviour.BlockStateBase.class, "getEnchantPowerBonus");
		assertNoMethod(helper, BlockBehaviour.BlockStateBase.class, "isLadder");
		assertNoMethod(helper, BlockBehaviour.BlockStateBase.class, "isScaffolding");
		assertNoMethod(helper, BlockBehaviour.BlockStateBase.class, "getBeaconColorMultiplier");
		assertNoMethod(helper, BlockBehaviour.BlockStateBase.class, "isFlammable");
		assertNoMethod(helper, BlockBehaviour.BlockStateBase.class, "getFlammability");
		assertNoMethod(helper, BlockBehaviour.BlockStateBase.class, "getFireSpreadSpeed");
		assertNoMethod(helper, Block.class, "getPistonPushReaction");
		assertNoMethod(helper, Block.class, "canHarvestBlock");
		assertNoMethod(helper, Enchantment.class, "canApplyAtEnchantingTable");
		assertNoMethod(helper, Enchantment.class, "isAllowedOnBooks");
		assertNoMethod(helper, BlockBehaviour.Properties.class, "lootFrom");
		assertNoMethod(helper, EntityType.Builder.class, "setShouldReceiveVelocityUpdates");
		assertNoMethod(helper, EntityType.Builder.class, "setCustomClientFactory");
		helper.succeed();
	}

	// Regression: saving Entity/BlockEntity persistent data must merge into existing "ForgeData" without clobbering other mods' keys
	@GameTest(template = EMPTY_STRUCTURE)
	public void persistentDataMergesForgeDataWithoutClobbering(GameTestHelper helper) {
		ServerLevel level = helper.getLevel();
		BlockPos pos = helper.absolutePos(new BlockPos(2, 2, 2));

		Zombie zombie = EntityType.ZOMBIE.create(level);
		zombie.setPos(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5);
		zombie.zeta$getPersistentData().putString("quark_key", "ok");
		CompoundTag entityOut = new CompoundTag();
		CompoundTag preExisting = new CompoundTag();
		preExisting.putInt("other_mod_key", 42);
		entityOut.put("ForgeData", preExisting);
		zombie.saveWithoutId(entityOut);

		CompoundTag savedEntityForgeData = entityOut.getCompound("ForgeData");
		helper.assertTrue(savedEntityForgeData.getInt("other_mod_key") == 42, "Entity saveWithoutId clobbered pre-existing ForgeData key");
		helper.assertTrue("ok".equals(savedEntityForgeData.getString("quark_key")), "Entity saveWithoutId missing Zeta ForgeData key");

		Zombie loaded = EntityType.ZOMBIE.create(level);
		loaded.load(entityOut);
		helper.assertTrue("ok".equals(loaded.zeta$getPersistentData().getString("quark_key")), "Entity load did not restore Zeta ForgeData");
		loaded.zeta$getPersistentData().putString("quark_key", "mutated");
		helper.assertTrue("ok".equals(savedEntityForgeData.getString("quark_key")), "Entity load should copy ForgeData instead of aliasing input tag");

		ChestBlockEntity chest = new ChestBlockEntity(pos, Blocks.CHEST.defaultBlockState());
		chest.zeta$getPersistentData().putString("quark_be_key", "ok");
		CompoundTag beSaved = chest.saveWithoutMetadata();
		helper.assertTrue("ok".equals(beSaved.getCompound("ForgeData").getString("quark_be_key")), "BlockEntity saveWithoutMetadata missing Zeta ForgeData key");
		beSaved.getCompound("ForgeData").putInt("other_be_key", 99);
		ChestBlockEntity loadedBe = new ChestBlockEntity(pos, Blocks.CHEST.defaultBlockState());
		loadedBe.load(beSaved);
		helper.assertTrue("ok".equals(loadedBe.zeta$getPersistentData().getString("quark_be_key")), "BlockEntity load did not restore Zeta ForgeData");
		helper.assertTrue(loadedBe.zeta$getPersistentData().getInt("other_be_key") == 99, "BlockEntity load did not preserve other ForgeData key");
		helper.succeed();
	}

	private static void assertNoMethod(GameTestHelper helper, Class<?> cls, String name) {
		for(Method m : cls.getMethods()) {
			if(m.getName().equals(name))
				helper.fail("Vanilla class " + cls.getSimpleName() + " should not expose unprefixed injected method: " + name);
		}
	}

	private static Block quark(String name) {
		return BuiltInRegistries.BLOCK.get(new ResourceLocation("quark", name));
	}
}
