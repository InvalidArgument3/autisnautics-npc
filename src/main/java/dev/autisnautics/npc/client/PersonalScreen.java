package dev.autisnautics.npc.client;

import com.google.gson.*;
import dev.autisnautics.npc.llm.*;
import dev.autisnautics.npc.network.Personal;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.*;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.*;
import net.neoforged.neoforge.network.PacketDistributor;
import java.util.*;

/** Session only. No credential, endpoint or provider error goes into a payload or chat. */
public final class PersonalScreen extends Screen {
    private record Profile(LlmClient client,String persona,String secret) {
        @Override public String toString(){return "Session profile";}
    }
    private static final Map<String,Profile> profiles=new HashMap<>();
    private static final Gson JSON=new Gson();
    private static int generation;
    private Providers provider=Providers.OPENAI;
    private RouterLogin login;
    private Button signIn;
    private EditBox npc,url,model,key,persona,limit;
    private String status="For this server session only";
    public PersonalScreen(){super(Component.literal("Personal NPC provider"));}
    public static void clear(){
        generation++;
        profiles.clear();
    }
    private EditBox field(String label,String value,int row,int length){
        var box=new EditBox(font,width/2-52,36+row*22,Math.min(193,width/2+40),18,Component.literal(label));
        box.setMaxLength(length);
        box.setValue(value);
        return addRenderableWidget(box);
    }
    @Override protected void init(){
        int x=width/2-140;
        provider=Providers.OPENAI;
        login=null;
        npc=field("NPC","*",0,32);
        url=field("Endpoint",provider.endpoint,1,350);
        url.setEditable(false);
        model=field("Model","",2,120);
        key=field("API key","",3,512);
        key.setFormatter((s,i)->net.minecraft.util.FormattedCharSequence.forward("*".repeat(s.length()),Style.EMPTY));
        persona=field("Personality","",4,160);
        limit=field("Token budget","50000",5,8);
        addRenderableWidget(Button.builder(Component.literal(provider.name()),b->{
            provider=Providers.values()[(provider.ordinal()+1)%Providers.values().length];
            login=null;
            signIn.visible=provider.router() || provider.localAccount();
            signIn.active=true;
            signIn.setMessage(Component.literal(provider.localAccount()?"Copy login command":"OpenRouter sign in"));
            key.setEditable(!provider.localAccount());
            url.setEditable(provider==Providers.CUSTOM);
            b.setMessage(Component.literal(provider.name()));
            url.setValue(provider.endpoint);
            key.setValue("");
            model.setValue(provider==Providers.CODEX?LlmService.ASTRA:provider.localAccount()?"auto":
                provider==Providers.CLAUDE_ROUTER?"anthropic/":"");
            status=provider==Providers.CODEX?"Requires local Codex login and NPC bridge":"Enter the provider model ID";
            if(provider.localAccount())status="Run login in a terminal once. Leave API key blank.";
            if(provider==Providers.CLAUDE_ROUTER)status="Claude via OpenRouter credits. Enter full model ID.";
        }).bounds(x,10,120,20).build());
        signIn=addRenderableWidget(Button.builder(Component.literal("Sign in"),b->{
            if(provider.localAccount()){
                minecraft.keyboardHandler.setClipboard("~/.local/bin/npc-login "+provider.cli());
                status="Copied. Paste in a terminal, sign in, then Test.";
                return;
            }
            if(login==null){
                login=new RouterLogin();
                key.setValue("");
                net.minecraft.Util.getPlatform().openUri(login.browser());
                b.setMessage(Component.literal("Redeem code"));
                status="Paste OpenRouter code into API key, then redeem";
            }else if(!key.getValue().isBlank()){
                var pending=login;
                int session=generation;
                b.active=false;
                pending.redeem(key.getValue()).whenComplete((token,err)->Minecraft.getInstance().execute(()->{
                    b.active=true;
                    if(session!=generation || pending!=login || minecraft.screen!=this)return;
                    login=null;
                    b.setMessage(Component.literal("Sign in"));
                    key.setValue(err==null?token:"");
                    status=err==null?"Authorized. Choose a model and enable.":"Authorization failed";
                }));
            }
        }).bounds(x+128,10,152,20).build());
        signIn.visible=provider.router() || provider.localAccount();
        addRenderableWidget(Button.builder(Component.literal("Test"),b->configure(true)).bounds(x,172,64,20).build());
        addRenderableWidget(Button.builder(Component.literal("Enable"),b->configure(false)).bounds(x+68,172,68,20).build());
        addRenderableWidget(Button.builder(Component.literal("Clear all"),b->{clear();key.setValue("");status="Disabled";}).bounds(x+140,172,70,20).build());
        addRenderableWidget(Button.builder(Component.literal("Done"),b->onClose()).bounds(x+214,172,66,20).build());
    }
    private void configure(boolean test){
        if(login!=null){status="Redeem the code first";return;}
        try{
            String name=npc.getValue().trim().toLowerCase(Locale.ROOT);
            String endpoint=provider.localAccount()?provider.endpoint:Providers.validate(url.getValue().trim());
            String secret=key.getValue().strip(), id=model.getValue().strip();
            if(!name.matches("[a-z0-9_]{1,16}|[*]") || id.isBlank()) throw new IllegalArgumentException();
            if(provider!=Providers.CUSTOM && !endpoint.equals(provider.endpoint)) throw new IllegalArgumentException();
            if(provider==Providers.CLAUDE_ROUTER && !id.matches("anthropic/claude-[a-zA-Z0-9._:-]+"))throw new IllegalArgumentException();
            if(provider==Providers.CODEX){
                secret=LlmService.bridgeKey();
                if(secret.isEmpty() || !id.equals(LlmService.ASTRA)) throw new IllegalArgumentException();
            }
            int tokens=Integer.parseInt(limit.getValue());
            if(tokens<100 || tokens>1000000) throw new IllegalArgumentException();
            var budget=new LlmBudget(tokens,6,6);
            LlmClient client=provider.localAccount()?new AccountClient(provider,id,budget):new AnthropicClient(endpoint,id,secret,budget);
            if(test){
                status="Testing...";
                var uuid=minecraft.player.getUUID();
                client.ask(new Request(uuid,uuid,"Tester","Idle",0,0,0,20,Map.of(),List.of(),List.of("Stay here"),List.of(),null))
                    .whenComplete((v,e)->Minecraft.getInstance().execute(()->status=e==null && v.has("action")?"Connected":"Test failed"));
                return;
            }
            profiles.put(name,new Profile(client,persona.getValue(),secret));
            key.setValue("");
            status="Enabled for "+name+" on this connection";
        }catch(RuntimeException invalid){status=provider.localAccount()?"Check login helper, model and budget":"Check model, endpoint, budget and credentials";}
    }
    @Override public void render(GuiGraphics g,int x,int y,float delta){
        super.render(g,x,y,delta);
        String[] labels={"NPC or *","Endpoint","Model ID","API key","Personality","Tokens/day"};
        for(int i=0;i<labels.length;i++) g.drawString(font,labels[i],width/2-140,41+i*22,0xffffff);
        g.drawCenteredString(font,status,width/2,198,0xffffff);
        g.drawCenteredString(font,"Enable only on trusted servers. Requests can cost money.",width/2,211,0xffcc88);
    }
    @Override public boolean isPauseScreen(){return false;}

