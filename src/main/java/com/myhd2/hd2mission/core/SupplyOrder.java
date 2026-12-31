package com.myhd2.hd2mission.core;

import java.util.UUID;

/** One instance per mission attempt, confined to the server thread. */
public final class SupplyOrder {
    private UUID request;
    private boolean inbound;
    private long deadline;
    private long expiry;
    private boolean refund;

    public UUID request() { return request; }
    public boolean inbound() { return inbound; }
    public long deadline() { return deadline; }
    public boolean expired(long now) { return request != null && now>=expiry; }

    public boolean claim(UUID id,long now,long cooldown,long timeout,boolean refundFailure) {
        if (id==null || request!=null || now<deadline || cooldown<0 || timeout<=0) return false;
        deadline=now+cooldown;
        expiry=now+timeout;
        request=id;
        refund=refundFailure;
        return true;
    }

    public boolean launch(UUID id,long now,long timeout) {
        if (id==null || !id.equals(request) || inbound || expired(now) || timeout<=0) return false;
        expiry=now+timeout;
        inbound=true;
        return true;
    }

    public boolean finish(UUID id,boolean success) {
        if (id==null || !id.equals(request) || (success && !inbound)) return false;
        if (!success && refund) deadline=0;
        request=null;
        inbound=false;
        return true;
    }
}
