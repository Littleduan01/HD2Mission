package com.myhd2.hd2mission.server;

import java.util.UUID;

/** Per-attempt station state. The world adapter checks membership, input generation, reach and sight. */
final class MainProgress {
    private MainProgress() {}

    static final class Power {
        enum Result { DENIED, CHANGED, TRIPPED, BALANCED }
        final int coldTarget, powerTarget;
        int valves, cold, power;
        boolean live, complete;
        Power(long seed) {
            coldTarget=2+Math.floorMod(seed,3);
            powerTarget=6-coldTarget;
        }
        boolean valve(int side) {
            if(side!=valves || valves>=2)return false;
            valves++;
            return true;
        }
        boolean breaker(boolean grounded) {
            if(!grounded || live)return false;
            live=true;
            return true;
        }
        boolean online(){return valves==2 && live;}
        Result adjust(int side,boolean lower) {
            if(complete || !online() || side<0 || side>1)return Result.DENIED;
            if(lower && (side==0?cold:power)==0)return Result.DENIED;
            if(side==0)cold+=lower?-1:1;
            else power+=lower?-1:1;
            if(cold>coldTarget || power>powerTarget) {
                cold=power=0;
                return Result.TRIPPED;
            }
            if(cold==coldTarget && power==powerTarget) {
                complete=true;
                return Result.BALANCED;
            }
            return Result.CHANGED;
        }
    }

    /** A single physical payload. Handoffs replace the holder, never issue a second stack. */
    static final class Recorder {
        enum State { WRECK, RAW, DECODING, DECODED, CARRIED, LATCHED, SENT }
        static final int DECODE_TICKS=80;
        State state=State.WRECK;
        UUID holder;
        int ticks;
        boolean recovered;

        boolean pickup(String slot,UUID actor) {
            if(actor==null || holder!=null)return false;
            if(state==State.WRECK && "A".equals(slot))state=State.RAW;
            else if(state==State.DECODED && "B".equals(slot))state=State.CARRIED;
            else return false;
            recovered=false;
            holder=actor;
            return true;
        }
        boolean place(String slot,UUID actor) {
            if(holder==null || !holder.equals(actor))return false;
            if(state==State.RAW && "B".equals(slot))state=State.DECODING;
            else if(state==State.CARRIED && "C".equals(slot))state=State.LATCHED;
            else return false;
            holder=null;
            return true;
        }
        boolean handoff(UUID source,UUID recipient) {
            if(holder==null || !holder.equals(source) || source.equals(recipient) || recipient==null)return false;
            holder=recipient;
            return true;
        }
        boolean recover(UUID missing) {
            if(holder==null || !holder.equals(missing))return false;
            state=state==State.CARRIED?State.DECODED:State.WRECK;
            holder=null;
            recovered=true;
            return true;
        }
        boolean advance(boolean uploaded) {
            if(state==State.DECODING && ++ticks>=DECODE_TICKS) {
                state=State.DECODED;
                return true;
            }
            if(state==State.LATCHED && uploaded) {
                state=State.SENT;
                return true;
            }
            return false;
        }
    }

    /** Each bit is one real outlet. Once an outer nest is sealed it cannot emit the next wave. */
    static final class Burrows {
        static final int DURATION=200;
        private int sealed;
        int stable;
        boolean connected;
        boolean open(int nest,int exit){return (sealed & 1<<(nest*2+exit))==0;}
        boolean shut(int nest){return !open(nest,0) && !open(nest,1);}
        boolean clear(){return sealed==15;}
        int count(int nest){return Integer.bitCount((sealed>>(nest*2))&3);}
        boolean close(int nest,int exit) {
            if(nest<0 || nest>1 || exit<0 || exit>1 || !open(nest,exit))return false;
            sealed|=1<<(nest*2+exit);
            return true;
        }
        /** Prefer a different active tunnel. The two reserve lanes at C are outlets 4 and 5. */
        int divert(int last) {
            for(int i=1;i<=4;i++) {
                int n=(last+i)&3;
                if(open(n/2,n%2))return n;
            }
            return 4+(last&1);
        }
        boolean connect(boolean deployed) {
            if(connected || !clear() || !deployed || stable==DURATION)return false;
            connected=true;
            return true;
        }
        boolean advance(boolean deployed,boolean defended) {
            if(!connected || stable==DURATION)return false;
            if(!deployed) {
                connected=false;
                stable=0;
                return false;
            }
            return defended && ++stable==DURATION;
        }
    }

