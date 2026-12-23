package org.Cry_Legende.sHTweaks.modules;

import org.Cry_Legende.sHTweaks.modules.SlowedBlocks.Slowed;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SlowedBlocksTest {

    @Test
    void theBusiestBlocksComeFirstThenTheClosest() {
        Slowed calm = new Slowed(1, 64, 0, 5, 1);
        Slowed busyFar = new Slowed(30, 64, 0, 40, 30);
        Slowed busyClose = new Slowed(3, 64, 0, 40, 3);
        SlowedBlocks sorted = SlowedBlocks.sort(List.of(calm, busyFar, busyClose), 64, 200);
        assertEquals(List.of(busyClose, busyFar, calm), sorted.near());
        assertEquals(0, sorted.rest());
        assertNull(sorted.nearest());
    }

    @Test
    void theRestIsWhatIsTooFarOrTooMany() {
        List<Slowed> found = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            found.add(new Slowed(i, 64, 0, 100 - i, 10 + i));
        }
        Slowed far = new Slowed(200, 64, 0, 500, 200);
        found.add(far);
        SlowedBlocks sorted = SlowedBlocks.sort(found, 64, 8);
        assertEquals(8, sorted.near().size());
        // Les deux moins actifs à portée, et celui qui est loin
        assertEquals(3, sorted.rest());
        assertEquals(18, sorted.nearest().distance());
        SlowedBlocks onlyFar = SlowedBlocks.sort(List.of(far), 64, 8);
        assertTrue(onlyFar.near().isEmpty());
        assertEquals(far, onlyFar.nearest());
    }

    @Test
    void refusedTriesAreCountedToo() {
        UUID world = UUID.randomUUID();
        RedstoneLimits limits = new RedstoneLimits();
        for (int i = 0; i < 12; i++) {
            limits.allow(world, 4, 70, -9, 2, 1024);
        }
        assertEquals(12, limits.tries(world, 4, 70, -9));
        assertEquals(0, limits.tries(world, 5, 70, -9));
        assertEquals(0, limits.tries(UUID.randomUUID(), 4, 70, -9));
    }
}
