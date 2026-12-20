package dev.autisnautics.npc.client;

import dev.autisnautics.npc.network.Roster;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.neoforged.neoforge.network.PacketDistributor;
import java.util.HashSet;
import java.util.UUID;

public final class RosterScreen extends Screen {
    private final Roster roster;
    private final HashSet<UUID> selected=new HashSet<>();
    private int page;
    public RosterScreen(Roster roster) {
        super(Component.literal("Select your NPCs"));
        this.roster=roster;
        for(var e:roster.bots()) if(e.selected()) selected.add(e.id());
    }
    private Component label(Roster.Entry entry) {
        return Component.literal((selected.contains(entry.id())?"[x]  ":"[ ]  ")+entry.name());
    }
    @Override protected void init() {
        int rows=Math.max(1,(height-85)/23), x=width/2-100;
        int last=Math.max(0,(roster.bots().size()-1)/rows);
        page=Math.min(page,last);
        for(int i=0;i<rows && page*rows+i<roster.bots().size();i++) {
            var e=roster.bots().get(page*rows+i);
            addRenderableWidget(Button.builder(label(e),b->{
                if(!selected.remove(e.id())) selected.add(e.id());
                PacketDistributor.sendToServer(new Roster.Choose(roster.offhand(),e.id(),selected.contains(e.id())));
                b.setMessage(label(e));
            }).bounds(x,36+i*23,200,20).build());
        }
        if(page>0) addRenderableWidget(Button.builder(Component.literal("<"),b->{page--; rebuildWidgets();}).bounds(x,height-35,36,20).build());
        if(page<last) addRenderableWidget(Button.builder(Component.literal(">"),b->{page++; rebuildWidgets();}).bounds(x+164,height-35,36,20).build());
        addRenderableWidget(Button.builder(Component.literal("Done"),b->onClose()).bounds(x+42,height-35,116,20).build());
    }
    @Override public boolean isPauseScreen() { return false; }
    @Override public void render(GuiGraphics g,int x,int y,float tick) {
        super.render(g,x,y,tick);
        g.drawCenteredString(font,roster.bots().isEmpty()?"You have no NPCs":title.getString()+" ("+selected.size()+")",width/2,15,0xFFFFFFFF);
    }
}
