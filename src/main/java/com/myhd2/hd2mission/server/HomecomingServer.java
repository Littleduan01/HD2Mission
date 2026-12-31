package com.myhd2.hd2mission.server;

import com.myhd2.hd2mission.HD2Mission;
import com.myhd2.hd2mission.armory.Outfit;
import com.myhd2.hd2mission.core.Debrief;
import com.myhd2.hd2mission.core.ExtractionResult;
import com.myhd2.hd2mission.network.HomecomingPayload;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;

import java.util.ArrayList;
import java.util.UUID;

@EventBusSubscriber(modid=HD2Mission.MOD_ID)
public final class HomecomingServer {
    private HomecomingServer() {}

    static void capture(ServerLevel level, ExtractionResult result) {
        try {
            var cards=new ArrayList<Debrief.Card>();
            for (var r : MissionStats.snapshot(level)) {
                boolean extracted=result.extracted().contains(r.id());
                if (!extracted && !result.leftBehind().contains(r.id())) continue;
                var player=level.getServer().getPlayerList().getPlayer(r.id());
                var look=player==null ? null : Outfit.read(StarDeckBridge.profile(player,"armory",null));
                cards.add(new Debrief.Card(r.id(),r.name(),extracted,look!=null && look.helmet().equals("scout"),
                        look!=null && look.scout(),r.meters(),r.kills(),r.stratagems(),r.reinforcements(),
                        r.deaths(),r.shots(),r.hits()));
            }
            StarDeckBridge.write(level,StarDeckBridge.Field.DEBRIEF,new Debrief(cards).encode());
        } catch (RuntimeException ex) {
            HD2Mission.logger().warn("[Debrief] Could not capture optional cards, keeping mission result",ex);
        }
    }

    private static final java.util.Map<UUID, UUID> LANDED_SENT = new java.util.HashMap<>();

    /** The Paper plugin owns the lift. Periodic age samples tolerate loading screens,
     * while only a confirmed landing may open the report for every returning squadmate. */
    @SubscribeEvent public static void tick(PlayerTickEvent.Post event) {
        if (!(event.getEntity() instanceof ServerPlayer p) || p.connection==null
                || !p.connection.isAcceptingMessages()) return;
        ServerLevel level=p.serverLevel();
        var world=level.dimension().location();
        if (!world.getPath().startsWith("hd2deck_r31_")) return;
        String lift=StarDeckBridge.value(level,StarDeckBridge.Field.LIFT);
        if (lift==null || lift.length()>Debrief.MAX_CHARS+260) return;
        String[] fields=lift.split("[|]",-1);
        if (fields.length!=4 || !containsRider(fields[1], p.getUUID().toString())) return;
        try {
            UUID mission=UUID.fromString(fields[0]);
            long start=Long.parseLong(fields[3]);
            long age=level.getGameTime()-start;
            if (age<0 || age>240) {
                StarDeckBridge.write(level,StarDeckBridge.Field.LIFT,null);
                StarDeckBridge.write(level,StarDeckBridge.Field.LANDED,null);
                return;
            }
            boolean landed=fields[0].equals(StarDeckBridge.value(level,StarDeckBridge.Field.LANDED));
            if (landed && mission.equals(LANDED_SENT.get(p.getUUID()))) {
                if (age > 140) {
                    StarDeckBridge.write(level,StarDeckBridge.Field.LIFT,null);
                    StarDeckBridge.write(level,StarDeckBridge.Field.LANDED,null);
                }
                return;
            }
            if (!landed && age>1 && age%10!=0) return;
            PacketDistributor.sendToPlayer(p,new HomecomingPayload(world,mission,(int)age,landed,
                    landed || age<=1 ? fields[2] : ""));
            if (landed) {
                LANDED_SENT.put(p.getUUID(), mission);
                if (LANDED_SENT.size() > 256) LANDED_SENT.clear();
                // Single-rider fast clear; multi-rider clears once all riders receive or after age > 140.
                if (!fields[1].contains(",") || allRidersDelivered(fields[1], mission)) {
                    StarDeckBridge.write(level,StarDeckBridge.Field.LIFT,null);
                    StarDeckBridge.write(level,StarDeckBridge.Field.LANDED,null);
                }
            }
        } catch (IllegalArgumentException invalid) {
            StarDeckBridge.write(level,StarDeckBridge.Field.LIFT,null);
        }
    }

    private static boolean containsRider(String csv, String target) {
        for (String id : csv.split(",")) if (target.equals(id)) return true;
        return false;
    }

    private static boolean allRidersDelivered(String csv, UUID mission) {
        for (String id : csv.split(",")) {
            try {
                if (!mission.equals(LANDED_SENT.get(UUID.fromString(id)))) return false;
            } catch (IllegalArgumentException ignored) {}
        }
        return true;
    }
}
