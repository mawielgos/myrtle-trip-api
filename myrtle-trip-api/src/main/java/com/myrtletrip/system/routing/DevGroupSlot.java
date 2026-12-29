package com.myrtletrip.system.routing;

import java.util.*;

/** Finite local-only inventory. Names and UUIDs are not supplied by HTTP clients. */
public record DevGroupSlot(int number) {
    public DevGroupSlot {
        if (number < 1 || number > 8) throw new IllegalArgumentException("DEV slot must be 1–8.");
    }
    public String database() { return "gem_dev_group_" + number; }
    public String writer() { return database() + "_writer"; }
    public String reader() { return database() + "_reader"; }
    public String owner() { return database() + "_owner"; }
    public String ref() { return "gem-dev-slot-" + number; }
    public UUID id() { return UUID.fromString("e8000000-0000-4000-8000-00000000000" + number); }
    public String passwordKey(boolean reader) { return "GEM_DEV_SLOT_" + number + (reader ? "_READER_PASSWORD" : "_WRITER_PASSWORD"); }

    public static List<DevGroupSlot> parse(String value) {
        if (value == null || value.isBlank()) return List.of();
        var slots = new LinkedHashSet<DevGroupSlot>();
        for (String v : value.split(",", -1)) {
            if (!v.matches("[1-8]") || !slots.add(new DevGroupSlot(Integer.parseInt(v))))
                throw new IllegalArgumentException("GEM_DEV_GROUP_SLOTS must be a comma-separated list of unique slots 1–8.");
        }
        return slots.stream().sorted(Comparator.comparingInt(DevGroupSlot::number)).toList();
    }

    static boolean allowed(String ref, UUID id, String db) {
        if (ref == null || !ref.matches("gem-dev-slot-[1-8]")) return false;
        var slot = new DevGroupSlot(Integer.parseInt(ref.substring(ref.length()-1)));
        return slot.id().equals(id) && slot.database().equals(db);
    }
}
