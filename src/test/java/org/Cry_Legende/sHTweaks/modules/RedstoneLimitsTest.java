package org.Cry_Legende.sHTweaks.modules;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

class RedstoneLimitsTest {

    private static final UUID WORLD = UUID.randomUUID();

    private static int allowed(RedstoneLimits limits, UUID world, int x, int y, int z, int blockLimit, int chunkLimit, int tries) {
        int passed = 0;
        for (int i = 0; i < tries; i++) {
            if (limits.allow(world, x, y, z, blockLimit, chunkLimit) == RedstoneLimits.ALLOWED) {
                passed++;
            }
        }
        return passed;
    }

    @Test
    void aBlockSwitchesOnOneTimeMoreThanItsLimit() {
        // per-block 2 : trois allumages passent, le quatrième et les suivants sont refusés
        assertEquals(3, allowed(new RedstoneLimits(), WORLD, 10, 64, -3, 2, 1024, 10));
        RedstoneLimits limits = new RedstoneLimits();
        allowed(limits, WORLD, 10, 64, -3, 2, 1024, 3);
        assertEquals(RedstoneLimits.BLOCK, limits.allow(WORLD, 10, 64, -3, 2, 1024));
        // Observateurs à 3 : quatre allumages
        assertEquals(4, allowed(new RedstoneLimits(), WORLD, 10, 64, -3, 3, 1024, 10));
    }

    @Test
    void aNegativeLimitNeverRefuses() {
        assertEquals(500, allowed(new RedstoneLimits(), WORLD, 0, 0, 0, -1, -1, 500));
        assertEquals(500, allowed(new RedstoneLimits(), WORLD, 0, 0, 0, -1, 1024, 500));
    }

    @Test
    void aChunkLetsItsLimitPlusOnePass() {
        RedstoneLimits limits = new RedstoneLimits();
        int passed = 0;
        // 1 100 blocs différents du même chunk, une fois chacun
        for (int i = 0; i < 1100; i++) {
            if (limits.allow(WORLD, i % 16, i / 256, (i / 16) % 16, 2, 1024) == RedstoneLimits.ALLOWED) {
                passed++;
            }
        }
        assertEquals(1025, passed);
        // Refus dû au chunk, pas au bloc (nouveau bloc du même chunk)
        assertEquals(RedstoneLimits.CHUNK, limits.allow(WORLD, 15, 15, 15, 2, 1024));
        // Le chunk voisin n'est pas touché
        assertEquals(RedstoneLimits.ALLOWED, limits.allow(WORLD, 16, 0, 0, 2, 1024));
    }

    @Test
    void refusedByItsOwnLimitABlockDoesNotFillTheChunk() {
        RedstoneLimits limits = new RedstoneLimits();
        // Une horloge qui s'emballe : 3 allumages comptés pour le chunk, pas 1 000
        allowed(limits, WORLD, 1, 1, 1, 2, 5, 1000);
        assertEquals(3, allowed(limits, WORLD, 2, 1, 1, 2, 5, 10));
    }

    @Test
    void worldsAndPositionsAreCountedApart() {
        RedstoneLimits limits = new RedstoneLimits();
        assertEquals(3, allowed(limits, WORLD, 5, 70, 5, 2, 1024, 10));
        assertEquals(3, allowed(limits, UUID.randomUUID(), 5, 70, 5, 2, 1024, 10));
        assertEquals(3, allowed(limits, WORLD, 5, 71, 5, 2, 1024, 10));
        assertEquals(3, allowed(limits, WORLD, -5, 70, 5, 2, 1024, 10));
    }

    @Test
    void keysDoNotCollideAcrossTheWorld() {
        assertNotEquals(RedstoneLimits.blockKey(0, 0, 0), RedstoneLimits.blockKey(0, -1, 0));
        assertNotEquals(RedstoneLimits.blockKey(-1, 0, 0), RedstoneLimits.blockKey(0, 0, -1));
        assertNotEquals(RedstoneLimits.blockKey(29_999_999, 320, -29_999_999), RedstoneLimits.blockKey(-29_999_999, 320, 29_999_999));
        assertNotEquals(RedstoneLimits.chunkKey(-1, 0), RedstoneLimits.chunkKey(0, -1));
        assertFalse(RedstoneLimits.chunkKey(1, 2) == RedstoneLimits.chunkKey(2, 1));
    }

    @Test
    void manyThreadsOnTheSameBlockStillLetExactlyTheLimitPass() throws InterruptedException {
        RedstoneLimits limits = new RedstoneLimits();
        AtomicInteger passed = new AtomicInteger();
        CountDownLatch start = new CountDownLatch(1);
        List<Thread> threads = new ArrayList<>();
        for (int t = 0; t < 8; t++) {
            Thread thread = new Thread(() -> {
                try {
                    start.await();
                } catch (InterruptedException e) {
                    return;
                }
                for (int i = 0; i < 10_000; i++) {
                    if (limits.allow(WORLD, 3, 3, 3, 2, -1) == RedstoneLimits.ALLOWED) {
                        passed.incrementAndGet();
                    }
                }
            });
            thread.start();
            threads.add(thread);
        }
        start.countDown();
        for (Thread thread : threads) {
            thread.join();
        }
        assertEquals(3, passed.get());
    }
}
