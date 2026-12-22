package dev.autisnautics.npc.gametest;

import dev.autisnautics.npc.NpcMod;
import dev.autisnautics.npc.bot.BotManager;
import dev.autisnautics.npc.bot.BotPlayer;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@PrefixGameTestTemplate(false)
public final class TeamGoalTests {
    private static BotPlayer spawn(GameTestHelper h, int x, int y, int z) {
        var at = h.absoluteVec(new Vec3(x + 0.5, y, z + 0.5));
        return BotManager.get().hire(new java.util.UUID(0, 77), "gametest", "TeamTest" + x,
                h.getLevel(), at, null, true).entity;
    }

    @GameTest(templateNamespace = NpcMod.MODID, template = "arena", batch = "npc_team_checkpoint")
    public static void teamCheckpoint(GameTestHelper h) {
        var a = spawn(h, 3, 1, 3);
        var b = spawn(h, 5, 1, 3);
        try {
            var team = new dev.autisnautics.npc.ai.TeamGoal("minecraft:stick", 16, 2, null);
            a.brain.joinTeam(team, 0);
            b.brain.joinTeam(team, 1);
            a.brain.tick(1);
            b.brain.tick(1);
            a.getInventory().add(new net.minecraft.world.item.ItemStack(Items.STICK, 3));
            var registry = new dev.autisnautics.npc.bot.BotRegistry();
            registry.add(a.record);
            registry.add(b.record);
            var tag = registry.save(new net.minecraft.nbt.CompoundTag(), h.getLevel().registryAccess());
            var restored = dev.autisnautics.npc.bot.BotRegistry.load(tag, h.getLevel().registryAccess());
            var first = restored.get(a.record.id);
            var second = restored.get(b.record.id);
            h.assertTrue(first.team != null && first.team == second.team && first.team.remaining() == 13,
                    "shared goal lost partial output");
            h.assertTrue(first.order == first.order.standing() && second.order == second.order.standing(),
                    "stale batch survived restart");
            h.assertTrue(team.remaining() == 16, "snapshot changed live work");
            BotManager.get().sleep(a.record);
            h.assertTrue(team.remaining() == 13 && a.record.order == a.record.order.standing(),
                    "sleep failed to retire partial batch");
            team.result(1, true, 0);
            h.assertTrue(team.claim(1, 1) > 0, "sleep left work reserved");
        } finally {
            BotManager.get().dismiss(a.record);
            BotManager.get().dismiss(b.record);
        }
        h.succeed();
    }
}
