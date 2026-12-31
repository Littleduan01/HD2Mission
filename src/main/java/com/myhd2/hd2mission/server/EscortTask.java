package com.myhd2.hd2mission.server;

import com.myhd2.hd2core.mission.OperationPlan;
import com.myhd2.hd2mission.HD2Mission;
import com.myhd2.hd2mission.entity.EscortVehicle;
import com.myhd2.hd2mission.escort.EscortRoute;
import com.myhd2.hd2mission.escort.EscortRun;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.event.entity.EntityAttributeCreationEvent;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;

import java.util.Objects;
import java.util.UUID;

/** M04. One task per Worker attempt, with a server-authoritative convoy and one locked fork. */
public final class EscortTask implements FieldAccess.Task {
    private static final DeferredRegister<EntityType<?>> VEHICLES =
            DeferredRegister.create(Registries.ENTITY_TYPE,HD2Mission.MOD_ID);
    public static final DeferredHolder<EntityType<?>,EntityType<EscortVehicle>> TYPE =
            VEHICLES.register("escort_relay",()->EntityType.Builder.<EscortVehicle>of(EscortVehicle::new,MobCategory.MISC)
                    .sized((float)EscortRoute.WIDTH,(float)EscortRoute.HEIGHT).noSave().noSummon().fireImmune()
                    .clientTrackingRange(10).updateInterval(1)
                    .build(ResourceLocation.fromNamespaceAndPath(HD2Mission.MOD_ID,"escort_relay").toString()));

    public static void connect(IEventBus modBus) {
        VEHICLES.register(modBus);
        modBus.addListener(EscortTask::attributes);
    }

    private static void attributes(EntityAttributeCreationEvent event) {
        event.put(TYPE.get(),EscortVehicle.attributes());
    }

    /** Optional transport implementations keep the same immutable route, lease and service receipts. */
    public interface Transport {
        boolean spawn(ServerLevel level,EscortRun run,long now);
        boolean present(ServerLevel level,EscortRun run);
        void move(ServerLevel level,EscortRun run);
        void retire(ServerLevel level,UUID old);
        EscortRun.Road probe(ServerLevel level,EscortRun run,EscortRoute.Pose next);
    }

    private final Transport transport;
    private EscortRun run;
    private boolean closed, invalid, forkShown, firstWave, returnWave;
    private String lastHint="";
    private int emptyTicks;
    private BlockPos pin;

    public EscortTask() { this(new EscortCarrier()); }
    public EscortTask(Transport transport) { this.transport=Objects.requireNonNull(transport); }

    private static EscortRoute lane(OperationPlan plan,String side) {
        return new EscortRoute(plan.route(side).stream()
                .map(p->new EscortRoute.Point(p.x(),p.y(),p.z())).toList(),
                plan.forkIndex(),plan.stopIndex(side),(x,z)->plan.roadY(side,x,z));
    }

    private boolean ready(FieldAccess ctx) {
        if (closed || invalid || !"M04".equals(ctx.template())) return false;
        if (run==null) {
            var plan=ctx.layout().operation();
            try {
                if (plan==null || !"M04".equals(plan.template()) || plan.version()!=1)
                    throw new IllegalArgumentException("missing M04/v1 plan");
                run=new EscortRun(ctx.attempt(),lane(plan,"B"),lane(plan,"C"));
            } catch (IllegalArgumentException ex) {
                invalid=true;
                HD2Mission.logger().error("[M04] invalid convoy path for attempt {}",ctx.attempt(),ex);
                ctx.stage("A","route_invalid","中继车道校验失败，无法出车");
                return false;
            }
        }
        return run.attempt().equals(ctx.attempt()) && !run.closed();
    }

    private static Vec3 point(EscortRoute.Pose p) { return new Vec3(p.x(),p.y(),p.z()); }

    private static boolean onsite(FieldAccess ctx,ServerPlayer player,Vec3 target,double radius) {
        if (player.level()!=ctx.level() || !player.isAlive() || player.isSpectator()
                || player.distanceToSqr(target)>radius*radius || Math.abs(player.getY()-target.y)>3.5) return false;
        Vec3 eye=player.getEyePosition();
        var ray=ctx.level().clip(new ClipContext(eye,target,ClipContext.Block.COLLIDER,
                ClipContext.Fluid.NONE,player));
        return ray.getType()==HitResult.Type.MISS || ray.getBlockPos().equals(BlockPos.containing(target));
    }

