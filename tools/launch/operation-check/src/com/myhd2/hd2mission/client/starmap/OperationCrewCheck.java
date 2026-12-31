package com.myhd2.hd2mission.client.starmap;

import com.myhd2.hd2mission.starmap.*;
import com.myhd2.hd2mission.launch.*;
import com.myhd2.hd2mission.field.FieldKit;
import com.myhd2.hd2mission.network.LaunchPayload;
import com.myhd2.hd2mission.network.StarMapInputPayload;
import com.myhd2.hd2core.mission.MissionWorldLayout;
import com.myhd2.hd2game.mission.BasaltSurvey;
import com.myhd2.hd2game.mission.WorkerLayoutProbe;
import com.myhd2.hd2proxy.mission.LaunchTicket;
import io.netty.buffer.Unpooled;
import net.minecraft.network.FriendlyByteBuf;
import java.nio.charset.StandardCharsets;
import java.util.*;
import static com.myhd2.hd2mission.starmap.StarSession.*;
import com.myhd2.hd2protocol.OperationBinding;

/**
 * In-process proof for the M01 trial. Uses the real card selection, NeoForge codecs, survey,
 * plugin ticket parsers and Worker admission. Six synthetic personal-directory rows stand in
 * for the Proxy's DB. No world is created and the game thread and network are not simulated.
 */
public final class OperationCrewCheck {
    private static int checks,serial,peakBundle;
    private static long now=10;
    private static final String[] POINTS={"cinder_rift","cinder_shelf","cinder_basin","flare_ridge","flare_caldera","flare_breach"};
    private static final List<String> SLOTS=List.of("hd2weapons:orbital_380mm_he_barrage","hd2weapons:orbital_napalm_barrage",
            "hd2weapons:orbital_precision_strike","hd2weapons:support_railgun");
    private static final Equipment GEAR=new Equipment("p:"+"a".repeat(62),"p:"+"b".repeat(62));
    private static final Map<UUID,byte[]> PREVIEWS=new HashMap<>();
    private static final FieldKit.Rules RULES=new FieldKit.Rules(true,2,2,4,2,4,1,true);
    private static StarCatalog catalog;

    private static UUID id(int kind,int n){return new UUID((long)kind<<32|19,n+1);}
    private static UUID issue(){serial++;return id(700+serial,serial);}
    private static void check(boolean ok,String why){if(!ok)throw new AssertionError(why+" at "+checks);checks++;}
    private static void rejects(Runnable action){
        try{action.run();throw new AssertionError("accepted invalid dispatch");}
        catch(IllegalArgumentException ok){checks++;}
    }

    /** Each guest must consent to leave a distinct 2/3 operation. */
    private static StarSession visit(int player,int active) {
        StringBuilder b=new StringBuilder("1");
        for(int p=0;p<POINTS.length;p++){
            int base=100*player+p*10;
            b.append('~').append(POINTS[p]).append('|').append(id(33,base));
            b.append(active==p?"|7|3|3|1":"|1|0|0|0");
            b.append("|10|9|12|15|").append(id(33,base+1)).append('|').append(id(33,base+2)).append('|')
                .append(id(33,base+3)).append("|M01|M01|M01");
        }
        var s=new StarSession(new StarVisit("hd2deck_r31_"+(player+1),id(4,player),issue(),true),catalog);
        check(s.publish(b.toString()) && s.directoryReady(),"directory");
        return s;
    }

    private static Reply command(StarSession s,int action,SectorView target,int slot,boolean confirm) {
        var msg=new StarMapInputPayload(action,s.visit().id(),s.activeSession(),catalog.version(),
            target==null?"":target.planetId(),target==null?"":target.missionId(),issue(),
            target==null?NONE:target.id(),target==null?0:target.revision(),slot,confirm);
        FriendlyByteBuf buf=new FriendlyByteBuf(Unpooled.buffer());
        try{
            StarMapInputPayload.CODEC.encode(buf,msg);
            var decoded=StarMapInputPayload.CODEC.decode(buf);
            check(decoded.equals(msg) && buf.readableBytes()==0,"sector c2s");
            return s.handle(new Request(decoded.action(),decoded.visitId(),decoded.sessionId(),decoded.version(),decoded.planetId(),
                decoded.missionId(),decoded.requestId(),decoded.sectorId(),decoded.sectorRevision(),decoded.slot(),decoded.switchConfirmed()),now++,true);
        } finally {buf.release();}
    }

