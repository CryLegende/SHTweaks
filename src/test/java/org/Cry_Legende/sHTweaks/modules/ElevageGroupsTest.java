package org.Cry_Legende.sHTweaks.modules;

import org.Cry_Legende.sHTweaks.modules.ElevageGroups.Snap;
import org.bukkit.entity.EntityType;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ElevageGroupsTest {

    private static Snap at(EntityType type, int x, int y, int z) {
        return new Snap(null, type, x, y, z, 0, false, 0, false);
    }

    @Test
    void chainOfNeighboursIsOneGroup() {
        // Un animal tous les 5 blocs : chacun à 5 du suivant, la chaîne court sur 100 blocs
        List<Snap> all = new ArrayList<>();
        for (int i = 0; i < 21; i++) {
            all.add(at(EntityType.COW, i * 5, 65, 0));
        }
        List<List<Snap>> groups = ElevageGroups.groups(all, 15, 5, false, true);
        assertEquals(1, groups.size());
        assertEquals(21, groups.get(0).size());
    }

    @Test
    void distanceIsInclusiveAndChebyshev() {
        List<Snap> all = List.of(at(EntityType.COW, 0, 65, 0), at(EntityType.COW, 5, 70, 5), at(EntityType.COW, 12, 65, 0));
        assertEquals(1, ElevageGroups.groups(all, 2, 5, false, true).size());
        assertEquals(2, ElevageGroups.groups(all, 2, 5, false, true).get(0).size());
        assertTrue(ElevageGroups.groups(all, 3, 5, false, true).isEmpty());
    }

    @Test
    void pureSplitsBySpecies() {
        List<Snap> all = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            all.add(at(EntityType.COW, i, 65, 0));
            all.add(at(EntityType.PIG, i, 65, 1));
        }
        assertTrue(ElevageGroups.groups(all, 8, 5, false, true).isEmpty());
        assertEquals(1, ElevageGroups.groups(all, 8, 5, false, false).size());
        assertEquals(2, ElevageGroups.groups(all, 6, 5, false, true).size());
    }

    @Test
    void negativeCoordinatesAndSameChunk() {
        List<Snap> all = List.of(at(EntityType.COW, -1, 65, -1), at(EntityType.COW, -3, 65, -2), at(EntityType.COW, 17, 65, 0));
        assertEquals(1, ElevageGroups.groups(all, 2, 5, false, true).size());
        assertEquals(1, ElevageGroups.groups(all, 2, 0, true, true).size());
        assertEquals(2, ElevageGroups.chunks(all));
    }

    @Test
    void slicesCoverEveryAnimalOnce() {
        for (int size : new int[]{0, 1, 7, 20, 23, 9001}) {
            for (int slices : new int[]{1, 3, 20}) {
                int next = 0;
                for (int slice = 0; slice < slices; slice++) {
                    assertEquals(next, ElevageGroups.sliceStart(size, slices, slice));
                    next = ElevageGroups.sliceStart(size, slices, slice + 1);
                    assertTrue(next - ElevageGroups.sliceStart(size, slices, slice) <= size / slices + 1);
                }
                assertEquals(size, next);
            }
        }
    }

    @Test
    void whatAReloadedChunkGivesBackIsTakenAgain() {
        Snap back = new Snap(null, EntityType.COW, 0, 65, 0, 0, false, ElevageModule.REMOVE_MOVE | ElevageModule.NO_COLLIDE, true);
        back.wanted = ElevageModule.NO_COLLIDE;
        assertTrue(back.lost(false), "les collisions sont revenues");
        back.wanted = ElevageModule.REMOVE_MOVE;
        assertTrue(back.lost(false), "les déplacements sont revenus");
        assertFalse(back.lost(true));

        Snap held = new Snap(null, EntityType.COW, 0, 65, 0, 0, false, ElevageModule.NO_COLLIDE, false);
        held.wanted = ElevageModule.NO_COLLIDE;
        assertFalse(held.lost(false));
        held.wanted = ElevageModule.NO_BREED;
        assertFalse(held.lost(false));
    }
}