    @Override public boolean use(FieldAccess ctx,ServerPlayer actor,String slot) {
        if (!ready(ctx) || !FieldMedic.canInteract(actor) || !run.guidingSlot().equals(slot)
                || !ctx.has(slot) || !ctx.visible(slot) || ctx.done(slot) || !transport.present(ctx.level(),run)
                || run.armor().destroyed()) return false;
        if (run.travelling()) {
            ctx.message(actor,"请先护送中继车到站");
            return false;
        }
        boolean fork=run.phase()==EscortRun.Phase.FORK;
        Vec3 target=fork?point(run.pose()).add(0,1.2,0):Vec3.atCenterOf(ctx.at(slot));
        if (!onsite(ctx,actor,target,fork ? 6 : 4)) {
            ctx.message(actor,fork?"请靠近岔路口的中继车":"请到站内终端前操作");
            return false;
        }
        var previous=run.phase();
        UUID vehicle=run.vehicle();
        if (previous!=EscortRun.Phase.GARAGE && !ctx.finish(slot)) return false;
        if (!run.use(slot,actor.isShiftKeyDown())) return false;
        switch (previous) {
            case GARAGE -> broadcast(ctx,"中继车已启动，靠近车辆护送至岔路");
            case FORK -> {
                boolean west=run.branch().equals("B");
                ctx.stage(west?"C":"B","bypass","另一车道已锁定，无需在此登记");
                broadcast(ctx,west?"已锁定西线，护送至西检修站":"已锁定东线，护送至东检修站");
            }
            case SERVICE -> {
                ctx.reveal("D");
                broadcast(ctx,"检修完成，车体与护板已修复。护送至通信塔");
            }
            case RELAY -> {
                transport.retire(ctx.level(),vehicle);
                ctx.clearPin("A");
                pin=null;
                ctx.victory();
                return true;
            }
            default -> throw new IllegalStateException("Unexpected M04 step");
        }
        transport.move(ctx.level(),run);
        hint(ctx);
        return true;
    }

    @Override public void tick(FieldAccess ctx) {
        if (!ready(ctx)) return;
        var level=ctx.level();
        long now=ctx.now();
        if (run.vehicle()!=null) {
            if (run.armor().destroyed()) lose(ctx,EscortRun.Loss.WRECKED);
            else if (!transport.present(level,run)) lose(ctx,EscortRun.Loss.UNLOADED);
        }
        var members=ctx.members();
        emptyTicks=members.isEmpty()?Math.min(emptyTicks+1,100):0;
        if (emptyTicks==100 && run.vehicle()!=null) lose(ctx,EscortRun.Loss.REJOIN);
        if (run.vehicle()==null) {
            if (!run.canSpawn(now) || now%5!=0 || members.isEmpty()) {
                hint(ctx);
                return;
            }
            var pose=run.pose();
            boolean near=false;
            for (var p:members) if (p.level()==level && p.distanceToSqr(point(pose))<64*64) { near=true; break; }
            if (!near || transport.probe(level,run,pose)!=EscortRun.Road.FREE || !transport.spawn(level,run,now)) {
                mark(ctx);
                hint(ctx);
                return;
            }
            HD2Mission.logger().info("[M04] attempt={} vehicle={} checkpoint={} branch={}",
                    run.attempt(),run.vehicle(),run.serviced()?run.branch():"A",run.branch());
        }
        if (run.travelling()) {
            Vec3 pos=point(run.pose());
            boolean escorted=false;
            for (var player:members) {
                if (player.level()==level && player.isAlive() && !player.isSpectator()
                        && Math.abs(player.getY()-pos.y)<=5 && player.distanceToSqr(pos)<=14*14) {
                    escorted=true;
                    break;
                }
            }
            var road=escorted ? transport.probe(level,run,run.lane().sample(run.next())) : EscortRun.Road.FREE;
            run.advance(escorted,road);
            if (run.stuck() || run.armor().destroyed()) {
                lose(ctx,run.armor().destroyed()?EscortRun.Loss.WRECKED:EscortRun.Loss.STUCK);
                hint(ctx);
                return;
            }
            if (run.phase()==EscortRun.Phase.FORK && !forkShown) {
                forkShown=true;
                for (String side:new String[]{"B","C"}) {
                    ctx.reveal(side);
                    ctx.stage(side,"choose_at_fork","请在岔路口的中继车旁选线");
                }
                broadcast(ctx,"岔路口停车。普通交互走西线，潜行交互走东线");
            }
            encounter(ctx);
        }
        transport.move(level,run);
        if (now%10==0 || pin==null) mark(ctx);
        if (now%10==0) ctx.progress(run.guidingSlot(),run.progress());
        hint(ctx);
    }