    private static SectorView detail(StarSession s, int place, int selection, boolean follower) {
        int required=follower?selection:-1;
        var summary=s.sectors().get(place);
        check(summary.requiredSlot()==required,"required slot");
        var card=new SectorChoice(catalog.planet(summary.planetId()).mission(summary.missionId()),summary,NONE,-1);
        card.globe.advance(SectorGlobe.IN_MS+1);
        check(command(s,OPEN,null,-1,false).kind()==OPENED,"open");
        var start=command(s,DETAIL,summary,-1,false);
        check(start.kind()==SNAPSHOT && card.refresh(s.sectors().get(place)) && card.loaded() && !card.prepared(),"pending");
        check(!card.activate(SectorChoice.CHOOSE),"cannot choose before preview");
        var msg=new StringBuilder(s.previewKey());
        for(var item:card.view().slots()) {
            byte[] bytes=PREVIEWS.computeIfAbsent(item.id(),BasaltSurvey::preview);
            check(MissionPreview.read(bytes)!=null,"public map");
            msg.append('~').append(Base64.getEncoder().encodeToString(bytes));
        }
        check(s.publishPreview("stale"+msg,now++)==null,"stale preview");
        var result=s.publishPreview(msg.toString(),now++);
        check(result.requestId().equals(start.requestId()) && card.refresh(s.sectors().get(place)) && card.prepared(),"prepared");
        if(follower){
            int wrong=(selection+2)%3;
            card.hover(wrong);
            check(!card.activate(wrong) && !card.warning(),"follower hover cannot grant another slot");
            check(command(s,CONFIRM,summary,wrong,true).kind()==REJECTED,"forged slot");
        }
        card.hover(selection);
        check(!card.activate(SectorChoice.CHOOSE) && card.warning(),"consent required");
        card.hover((selection+1)%3);
        check(card.detail()==selection,"modal binding");
        check(!card.activate(SectorChoice.CANCEL) && !card.warning(),"cancel prompt");
        check(!s.validSelection(),"cancel keeps unbound");
        check(!card.activate(selection) && card.warning(),"offer again");
        card.cycle(1);
        check(card.accept() && card.activate(SectorChoice.SWITCH),"accept prompt");
        check(command(s,CONFIRM,summary,selection,false).kind()==REJECTED,"no borrowed consent");
        check(command(s,CONFIRM,summary,selection,true).kind()==ACCEPTED,"selected");
        check(s.validSelection() && s.selection().operation().slot()==selection,"authoritative");
        return card.view();
    }

    /** Compare both the transmitted coordinates and all redacted preview elevations. */
    private static SurveyGrid survey(UUID token,SectorView.Slot slot,OperationBinding operation) {
        byte[] data=BasaltSurvey.sample(token,operation.layoutId());
        FriendlyByteBuf buffer=new FriendlyByteBuf(Unpooled.buffer());
        try {
            LaunchPayload.Grid.CODEC.encode(buffer,new LaunchPayload.Grid(data));
            var grid=LaunchPayload.Grid.CODEC.decode(buffer);
            check(grid.valid() && grid.layoutId().equals(slot.id()) && grid.token().equals(token),"survey identity");
            check(buffer.readableBytes()==0 && Arrays.equals(grid.data(),data),"survey wire");
        } finally {buffer.release();}
        var parsed=SurveyGrid.read(data);
        check(parsed.markers().stream().filter(m->m.kind()==1).count()==3,"known A B C");
        check(parsed.markers().stream().filter(m->m.kind()==0).count()==2,"anonymous");
        check(parsed.markers().stream().filter(m->m.kind()==2).count()==1,"evac");
        byte[] preview=slot.preview();
        check(Arrays.equals(preview,576,preview.length,data,68,parsed.offset()),"same markers");
        for(int y=0;y<24;y++)for(int x=0;x<24;x++){
            int u=(x*2+1)*512/48,v=(y*2+1)*512/48;
            check(preview[24*y+x]==data[parsed.offset()+2*(v*512+u)],"same redacted raster");
        }
        return parsed;
    }

