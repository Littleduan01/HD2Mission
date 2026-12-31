package com.myhd2.hd2mission.starmap;

import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import com.myhd2.hd2protocol.OperationBinding;

/** A private player view. Exactly one selected sector may carry its three filtered tactical maps. */
public record SectorView(String name, UUID id, long revision, int completedMask, List<Integer> rewards,
                         List<Slot> slots, String warning, String planetId, String missionId, boolean active,
                         int difficulty, int claimedMask, int requiredSlot) {
    public static final int SLOTS = 3;
    public static final int MAX_PREVIEW = 24 * 24 + 1 + 9 * 5;

    public SectorView {
        rewards = List.copyOf(rewards);
        slots = List.copyOf(slots);
        if (name == null || name.isBlank() || name.length() > 32 || warning == null || warning.length() > 96
                || invalidId(id) || revision <= 0 || completedMask < 0 || completedMask >= 7
                || claimedMask < 0 || claimedMask >= (1 << Integer.bitCount(completedMask))
                || difficulty < 1 || difficulty > 10 || requiredSlot < -1 || requiredSlot >= SLOTS
                || !planetId.matches("[a-z0-9][a-z0-9_-]{0,31}") || !missionId.matches("[a-z0-9][a-z0-9_-]{0,31}"))
            throw new IllegalArgumentException("sector header");
        if (rewards.size() != SLOTS || rewards.get(0) < 1 || rewards.get(0) >= rewards.get(1)
                || rewards.get(1) >= rewards.get(2) || rewards.get(2) > 999)
            throw new IllegalArgumentException("sector rewards");
        if (!slots.isEmpty() && slots.size() != SLOTS) throw new IllegalArgumentException("sector slot count");
        if (!slots.isEmpty() && !OperationBinding.validTrio(slots.get(0).template(),slots.get(1).template(),
                slots.get(2).template())) throw new IllegalArgumentException("sector templates");
        var ids = new HashSet<UUID>();
        ids.add(id);
        for (Slot slot : slots) if (!ids.add(slot.id)) throw new IllegalArgumentException("duplicate sector slot");
    }

    public SectorView(String name, UUID id, long revision, int completedMask, List<Integer> rewards,
                      List<Slot> slots, String warning, String planetId, String missionId, boolean active,
                      int difficulty, int claimedMask) {
        this(name,id,revision,completedMask,rewards,slots,warning,planetId,missionId,active,difficulty,claimedMask,-1);
    }

    public SectorView(String name, UUID id, long revision, int completedMask, List<Integer> rewards,
                      List<Slot> slots, String warning, String planetId, String missionId, boolean active) {
        this(name,id,revision,completedMask,rewards,slots,warning,planetId,missionId,active,10,0);
    }

    private static boolean invalidId(UUID id) {
        return id == null || (id.getMostSignificantBits() == 0 && id.getLeastSignificantBits() == 0);
    }

    public boolean available(int slot) {
        return slot >= 0 && slot < SLOTS && (completedMask & (1 << slot)) == 0
                && (requiredSlot < 0 || requiredSlot == slot);
    }

    SectorView withSlots(List<Slot> details) {
        return new SectorView(name,id,revision,completedMask,rewards,details,warning,planetId,missionId,
                active,difficulty,claimedMask,requiredSlot);
    }

    /** This is the slot/layout UUID, never an execution ticket. No hidden points or rule data cross the wire. */
    public record Slot(UUID id, String template, int minutes, byte[] preview) {
        public Slot(UUID id, String template, int minutes) {
            this(id, template, minutes, new byte[0]);
        }

        public Slot {
            if (invalidId(id) || !OperationBinding.supported(template) || minutes < 0 || minutes > 1440
                    || preview == null || preview.length > MAX_PREVIEW)
                throw new IllegalArgumentException("sector slot");
            preview = preview.clone();
            if (preview.length > 0) {
                if (preview.length < 577) throw new IllegalArgumentException("truncated preview");
                ByteBuffer in = ByteBuffer.wrap(preview).position(576);
                int count = Byte.toUnsignedInt(in.get());
                if (count < 1 || count > 9 || in.remaining() != count * 5)
                    throw new IllegalArgumentException("preview size");
                for (int i = 0; i < count; ++i) {
                    int x = in.getShort(), z = in.getShort(), kind = Byte.toUnsignedInt(in.get());
                    if (x < -256 || x >= 256 || z < -256 || z >= 256 || kind > 2)
                        throw new IllegalArgumentException("preview marker");
                }
            }
        }

        public boolean hasPreview() { return preview.length > 0; }

        @Override public byte[] preview() { return preview.clone(); }

        @Override public boolean equals(Object obj) {
            return obj instanceof Slot other && id.equals(other.id) && template.equals(other.template)
                    && minutes == other.minutes && Arrays.equals(preview, other.preview);
        }

        @Override public int hashCode() {
            return Objects.hash(id,template,minutes,Arrays.hashCode(preview));
        }
    }
}
