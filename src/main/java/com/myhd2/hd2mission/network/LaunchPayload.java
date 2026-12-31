package com.myhd2.hd2mission.network;

import com.myhd2.hd2mission.HD2Mission;
import com.myhd2.hd2mission.armory.Outfit;
import com.myhd2.hd2mission.launch.DeckParty;
import com.myhd2.hd2mission.launch.Equipment;
import com.myhd2.hd2mission.launch.LaunchManifest;
import com.myhd2.hd2mission.launch.SurveyGrid;
import com.myhd2.hd2mission.server.LaunchServer;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.event.lifecycle.FMLClientSetupEvent;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import java.util.*;
import java.util.function.Consumer;

public record LaunchPayload(int action, UUID visit, long revision, int bay, UUID token, List<String> slots,int x,int z,
                            String primary, String secondary, String grenade, String boosterId, int editId)
        implements CustomPacketPayload {
    public static final int ENTER=0, CANCEL=1, READY=2, WORLD_LOADED=3, RESELECT=4, EDIT=5, UNREADY=6;
    public LaunchPayload(int action,UUID visit,long revision,int bay,UUID token,List<String> slots,int x,int z,
                         String primary,String secondary,String grenade) {
        this(action,visit,revision,bay,token,slots,x,z,primary,secondary,grenade,null,0);
    }
    public LaunchPayload {
        slots=List.copyOf(slots);
        if (slots.size()!=4 || action<0 || action>UNREADY || bay<0 || bay>=4
                || (action==EDIT ? editId<=0 : editId!=0)
                || boosterId!=null && (action!=EDIT && action!=READY || !DeckParty.VITALITY.equals(boosterId)))
            throw new IllegalArgumentException("invalid loadout intent");
    }
    private static String readBooster(FriendlyByteBuf b) {
        return switch (b.readUnsignedByte()) {
            case 0 -> null;
            case 1 -> DeckParty.VITALITY;
            default -> throw new IllegalArgumentException("unknown booster");
        };
    }
    /** Only the two grenade tokens or an empty field for actions that carry no kit. */
    public static final int GRENADE_MAX = 16;
    public static final Type<LaunchPayload> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath("hd2mission","launch_input"));
    public static final StreamCodec<FriendlyByteBuf,LaunchPayload> CODEC = StreamCodec.of((b,p) -> {
        b.writeByte(p.action).writeUUID(p.visit).writeLong(p.revision).writeByte(p.bay).writeUUID(p.token);
        if (p.slots.size()!=4) throw new IllegalArgumentException("four slots required");
        for(String s : p.slots) b.writeUtf(s,64);
        b.writeShort(p.x).writeShort(p.z);
        b.writeUtf(p.primary,Equipment.MAX_ID);
        b.writeUtf(p.secondary,Equipment.MAX_ID);
        b.writeUtf(p.grenade,GRENADE_MAX);
        b.writeByte(p.boosterId==null?0:1).writeVarInt(p.editId);
    }, b -> new LaunchPayload(b.readUnsignedByte(), b.readUUID(), b.readLong(), b.readUnsignedByte(),
            b.readUUID(), List.of(b.readUtf(64), b.readUtf(64), b.readUtf(64), b.readUtf(64)),b.readShort(),b.readShort(),
            b.readUtf(Equipment.MAX_ID), b.readUtf(Equipment.MAX_ID), b.readUtf(GRENADE_MAX),readBooster(b),b.readVarInt()));
    public Type<LaunchPayload> type() { return TYPE; }

    public record State(int action, UUID visit, UUID token, int bay, int mask, String reason,
                        List<Equipment.Choice> choices) implements CustomPacketPayload {
        public static final int BOARD=0, EXIT=1, FLY=2, DENY=3, RESELECT=4, WAIT=5;
        public State {
            if ((mask >>> LaunchManifest.OPTIONS.size())!=0) throw new IllegalArgumentException("loadout mask");
            choices=List.copyOf(choices);
        }
        public static final Type<State> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath("hd2mission","launch_state"));
        public static final StreamCodec<FriendlyByteBuf,State> CODEC = StreamCodec.of((b,p) -> {
            b.writeByte(p.action).writeUUID(p.visit).writeUUID(p.token).writeByte(p.bay).writeVarInt(p.mask);
            b.writeUtf(p.reason,160);
            b.writeCollection(p.choices, (buf,item) -> {
                buf.writeUtf(item.id(),Equipment.MAX_ID);
                buf.writeUtf(item.label(),Equipment.MAX_LABEL);
                buf.writeBoolean(item.primary());
            });
        }, b -> new State(b.readUnsignedByte(), b.readUUID(), b.readUUID(), b.readUnsignedByte(),
                b.readVarInt(), b.readUtf(160), readChoices(b)));

        static List<Equipment.Choice> readChoices(FriendlyByteBuf buf) {
            int n = buf.readVarInt();
            if (n < 0 || n > Equipment.MAX_CHOICES) throw new IllegalArgumentException("equipment count");
            var choices = new ArrayList<Equipment.Choice>(n);
            for (int i=0; i<n; i++) {
                String id = buf.readUtf(Equipment.MAX_ID);
                if (!Equipment.validId(id)) throw new IllegalArgumentException("equipment id");
                choices.add(new Equipment.Choice(id,buf.readUtf(Equipment.MAX_LABEL),buf.readBoolean()));
            }
            return List.copyOf(choices);
        }
        public Type<State> type() { return TYPE; }
    }

    /** Read-only, per-recipient snapshot. Crew order follows the leader's roster, not private bay indices. */
    public record Crew(UUID visit,UUID token,int ack,String reason,String template,List<Pilot> pilots)
            implements CustomPacketPayload {
        public record Pilot(UUID id,String name,int experience,Outfit outfit,boolean boarded,boolean ready,
                            List<String> slots,String boosterId) {
            public Pilot {
                slots=List.copyOf(slots);
                if(name.isBlank() || name.length()>16 || experience<0 || !LaunchManifest.valid(slots,LaunchManifest.OPTIONS)
                        || boosterId!=null && !DeckParty.VITALITY.equals(boosterId)
                        || !boarded && (ready || boosterId!=null || !slots.equals(LaunchManifest.BLANK)))
                    throw new IllegalArgumentException("crew pilot");
            }
        }
        public Crew {
            pilots=List.copyOf(pilots);
            if(ack<0 || reason.length()>96 || !template.isEmpty() && !template.matches("M(0[1-9]|10)")
                    || pilots.isEmpty() || pilots.size()>4
                    || pilots.stream().map(Pilot::id).distinct().count()!=pilots.size()
                    || pilots.stream().filter(p->p.boosterId!=null).count()>1)
                throw new IllegalArgumentException("crew snapshot");
        }
        public Pilot owner() {
            for(var p:pilots)if(p.boosterId!=null)return p;
            return null;
        }
        public int index(UUID player) {
            for(int i=0;i<pilots.size();i++)if(pilots.get(i).id.equals(player))return i;
            return -1;
        }
        public static final Type<Crew> TYPE=new Type<>(ResourceLocation.fromNamespaceAndPath("hd2mission","launch_crew"));
        public static final StreamCodec<FriendlyByteBuf,Crew> CODEC=StreamCodec.of((b,c)->{
            b.writeUUID(c.visit).writeUUID(c.token).writeVarInt(c.ack).writeUtf(c.reason,96).writeUtf(c.template,3);
            b.writeByte(c.pilots.size());
            for(var p:c.pilots) {
                b.writeUUID(p.id).writeUtf(p.name,16).writeVarInt(p.experience);
                b.writeUtf(p.outfit==null?"":p.outfit.encode(),Outfit.MAX_RAW);
                b.writeBoolean(p.boarded).writeBoolean(p.ready);
                for(String slot:p.slots)b.writeByte(1+LaunchManifest.OPTIONS.indexOf(slot));
                b.writeByte(p.boosterId==null?0:1);
            }
        },b->{
            UUID visit=b.readUUID(), token=b.readUUID();
            int ack=b.readVarInt();
            String reason=b.readUtf(96), template=b.readUtf(3);
            int count=b.readUnsignedByte();
            if(count<1 || count>4)throw new IllegalArgumentException("crew size");
            var pilots=new ArrayList<Pilot>(count);
            for(int i=0;i<count;i++) {
                UUID id=b.readUUID();
                String name=b.readUtf(16);
                int experience=b.readVarInt();
                String raw=b.readUtf(Outfit.MAX_RAW);
                var outfit=Outfit.read(raw);
                if(!raw.isEmpty() && outfit==null)throw new IllegalArgumentException("crew outfit");
                boolean boarded=b.readBoolean(),ready=b.readBoolean();
                var slots=new ArrayList<String>(4);
                for(int k=0;k<4;k++) {
                    int value=b.readUnsignedByte();
                    if(value>LaunchManifest.OPTIONS.size())throw new IllegalArgumentException("crew stratagem");
                    slots.add(value==0?LaunchManifest.EMPTY:LaunchManifest.OPTIONS.get(value-1));
                }
                pilots.add(new Pilot(id,name,experience,outfit,boarded,ready,slots,readBooster(b)));
            }
            return new Crew(visit,token,ack,reason,template,pilots);
        });
        public Type<Crew> type(){return TYPE;}
    }

    public record Grid(byte[] data) implements CustomPacketPayload {
        public static final int LENGTH = 32 + 512*512*2;
        public static final Type<Grid> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath("hd2mission","launch_grid"));
        public static final StreamCodec<FriendlyByteBuf,Grid> CODEC = StreamCodec.of(
                (b,p) -> b.writeByteArray(GridCompression.compress(p.data)),
                b -> new Grid(GridCompression.decompress(b.readByteArray(GridCompression.MAX_WIRE))));
        public boolean valid() { return SurveyGrid.read(data)!=null; }
        public UUID layoutId() { return Objects.requireNonNull(SurveyGrid.read(data)).layoutId(); }
        public String layoutDigest() { return Objects.requireNonNull(SurveyGrid.read(data)).digest(); }
        public UUID token() {
            var b=java.nio.ByteBuffer.wrap(data);
            return new UUID(b.getLong(),b.getLong());
        }
        public Type<Grid> type() { return TYPE; }
    }
    /** Read-only slot classification for already synchronized stacks on the Worker. */
    public record Catalog(String world,List<Entry> entries) implements CustomPacketPayload {
        public record Entry(String id,String label,int slot) {}
        public static final Type<Catalog> TYPE=new Type<>(ResourceLocation.fromNamespaceAndPath("hd2mission","weapon_catalog"));
        public static final StreamCodec<FriendlyByteBuf,Catalog> CODEC=StreamCodec.of((b,c)-> {
            b.writeUtf(c.world(),128);
            b.writeCollection(c.entries(),(buf,item)->{
                buf.writeUtf(item.id(),Equipment.MAX_ID);
                buf.writeUtf(item.label(),Equipment.MAX_LABEL);
                buf.writeByte(item.slot());
            });
        }, b -> {
            String world=b.readUtf(128);
            int size=b.readVarInt();
            if(size<0 || size>Equipment.MAX_CHOICES)throw new IllegalArgumentException("catalogue count");
            var entries=new ArrayList<Entry>(size);
            for(int i=0;i<size;i++) {
                var item=new Entry(b.readUtf(Equipment.MAX_ID),b.readUtf(Equipment.MAX_LABEL),b.readUnsignedByte());
                if(item.slot()>3 || !Equipment.validId(item.id()))throw new IllegalArgumentException("catalogue entry");
                entries.add(item);
            }
            return new Catalog(world,List.copyOf(entries));
        });
        public Type<Catalog> type(){return TYPE;}
    }

    /** Shared Destroyer boarding & launch phase broadcast to all crew on the ship. */
    public record DeckSync(UUID visit, int phase, long countdownRemainingMs, int activeBaysMask,
                           int squadCount, List<BaySlot> bays) implements CustomPacketPayload {
        public static final int PHASE_IDLE = 0, PHASE_COUNTDOWN = 1, PHASE_DROP_SELECT = 2,
                PHASE_LOADOUT = 3, PHASE_LAUNCHING = 4;
        public record BaySlot(int bay, UUID playerId, String name, Outfit outfit, long elapsedMs, boolean forced) {}
        public static final Type<DeckSync> TYPE =
                new Type<>(ResourceLocation.fromNamespaceAndPath("hd2mission", "launch_deck_sync"));
        public static final StreamCodec<FriendlyByteBuf, DeckSync> CODEC = StreamCodec.of((b, d) -> {
            b.writeUUID(d.visit).writeByte(d.phase).writeVarLong(Math.max(0L, d.countdownRemainingMs))
                    .writeByte(d.activeBaysMask & 0xF).writeByte(Math.clamp(d.squadCount, 0, 4));
            b.writeByte(d.bays.size());
            for (var s : d.bays) {
                b.writeByte(s.bay).writeUUID(s.playerId).writeUtf(s.name, 24)
                        .writeUtf(s.outfit == null ? "" : s.outfit.encode(), Outfit.MAX_RAW)
                        .writeVarLong(Math.max(0L, s.elapsedMs)).writeBoolean(s.forced);
            }
        }, b -> {
            UUID visit = b.readUUID();
            int phase = Math.clamp(b.readUnsignedByte(), 0, PHASE_LAUNCHING);
            long rem = Math.max(0L, b.readVarLong());
            int mask = b.readUnsignedByte() & 0xF;
            int count = Math.clamp(b.readUnsignedByte(), 0, 4);
            int n = Math.clamp(b.readUnsignedByte(), 0, 4);
            var bays = new ArrayList<BaySlot>(n);
            for (int i = 0; i < n; i++) {
                int bay = Math.clamp(b.readUnsignedByte(), 0, 3);
                UUID pid = b.readUUID();
                String name = b.readUtf(24);
                String rawOutfit = b.readUtf(Outfit.MAX_RAW);
                Outfit outfit = rawOutfit.isEmpty() ? null : Outfit.read(rawOutfit);
                long elapsed = Math.max(0L, b.readVarLong());
                boolean forced = b.readBoolean();
                bays.add(new BaySlot(bay, pid, name, outfit, elapsed, forced));
            }
            return new DeckSync(visit, phase, rem, mask, count, List.copyOf(bays));
        });
        @Override public Type<DeckSync> type() { return TYPE; }
    }

    /** Client -> Server live drop cursor hover, guest recommendation, host confirm, or host reselect. */
    public record DropInput(int action, UUID visit, UUID token, int x, int z) implements CustomPacketPayload {
        public static final int HOVER = 0, RECOMMEND = 1, CLEAR_RECOMMEND = 2, CONFIRM = 3, RESELECT = 4;
        public static final Type<DropInput> TYPE =
                new Type<>(ResourceLocation.fromNamespaceAndPath("hd2mission", "launch_drop_input"));
        public static final StreamCodec<FriendlyByteBuf, DropInput> CODEC = StreamCodec.of(
                (b, p) -> b.writeByte(p.action).writeUUID(p.visit).writeUUID(p.token).writeShort(p.x).writeShort(p.z),
                b -> new DropInput(Math.clamp(b.readUnsignedByte(), 0, RESELECT),
                        b.readUUID(), b.readUUID(), b.readShort(), b.readShort()));
        @Override public Type<DropInput> type() { return TYPE; }
    }

    /** Server -> Client live drop zone cursors, recommended drop rings, and final locked coordinates. */
    public record DropSync(UUID visit, UUID missionToken, int phase, boolean locked, int finalX, int finalZ,
                           List<DropMarker> markers) implements CustomPacketPayload {
        public record DropMarker(UUID playerId, String name, int slot, boolean hasHover, int hoverX, int hoverZ,
                                 boolean hasRec, int recX, int recZ) {}
        public static final Type<DropSync> TYPE =
                new Type<>(ResourceLocation.fromNamespaceAndPath("hd2mission", "launch_drop_sync"));
        public static final StreamCodec<FriendlyByteBuf, DropSync> CODEC = StreamCodec.of((b, d) -> {
            b.writeUUID(d.visit).writeUUID(d.missionToken).writeByte(d.phase).writeBoolean(d.locked)
                    .writeShort(d.finalX).writeShort(d.finalZ);
            b.writeByte(d.markers.size());
            for (var m : d.markers) {
                b.writeUUID(m.playerId).writeUtf(m.name, 24).writeByte(m.slot)
                        .writeBoolean(m.hasHover).writeShort(m.hoverX).writeShort(m.hoverZ)
                        .writeBoolean(m.hasRec).writeShort(m.recX).writeShort(m.recZ);
            }
        }, b -> {
            UUID visit = b.readUUID();
            UUID missionToken = b.readUUID();
            int phase = b.readUnsignedByte();
            boolean locked = b.readBoolean();
            int fx = b.readShort(), fz = b.readShort();
            int n = Math.clamp(b.readUnsignedByte(), 0, 4);
            var list = new ArrayList<DropMarker>(n);
            for (int i = 0; i < n; i++) {
                list.add(new DropMarker(b.readUUID(), b.readUtf(24), Math.clamp(b.readUnsignedByte(), 1, 4),
                        b.readBoolean(), b.readShort(), b.readShort(),
                        b.readBoolean(), b.readShort(), b.readShort()));
            }
            return new DropSync(visit, missionToken, phase, locked, fx, fz, List.copyOf(list));
        });
        @Override public Type<DropSync> type() { return TYPE; }
    }

    private static volatile Consumer<Catalog> catalogSink = ignored -> {};
    private static volatile Consumer<Crew> crewSink = ignored -> {};
    private static volatile Consumer<Grid> gridSink = ignored -> {};
    private static volatile Consumer<State> sink = ignored -> {};
    private static volatile Consumer<DeckSync> deckSyncSink = ignored -> {};
    private static volatile Consumer<DropSync> dropSyncSink = ignored -> {};
    @EventBusSubscriber(modid=HD2Mission.MOD_ID,value=Dist.CLIENT)
    public static final class ClientRegistration {
        @SubscribeEvent public static void setup(FMLClientSetupEvent event) {
            catalogSink = com.myhd2.hd2mission.client.launch.WeaponBar::accept;
            crewSink = com.myhd2.hd2mission.client.launch.LaunchClient::crew;
            gridSink = com.myhd2.hd2mission.client.launch.LaunchClient::survey;
            sink = com.myhd2.hd2mission.client.launch.LaunchClient::accept;
            deckSyncSink = com.myhd2.hd2mission.client.launch.LaunchClient::deckSync;
            dropSyncSink = com.myhd2.hd2mission.client.launch.LaunchClient::dropSync;
        }
    }
    public static void register(RegisterPayloadHandlersEvent event) {
        var reg = event.registrar("5");
        reg.playToServer(TYPE,CODEC,(p,ctx) -> {
            ctx.enqueueWork(() -> {
                if (ctx.player() instanceof ServerPlayer sender) LaunchServer.input(sender,p);
            });
        });
        reg.playToServer(DropInput.TYPE, DropInput.CODEC, (p, ctx) -> {
            ctx.enqueueWork(() -> {
                if (ctx.player() instanceof ServerPlayer sender) LaunchServer.dropInput(sender, p);
            });
        });
        reg.playToClient(Catalog.TYPE,Catalog.CODEC,(s,ctx) -> ctx.enqueueWork(() -> catalogSink.accept(s)));
        reg.playToClient(Crew.TYPE,Crew.CODEC,(s,ctx) -> ctx.enqueueWork(() -> crewSink.accept(s)));
        reg.playToClient(Grid.TYPE,Grid.CODEC,(s,ctx) -> {
            if (s.valid()) ctx.enqueueWork(() -> gridSink.accept(s));
        });
        reg.playToClient(State.TYPE,State.CODEC,(s,ctx) -> ctx.enqueueWork(() -> sink.accept(s)));
        reg.playToClient(DeckSync.TYPE, DeckSync.CODEC, (s, ctx) -> ctx.enqueueWork(() -> deckSyncSink.accept(s)));
        reg.playToClient(DropSync.TYPE, DropSync.CODEC, (s, ctx) -> ctx.enqueueWork(() -> dropSyncSink.accept(s)));
    }
}