    private static LaunchManifest prepare(StarSession session,UUID token,int i,int owner,String digest) {
        var intent=session.selection();
        String bonus=i==owner?DeckParty.VITALITY:null;
        var r=new ReadyWindow();
        r.press(1,SLOTS,GEAR,"impact",bonus);
        r.undo(500);
        check(r.take(501)==null,"undo");
        r.press(502,SLOTS,GEAR,"impact",bonus);
        var selection=r.take(1002);
        var msg=new LaunchPayload(LaunchPayload.READY,session.visit().id(),intent.revision(),i,token,selection.slots(),
                i-8,32,selection.equipment().primary(),selection.equipment().secondary(),selection.grenade(),selection.boosterId(),0);
        FriendlyByteBuf b=new FriendlyByteBuf(Unpooled.buffer());
        try{
            LaunchPayload.CODEC.encode(b,msg);
            var decoded=LaunchPayload.CODEC.decode(b);
            check(decoded.equals(msg) && b.readableBytes()==0,"ready payload");
            return new LaunchManifest(decoded.token(),session.visit().owner(),decoded.visit(),intent.planetId(),intent.missionId(),
                    i,decoded.slots(),new LaunchManifest.Drop(decoded.x(),decoded.z()),new Equipment(decoded.primary(),decoded.secondary()),
                    decoded.grenade(),decoded.boosterId(),intent.operation().withDigest(digest));
        } finally {b.release();}
    }

