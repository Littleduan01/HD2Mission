package com.myhd2.hd2mission.core;

import java.io.*;
import java.util.*;

/** Presentation-only snapshot. No wallet, mission state or player-controlled model paths. */
public record Debrief(List<Card> cards) {
    public static final int MAX_CHARS = 2048;
    public record Card(UUID id, String name, boolean extracted, boolean scoutHelmet, boolean scoutArmor,
                       int meters, int kills, int stratagems, int reinforcements, int deaths, int shots, int hits) {
        public Card {
            if (id == null || name == null || name.isBlank() || name.length()>24
                    || name.chars().anyMatch(c -> Character.isISOControl(c) || c=='§')
                    || (meters | kills | stratagems | reinforcements | deaths | shots | hits) < 0 || hits>shots)
                throw new IllegalArgumentException("Invalid mission card");
        }
        public String accuracy() {
            return shots==0 ? "—" : String.format(Locale.ROOT,"%.1f%%",100.0*hits/shots);
        }
    }

    public Debrief {
        cards=List.copyOf(cards);
        if (cards.isEmpty() || cards.size()>16 || cards.stream().map(Card::id).distinct().count()!=cards.size())
            throw new IllegalArgumentException("Invalid mission roster");
    }

    public String encode() {
        var bytes=new ByteArrayOutputStream();
        try (var out=new DataOutputStream(bytes)) {
            out.writeByte(1);
            out.writeByte(cards.size());
            for (Card c : cards) {
                out.writeLong(c.id.getMostSignificantBits());
                out.writeLong(c.id.getLeastSignificantBits());
                out.writeUTF(c.name);
                out.writeByte((c.extracted?1:0) | (c.scoutHelmet?2:0) | (c.scoutArmor?4:0));
                out.writeInt(c.meters);
                out.writeInt(c.kills);
                out.writeInt(c.stratagems);
                out.writeInt(c.reinforcements);
                out.writeInt(c.deaths);
                out.writeInt(c.shots);
                out.writeInt(c.hits);
            }
        } catch (IOException ex) { throw new UncheckedIOException(ex); }
        String value=Base64.getUrlEncoder().withoutPadding().encodeToString(bytes.toByteArray());
        if (value.length()>MAX_CHARS) throw new IllegalArgumentException("Mission cards too large");
        return value;
    }

    public static Debrief decode(String value) {
        if (value==null || value.length()>MAX_CHARS || value.isEmpty()) return null;
        try (var in=new DataInputStream(new ByteArrayInputStream(Base64.getUrlDecoder().decode(value)))) {
            if (in.readUnsignedByte()!=1) return null;
            int count=in.readUnsignedByte();
            if (count<1 || count>16) return null;
            var cards=new ArrayList<Card>(count);
            for(int i=0;i<count;i++) {
                UUID id=new UUID(in.readLong(),in.readLong());
                String name=in.readUTF();
                int flags=in.readUnsignedByte();
                if (flags>7) return null;
                cards.add(new Card(id,name,(flags&1)!=0,(flags&2)!=0,(flags&4)!=0,
                        in.readInt(),in.readInt(),in.readInt(),in.readInt(),in.readInt(),in.readInt(),in.readInt()));
            }
            return in.available()==0 ? new Debrief(cards) : null;
        } catch (IllegalArgumentException | IOException invalid) { return null; }
    }
}
