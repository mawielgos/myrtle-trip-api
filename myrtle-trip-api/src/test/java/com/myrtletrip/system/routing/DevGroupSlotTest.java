package com.myrtletrip.system.routing;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import java.util.List;

class DevGroupSlotTest {
    @Test void permitsOnlyBoundedUniqueSlots() {
        assertEquals(List.of(),DevGroupSlot.parse(""));
        assertEquals(List.of(new DevGroupSlot(1),new DevGroupSlot(3)),DevGroupSlot.parse("3,1"));
        for (String bad : List.of("1,1","1,","0","9","myrtle_trip","1, 2","../prod"))
            assertThrows(IllegalArgumentException.class,()->DevGroupSlot.parse(bad));
    }
    @Test void onlyExactPhysicalMappingsAreAllowed() {
        var slot = new DevGroupSlot(1);
        assertTrue(DevGroupSlot.allowed(slot.ref(),slot.id(),slot.database()));
        assertFalse(DevGroupSlot.allowed(slot.ref(),slot.id(),"myrtle_trip_prod"));
        assertFalse(DevGroupSlot.allowed(slot.ref(),new DevGroupSlot(2).id(),slot.database()));
    }
}
