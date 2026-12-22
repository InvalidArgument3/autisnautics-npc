package dev.autisnautics.npc.gametest;

import dev.autisnautics.npc.NpcMod;
import dev.autisnautics.npc.bot.BotManager;
import dev.autisnautics.npc.compat.LandClaims;
import dev.autisnautics.npc.compat.Protection;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import xaero.pac.common.parties.party.member.PartyMemberRank;
import xaero.pac.common.server.api.OpenPACServerAPI;

/** The claim setting against the real Open Parties and Claims. Registered only when it is installed. */
@PrefixGameTestTemplate(false)
public final class OpacClaimTests {
    @GameTest(templateNamespace=NpcMod.MODID,template="arena",batch="npc_opac_claim",timeoutTicks=200)
    public static void opacClaimBlocksNpcs(GameTestHelper h) throws Exception {
        for(int x=1;x<=12;x++) for(int z=1;z<=9;z++) h.setBlock(x,0,z,Blocks.STONE);
        var server=h.getLevel().getServer();
        var dim=h.getLevel().dimension().location();
        var spot=h.absolutePos(new BlockPos(6,0,4));
        var landlord=ChunkAndPlanningGameTests.mockOwner(h,6,1,4);
        var officer=ChunkAndPlanningGameTests.mockOwner(h,6,1,4);
        var friend=ChunkAndPlanningGameTests.mockOwner(h,6,1,4);
        var api=OpenPACServerAPI.get(server);
        var claims=api.getServerClaimsManager();
        int cx=spot.getX()>>4, cz=spot.getZ()>>4;
        var manager=BotManager.get();
        var claim=new LandClaims.Claim(landlord.getUUID(),-1);
        try {
            claims.claim(dim,landlord.getUUID(),-1,cx,cz,false);
            var party=api.getPartyManager().createPartyForOwner(landlord);
            party.addMember(officer.getUUID(),PartyMemberRank.MODERATOR,officer.getGameProfile().getName());
            party.addMember(friend.getUUID(),PartyMemberRank.MEMBER,friend.getGameProfile().getName());
            var intruder=manager.hire(friend.getUUID(),"Friend","OpacFriend",h.getLevel(),h.absoluteVec(new Vec3(6.5,1,4.5)),null,true).entity;
            var resident=manager.hire(landlord.getUUID(),"Landlord","OpacOwn",h.getLevel(),h.absoluteVec(new Vec3(6.5,1,4.5)),null,true).entity;
            var found=LandClaims.at(h.getLevel(),spot);
            h.assertTrue(claim.equals(found),"claim lookup "+found);
            h.assertTrue(Protection.canBreak(intruder,spot),"a party member's bot had no access to begin with");

            var dispatcher=server.getCommands().getDispatcher();
            dispatcher.execute("npc claim npcs block",friend.createCommandSourceStack());
            h.assertTrue(!manager.registry.npcsBlocked(claim),"a plain party member changed the claim");
            dispatcher.execute("npc claim npcs block",officer.createCommandSourceStack());
            h.assertTrue(manager.registry.npcsBlocked(claim),"a party moderator could not block");
            h.assertTrue(!Protection.canBreak(intruder,spot) && !Protection.canUse(intruder,spot),"party member's bot may act");
            h.assertTrue(Protection.canBreak(resident,spot),"claim owner's bot barred");
            h.assertTrue(!intruder.gameMode.destroyBlock(spot) && !h.getLevel().getBlockState(spot).isAir(),"block broken");

            dispatcher.execute("npc claim npcs allow",landlord.createCommandSourceStack());
            h.assertTrue(Protection.canBreak(intruder,spot),"allow did not restore access");
        } finally {
            manager.registry.setNpcsBlocked(claim,false);
            claims.unclaim(dim,cx,cz);
            api.getPartyManager().removePartyByOwner(landlord.getUUID());
        }
        IssueTests.dismissAll(landlord,officer,friend);
        h.succeed();
    }
}
