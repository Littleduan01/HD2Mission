package com.myhd2.hd2mission.network;

import com.myhd2.hd2mission.HD2Mission;
import com.myhd2.hd2mission.starmap.OrbitState;
import com.myhd2.hd2mission.starmap.StarCatalog;
import com.myhd2.hd2mission.starmap.SectorView;
import com.myhd2.hd2mission.starmap.StarSession;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.event.lifecycle.FMLClientSetupEvent;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

import java.util.ArrayList;
import java.util.UUID;
import java.util.HashSet;
import java.util.List;
import java.util.function.Consumer;
import com.myhd2.hd2protocol.OperationBinding;

/** One private snapshot on transition or explicit resync. No rotation or render-frame traffic. */
public record StarMapStatePayload(int kind, String world, UUID visitId, UUID sessionId, UUID requestId,
                                  long sequence, StarCatalog catalog, String planetId, String missionId,
                                  long revision, long startedAt, String reason,
                                  long serverEpochMs, OrbitState orbit, List<SectorView> sectors,
                                  UUID selectedSectorId, int selectedSlot, String selectedTemplate) implements CustomPacketPayload {
    public static final int AVAILABLE = StarSession.AVAILABLE, OPENED = StarSession.OPENED,
            ACCEPTED = StarSession.ACCEPTED, REJECTED = StarSession.REJECTED, CLOSED = StarSession.CLOSED,
            SNAPSHOT = StarSession.SNAPSHOT, CLEARED = StarSession.CLEARED;
    public static final UUID NONE = StarSession.NONE;
    public static final Type<StarMapStatePayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(HD2Mission.MOD_ID, "starmap_state"));

    public StarMapStatePayload {
        if (orbit == null) orbit = OrbitState.DEFAULT_EARTH;
        sectors = List.copyOf(sectors);
        if (kind < 0 || kind > CLEARED || sectors.size() > StarCatalog.MAX_MISSIONS || selectedSectorId == null
                || (NONE.equals(selectedSectorId) ? selectedSlot != -1 : selectedSlot < 0 || selectedSlot >= 3))
            throw new IllegalArgumentException("sector snapshot");
        if (selectedTemplate == null || !selectedTemplate.isEmpty() && (NONE.equals(selectedSectorId)
                || !OperationBinding.supported(selectedTemplate))) throw new IllegalArgumentException("selected template");
        var ids = new HashSet<UUID>();
        var points = new HashSet<String>();
        boolean details = false, current = false, selected = false;
        for (var sector : sectors) {
            if (!ids.add(sector.id()) || !points.add(sector.missionId()) || (sector.active() && current)
                    || (!sector.slots().isEmpty() && details)
                    || !catalog.selectable(sector.planetId(),sector.missionId())
                    || !"SECTOR".equals(catalog.planet(sector.planetId()).mission(sector.missionId()).content()))
                throw new IllegalArgumentException("invalid sector summary");
            current |= sector.active();
            details |= !sector.slots().isEmpty();
            if (sector.id().equals(selectedSectorId) && !selectedTemplate.isEmpty() && !sector.slots().isEmpty()
                    && !sector.slots().get(selectedSlot).template().equals(selectedTemplate))
                throw new IllegalArgumentException("template does not match selected slot");
            selected |= sector.id().equals(selectedSectorId) && sector.available(selectedSlot)
                    && sector.missionId().equals(missionId) && sector.planetId().equals(planetId);
        }
        if (!NONE.equals(selectedSectorId) && !selected) throw new IllegalArgumentException("unknown selected sector");
    }

    /** The first operation snapshot did not carry the selected template outside DETAIL. */
    public StarMapStatePayload(int kind, String world, UUID visitId, UUID sessionId, UUID requestId,
                               long sequence, StarCatalog catalog, String planetId, String missionId,
                               long revision, long startedAt, String reason, long serverEpochMs, OrbitState orbit,
                               List<SectorView> sectors, UUID selectedSectorId, int selectedSlot) {
        this(kind,world,visitId,sessionId,requestId,sequence,catalog,planetId,missionId,revision,startedAt,
                reason,serverEpochMs,orbit,sectors,selectedSectorId,selectedSlot,"");
    }

    public StarMapStatePayload(int kind, String world, UUID visitId, UUID sessionId, UUID requestId,
                               long sequence, StarCatalog catalog, String planetId, String missionId,
                               long revision, long startedAt, String reason, long serverEpochMs, OrbitState orbit) {
        this(kind,world,visitId,sessionId,requestId,sequence,catalog,planetId,missionId,revision,startedAt,
                reason,serverEpochMs,orbit,List.of(),NONE,-1);
    }

    public StarMapStatePayload(int kind, String world, UUID visitId, UUID sessionId, UUID requestId,
                               long sequence, StarCatalog catalog, String planetId, String missionId,
                               long revision, long startedAt, String reason) {
        this(kind, world, visitId, sessionId, requestId, sequence, catalog, planetId, missionId,
                revision, startedAt, reason, 0L, OrbitState.DEFAULT_EARTH);
    }

    public static final StreamCodec<FriendlyByteBuf, StarMapStatePayload> CODEC = StreamCodec.of(
            (buf, state) -> {
                int start = buf.writerIndex();
                buf.writeByte(state.kind | (state.sectors.isEmpty() ? 0 : 0x80));
                buf.writeUtf(state.world, 32);
                buf.writeUUID(state.visitId);
                buf.writeUUID(state.sessionId);
                buf.writeUUID(state.requestId);
                buf.writeLong(state.sequence);
                writeCatalog(buf, state.catalog);
                buf.writeUtf(state.planetId, StarCatalog.MAX_ID);
                buf.writeUtf(state.missionId, StarCatalog.MAX_ID);
                buf.writeLong(state.revision);
                buf.writeLong(state.startedAt);
                buf.writeUtf(state.reason, 80);
                buf.writeLong(state.serverEpochMs);
                writeOrbit(buf, state.orbit);
                if (!state.sectors.isEmpty()) {
                    buf.writeByte(state.selectedTemplate.isEmpty() ? 2 : 3).writeByte(state.sectors.size());
                    for (var sector : state.sectors) writeSector(buf,sector);
                    buf.writeUUID(state.selectedSectorId).writeByte(state.selectedSlot);
                    if (!state.selectedTemplate.isEmpty()) buf.writeUtf(state.selectedTemplate,3);
                }
                if (buf.writerIndex() - start > StarCatalog.MAX_BYTES) throw new IllegalArgumentException("snapshot length");
            },
            StarMapStatePayload::readState);

    private static StarMapStatePayload readState(FriendlyByteBuf buf) {
        int start = buf.readerIndex();
        int flags = buf.readUnsignedByte();
        String world = buf.readUtf(32);
        UUID visit = buf.readUUID(), session = buf.readUUID(), request = buf.readUUID();
        long sequence = buf.readLong();
        var catalog = readCatalog(buf);
        String planet = buf.readUtf(StarCatalog.MAX_ID), mission = buf.readUtf(StarCatalog.MAX_ID);
        long revision = buf.readLong(), started = buf.readLong();
        String reason = buf.readUtf(80);
        long epoch = buf.readLong();
        var orbit = readOrbit(buf);
        var entries = new ArrayList<SectorView>();
        UUID selected = NONE;
        int slot = -1;
        String template = "";
        if ((flags & 0x80) != 0) {
            int schema = buf.readUnsignedByte();
            if (schema != 2 && schema != 3) throw new IllegalArgumentException("sector snapshot version");
            int n = buf.readUnsignedByte();
            if (n == 0 || n > StarCatalog.MAX_MISSIONS) throw new IllegalArgumentException("sector count");
            boolean details = false;
            for (int i = 0; i < n; ++i) {
                var sector = readSector(buf,details);
                details |= !sector.slots().isEmpty();
                entries.add(sector);
            }
            selected = buf.readUUID();
            slot = buf.readByte();
            if (schema == 3) {
                template = buf.readUtf(3);
                if (!OperationBinding.supported(template)) throw new IllegalArgumentException("sector template");
            }
        }
        if (buf.readerIndex() - start > StarCatalog.MAX_BYTES) throw new IllegalArgumentException("snapshot length");
        return new StarMapStatePayload(flags & 0x7f,world,visit,session,request,sequence,catalog,planet,
                mission,revision,started,reason,epoch,orbit,entries,selected,slot,template);
    }

    private static void writeSector(FriendlyByteBuf buf, SectorView sector) {
        buf.writeUtf(sector.name(),32).writeUUID(sector.id()).writeLong(sector.revision());
        buf.writeByte(sector.completedMask()).writeByte(sector.claimedMask()).writeByte(sector.requiredSlot());
        for (var reward : sector.rewards()) buf.writeShort(reward);
        buf.writeUtf(sector.warning(),96).writeUtf(sector.planetId(),StarCatalog.MAX_ID)
                .writeUtf(sector.missionId(),StarCatalog.MAX_ID).writeBoolean(sector.active());
        buf.writeByte(sector.difficulty()).writeByte(sector.slots().size());
        for (var slot : sector.slots()) {
            buf.writeUUID(slot.id()).writeUtf(slot.template(),3).writeShort(slot.minutes());
            buf.writeByteArray(slot.preview());
        }
    }

    private static SectorView readSector(FriendlyByteBuf buf, boolean hasDetail) {
        String name = buf.readUtf(32);
        UUID id = buf.readUUID();
        long revision = buf.readLong();
        int completed = buf.readUnsignedByte(), claimed = buf.readUnsignedByte(), required = buf.readByte();
        var rewards = List.of(buf.readUnsignedShort(),buf.readUnsignedShort(),buf.readUnsignedShort());
        String warning = buf.readUtf(96), planet = buf.readUtf(StarCatalog.MAX_ID), point = buf.readUtf(StarCatalog.MAX_ID);
        int active = buf.readUnsignedByte(), difficulty = buf.readUnsignedByte(), n = buf.readUnsignedByte();
        if (active > 1 || (n != 0 && (n != 3 || hasDetail))) throw new IllegalArgumentException("bad sector details");
        var slots = new ArrayList<SectorView.Slot>(n);
        for (int i = 0; i < n; ++i) slots.add(new SectorView.Slot(buf.readUUID(),buf.readUtf(3),
                buf.readUnsignedShort(),buf.readByteArray(SectorView.MAX_PREVIEW)));
        return new SectorView(name,id,revision,completed,rewards,slots,warning,planet,point,
                active == 1,difficulty,claimed,required);
    }

    private static void writeOrbit(FriendlyByteBuf buf, OrbitState o) {
        buf.writeUtf(o.planetId(), StarCatalog.MAX_ID);
        buf.writeDouble(o.lat()).writeDouble(o.lon()).writeDouble(o.heading());
        buf.writeByte(o.voyageKind());
        buf.writeUUID(o.voyageId());
        buf.writeUtf(o.fromPlanetId(), StarCatalog.MAX_ID);
        buf.writeDouble(o.fromLat()).writeDouble(o.fromLon()).writeDouble(o.fromHeading());
        buf.writeLong(o.startEpochMs()).writeLong(o.endEpochMs());
        buf.writeUtf(o.voyageMissionId(), StarCatalog.MAX_ID);
        buf.writeLong(o.selectionRevision());
    }

    private static OrbitState readOrbit(FriendlyByteBuf buf) {
        String planet = buf.readUtf(StarCatalog.MAX_ID);
        double lat = buf.readDouble(), lon = buf.readDouble(), heading = buf.readDouble();
        int kind = buf.readUnsignedByte();
        UUID vid = buf.readUUID();
        String fromPlanet = buf.readUtf(StarCatalog.MAX_ID);
        double flat = buf.readDouble(), flon = buf.readDouble(), fhead = buf.readDouble();
        long start = buf.readLong(), end = buf.readLong();
        String mission = buf.readUtf(StarCatalog.MAX_ID);
        long selRev = buf.readLong();
        return new OrbitState(planet, lat, lon, heading, kind, vid,
                fromPlanet, flat, flon, fhead, start, end, mission, selRev);
    }

    private static void writeCatalog(FriendlyByteBuf buf, StarCatalog catalog) {
        buf.writeInt(catalog.version());
        buf.writeByte(catalog.planets().size());
        for (StarCatalog.Planet p : catalog.planets()) {
            buf.writeUtf(p.id(), StarCatalog.MAX_ID).writeUtf(p.name(), 20).writeUtf(p.appearance(), 16);
            buf.writeDouble(p.x()).writeDouble(p.y()).writeDouble(p.radius()).writeDouble(p.radiusKm());
            buf.writeUtf(p.status(), 8).writeUtf(p.reason(), 64);
            buf.writeByte(p.missions().size());
            for (StarCatalog.Mission m : p.missions()) {
                buf.writeUtf(m.id(), StarCatalog.MAX_ID).writeUtf(m.title(), 32).writeUtf(m.summary(), 112);
                buf.writeDouble(m.lat()).writeDouble(m.lon());
                buf.writeUtf(m.status(), 8).writeUtf(m.content(), 16);
            }
        }
    }

    private static StarCatalog readCatalog(FriendlyByteBuf buf) {
        int version = buf.readInt(), count = buf.readUnsignedByte();
        if (count > StarCatalog.MAX_PLANETS) throw new IllegalArgumentException("Too many planets");
        var planets = new ArrayList<StarCatalog.Planet>(count);
        for (int i = 0; i < count; i++) {
            String id = buf.readUtf(StarCatalog.MAX_ID), name = buf.readUtf(20), skin = buf.readUtf(16);
            double x = buf.readDouble(), y = buf.readDouble(), radius = buf.readDouble(), radiusKm = buf.readDouble();
            String status = buf.readUtf(8), reason = buf.readUtf(64);
            int size = buf.readUnsignedByte();
            if (size > StarCatalog.MAX_MISSIONS) throw new IllegalArgumentException("Too many missions");
            var missions = new ArrayList<StarCatalog.Mission>(size);
            for (int j = 0; j < size; j++) {
                missions.add(new StarCatalog.Mission(buf.readUtf(StarCatalog.MAX_ID), buf.readUtf(32),
                        buf.readUtf(112), buf.readDouble(), buf.readDouble(), buf.readUtf(8), buf.readUtf(16)));
            }
            planets.add(new StarCatalog.Planet(id, name, skin, x, y, radius, radiusKm, status, reason, missions));
        }
        return new StarCatalog(version, planets);
    }

    @Override public Type<StarMapStatePayload> type() { return TYPE; }

    private static volatile Consumer<StarMapStatePayload> client = ignored -> {};

    @EventBusSubscriber(modid = HD2Mission.MOD_ID, value = Dist.CLIENT)
    public static final class ClientRegistration {
        private ClientRegistration() {}

        @SubscribeEvent
        public static void setup(FMLClientSetupEvent event) {
            client = com.myhd2.hd2mission.client.starmap.StarMapClient::accept;
        }
    }

    public static void register(RegisterPayloadHandlersEvent event) {
        event.registrar("1").playToClient(TYPE, CODEC, (message, context) ->
                context.enqueueWork(() -> client.accept(message)));
    }
}