    public static void receive(Personal.Query query){
        var mc=Minecraft.getInstance();
        if(mc.player==null) return;
        var connection=mc.getConnection();
        int session=generation;
        try {
            var q=JSON.fromJson(query.json(),Request.class);
            if(!mc.player.getUUID().equals(q.askerId())) return;
            String name=q.botName().toLowerCase(Locale.ROOT);
            var p=profiles.getOrDefault(name,profiles.get("*"));
            if(p==null){
                PacketDistributor.sendToServer(new Personal.Reply(query.ticket(),""));
                return;
            }
            var notes=new ArrayList<>(q.recentMessages());
            if(!p.persona.isBlank()) notes.addFirst("Personality: "+p.persona);
            var request=new Request(q.botId(),q.askerId(),q.botName(),q.orderText(),q.x(),q.y(),q.z(),q.health(),
                q.inventory(),q.nearbyBlocks(),notes,q.workers(),q.destination(),q.development());
            p.client.ask(request).whenComplete((result,error)->mc.execute(()->{
                if(session!=generation || connection!=mc.getConnection() || profiles.getOrDefault(name,profiles.get("*"))!=p) return;
                String out=error==null?JSON.toJson(result):"";
                if(out.length()>6000 || !p.secret.isEmpty() && out.contains(p.secret)) out="";
                PacketDistributor.sendToServer(new Personal.Reply(query.ticket(),out));
            }));
        }catch(RuntimeException invalid){ /* Ignore malformed requests. */ }
    }
}