    private static void drive(int point,int chosen,int count,int owner) {
        var party=new DeckParty();
        StarSession[] people=new StarSession[count];
        UUID[] tokens=new UUID[count];
        for(int i=0;i<count;i++){
            people[i]=visit(i,(point+1+i)%6);
            if(i>0){
                check(party.invite(id(4,0),id(4,i),i*60),"invite");
                check(party.accept(id(4,i),i*60+1),"accept");
            }
        }
        var captain=people[0];
        var display=detail(captain,point,chosen,false);
        var slot=display.slots().get(chosen);
        var target=captain.selection();
        var voyage=OrbitState.DEFAULT_EARTH.startVoyage(catalog,target.planetId(),target.missionId(),target.revision(),1,null);
        check(!voyage.arrivedForSelection(target,1) && voyage.arrivedForSelection(target,60000),"arrival gate");
        check(command(captain,OPEN,null,-1,false).kind()==OPENED,"reopen");
        check(command(captain,CANCEL,null,-1,false).kind()==ACCEPTED,"cancel");
        check(!voyage.arrivedForSelection(captain.selection(),60000),"no stale permit");
        check(!voyage.withoutSessionPermission().arrivedForSelection(target,60000),"orbit restored no authority");
        check(command(captain,CLOSE,null,-1,false).kind()==CLOSED,"close");
        detail(captain,point,chosen,false);
        check(!voyage.arrivedForSelection(captain.selection(),60000),"same mission needs new permit");
        for(int i=0;i<count;i++){
            tokens[i]=issue();
            if(i>0){
                var member=people[i];
                check(member.follow(captain.selectedSector(),captain.selection(),now++)!=null && member.needsConfirmation(),"confirm own");
                detail(member,0,chosen,true);
                check(member.selection().operation().sameMission(captain.selection().operation()),"common slot");
            }
            var selected=people[i].selection();
            var orbit=OrbitState.DEFAULT_EARTH.startVoyage(catalog,selected.planetId(),selected.missionId(),
                    selected.revision(),60001,null);
            check(orbit.arrivedForSelection(selected,120000),"replacement selection arrived");
            party.board(id(4,i),tokens[i]);
        }
        for(int i=0;owner>=0 && i<count;i++){
            int at=(i+owner)%count;
            check(party.edit(id(4,at),tokens[at],1,SLOTS,DeckParty.VITALITY)==
                    (i==0?DeckParty.Edit.ACCEPTED:DeckParty.Edit.TAKEN),"first wins");
        }

        var ready=new ArrayList<LaunchManifest>();
        SurveyGrid first=null;
        long start=System.nanoTime();
        for(int i=0;i<count;i++){
            var session=people[i];
            var survey=survey(tokens[i],slot,session.selection().operation());
            if(i==0)first=survey;
            else check(survey.digest().equals(first.digest()),"same team survey");
            var row=prepare(session,tokens[i],i,owner,survey.digest());
            ready.add(row);
            if(i>0)check(party.submit(row),"follower ready");
        }

        String digest=Objects.requireNonNull(first).digest();
        String wire=DeckParty.bundle(party.assemble(ready.getFirst()));
        peakBundle=Math.max(peakBundle,wire.length());
        var game=com.myhd2.hd2game.mission.LaunchManifest.parse(wire);
        var proxy=new LaunchTicket(game.raw(),0);
        check(proxy.members().equals(party.members(captain.visit().owner())),"same crew");
        check(proxy.operation().layoutDigest().equals(digest) && game.operation().layoutDigest().equals(digest),"three layers");
        check(!proxy.claimTransfer(7_999_999_999L,true),"shot gate");
        check(proxy.claimTransfer(8_000_000_000L,true) && !proxy.claimTransfer(8_000_000_001L,true),"once");
        check(proxy.activate() && !proxy.activate(),"activate once");
        check(!LaunchTicket.recovered(wire).claimTransfer(9_000_000_000L,true),"recovery no replay");

        String layoutJson=WorkerLayoutProbe.json(proxy.id(),proxy.operation().layoutId());
        var layout=MissionWorldLayout.decode("mission_"+proxy.id().toString().substring(0,8),proxy.id()+"/"+proxy.player(),layoutJson);
        check(layout.operation().digest().equals(digest),"preview vs worker");
        check(layout.objectives().size()==6 && "D".equals(layout.objectives().get(3).slotId()),"objectives");
        rejects(()->MissionWorldLayout.decode("mission_deadbeef",proxy.id()+"/"+proxy.player(),layoutJson));
        var hidden=layout.objectives().get(3).anchor();
        check(first.markers().stream().noneMatch(m->m.x()==hidden.getX() && m.z()==hidden.getZ()),"hidden D");

        party.disband(captain.visit().owner());
        for(int i=0;i<count;i++){
            UUID pilot=id(4,i);
            var binding=proxy.operation(pilot);
            check(binding.previousId().equals(people[i].selection().operation().previousId()),"individual consent");
            var issued=LaunchManifest.operationMember(wire,layout.missionId(),layout.owner(),pilot,layout.operation().layoutId(),
                    layout.operation().template(),layout.operation().version(),layout.operation().digest());
            check(issued!=null && Objects.equals(issued.boosterId(),owner==i?DeckParty.VITALITY:null),"individual booster");
            check(issued.slots().equals(SLOTS) && issued.equipment().equals(GEAR),"four slots and independent kit");
            var kit=new FieldKit(RULES,LaunchManifest.teamBooster(wire,proxy.id(),pilot));
            check(kit.incoming(100,0)==(owner>=0?90f:100f),"team damage");
            kit.request(1,1,2,FieldKit.Block.FREE);
            kit.tick(4,FieldKit.Block.FREE,50);
            float finalDamage=kit.incoming(100,4);
            check(finalDamage==(owner>=0?58.5f:65f),"stim and team: got "+finalDamage);
            kit.detach();
            kit.died();
            check(kit.reinforced(issue()),"fresh pod");
            check(kit.incoming(100,20)==(owner>=0?90f:100f) && party.draft(pilot)==null,"reinforce and release");
        }
        check(LaunchManifest.teamBooster(wire,proxy.id(),issue())==null,"outsider");
        String invalid=count>1 ? wire.replaceFirst("[|]2[|]-[|]","|2|vitality|")
                : wire.replaceFirst("[|]2[|](?:-|vitality)[|]","|2|unknown|");
        check(LaunchManifest.read(invalid,proxy.id(),proxy.player())==null,"bad worker roster");
        rejects(()->com.myhd2.hd2game.mission.LaunchManifest.parse(invalid));
        rejects(()->new LaunchTicket(invalid,0));
        System.out.printf(Locale.ROOT,
                "point=%s slot=%d crew=%d vitality=%s bytes=%d markers=%d hiddenD=true digest=%s time=%.1fms%n",
                POINTS[point],chosen+1,count,owner<0?"off":"P"+(owner+1),wire.length(),first.markers().size(),
                digest.substring(0,16),(System.nanoTime()-start)*1e-6);
    }

    public static void main(String[] args) throws Exception {
        try(var in=OperationCrewCheck.class.getResourceAsStream("/data/hd2mission/starmap/catalog.json")) {
            catalog=StarCatalog.parse(new String(Objects.requireNonNull(in).readAllBytes(),StandardCharsets.UTF_8));
        }
        for(int p=0;p<POINTS.length;p++) {
            for(int slot=0;slot<3;slot++) {
                drive(p,slot,1,(p+slot)%2==0?0:-1);
                drive(p,slot,4,(p+slot)%4);
            }
        }
        check(PREVIEWS.size()==18,"unique trial layouts");
        PREVIEWS.clear();
        System.out.println("SIM VERIFIED M01: 6 sectors, 18 layouts, 36 launches, 90 crew entries, "
                +checks+" checks, peak manifest "+peakBundle+" B");
    }
}