    private void encounter(FieldAccess ctx) {
        if (run.phase()==EscortRun.Phase.TO_SERVICE && !firstWave) {
            boolean west=run.branch().equals("B");
            if (run.progress()>=(west?36:65)) {
                firstWave=true;
                ctx.waveAt(run.branch(),west?"west_bridge":"east_ramp",BlockPos.containing(point(run.pose())));
            }
        }
        if (run.phase()==EscortRun.Phase.TO_RELAY && !returnWave && run.progress()>=52) {
            returnWave=true;
            ctx.waveAt("D","relay_approach",BlockPos.containing(point(run.pose())));
        }
    }

    private void mark(FieldAccess ctx) {
        BlockPos current=BlockPos.containing(point(run.pose()));
        if (current.equals(pin)) return;
        pin=current;
        ctx.pinpoint("A",current);
    }

    private void lose(FieldAccess ctx,EscortRun.Loss reason) {
        UUID old=run.vehicle();
        if (!run.lose(old,reason,ctx.now())) return;
        transport.retire(ctx.level(),old);
        mark(ctx);
        HD2Mission.logger().info("[M04] invalidated vehicle={} reason={} checkpoint={} attempt={}",
                old,reason,run.serviced()?run.branch():"A",run.attempt());
        if (reason==EscortRun.Loss.WRECKED || reason==EscortRun.Loss.STUCK)
            broadcast(ctx,(reason==EscortRun.Loss.WRECKED?"中继车被击毁":"车道持续堵塞")
                    +"，请回"+(run.serviced()?"已登记的检修站":"车库")+"重新护送");
    }

    private void hint(FieldAccess ctx) {
        String state=run.phase().name().toLowerCase(java.util.Locale.ROOT)+"_"
                +run.motion().name().toLowerCase(java.util.Locale.ROOT);
        if (lastHint.equals(state)) return;
        lastHint=state;
        String text=switch(run.motion()) {
            case BLOCKED -> "中继车停车，请清空前方车道";
            case WAITING -> "留在中继车 14 格内继续护送";
            case RECOVERY -> run.serviced()?"回到已登记的检修站接车":"回到车库接车，保持车道净空";
            default -> switch(run.phase()) {
                case GARAGE -> "{key} 在车库终端启动中继车";
                case TO_FORK -> "护送中继车到岔路口";
                case FORK -> "车旁 {key} 走西线，潜行 + {key} 走东线";
                case TO_SERVICE -> run.branch().equals("B")?"护送中继车至西检修站":"护送中继车至东检修站";
                case SERVICE -> "{key} 到所选检修站终端登记";
                case TO_RELAY -> "护送中继车到通信塔";
                case RELAY -> "{key} 在通信塔终端交付中继车";
                default -> "";
            };
        };
        ctx.stage(run.guidingSlot(),state,text);
    }

    private static void broadcast(FieldAccess ctx,String text) {
        for (var p:ctx.members()) ctx.message(p,text);
    }

    @Override public void close(FieldAccess ctx) {
        if (closed || run!=null && !run.attempt().equals(ctx.attempt())) return;
        closed=true;
        if (run==null) return;
        UUID old=run.vehicle();
        run.close();
        transport.retire(ctx.level(),old);
        if (pin!=null) ctx.clearPin("A");
        pin=null;
    }
}
