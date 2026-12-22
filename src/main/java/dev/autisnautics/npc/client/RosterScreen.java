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
    private int page, last;
    public RosterScreen(Roster roster) {
        super(Component.literal("Select your NPCs"));
        this.roster=roster;
        for(var e:roster.bots()) if(e.selected()) selected.add(e.id());
    }
    private Component label(Roster.Entry entry) {
        return Component.literal((selected.contains(entry.id())?"[x]  ":"[ ]  ")+entry.name()
            +(entry.group()>0?"  (G"+entry.group()+")":""));
    }
    private void many(int group) {
        selected.clear();
        for(var e:roster.bots()) if(group==Roster.Bulk.ALL || e.group()==group) selected.add(e.id());
        PacketDistributor.sendToServer(new Roster.Bulk(roster.offhand(),group));
        rebuildWidgets();
    }
    @Override protected void init() {
        int x=width/2-100;
        addRenderableWidget(Button.builder(Component.literal("All"),b->many(Roster.Bulk.ALL)).bounds(x,28,98,20).build());
        addRenderableWidget(Button.builder(Component.literal("None"),b->many(Roster.Bulk.NONE)).bounds(x+102,28,98,20).build());
        var groups=roster.bots().stream().mapToInt(Roster.Entry::group).filter(g->g>0).distinct().sorted().toArray();
        int left=width/2-(groups.length*24-2)/2;
        for(int i=0;i<groups.length;i++) {
            int group=groups[i];
            addRenderableWidget(Button.builder(Component.literal("G"+group),b->many(group)).bounds(left+i*24,51,22,20).build());
        }
        int top=groups.length>0?76:53, rows=Math.max(1,(height-top-40)/23);
        last=Math.max(0,(roster.bots().size()-1)/rows);
        page=Math.min(page,last);
        for(int i=0;i<rows && page*rows+i<roster.bots().size();i++) {
            var e=roster.bots().get(page*rows+i);
            addRenderableWidget(Button.builder(label(e),b->{
                if(!selected.remove(e.id())) selected.add(e.id());
                PacketDistributor.sendToServer(new Roster.Choose(roster.offhand(),e.id(),selected.contains(e.id())));
                b.setMessage(label(e));
            }).bounds(x,top+i*23,200,20).build());
        }
        if(page>0) addRenderableWidget(Button.builder(Component.literal("<"),b->turn(-1)).bounds(x,height-35,36,20).build());
        if(page<last) addRenderableWidget(Button.builder(Component.literal(">"),b->turn(1)).bounds(x+164,height-35,36,20).build());
        addRenderableWidget(Button.builder(Component.literal("Done"),b->onClose()).bounds(x+42,height-35,116,20).build());
    }
    private void turn(int by) {
        int next=Math.max(0,Math.min(last,page+by));
        if(next!=page) { page=next; rebuildWidgets(); }
    }
    @Override public boolean mouseScrolled(double x,double y,double dx,double dy) {
        if(dy!=0) turn(dy>0?-1:1);
        return true;
    }
    @Override public boolean isPauseScreen() { return false; }
    @Override public void render(GuiGraphics g,int x,int y,float tick) {
        super.render(g,x,y,tick);
        g.drawCenteredString(font,roster.bots().isEmpty()?"You have no NPCs"
            :title.getString()+" ("+selected.size()+"/"+roster.bots().size()+")"+(last>0?"  page "+(page+1)+"/"+(last+1):""),width/2,13,0xFFFFFFFF);
    }
}