    /** First the upstream gate, then downstream. The safety latch is local to the mistaken panel. */
    static final class Gates {
        enum Decision { DENIED, READ, LOCK, RESET, LIFT }
        final int upstream;
        private int opened, locked;
        Gates(long seed){upstream=seed>=0?1:2;}
        int next() {
            if(opened==0)return 0;
            if(!opened(upstream))return upstream;
            if(!opened(3-upstream))return 3-upstream;
            return opened(3)?-1:3;
        }
        boolean locked(int n){return (locked&1<<n)!=0;}
        boolean opened(int n){return (opened&1<<n)!=0;}
        Decision inspect(int n,boolean held) {
            if(n<0 || n>3 || opened(n) || n!=0 && opened==0 || n==3 && next()!=3)return Decision.DENIED;
            if(n==0)return Decision.READ;
            if(locked(n))return held?Decision.RESET:Decision.DENIED;
            return next()==n?Decision.LIFT:Decision.LOCK;
        }
        Decision operate(int n,boolean held,boolean changed) {
            Decision decision=inspect(n,held);
            switch(decision){
                case READ -> opened|=1;
                case LOCK -> locked|=1<<n;
                case RESET -> locked&=~(1<<n);
                case LIFT -> {
                    if(!changed)return Decision.DENIED;
                    opened|=1<<n;
                }
                default -> {}
            }
            return decision;
        }
    }

    /** Each observation must be continuous, but earlier completed readings survive every missed cycle. */
    static final class Storm {
        static final int PERIOD=300,CALM=240,DURATION=40;
        final long start;
        final int first,wind;
        int readings,armed=-1,ticks;
        private long cycle;
        Storm(long seed,long start) {
            this.start=start;
            first=Math.floorMod(seed,3);
            wind=Math.floorMod(seed,8);
        }
        long cycle(long now){return Math.max(0,now-start)/PERIOD;}
        int phase(long now){return Math.floorMod(now-start,PERIOD);}
        int current(long now){return Math.floorMod(first+cycle(now),3);}
        boolean done(int station){return (readings&1<<station)!=0;}
        int waitFor(int station,long now) {
            int distance=Math.floorMod(station-current(now),3);
            if(distance==0 && phase(now)<=CALM-DURATION)return 0;
            return (distance==0?3:distance)*PERIOD-phase(now);
        }
        boolean valid(int station,boolean crouching,float yaw,float pitch) {
            return switch(station){
                case 0 -> crouching;
                case 1 -> Math.abs(Math.IEEEremainder(yaw-wind*45,360))<=20;
                case 2 -> pitch<=-45;
                default -> false;
            };
        }
        boolean begin(int station,long now,boolean positioned) {
            if(station<0 || station>=3 || armed!=-1 || !positioned || done(station) || waitFor(station,now)>0)return false;
            armed=station;
            cycle=cycle(now);
            return true;
        }
        int advance(long now,boolean positioned){
            if(armed<0)return -1;
            int recorded=-1;
            if(positioned && cycle(now)==cycle && phase(now)<=CALM){
                if(++ticks<DURATION)return -1;
                recorded=armed;
                readings|=1<<recorded;
            }
            ticks=0;
            armed=-1;
            return recorded;
        }
    }

    /** Mirror headings are quantized to the actual outgoing cardinal bearing of the frozen beam route. */
    static final class Optics {
        final int color;
        final int[] heading=new int[2],target=new int[2];
        int filter,visible=1,lit;
        boolean powered,complete;
        Optics(long seed,int west,int east) {
            color=Math.floorMod(seed,3);
            target[0]=west;target[1]=east;
            for(int i=0;i<2;i++)heading[i]=(target[i]+1+Math.floorMod(seed >>> (i*8),7))&7;
        }
        static int cardinal(int dx,int dz){
            if((dx==0)==(dz==0))throw new IllegalArgumentException("beam must be cardinal");
            return dx<0?2:dx>0?6:dz<0?4:0;
        }
        void trace(int blocked){
            lit=0;
            if(!powered)return;
            for(int i=0;i<3;i++){
                if((blocked&1<<i)!=0 || i>0 && heading[i-1]!=target[i-1])break;
                lit++;
            }
            visible=Math.max(visible,Math.min(4,Math.max(2,lit+1)));
        }
        boolean act(int station,boolean alternate,int blocked) {
            if(station<0 || station>=visible || complete)return false;
            trace(blocked);
            if(station==0){
                if(powered)return false;
                powered=true;
            } else if(station<3) {
                int i=station-1;
                heading[i]=Math.floorMod(heading[i]+(alternate?-1:1),8);
            } else if(!alternate)filter=(filter+1)%3;
            else if(filter==color && lit==3)complete=true;
            else return false;
            trace(blocked);
            return true;
        }
    }

    static final class Archives {
        int first=-1,active=-1,finished,elapsed;
        boolean available(int station){
            if(station<0 || station>2 || active!=-1)return false;
            return switch(finished){
                case 0 -> station<2;
                case 1 -> station==1-first;
                case 2 -> station==2;
                default -> false;
            };
        }
        boolean start(int station){
            if(!available(station))return false;
            active=station;
            if(first<0)first=station;
            return true;
        }
        int duration(){return active==2?240:160;}
        /** A single occupied tick counts once, regardless of crew size. */
        int advance(boolean occupied){
            if(active<0 || !occupied || ++elapsed<duration())return -1;
            int done=active;
            active=-1;
            elapsed=0;
            finished++;
            return done;
        }
    }
}
