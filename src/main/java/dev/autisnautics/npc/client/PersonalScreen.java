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

/**
 * Saved profiles and encrypted API keys persist across sessions in {@link PersonalProfiles} and
 * {@link PersonalKeyStore}. Enabling a profile for a connection is still explicit (billable safety).
 * No credential, endpoint or provider error goes into a payload or chat.
 */
public final class PersonalScreen extends Screen {
    private record Profile(String profileName,LlmClient client,String persona,String secret) {
        @Override public String toString(){return "Session profile";}
    }
    private static final Map<String,Profile> profiles=new HashMap<>();
    private static final Gson JSON=new Gson();
    private static int generation;
    private Providers provider=Providers.OPENAI;
    private RouterLogin login;
    private Button signIn,providerButton;
    private boolean picking;
    private int page;
    private List<String> choices=List.of();
    private final List<AbstractWidget> popup=new ArrayList<>();
    private final List<Button> rows=new ArrayList<>();
    private EditBox search;
    private static Profile local;
    private static final List<String> history=new ArrayList<>();
    private static int chatVersion;
    private static boolean waiting;
    private static void resetChat(){
        chatVersion++;
        waiting=false;
        history.clear();
    }
    private static void display(String text){
        Minecraft.getInstance().gui.getChat().addMessage(Component.literal("[AI] "+text));
    }
    public static int chat(String message){
        var mc=Minecraft.getInstance();
        if(mc.player==null)return 0;
        if(message.isBlank()){display("/npcchat <message> or /npcchat clear");return 1;}
        if(message.equalsIgnoreCase("clear")){resetChat();display("Conversation reset.");return 1;}
        var address=Address.parse(message,true);
        if(address!=null){
            mc.player.connection.sendCommand(address.command());
            return 1;
        }
        if(waiting){display("Waiting for a reply.");return 0;}
        var profile=profiles.get("*");
        if(profile==null && mc.hasSingleplayerServer()){
            if(local==null){
                String token=LlmService.bridgeKey();
                if(!token.isBlank())local=new Profile("local",new AnthropicClient(LlmService.ASTRA_URL,LlmService.ASTRA,token,new LlmBudget(200000,6,6)),"",token);
            }
            profile=local;
        }
        if(profile==null){display("Enable an F8 provider for * first.");return 0;}
        final Profile selected=profile;
        var context=new ArrayList<>(history);
        if(!selected.persona.isBlank())context.addFirst("Personality: "+selected.persona);
        context.add("Player: "+message);
        int version=chatVersion;
        var connection=mc.getConnection();
        waiting=true;
        display("You: "+message);
        selected.client.ask(Request.conversation(mc.player.getUUID(),context))
            .orTimeout(90,java.util.concurrent.TimeUnit.SECONDS).whenComplete((result,error)->mc.execute(()->{
                if(version!=chatVersion || connection!=mc.getConnection())return;
                waiting=false;
                try{
                    if(error!=null || !"say".equals(result.get("action").getAsString()))throw new IllegalArgumentException();
                    String answer=result.get("text").getAsString().replaceAll("[\\p{Cntrl}§]"," ").strip();
                    if(answer.isBlank() || answer.length()>2000 || (!selected.secret.isBlank() && answer.contains(selected.secret)))throw new IllegalArgumentException();
                    history.add("Player: "+message);
                    history.add("Assistant: "+answer);
                    while(history.size()>8)history.removeFirst();
                    display(answer);
                }catch(RuntimeException invalid){display("No valid reply. Check F8, login and model access.");}
            }));
        return 1;
    }
    private PersonalProfiles store=PersonalProfiles.DEFAULTS;
    private String selectedName=PersonalProfiles.DEFAULT_NAME;
    private Button profileButton;
    private EditBox profileName,npc,url,model,key,persona,limit;
    private String status="";
    public PersonalScreen(){super(Component.literal("Personal NPC provider"));}
    public static void clear(){
        generation++;
        local=null;
        resetChat();
        profiles.clear();
    }
    private String enabledSummary(){
        if(profiles.isEmpty())return "None enabled";
        var parts=new ArrayList<String>();
        profiles.forEach((target,p)->parts.add(target+"="+p.profileName));
        return "Enabled: "+String.join(", ",parts);
    }
    private EditBox field(String label,String value,int row,int length){
        var box=new EditBox(font,width/2-52,52+row*20,Math.min(193,width/2+40),17,Component.literal(label));
        box.setMaxLength(length);
        box.setValue(value);
        return addRenderableWidget(box);
    }
    @Override protected void init(){
        int x=width/2-140;
        picking=false;popup.clear();rows.clear();
        store=PersonalProfiles.load(settingsFile());
        selectedName=store.selected().name();
        login=null;
        profileButton=addRenderableWidget(Button.builder(Component.literal(selectedName),b->{
            var list=store.profiles();
            if(list.isEmpty())return;
            int idx=0;
            for(int i=0;i<list.size();i++)if(list.get(i).name().equalsIgnoreCase(selectedName)){idx=i;break;}
            selectedName=list.get((idx+1)%list.size()).name();
            store=store.withActive(selectedName);
            loadSelectedProfile();
        }).bounds(x,6,112,18).build());
        addRenderableWidget(Button.builder(Component.literal("New"),b->{
            String name=nextProfileName("profile");
            store=store.upsert(new PersonalProfiles.Profile(name,"*",Providers.CUSTOM,"","","",50000));
            selectedName=name;
            loadSelectedProfile();
            saveProfilesOnly();
            status="Created profile "+name;
        }).bounds(x+115,6,36,18).build());
        addRenderableWidget(Button.builder(Component.literal("Copy"),b->{
            String src=selectedName;
            String name=nextProfileName(src+"-copy");
            store=store.duplicate(src,name);
            selectedName=store.selected().name();
            try{PersonalKeyStore.copy(configDir(),src,selectedName);}catch(java.io.IOException ignored){}
            loadSelectedProfile();
            saveProfilesOnly();
            status="Copied "+src+" -> "+selectedName;
        }).bounds(x+153,6,38,18).build());
        addRenderableWidget(Button.builder(Component.literal("Del"),b->{
            String doomed=selectedName;
            store=store.delete(doomed);
            selectedName=store.selected().name();
            try{PersonalKeyStore.remove(configDir(),doomed);}catch(java.io.IOException ignored){}
            loadSelectedProfile();
            saveProfilesOnly();
            status="Deleted "+doomed;
        }).bounds(x+193,6,34,18).build());
        addRenderableWidget(Button.builder(Component.literal("Save"),b->saveCurrentProfile()).bounds(x+229,6,51,18).build());

        providerButton=addRenderableWidget(Button.builder(Component.literal(provider.name()),b->{
            provider=Providers.values()[(provider.ordinal()+1)%Providers.values().length];
            selectProvider(false);
        }).bounds(x,28,120,18).build());
        signIn=addRenderableWidget(Button.builder(Component.literal("Sign in"),b->{
            if(provider==Providers.OPENAI || provider==Providers.CODEX){
                provider=Providers.CODEX;
                selectProvider(false);
                b.active=false;
                status="Checking ChatGPT login. Follow the browser prompt.";
                ModelCatalog.signIn().thenAccept(msg->Minecraft.getInstance().execute(()->{
                    if(provider==Providers.CODEX && signIn==b){b.active=true;status=msg;}
                }));
                return;
            }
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
        }).bounds(x+128,28,152,18).build());

        profileName=field("Profile",selectedName,0,32);
        npc=field("NPC","*",1,32);
        url=field("Endpoint",provider.endpoint,2,350);
        url.setEditable(false);
        model=field("Model","",3,120);
        key=field("API key","",4,512);
        key.setFormatter((s,i)->net.minecraft.util.FormattedCharSequence.forward("*".repeat(s.length()),Style.EMPTY));
        persona=field("Personality","",5,160);
        limit=field("Token budget","50000",6,8);
        model.setWidth(135);
        addRenderableWidget(Button.builder(Component.literal("Pick"),b->pick()).bounds(x+226,112,54,18).build());

        loadSelectedProfile();

        addRenderableWidget(Button.builder(Component.literal("Test"),b->configure(true)).bounds(x,194,48,18).build());
        addRenderableWidget(Button.builder(Component.literal("Enable"),b->configure(false)).bounds(x+52,194,56,18).build());
        addRenderableWidget(Button.builder(Component.literal("Clear all"),b->{clear();status="Disabled. Keys kept encrypted.";}).bounds(x+112,194,60,18).build());
        addRenderableWidget(Button.builder(Component.literal("Settings"),b->minecraft.setScreen(new SettingsScreen(this))).bounds(x+176,194,60,18).build());
        addRenderableWidget(Button.builder(Component.literal("Done"),b->onClose()).bounds(x+240,194,40,18).build());
    }
    private String nextProfileName(String base){
        String clean=PersonalProfiles.sanitizeName(base);
        if(store.find(clean).isEmpty())return clean;
        for(int i=2;i<1000;i++){
            String c=clean+"-"+i;
            if(store.find(c).isEmpty())return c;
        }
        return clean+"-"+System.currentTimeMillis();
    }
    private void loadSelectedProfile(){
        var saved=store.find(selectedName).orElse(store.selected());
        selectedName=saved.name();
        profileButton.setMessage(Component.literal(selectedName));
        provider=saved.provider();
        profileName.setValue(selectedName);
        npc.setValue(saved.npc());
        persona.setValue(saved.personality());
        limit.setValue(Integer.toString(saved.tokensPerDay()));
        selectProvider(true);
        url.setValue(saved.provider()==Providers.CUSTOM?saved.url():saved.provider().endpoint);
        url.moveCursorToStart(false);
        if(!saved.model().isEmpty())model.setValue(saved.model());
        model.moveCursorToStart(false);
        String storedKey=PersonalKeyStore.get(configDir(),selectedName);
        key.setValue(storedKey);
        key.moveCursorToStart(false);
        status=enabledSummary();
    }
    private void saveProfilesOnly(){
        try{store.save(settingsFile());}
        catch(java.io.IOException ignored){status="Could not save profiles";}
    }
    private void saveCurrentProfile(){
        try{
            String newName=PersonalProfiles.sanitizeName(profileName.getValue());
            String oldName=selectedName;
            String target=npc.getValue().trim().toLowerCase(Locale.ROOT);
            String endpoint=provider==Providers.CUSTOM?url.getValue().trim():provider.endpoint;
            String id=model.getValue().strip();
            int tokens=Integer.parseInt(limit.getValue());
            if(tokens<100 || tokens>1000000)throw new IllegalArgumentException();
            if(!oldName.equalsIgnoreCase(newName)){
                store=store.rename(oldName,newName);
                PersonalKeyStore.rename(configDir(),oldName,newName);
                selectedName=newName;
            }
            var updated=new PersonalProfiles.Profile(selectedName,target,provider,endpoint,id,persona.getValue(),tokens);
            store=store.upsert(updated);
            store.save(settingsFile());
            if(!provider.localAccount() && provider!=Providers.CODEX){
                PersonalKeyStore.put(configDir(),selectedName,key.getValue().strip());
            }
            profileButton.setMessage(Component.literal(selectedName));
            profileName.setValue(selectedName);
            status="Saved "+selectedName+" (key encrypted)";
        }catch(java.io.IOException | RuntimeException e){
            status="Check name, budget (100-1000000) and fields";
        }
    }
    static java.nio.file.Path configDir(){
        return net.neoforged.fml.loading.FMLPaths.CONFIGDIR.get();
    }
    static java.nio.file.Path settingsFile(){
        return configDir().resolve(PersonalSettings.FILE);
    }
    private void selectProvider(boolean keepKey){
            login=null;
            signIn.visible=provider.router() || provider.localAccount() || provider==Providers.OPENAI || provider==Providers.CODEX;
            signIn.active=true;
            signIn.setMessage(Component.literal(provider==Providers.OPENAI || provider==Providers.CODEX?"Sign in with OpenAI":provider.localAccount()?"Copy login command":"OpenRouter sign in"));
            key.setEditable(!provider.localAccount() && provider!=Providers.CODEX);
            url.setEditable(provider==Providers.CUSTOM);
            providerButton.setMessage(Component.literal(provider.name()));
            url.setValue(provider.endpoint);
            if(!keepKey)key.setValue("");
            model.setValue(provider==Providers.CODEX?LlmService.ASTRA:provider.localAccount()?"auto":
                provider==Providers.CLAUDE_ROUTER?"anthropic/":"");
            status=provider==Providers.CODEX?"Requires local Codex login and NPC bridge":"Enter the provider model ID";
            if(provider.localAccount())status="Run login in a terminal once. Leave API key blank.";
            if(provider==Providers.CLAUDE_ROUTER)status="Claude via OpenRouter credits. Enter full model ID.";
    }
    private void pick(){
        if(login!=null){status="Redeem the code first";return;}
        var selected=provider;
        var field=model;
        status="Loading models...";
        ModelCatalog.fetch(provider,url.getValue().strip(),key.getValue().strip()).thenAccept(ids->Minecraft.getInstance().execute(()->{
            if(minecraft.screen!=this || provider!=selected || field!=model || picking)return;
            if(ids.isEmpty()){status="No list available. Enter a model ID manually.";return;}
            choices=ids;
            picking=true;
            setFocused(null);
            children().forEach(w->{if(w instanceof AbstractWidget widget)widget.visible=false;});
            int x=width/2-140;
            search=field("Filter models","",0,100);
            popup.add(search);
            for(int i=0;i<5;i++){
                int row=i;
                var button=addRenderableWidget(Button.builder(Component.empty(),b->{
                    model.setValue(filtered().get(page*5+row));
                    model.setCursorPosition(0);
                    closePicker();
                }).bounds(x,60+22*i,280,20).build());
                popup.add(button);
                rows.add(button);
            }
            popup.add(addRenderableWidget(Button.builder(Component.literal("Previous"),b->{if(page>0)page--;refresh();}).bounds(x,174,90,20).build()));
            popup.add(addRenderableWidget(Button.builder(Component.literal("Next"),b->{if((page+1)*5<filtered().size())page++;refresh();}).bounds(x+95,174,90,20).build()));
            popup.add(addRenderableWidget(Button.builder(Component.literal("Cancel"),b->closePicker()).bounds(x+190,174,90,20).build()));
            search.setResponder(value->{page=0;refresh();});
            setFocused(search);
            page=0;
            refresh();
        }));
    }
    private List<String> filtered(){
        String filter=search.getValue().toLowerCase(Locale.ROOT);
        return choices.stream().filter(s->s.toLowerCase(Locale.ROOT).contains(filter)).toList();
    }
    private void refresh(){
        var list=filtered();
        for(int i=0;i<rows.size();i++){
            var b=rows.get(i);
            int index=page*5+i;
            b.visible=index<list.size();
            if(b.visible)b.setMessage(Component.literal(list.get(index)));
        }
        status="Page "+(page+1)+" of "+Math.max(1,(list.size()+4)/5)+" · "+list.size()+" models";
    }
    private void closePicker(){
        picking=false;
        setFocused(null);
        popup.forEach(this::removeWidget);
        popup.clear();
        rows.clear();
        children().forEach(w->{if(w instanceof AbstractWidget widget)widget.visible=true;});
        signIn.visible=provider.router() || provider.localAccount() || provider==Providers.OPENAI || provider==Providers.CODEX;
        status="Test or enable your model";
    }
    @Override public void onClose(){if(picking)closePicker();else super.onClose();}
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
                if(secret.isEmpty() || !id.matches("gpt-[a-zA-Z0-9.-]+")) throw new IllegalArgumentException();
            }
            int tokens=Integer.parseInt(limit.getValue());
            if(tokens<100 || tokens>1000000) throw new IllegalArgumentException();
            var budget=new LlmBudget(tokens,6,6);
            LlmClient client=provider.localAccount()?new AccountClient(provider,id,budget):new AnthropicClient(Providers.inferenceEndpoint(endpoint),id,secret,budget);
            if(test){
                status="Testing...";
                var uuid=minecraft.player.getUUID();
                client.ask(new Request(uuid,uuid,"Tester","Idle",0,0,0,20,Map.of(),List.of(),List.of("Stay here"),List.of(),null))
                    .whenComplete((v,e)->Minecraft.getInstance().execute(()->status=e==null && v.has("action")?"Connected":"Test failed"));
                return;
            }
            String pName=PersonalProfiles.sanitizeName(profileName.getValue());
            String oldName=selectedName;
            if(!oldName.equalsIgnoreCase(pName)){
                store=store.rename(oldName,pName);
                try{PersonalKeyStore.rename(configDir(),oldName,pName);}catch(java.io.IOException ignored){}
                selectedName=pName;
                profileButton.setMessage(Component.literal(selectedName));
                profileName.setValue(selectedName);
            }
            if(name.equals("*"))resetChat();
            profiles.put(name,new Profile(selectedName,client,persona.getValue(),secret));
            try{
                store=store.upsert(new PersonalProfiles.Profile(selectedName,name,provider,endpoint,id,persona.getValue(),tokens));
                store.save(settingsFile());
                if(!provider.localAccount() && provider!=Providers.CODEX){
                    PersonalKeyStore.put(configDir(),selectedName,secret);
                }
                status=enabledSummary();
            }catch(java.io.IOException unsaved){status="Enabled "+selectedName+" for "+name+", but save failed";}
        }catch(RuntimeException invalid){status=provider.localAccount()?"Check login helper, model and budget":"Check model, endpoint, budget and credentials";}
    }
    @Override public void render(GuiGraphics g,int x,int y,float delta){
        super.render(g,x,y,delta);
        if(picking){
            g.drawCenteredString(font,provider.name()+" models",width/2,15,0xffffff);
            g.drawString(font,"Filter",width/2-140,56,0xffffff);
            g.drawCenteredString(font,status,width/2,202,0xffffff);
            return;
        }
        String[] labels={"Profile","NPC or *","Endpoint","Model ID","API key","Personality","Tokens/day"};
        for(int i=0;i<labels.length;i++) g.drawString(font,labels[i],width/2-140,56+i*20,0xffffff);
        g.drawCenteredString(font,status,width/2,216,0xffffff);
        g.drawCenteredString(font,"Enable only on trusted servers. Keys encrypted locally; requests can cost money.",width/2,228,0xffcc88);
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
